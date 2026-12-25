package dev.backseat.android.data

/** 与 Mac 端 /api/state 的 snapshot 对齐。 */
data class MacState(
    val seq: Int = 0,
    val remote: Boolean = false,
    val frontApp: String = "",
    val submits: Int = 0,
    val pending: List<PendingApproval> = emptyList(),
    val events: List<MacEvent> = emptyList(),
    val sessions: List<MacSession> = emptyList(),
) {
    val pendingCount: Int get() = pending.size
}

data class PendingApproval(
    val id: String,
    val tool: String,
    val title: String,
    val detail: String,
    val project: String,
    val ts: String = "",
)

data class MacEvent(
    val id: Int,
    val kind: String,
    val title: String,
    val body: String,
    val project: String,
    val ts: String = "",
)

data class MacSession(
    val project: String,
    val working: Boolean,
    val since: String = "",
)

data class MacApp(
    val name: String,
    val bundle: String,
)

data class AppsResult(
    val apps: List<MacApp>,
    val target: String,
)

data class InputState(
    val ok: Boolean,
    val text: String,
    val cursor: Int? = null,
)

data class InputWriteResult(
    val ok: Boolean = true,
    val applied: Boolean = true,
    val conflict: Boolean = false,
    val verified: Boolean = false,
    val readable: Boolean = false,
    val text: String = "",
    val cursor: Int? = null,
    val error: String? = null,
    val note: String = "",
)

data class PairResult(
    val token: String,
    val hosts: List<String> = emptyList(),
    val port: Int = 8787,
    val name: String = "",
)

data class MicResult(
    val text: String = "",
    val engine: String = "",
    val target: String = "",
)

data class UndoResult(
    val ok: Boolean = true,
    val mode: String = "",
    val note: String = "",
)

class ApiException(message: String, val statusCode: Int? = null) : Exception(message)
