package dev.backseat.android.feature.inbox

/**
 * 收件箱条目在磁盘上的状态。
 *
 * - [READY]：等待发送，或发送失败后已被「重试」重置；
 * - [SENDING]：发送请求进行中。这个状态只在进程存活期间有意义：如果进程在发送途中被杀，
 *   下次启动加载时会被复位成 [READY]（见 [InboxStore]），条目不会卡在「发送中」；
 * - [FAILED]：上一次发送失败，[InboxItem.lastError] 记录原因；条目仍留在队列里，可以重试。
 */
enum class InboxStatus(val wire: String) {
    READY("ready"),
    SENDING("sending"),
    FAILED("failed"),
    ;

    companion object {
        /** 未知值（例如旧/新版本写入的其他状态）一律当作 [READY]，不丢条目。 */
        fun fromWire(raw: String?): InboxStatus =
            entries.firstOrNull { it.wire == raw } ?: READY
    }
}

/**
 * 灵感收件箱里的一条内容。字段与 iOS 版 InboxItem 对应（text / 创建时间），另有本地队列需要的
 * 持久化 [id] 与 [status]。
 *
 * @param id 本机生成的 UUID，用来在发送/删除/失败重试时定位条目。
 * @param text 灵感正文（已 trim，不为空；由 [InboxStore.add] 保证）。
 * @param createdAt 创建时间（`System.currentTimeMillis()`，毫秒）。
 * @param status 持久化的发送状态，默认 [InboxStatus.READY]。
 * @param lastError 最近一次发送失败的可读原因；成功或重新编辑后清空。
 */
data class InboxItem(
    val id: String,
    val text: String,
    val createdAt: Long,
    val status: InboxStatus = InboxStatus.READY,
    val lastError: String? = null,
) {
    /** 有内容且不在发送中，才可以参与「发送 / 全部发送」。 */
    val isSendable: Boolean
        get() = text.isNotBlank() && status != InboxStatus.SENDING
}
