package dev.backseat.android.feature.keys

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 一条快捷短语。
 *
 * @property id 稳定标识（增删改、上下移动都按它找）；新短语用 UUID。
 * @property text 短语文字（保存时已去掉首尾空白；编辑中的空行是临时草稿）。
 * @property enabled 是否显示在主屏（对齐 iOS PhrasesSettings 的「显示」开关）；旧数据默认显示。
 */
data class Phrase(
    val id: String,
    val text: String,
    val enabled: Boolean = true,
)

/**
 * 把短语列表编码成 JSON 数组字符串：`[{"id":"…","text":"…"}]`。
 *
 * 纯函数、不依赖 Android，方便单测；实际存进 SharedPreferences 的同名 String 值里。
 */
fun encodePhrases(phrases: List<Phrase>): String {
    val array = JSONArray()
    phrases.forEach { phrase ->
        array.put(
            JSONObject()
                .put("id", phrase.id)
                .put("text", phrase.text)
                .put("enabled", phrase.enabled),
        )
    }
    return array.toString()
}

/**
 * 解析 [encodePhrases] 产出的 JSON。损坏 / 非数组 / 空字符串都返回空列表，不抛异常；
 * 文字为空的条目和非对象条目跳过；缺 id 或 id 重复时补一个新 id（避免列表键冲突 / 数据丢失）。
 */
fun decodePhrases(raw: String?): List<Phrase> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
        val array = JSONArray(raw)
        val seen = HashSet<String>()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val text = if (item.isNull("text")) "" else item.optString("text").trim()
                if (text.isEmpty()) continue
                var id = if (item.isNull("id")) "" else item.optString("id").trim()
                if (id.isEmpty() || !seen.add(id)) {
                    id = UUID.randomUUID().toString()
                    seen.add(id)
                }
                val enabled = if (item.has("enabled")) item.optBoolean("enabled", true) else true
                add(Phrase(id = id, text = text, enabled = enabled))
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * 快捷短语本地存储：SharedPreferences 的一个 String 值里存 JSON 数组（[encodePhrases] / [decodePhrases]）。
 *
 * - **默认空**：第一次使用（或存储损坏）时没有任何短语，不会塞示例短语。
 * - **持久化**：增 / 删 / 改 / 排序后立刻 `apply()`，重启 App 后仍在；ID 不变，顺序保持。
 * - **可观察**：[phrases] 是 [StateFlow]，Compose 里 `collectAsStateWithLifecycle()` 即可；
 *   [PhraseSection] / [PhraseEditDialog] 已经接好，一行 [rememberPhraseStore] 就能用。
 * - **线程安全**：所有修改在内部锁里读改写；建议同一份存储只创建一个实例
 *   （Compose 里用 [rememberPhraseStore]）。
 *
 * @param context 任意 Context，内部使用 applicationContext。
 * @param prefsName SharedPreferences 文件名，默认 [DEFAULT_PREFS_NAME]（独立于连接配置的 "backseat"）。
 * @param storageKey 存 JSON 的键名，默认 [DEFAULT_STORAGE_KEY]。
 */
class PhraseStore(
    context: Context,
    private val prefsName: String = DEFAULT_PREFS_NAME,
    private val storageKey: String = DEFAULT_STORAGE_KEY,
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _phrases = MutableStateFlow(readFromPrefs())

    /** 当前短语列表（按显示顺序）。默认空列表。 */
    val phrases: StateFlow<List<Phrase>> = _phrases.asStateFlow()

    /** 当前列表的同步快照。 */
    fun snapshot(): List<Phrase> = _phrases.value

    /**
     * 追加一条短语（去掉首尾空白）。空白文字不写入并返回 null；
     * 成功返回新建的 [Phrase]（含生成的 id）。
     */
    fun add(text: String): Phrase? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val phrase = Phrase(id = UUID.randomUUID().toString(), text = clean)
        synchronized(lock) { commit(_phrases.value + phrase) }
        return phrase
    }

    /**
     * 追加一条空白短语（对齐 iOS「添加短语」：新行默认不显示，编辑中的空行允许保存）。
     * 空文字条目不会出现在主屏，下次重启解码时会被清理；用于设置页的行内编辑草稿。
     */
    fun addEmpty(): Phrase {
        val phrase = Phrase(id = UUID.randomUUID().toString(), text = "", enabled = false)
        synchronized(lock) { commit(_phrases.value + phrase) }
        return phrase
    }

    /** 行内编辑文字（允许空串，保留输入中的内容）；id 不存在返回 false。 */
    fun setText(id: String, text: String): Boolean {
        synchronized(lock) {
            val current = _phrases.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return false
            if (current[index].text == text) return true
            val next = current.toMutableList()
            next[index] = current[index].copy(text = text)
            commit(next)
        }
        return true
    }

    /** 切换某条短语是否显示在主屏；id 不存在返回 false。 */
    fun setEnabled(id: String, enabled: Boolean): Boolean {
        synchronized(lock) {
            val current = _phrases.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return false
            if (current[index].enabled == enabled) return true
            val next = current.toMutableList()
            next[index] = current[index].copy(enabled = enabled)
            commit(next)
        }
        return true
    }

    /** 修改 id 对应短语的文字；id 不存在或新文字为空时返回 false、不改动。 */
    fun update(id: String, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        synchronized(lock) {
            val current = _phrases.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return false
            if (current[index].text == clean) return true
            val next = current.toMutableList()
            next[index] = next[index].copy(text = clean)
            commit(next)
        }
        return true
    }

    /** 删除 id 对应的短语；不存在返回 false。 */
    fun remove(id: String): Boolean {
        synchronized(lock) {
            val current = _phrases.value
            val next = current.filterNot { it.id == id }
            if (next.size == current.size) return false
            commit(next)
        }
        return true
    }

    /** 把 [fromIndex] 的短语移到 [toIndex]（越界自动夹到 0..lastIndex）；位置没变返回 false。 */
    fun move(fromIndex: Int, toIndex: Int): Boolean {
        synchronized(lock) {
            val current = _phrases.value
            if (current.size < 2) return false
            val from = fromIndex.coerceIn(0, current.lastIndex)
            val to = toIndex.coerceIn(0, current.lastIndex)
            if (from == to) return false
            val next = current.toMutableList()
            val item = next.removeAt(from)
            next.add(to, item)
            commit(next)
        }
        return true
    }

    /** 把 id 对应的短语上移一位（已是第一条 / 找不到返回 false）。 */
    fun moveUp(id: String): Boolean {
        val index = _phrases.value.indexOfFirst { it.id == id }
        return index > 0 && move(index, index - 1)
    }

    /** 把 id 对应的短语下移一位（已是最后一条 / 找不到返回 false）。 */
    fun moveDown(id: String): Boolean {
        val current = _phrases.value
        val index = current.indexOfFirst { it.id == id }
        return index in 0 until current.lastIndex && move(index, index + 1)
    }

    /**
     * 整体替换列表（保留传入顺序；去掉文字为空的条目；id 缺失 / 重复时补新 id）。
     * 用于排序、恢复备份、设置页批量编辑。
     */
    fun replaceAll(phrases: List<Phrase>) {
        synchronized(lock) {
            val seen = HashSet<String>()
            val normalized = phrases.mapNotNull { phrase ->
                val text = phrase.text.trim()
                if (text.isEmpty()) return@mapNotNull null
                var id = phrase.id.trim()
                if (id.isEmpty() || !seen.add(id)) {
                    id = UUID.randomUUID().toString()
                    seen.add(id)
                }
                Phrase(id = id, text = text, enabled = phrase.enabled)
            }
            commit(normalized)
        }
    }

    /** 清空全部短语（持久化，不可恢复）。 */
    fun clear() {
        synchronized(lock) { commit(emptyList()) }
    }

    /** 重新从 SharedPreferences 读取（其他实例 / 外部修改后同步用）。 */
    fun reload() {
        synchronized(lock) { _phrases.value = readFromPrefs() }
    }

    private fun readFromPrefs(): List<Phrase> = decodePhrases(prefs.getString(storageKey, null))

    /** 必须在持有 [lock] 时调用：先写盘再更新 StateFlow，保证观察者看到的一定是已写入的列表。 */
    private fun commit(next: List<Phrase>) {
        prefs.edit().putString(storageKey, encodePhrases(next)).apply()
        _phrases.value = next
    }

    companion object {
        /** 默认 SharedPreferences 文件名（不碰连接配置用的 "backseat" 文件）。 */
        const val DEFAULT_PREFS_NAME: String = "backseat_phrases"

        /** 默认存放 JSON 数组的键名。 */
        const val DEFAULT_STORAGE_KEY: String = "phrases"
    }
}
