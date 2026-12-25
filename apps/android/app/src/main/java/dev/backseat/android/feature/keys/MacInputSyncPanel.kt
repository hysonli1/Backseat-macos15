package dev.backseat.android.feature.keys

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Mac 输入框同步面板的四个操作（也是 GET / POST `/api/input` 的语义）。
 *
 * - [REFRESH]：`GET /api/input` 读取 Mac 当前输入框（`ok=false` = 读不到，例如终端）。
 * - [WRITE]：`POST /api/input { text, submit=false }`，用编辑框文字替换 Mac 输入框，不回车。
 * - [SEND]：`POST /api/input { text, submit=true }`，替换文字后由 Mac 回车提交。
 * - [CLEAR]：`POST /api/input { text="", submit=false }`，清空 Mac 输入框。
 */
enum class MacInputAction(val label: String) {
    REFRESH("刷新"),
    WRITE("写入编辑"),
    SEND("发送"),
    CLEAR("清空"),
}

/**
 * [MacInputSyncPanelContent] 的全部界面状态（纯数据，方便 Preview / 测试 / 宿主观察）。
 *
 * @property draft 编辑框里现在的内容（用户可改）。
 * @property macText 最近一次成功 GET `/api/input` 读到的 Mac 输入框原文。
 * @property fetched 是否至少成功完成过一次 GET（`ok=false` 也算：fetched=true, readable=false）。
 * @property readable 最近一次 GET 的 `ok`：false 表示 Mac 当前 App 读不出输入框文字（终端等）。
 * @property loading 正在 GET。
 * @property pendingAction 正在 POST 的写操作；null 表示没有写操作在途。
 * @property error 最近一次操作失败的原因（红色提示条）。
 * @property notice 最近一次操作成功的提示（绿色提示条）。
 */
data class MacInputUiState(
    val draft: String = "",
    val macText: String = "",
    val fetched: Boolean = false,
    val readable: Boolean = false,
    val loading: Boolean = false,
    val pendingAction: MacInputAction? = null,
    val error: String? = null,
    val notice: String? = null,
) {
    /** 是否有请求在途（读或写）；在途时按钮全部禁用、状态徽标显示转圈。 */
    val busy: Boolean get() = loading || pendingAction != null
}

/**
 * Mac 输入框同步面板（Material3 卡片，自动读写 `/api/input`）。
 *
 * 行为与 Mac 端 `Bridge.swift` 的 `GET /api/input`、`POST /api/input` 对齐：
 * - 首次进入（或 host/port/token 改变后）自动 GET 一次，把 Mac 当前输入框文字填进编辑框；
 * - 「刷新」重新 GET，并用 Mac 当前内容**覆盖编辑框**（未写入的编辑会丢，按钮下方有说明）；
 * - 「写入编辑」→ `POST /api/input { text = 编辑框, submit = false }`：只替换 Mac 输入框文字，不回车；
 * - 「发送」→ `POST /api/input { text = 编辑框, submit = true }`：替换文字后由 Mac 回车提交，成功后清空编辑框；
 * - 「清空」→ `POST /api/input { text = "", submit = false }`：清空 Mac 输入框，同时清空编辑框；
 * - GET 返回 `ok=false`（当前 App 读不到输入框）时显示明确提示，但仍允许写入 / 发送 / 清空；
 * - 失败（超时、HTTP 错误、地址/端口不合法）显示错误条并可重试，不清掉已读到的内容和编辑框；
 * - 所有网络调用都在协程里经 [BackseatApi] 完成；host / port / token 全部由宿主传入，不写死地址或 token；
 * - 旋转 / 进程重建时用 `rememberSaveable` 保留编辑草稿与最近一次读取结果，不会因为重新自动读取而覆盖草稿。
 *
 * 组件自身不滚动。放进宿主页面时，请让外层可滚动（如 `verticalScroll`）并加 `imePadding()`，
 * 避免键盘盖住编辑框和按钮（T6.3）。
 *
 * ```kotlin
 * MacInputSyncPanel(
 *     api = vm.api,
 *     host = state.host,
 *     port = port,          // 通常 8787
 *     token = state.token,
 *     enabled = state.connected,
 *     modifier = Modifier.fillMaxWidth(),
 * )
 * ```
 *
 * @param api 共享的 [BackseatApi]。
 * @param host Mac 主机名 / IP（来自连接状态）。
 * @param port Mac HTTP 端口（通常 8787）。
 * @param token 配对得到的 token。
 * @param modifier 作用于整个面板（Card）。
 * @param enabled 宿主连接断开时可传 false：面板禁用并提示「未连接」，不发任何请求。
 * @param autoLoad 是否在首次可用时自动读取一次（默认 true）。
 * @param title 面板标题，默认「Mac 输入框」。
 */
@Composable
fun MacInputSyncPanel(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    autoLoad: Boolean = true,
    title: String = "Mac 输入框",
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val appSettings = remember(context.applicationContext) { AppSettings.get(context.applicationContext) }
    val configReady = host.isNotBlank() && token.isNotBlank() && port in 1..65535
    val usable = enabled && configReady

    // 跨旋转 / 进程重建保留：编辑草稿 + 最近一次读取结果 + 是否已读取。
    // host/port/token 任一变化 → rememberSaveable 的 inputs 变化，全部重置回初始值。
    var draft by rememberSaveable(host, port, token) { mutableStateOf("") }
    var macText by rememberSaveable(host, port, token) { mutableStateOf("") }
    var fetched by rememberSaveable(host, port, token) { mutableStateOf(false) }
    var readable by rememberSaveable(host, port, token) { mutableStateOf(false) }
    // 一次性状态：请求在途、错误与成功提示（旋转 / 配置变化后重来即可）。
    var loading by remember(host, port, token) { mutableStateOf(false) }
    var pendingAction by remember(host, port, token) { mutableStateOf<MacInputAction?>(null) }
    var error by remember(host, port, token) { mutableStateOf<String?>(null) }
    var notice by remember(host, port, token) { mutableStateOf<String?>(null) }

    /** GET /api/input：读取 Mac 当前输入框。失败时保留上次成功读到的内容与编辑草稿。 */
    fun loadInput() {
        if (!usable || loading || pendingAction != null) return
        loading = true
        error = null
        notice = null
        scope.launch {
            try {
                val result = api.input(host, port, token)
                fetched = true
                readable = result.ok
                if (result.ok) {
                    macText = result.text
                    draft = result.text
                    notice = null
                } else {
                    // ok=false：当前 App 读不出输入框文字（终端等）。保留编辑框里已有内容，仍可写入 / 发送。
                    macText = ""
                    notice = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "读取失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}"
            } finally {
                loading = false
            }
        }
    }

    /** POST /api/input：按 [action] 写入 / 发送 / 清空，成功后同步本地面板状态。 */
    fun runAction(action: MacInputAction, text: String, submit: Boolean) {
        if (!usable || loading || pendingAction != null) return
        pendingAction = action
        error = null
        notice = null
        scope.launch {
            try {
                api.setInput(
                    host, port, token, text,
                    submit = submit,
                    sendKey = appSettings.state.value.sendShortcut.key,
                )
                when (action) {
                    MacInputAction.WRITE -> {
                        macText = text
                        notice = "已写入（${text.length} 字）"
                    }

                    MacInputAction.SEND -> {
                        // Mac 已替换输入框内容并回车提交，输入框应已清空。
                        draft = ""
                        macText = ""
                        notice = "已发送"
                    }

                    MacInputAction.CLEAR -> {
                        draft = ""
                        macText = ""
                        notice = "已清空"
                    }

                    MacInputAction.REFRESH -> Unit // runAction 不会收到 REFRESH
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "${action.label}失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}"
            } finally {
                pendingAction = null
            }
        }
    }

    // 首次可用 / 连接参数变化后自动读一次；旋转恢复时 fetched 已为 true，不重复请求、不覆盖草稿。
    LaunchedEffect(host, port, token, usable, autoLoad) {
        if (autoLoad && usable && !fetched) loadInput()
    }

    val state = MacInputUiState(
        draft = draft,
        macText = macText,
        fetched = fetched,
        readable = readable,
        loading = loading,
        pendingAction = pendingAction,
        error = if (enabled && !configReady) "尚未连接 Mac" else error,
        notice = notice,
    )
    MacInputSyncPanelContent(
        state = state,
        onDraftChange = { value -> draft = value },
        onRefresh = { loadInput() },
        onWrite = { runAction(MacInputAction.WRITE, draft, submit = false) },
        onSend = { runAction(MacInputAction.SEND, draft, submit = true) },
        onClear = { runAction(MacInputAction.CLEAR, "", submit = false) },
        modifier = modifier,
        enabled = usable,
        title = title,
    )
}

/**
 * [MacInputSyncPanel] 的纯界面版本：只接收 [MacInputUiState] 与回调，不发网络请求。
 *
 * 用于 Compose Preview / 测试；宿主若想自己管理状态（例如把输入框同步接到 ViewModel）也可直接复用。
 *
 * 按钮启用规则：
 * - 请求在途或 [enabled] = false 时全部禁用；
 * - 编辑框为空白时禁用「发送」「写入编辑」（避免误发空内容）；「清空」「刷新」始终可用。
 *
 * @param state 当前界面状态。
 * @param onDraftChange 编辑框文字变化。
 * @param onRefresh 「刷新」：重新 GET。
 * @param onWrite 「写入编辑」：POST text=草稿, submit=false。
 * @param onSend 「发送」：POST text=草稿, submit=true。
 * @param onClear 「清空」：POST text="", submit=false。
 * @param modifier 作用于整张卡片。
 * @param enabled false 时显示「未连接」并禁用全部控件（不触发回调）。
 * @param title 卡片标题。
 */
@Composable
fun MacInputSyncPanelContent(
    state: MacInputUiState,
    onDraftChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onWrite: () -> Unit,
    onSend: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    title: String = "Mac 输入框",
) {
    val busy = state.busy
    val canOperate = enabled && !busy
    val dirty = state.fetched && state.readable && state.draft != state.macText

    val colors = MaterialTheme.backseatColors
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = colors.card,
            contentColor = colors.text,
        ),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.line.copy(alpha = 0.65f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                Spacer(Modifier.weight(1f))
                InputStatusChip(state = state, enabled = enabled)
            }
            Spacer(Modifier.height(8.dp))

            when {
                !enabled -> HintLine("连接 Mac 后可用")

                state.fetched && !state.readable -> WarningBox(
                    "当前 App 读不到输入框，仍可写入或发送",
                )
            }

            OutlinedTextField(
                value = state.draft,
                onValueChange = onDraftChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = canOperate,
                label = { Text("编辑内容") },
                placeholder = { Text("输入要写入 Mac 的文字") },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(13.dp),
                supportingText = {
                    Text(
                        text = "${state.draft.length} 字" + if (dirty) " · 未写入" else "",
                    )
                },
            )

            state.error?.let { message ->
                MessageBanner(
                    text = message,
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.height(8.dp))
            }
            state.notice?.let { message ->
                MessageBanner(
                    text = message,
                    container = MaterialTheme.colorScheme.primaryContainer,
                    content = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.height(8.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSend,
                    enabled = canOperate && state.draft.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentFill,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("发送")
                }
                OutlinedButton(
                    onClick = onWrite,
                    enabled = canOperate && state.draft.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.raisedLine),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("仅写入")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onClear,
                    enabled = canOperate,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerBg,
                        contentColor = colors.dangerText,
                        disabledContainerColor = colors.dangerBg.copy(alpha = 0.45f),
                        disabledContentColor = colors.dangerText.copy(alpha = 0.45f),
                    ),
                ) {
                    Text("清空")
                }
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = canOperate,
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSoft),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("刷新")
                }
            }

        }
    }
}

@Composable
private fun InputStatusChip(state: MacInputUiState, enabled: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val busy = state.busy
    val container: Color
    val content: Color
    val label: String
    when {
        !enabled -> {
            container = scheme.surfaceVariant
            content = scheme.onSurfaceVariant
            label = "未连接"
        }

        state.loading -> {
            container = scheme.secondaryContainer
            content = scheme.onSecondaryContainer
            label = "读取中…"
        }

        state.pendingAction != null -> {
            container = scheme.secondaryContainer
            content = scheme.onSecondaryContainer
            label = "${state.pendingAction.label}中…"
        }

        state.fetched && state.readable -> {
            container = scheme.primaryContainer
            content = scheme.onPrimaryContainer
            label = "已读取 · ${state.macText.length} 字"
        }

        state.fetched -> {
            container = scheme.errorContainer
            content = scheme.onErrorContainer
            label = "读不到输入框"
        }

        else -> {
            container = scheme.surfaceVariant
            content = scheme.onSurfaceVariant
            label = "尚未读取"
        }
    }
    Surface(shape = RoundedCornerShape(50), color = container, contentColor = content) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (enabled && busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = content,
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun HintLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    )
}

@Composable
private fun WarningBox(text: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun MessageBanner(text: String, container: Color, content: Color) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = container,
        contentColor = content,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
