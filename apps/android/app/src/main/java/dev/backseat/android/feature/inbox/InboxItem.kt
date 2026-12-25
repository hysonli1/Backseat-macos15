package dev.backseat.android.feature.inbox

/**
 * 收件箱条目在磁盘上的状态。
 *
 * - [READY]：等待处理（仅存本机，等待用户决定填入 Mac 或发送）；
 * - [SENDING]：发送/填入请求进行中。这个状态只在进程存活期间有意义：如果进程在途中被杀，
 *   下次启动加载时会被复位成 [READY]（见 [InboxStore]），条目不会卡住；
 * - [FAILED]：上一次填入/发送失败，[InboxItem.lastError] 记录原因；条目仍留在待处理列表里，可重试；
 * - [SENT]：已主动发送到 Mac，留在「已发送」历史中（不再计入待处理角标），方便回看或再复用。
 */
enum class InboxStatus(val wire: String) {
    READY("ready"),
    SENDING("sending"),
    FAILED("failed"),
    SENT("sent"),
    ;

    companion object {
        /** 未知值（例如旧/新版本写入的其他状态）一律当作 [READY]，不丢条目。 */
        fun fromWire(raw: String?): InboxStatus =
            entries.firstOrNull { it.wire == raw } ?: READY
    }
}

/**
 * 灵感收件箱里的一条内容。字段与 iOS 版 InboxItem 对应（text / 创建时间），另有本地队列需要的
 * 持久化 [id]、[status] 与可选的 [insertedAt]/[sentAt] 时间戳。
 *
 * @param id 本机生成的 UUID，用来在填入/发送/删除/失败重试时定位条目。
 * @param text 灵感正文（已 trim，不为空；由 [InboxStore.add] 保证）。
 * @param createdAt 创建时间（`System.currentTimeMillis()`，毫秒）。
 * @param status 持久化的状态，默认 [InboxStatus.READY]。
 * @param lastError 最近一次操作失败的可读原因；成功或重新编辑后清空。
 * @param insertedAt 最近一次「填入 Mac 输入框（不发送）」的时间戳；未填入过为 null。
 * @param sentAt 「直接发送」成功的时间戳；未发送过为 null。
 */
data class InboxItem(
    val id: String,
    val text: String,
    val createdAt: Long,
    val status: InboxStatus = InboxStatus.READY,
    val lastError: String? = null,
    val insertedAt: Long? = null,
    val sentAt: Long? = null,
) {
    /** 是否属于待处理列表（已发送的条目移入历史页签，不计入主屏角标）。 */
    val isPending: Boolean
        get() = status != InboxStatus.SENT

    /** 有内容且不在发送中、未标记已发送，才可以参与待处理操作（填入 / 发送）。 */
    val isSendable: Boolean
        get() = text.isNotBlank() && status != InboxStatus.SENDING && status != InboxStatus.SENT
}
