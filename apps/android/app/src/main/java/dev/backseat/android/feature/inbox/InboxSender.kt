package dev.backseat.android.feature.inbox

import dev.backseat.android.data.BackseatApi
import kotlinx.coroutines.CancellationException

/** 单条发送的结果。失败时条目仍在 [InboxStore] 中（标记为 [InboxStatus.FAILED]），可重试。 */
sealed interface InboxSendResult {
    data object Sent : InboxSendResult
    data class Failed(val message: String) : InboxSendResult
}

/**
 * 「全部发送」的结果。
 *
 * @param sent 本次成功发送并从队列移除的条数。
 * @param total 发起时队列中可发送的条数（按创建时间从旧到新）。
 * @param failedItem 导致中途停止的条目；全部成功时为 null。
 * @param failedMessage 失败原因；全部成功时为 null。
 * @param stoppedByDisconnect 是否因为 [isConnected] 返回 false 而提前停止（剩余条目保留）。
 */
data class InboxSendAllResult(
    val sent: Int,
    val total: Int,
    val failedItem: InboxItem? = null,
    val failedMessage: String? = null,
    val stoppedByDisconnect: Boolean = false,
) {
    val allSent: Boolean
        get() = failedItem == null && sent == total
}

/**
 * 把收件箱条目通过 [BackseatApi.prompt]（`submit = true`）发到 Mac 当前输入框。
 *
 * 语义（与任务 T4.3/T4.4 对应）：
 * - 发送前把条目标记为 [InboxStatus.SENDING]；成功后从队列**移除**；
 * - 失败：条目保留并标记为 [InboxStatus.FAILED] + 可读原因，等待重试（不丢数据）；
 * - 协程被取消（例如离开页面）：条目复位为 READY，内容仍在（可能已到达 Mac，属于至少一次投递）；
 * - [sendAll] 按创建时间从旧到新逐条发送；中途失败/断线立即停止，剩余条目原样保留，
 *   避免离线时逐条等超时；再次点「全部发送」即从第一条未发送的开始重试；
 * - 只操作本地队列与 [BackseatApi]，不持有 host/port/token（每次调用传入）。
 */
class InboxSender(
    private val api: BackseatApi,
    private val store: InboxStore,
    /** 每次发送时读取当前发送快捷键（设置变化即时生效；默认 Enter）。 */
    private val sendKeyProvider: () -> String = { "enter" },
) {
    /**
     * 发送单条。`item` 通常是界面上的快照；正文以 `item.text` 为准（会 trim）。
     * 空内容直接返回失败（不会发请求、不会改动队列）。
     */
    suspend fun sendOne(
        host: String,
        port: Int,
        token: String,
        item: InboxItem,
    ): InboxSendResult {
        val text = item.text.trim()
        if (text.isEmpty()) return InboxSendResult.Failed("内容为空")
        store.markSending(item.id)
        return try {
            // Mac 端 /api/prompt 成功返回 200 {"ok":true}；非 2xx（空内容/未鉴权/服务异常）会抛
            // ApiException，网络错误/超时也会抛，由这里统一转成可读的失败结果。
            api.prompt(host, port, token, text, submit = true, sendKey = sendKeyProvider())
            store.remove(item.id)
            InboxSendResult.Sent
        } catch (e: CancellationException) {
            // 取消通常意味着页面协程被取消；不动内容，只复位状态，下次仍可发送。
            store.markReady(item.id)
            throw e
        } catch (e: Exception) {
            val message = e.message?.trim()?.takeIf { it.isNotEmpty() } ?: "发送失败"
            store.markFailed(item.id, message)
            InboxSendResult.Failed(message)
        }
    }

    /**
     * 逐条发送当前队列里所有非空且不在发送中的条目（包括之前 FAILED 的，相当于统一重试）。
     *
     * @param isConnected 每次调用 [BackseatApi.prompt] 前检查一次；返回 false 时停止并把剩余条目留在队列里。
     *   不传时默认始终可发。
     * @param onProgress 即将发送第 `index` 条（0 起）时回调，便于界面显示「正在发送第 x/y 条」。
     */
    suspend fun sendAll(
        host: String,
        port: Int,
        token: String,
        isConnected: () -> Boolean = { true },
        onProgress: (index: Int, total: Int, item: InboxItem) -> Unit = { _, _, _ -> },
    ): InboxSendAllResult {
        val pending = store.items.value
            .filter { it.isSendable && it.text.isNotBlank() }
            .sortedBy { it.createdAt }
        if (pending.isEmpty()) return InboxSendAllResult(sent = 0, total = 0)

        var sent = 0
        for ((index, item) in pending.withIndex()) {
            onProgress(index, pending.size, item)
            if (!isConnected()) {
                return InboxSendAllResult(
                    sent = sent,
                    total = pending.size,
                    failedItem = item,
                    failedMessage = "与 Mac 的连接已断开",
                    stoppedByDisconnect = true,
                )
            }
            when (val result = sendOne(host, port, token, item)) {
                InboxSendResult.Sent -> sent += 1
                is InboxSendResult.Failed -> {
                    return InboxSendAllResult(
                        sent = sent,
                        total = pending.size,
                        failedItem = item,
                        failedMessage = result.message,
                    )
                }
            }
        }
        return InboxSendAllResult(sent = sent, total = pending.size)
    }
}
