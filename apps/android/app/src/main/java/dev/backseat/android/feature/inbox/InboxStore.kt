package dev.backseat.android.feature.inbox

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** [InboxStore.add] 的结果：让界面可以分别提示「空内容」「已满」而不是静默丢弃。 */
sealed interface InboxAddResult {
    data class Added(val item: InboxItem) : InboxAddResult
    data object Empty : InboxAddResult
    data object Full : InboxAddResult
}

/**
 * 灵感收件箱的本地队列（离线时先存这里，重连后再发）。
 *
 * 存储：应用私有的 SharedPreferences（`backseat_inbox.xml`），一个 JSON 数组，手工序列化，
 * 不引入额外依赖，也不写任何外部存储。每次变更都会先写入内存快照（[items]），再 `apply()`
 * 落盘（Android 保证在进程正常结束前刷盘）。
 *
 * 线程安全：所有修改都在 `synchronized(lock)` 里完成「读当前快照 → 生成新列表 → 写盘 → 发布快照」，
 * 因此从协程（主线程/IO 线程）调用都安全，不会互相覆盖。
 *
 * 数据保护：
 * - 队列上限 [MAX_ITEMS] = 100 条；满时 [add] 返回 [InboxAddResult.Full]，**不淘汰旧条目**；
 * - 读取时遇到损坏的 JSON：原样备份到 [KEY_CORRUPT_BACKUP]，再从空列表继续（不静默覆盖原始数据）；
 * - 单条字段缺失也能尽量救回（id 缺失时重新生成，未知状态按 READY）；
 * - 启动时把遗留的 [InboxStatus.SENDING] 复位为 READY（进程在发送途中被杀后可以重试）；
 * - 只有显式删除/清空/发送成功才会移除条目。
 */
class InboxStore private constructor(private val prefs: SharedPreferences) {

    private val lock = Any()
    private val _items = MutableStateFlow<List<InboxItem>>(emptyList())

    /** 当前队列快照（按创建时间从新到旧）。Composable 用 `collectAsStateWithLifecycle()` 订阅。 */
    val items: StateFlow<List<InboxItem>> = _items.asStateFlow()

    init {
        _items.value = load()
    }

    /** 当前条数（不触发 IO）。 */
    val count: Int
        get() = _items.value.size

    /** 待处理条数（不含已发送历史；用于主屏角标与提示条）。 */
    val pendingCount: Int
        get() = _items.value.count { it.isPending }

    /** 是否已达到容量上限（[MAX_ITEMS]）。 */
    val isFull: Boolean
        get() = _items.value.size >= MAX_ITEMS

    /**
     * 添加一条灵感：会 trim 首尾空白；空内容返回 [InboxAddResult.Empty]；队列已满返回
     * [InboxAddResult.Full]（不覆盖旧条目）。成功时新条目排在最前面（最新在上）。
     */
    fun add(text: String): InboxAddResult {
        val clean = text.trim()
        if (clean.isEmpty()) return InboxAddResult.Empty
        synchronized(lock) {
            val current = _items.value
            if (current.size >= MAX_ITEMS) return InboxAddResult.Full
            val item = InboxItem(
                id = UUID.randomUUID().toString(),
                text = clean,
                createdAt = System.currentTimeMillis(),
            )
            publish(listOf(item) + current)
            return InboxAddResult.Added(item)
        }
    }

    /**
     * 修改一条灵感的正文。空内容或条目不存在返回 false。
     * 修改后状态重置为 READY、清掉上次错误（旧内容的失败信息不再适用），创建时间/位置不变。
     */
    fun updateText(id: String, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        synchronized(lock) {
            val current = _items.value
            if (current.none { it.id == id }) return false
            val next = current.map { item ->
                if (item.id == id) item.copy(text = clean, status = InboxStatus.READY, lastError = null)
                else item
            }
            if (next != current) publish(next)
            return true
        }
    }

    /** 删除一条；返回是否确实删掉了。 */
    fun remove(id: String): Boolean {
        synchronized(lock) {
            val current = _items.value
            if (current.none { it.id == id }) return false
            publish(current.filterNot { it.id == id })
            return true
        }
    }

    /** 清空队列；返回被删掉的条数。清空不会删除损坏数据的备份（[KEY_CORRUPT_BACKUP]）。 */
    fun clear(): Int {
        synchronized(lock) {
            val current = _items.value
            if (current.isNotEmpty()) publish(emptyList())
            return current.size
        }
    }

    /** 标记为发送中（清掉上次错误）。返回条目是否存在。 */
    fun markSending(id: String): Boolean =
        updateStatus(id) { it.copy(status = InboxStatus.SENDING, lastError = null) }

    /** 标记发送失败并记录可读原因；条目保留在队列里，可重试。 */
    fun markFailed(id: String, error: String): Boolean =
        updateStatus(id) {
            it.copy(
                status = InboxStatus.FAILED,
                lastError = error.trim().take(MAX_ERROR_LENGTH).ifEmpty { "发送失败" },
            )
        }

    /** 取消/恢复时把条目重置为待发送（清除错误）。 */
    fun markReady(id: String): Boolean =
        updateStatus(id) { it.copy(status = InboxStatus.READY, lastError = null) }

    /** 记录最近一次「填入 Mac 输入框（不发送）」的时间，条目继续留在待处理列表。 */
    fun markInserted(id: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        updateStatus(id) {
            it.copy(
                status = InboxStatus.READY,
                lastError = null,
                insertedAt = nowMs,
            )
        }

    /** 标记「直接发送」成功：移入已发送历史（不直接销毁）。 */
    fun markSent(id: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        updateStatus(id) {
            it.copy(
                status = InboxStatus.SENT,
                lastError = null,
                sentAt = nowMs,
            )
        }

    /** 撤销单条删除：若不存在同 id 且未超容量上限，按原位置尽量恢复。 */
    fun restore(item: InboxItem, index: Int = 0): Boolean {
        synchronized(lock) {
            val current = _items.value
            if (current.any { it.id == item.id }) return false
            if (current.size >= MAX_ITEMS) return false
            val next = current.toMutableList()
            next.add(index.coerceIn(0, next.size), item)
            publish(next.toList())
            return true
        }
    }

    /** 撤销批量清空：把被清掉的条目合并恢复并按创建时间倒序排好。 */
    fun restoreAll(snapshot: List<InboxItem>): Int {
        if (snapshot.isEmpty()) return 0
        synchronized(lock) {
            val current = _items.value
            val existingIds = current.map { it.id }.toSet()
            val toAdd = snapshot.filterNot { it.id in existingIds }.take((MAX_ITEMS - current.size).coerceAtLeast(0))
            if (toAdd.isEmpty()) return 0
            val next = (toAdd + current).sortedByDescending { it.createdAt }
            publish(next)
            return toAdd.size
        }
    }

    /** 仅清空待处理条目，保留已发送历史；返回被删掉的条目快照供撤销。 */
    fun clearPending(): List<InboxItem> {
        synchronized(lock) {
            val current = _items.value
            val removed = current.filter { it.isPending }
            if (removed.isNotEmpty()) {
                publish(current.filterNot { it.isPending })
            }
            return removed
        }
    }

    /** 仅清空已发送历史，保留待处理灵感；返回被删掉的条目快照供撤销。 */
    fun clearSent(): List<InboxItem> {
        synchronized(lock) {
            val current = _items.value
            val removed = current.filterNot { it.isPending }
            if (removed.isNotEmpty()) {
                publish(current.filter { it.isPending })
            }
            return removed
        }
    }

    private fun updateStatus(id: String, transform: (InboxItem) -> InboxItem): Boolean {
        synchronized(lock) {
            val current = _items.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return false
            val updated = transform(current[index])
            if (updated == current[index]) return true
            val next = current.toMutableList()
            next[index] = updated
            publish(next.toList())
            return true
        }
    }

    /** 必须在锁内调用：先写盘，再发布内存快照。 */
    private fun publish(next: List<InboxItem>) {
        prefs.edit().putString(KEY_ITEMS, encode(next)).apply()
        _items.value = next
    }

    private fun load(): List<InboxItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            decode(raw)
        } catch (_: Exception) {
            // 不静默丢弃损坏的原始内容：先原样备份，下一次写入才不会把它覆盖掉。
            if (!prefs.contains(KEY_CORRUPT_BACKUP)) {
                prefs.edit().putString(KEY_CORRUPT_BACKUP, raw).apply()
            }
            emptyList()
        }
    }

    companion object {
        /** 队列容量上限。满了之后 [add] 返回 [InboxAddResult.Full]，不淘汰旧数据。 */
        const val MAX_ITEMS: Int = 100

        /** SharedPreferences 文件名（位于应用私有目录）。 */
        const val PREFS_NAME: String = "backseat_inbox"

        /** 队列 JSON 数组在 prefs 里的 key。 */
        const val KEY_ITEMS: String = "items_json"

        /** 读取到损坏 JSON 时的原样备份 key（只写一次，不会被清空队列删掉）。 */
        const val KEY_CORRUPT_BACKUP: String = "items_json_corrupt_backup"

        private const val MAX_ERROR_LENGTH = 240

        @Volatile
        private var instance: InboxStore? = null

        /**
         * 进程内单例（按 applicationContext 的 SharedPreferences）。整个 App 共用同一份内存快照，
         * 界面和 ViewModel 都能看到同一队列。
         */
        fun get(context: Context): InboxStore {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: InboxStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                ).also { instance = it }
            }
        }

        /** 供测试或自定义存储位置使用；普通代码用 [get]。 */
        fun create(prefs: SharedPreferences): InboxStore = InboxStore(prefs)

        internal fun encode(items: List<InboxItem>): String {
            val array = JSONArray()
            for (item in items) {
                val obj = JSONObject()
                obj.put("id", item.id)
                obj.put("text", item.text)
                obj.put("createdAt", item.createdAt)
                obj.put("status", item.status.wire)
                if (item.lastError != null) obj.put("lastError", item.lastError)
                if (item.insertedAt != null) obj.put("insertedAt", item.insertedAt)
                if (item.sentAt != null) obj.put("sentAt", item.sentAt)
                array.put(obj)
            }
            return array.toString()
        }

        internal fun decode(raw: String): List<InboxItem> {
            val array = JSONArray(raw)
            val result = ArrayList<InboxItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.stringOrNull("id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val status = InboxStatus.fromWire(obj.stringOrNull("status"))
                result.add(
                    InboxItem(
                        id = id,
                        text = obj.stringOrNull("text").orEmpty(),
                        createdAt = obj.optLong("createdAt", 0L),
                        // 上次进程在发送途中退出：复位为 READY，让用户能重试，不会卡住。
                        status = if (status == InboxStatus.SENDING) InboxStatus.READY else status,
                        lastError = obj.stringOrNull("lastError")?.takeIf { it.isNotBlank() },
                        insertedAt = if (obj.has("insertedAt") && !obj.isNull("insertedAt")) obj.optLong("insertedAt") else null,
                        sentAt = if (obj.has("sentAt") && !obj.isNull("sentAt")) obj.optLong("sentAt") else null,
                    ),
                )
            }
            return result
        }

        private fun JSONObject.stringOrNull(key: String): String? =
            if (isNull(key)) null else optString(key)
    }
}
