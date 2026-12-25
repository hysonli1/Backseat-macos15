package dev.backseat.android.feature.inbox

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.BackseatApi
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 灵感收件箱（离线优先）：手机连不上 Mac（甚至没网）时，先用系统中文语音识别或手动文字把灵感
 * 存进本机队列；连上 Mac 后逐条发送到 Mac 当前输入框（`BackseatApi.prompt(submit = true)`）。
 *
 * 可嵌入的完整面板，包含：
 * - 手动输入 + 「添加到收件箱」（语音识别不可用时的兜底）；
 * - 语音录入（[InboxSpeechRecognizer]，`zh-CN`，优先设备本地识别）：开始/停止并识别/识别态/可读错误；
 *   面板**自己处理 RECORD_AUDIO 运行时权限**（Manifest 已声明），不需要宿主传权限回调；
 * - 队列列表（最新在上）：时间、失败原因、编辑、删除、发送单条/重试；
 * - 「全部发送」（仅 `connected = true` 时启用）：按时间从旧到新逐条发，中途失败/断线即停，剩余保留；
 * - 清空（带确认对话框）；离线/空态/错误/成功提示；隐私说明。
 *
 * 发送逻辑在 [InboxSender] 中；数据在 [InboxStore]（进程级单例，本次进程内及重启后都能看到同一队列）。
 * 不写死地址/token，host/port/token 全部由调用方传入；发送时直接使用当前传入值。
 *
 * 布局：整块内容自己纵向滚动（`verticalScroll`），建议宿主给有界高度（例如 tab 内容区
 * `Modifier.fillMaxSize()`）；不要放在另一个 `LazyColumn` 的 item 里（会因无限高度崩溃）。
 *
 * 已知限制：
 * - 语音识别由系统 `SpeechRecognizer` 提供：设备没有识别服务、无中文离线包且无网络、无权限时会
 *   显示可读原因；不保存原始录音，识别失败后只能重试或手动输入；
 * - 发送不自动触发，需要用户点「发送 / 全部发送」（避免把内容误写进 Mac 当前输入框）；
 * - 发送协程绑定本面板的 composition：发送途中离开页面会取消未完成的请求，条目不丢（复位为待发送），
 *   回来后可重试；已到达 Mac 但未收到响应的极端情况可能重复发送一次（至少一次语义）。
 *
 * @param api 共享的 [BackseatApi]。
 * @param host Mac 地址（不写死）。
 * @param port Mac HTTP 端口。
 * @param token 配对 token（不写死）。
 * @param connected 是否已连上 Mac；为 false 时语音/文本照常录入，发送相关按钮禁用。
 * @param modifier 作用于面板最外层（`fillMaxWidth`、滚动、IME padding 已由内部处理）。
 */
@Composable
fun InboxPanel(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val store = remember(appContext) { InboxStore.get(appContext) }
    val appSettings = remember(appContext) { AppSettings.get(appContext) }
    val sender = remember(api, store, appSettings) {
        InboxSender(api, store) { appSettings.state.value.sendShortcut.key }
    }
    val items by store.items.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val latestConnected = rememberUpdatedState(connected)

    val speech = remember(appContext) { InboxSpeechRecognizer(appContext) }
    val speechState by speech.state.collectAsStateWithLifecycle()
    DisposableEffect(speech) {
        onDispose { speech.destroy() }
    }

    var draft by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingText by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var sendingItemId by remember { mutableStateOf<String?>(null) }
    var sendingAll by remember { mutableStateOf(false) }
    // 正在发送第 (first + 1) 条，共 second 条
    var sendProgress by remember { mutableStateOf(0 to 0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var micDenied by remember { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            micDenied = false
            pendingStart = true
        } else {
            pendingStart = false
            micDenied = true
            errorMessage = "没有麦克风权限，无法语音录入。可点「重新授权麦克风」再申请一次，或在系统设置里为本应用开启麦克风；也可以直接输入文字。"
            notice = null
        }
    }

    val sending = sendingAll || sendingItemId != null

    fun clearFeedback() {
        errorMessage = null
        notice = null
    }

    fun recordSpeechResult(text: String) {
        when (store.add(text)) {
            is InboxAddResult.Added -> {
                notice = "语音已识别并保存到本机收件箱（共 ${store.items.value.size} 条）。"
                errorMessage = null
            }
            InboxAddResult.Empty -> {
                errorMessage = "没有识别到内容，请再说一次，或直接输入文字。"
                notice = null
            }
            InboxAddResult.Full -> {
                // 识别成功但队列已满：把文字放进输入框，避免用户白说一遍。
                draft = text
                errorMessage = "收件箱已满（最多 ${InboxStore.MAX_ITEMS} 条），识别出的文字已放进输入框；请先发送或删除一些再添加。"
                notice = null
            }
        }
    }

    fun startListening() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            hasMicPermission = false
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        hasMicPermission = true
        micDenied = false
        clearFeedback()
        speech.start { text -> recordSpeechResult(text) }
    }

    fun addDraft() {
        val text = draft.trim()
        if (text.isEmpty()) {
            errorMessage = "内容为空，写点东西再添加。"
            notice = null
            return
        }
        when (store.add(text)) {
            is InboxAddResult.Added -> {
                draft = ""
                notice = "已保存到本机收件箱（共 ${store.items.value.size} 条）。"
                errorMessage = null
            }
            InboxAddResult.Empty -> {
                errorMessage = "内容为空，写点东西再添加。"
                notice = null
            }
            InboxAddResult.Full -> {
                errorMessage = "收件箱已满（最多 ${InboxStore.MAX_ITEMS} 条），请先发送或删除一部分，再添加新的灵感。"
                notice = null
            }
        }
    }

    /**
     * 发送前把正在编辑的内容保存掉，避免点「发送 / 全部发送」时悄悄丢掉未保存的修改。
     * 编辑框为空（或只剩空白）时阻止发送并提示，由用户自己决定保存还是取消。
     */
    fun commitPendingEdit(): Boolean {
        val id = editingId ?: return true
        val clean = editingText.trim()
        if (clean.isEmpty()) {
            errorMessage = "正在编辑的内容不能为空，请先保存或取消编辑，再发送。"
            notice = null
            return false
        }
        store.updateText(id, clean)
        editingId = null
        editingText = ""
        return true
    }

    fun beginSendOne(item: InboxItem) {
        if (sending) return
        if (!connected) {
            errorMessage = "还没连上 Mac，先等连接恢复再发送；灵感会继续保存在本机。"
            notice = null
            return
        }
        if (!commitPendingEdit()) return
        val fresh = store.items.value.firstOrNull { it.id == item.id }
        if (fresh == null) {
            errorMessage = "这条灵感已经不在收件箱里了。"
            notice = null
            return
        }
        if (fresh.text.isBlank()) {
            errorMessage = "这条灵感内容为空，请先编辑或删除。"
            notice = null
            return
        }
        sendingItemId = fresh.id
        sendProgress = 0 to 0
        clearFeedback()
        scope.launch {
            try {
                when (val result = sender.sendOne(host, port, token, fresh)) {
                    InboxSendResult.Sent ->
                        notice = "已发送 1 条到 Mac 当前输入框（收件箱还剩 ${store.items.value.size} 条）。"
                    is InboxSendResult.Failed ->
                        errorMessage = "发送失败：${result.message}。内容已保留在本机，可点「重试」。"
                }
            } finally {
                sendingItemId = null
            }
        }
    }

    fun beginSendAll() {
        if (sending) return
        if (!connected) {
            errorMessage = "还没连上 Mac，先等连接恢复再发送；灵感会继续保存在本机。"
            notice = null
            return
        }
        if (!commitPendingEdit()) return
        val sendable = store.items.value.count { it.isSendable }
        if (sendable == 0) {
            errorMessage = "收件箱里没有可发送的内容。"
            notice = null
            return
        }
        sendingAll = true
        sendProgress = 0 to sendable
        clearFeedback()
        scope.launch {
            try {
                val result = sender.sendAll(
                    host = host,
                    port = port,
                    token = token,
                    isConnected = { latestConnected.value },
                    onProgress = { index, total, _ -> sendProgress = index to total },
                )
                when {
                    result.total == 0 ->
                        errorMessage = "收件箱里没有可发送的内容。"
                    result.allSent ->
                        notice = "已把 ${result.sent} 条全部发送到 Mac 当前输入框。"
                    result.stoppedByDisconnect ->
                        errorMessage = "已发送 ${result.sent} 条；与 Mac 的连接已断开，剩余 ${result.total - result.sent} 条" +
                            "已保留在本机，连上后可再点「全部发送」重试。"
                    else ->
                        errorMessage = "已发送 ${result.sent} 条；第 ${result.sent + 1} 条发送失败：" +
                            "${result.failedMessage ?: "未知错误"}。本次未发送的 ${result.total - result.sent} 条仍保留在本机，" +
                            "可稍后重试。"
                }
            } finally {
                sendingAll = false
                sendProgress = 0 to 0
            }
        }
    }

    // 权限申请返回 granted 后，等状态生效再自动开始录音。
    LaunchedEffect(pendingStart, hasMicPermission) {
        if (pendingStart && hasMicPermission) {
            pendingStart = false
            startListening()
        }
    }

    val sendableCount = items.count { it.isSendable }
    val sendAllEnabled = connected && sendableCount > 0 && !sending
    val sendingLabel = if (sendProgress.second > 0) {
        val current = (sendProgress.first + 1).coerceAtMost(sendProgress.second)
        "正在发送第 $current/${sendProgress.second} 条…"
    } else {
        "正在发送…"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .align(Alignment.CenterHorizontally),
        ) {
            // 标题 + 清空
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "灵感收件箱",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "离线时先把灵感存在手机里，连上 Mac 后再发送。最多 ${InboxStore.MAX_ITEMS} 条。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = { confirmClear = true },
                    enabled = items.isNotEmpty() && !sending,
                ) { Text("清空") }
            }
            Spacer(Modifier.height(8.dp))

            if (!connected) {
                InboxNoticeCard(
                    text = "连不上 Mac。说的话先存在这里，连上以后再发。",
                    warning = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            } else if (items.isNotEmpty()) {
                InboxNoticeCard(
                    text = "已连上 Mac，可以发送了：点每条右侧的「发送」，或下方「全部发送」。",
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }

            // 手动文本输入（语音不可用时的兜底）
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("写一条灵感…") },
                placeholder = { Text("离线也能先记在这里，连上 Mac 后再发") },
                minLines = 2,
                maxLines = 6,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Button(onClick = { addDraft() }, enabled = draft.isNotBlank()) {
                    Text("添加到收件箱")
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "本机 ${items.size}/${InboxStore.MAX_ITEMS}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(12.dp))

            // 语音录入
            InboxVoiceBar(
                speechState = speechState,
                hasMicPermission = hasMicPermission,
                micDenied = micDenied,
                onToggle = {
                    when (speechState) {
                        InboxSpeechState.Idle, is InboxSpeechState.Error -> startListening()
                        InboxSpeechState.Listening, is InboxSpeechState.Heard -> {
                            clearFeedback()
                            speech.stop()
                        }
                        InboxSpeechState.Finishing -> Unit
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            errorMessage?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            notice?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(16.dp))

            // 队列标题
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "本机队列",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${items.size} 条",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))

            if (items.isEmpty()) {
                InboxNoticeCard(
                    text = "收件箱是空的。离线时先把灵感记在这里，连上 Mac 后再发。",
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                items.forEach { item ->
                    key(item.id) {
                        InboxItemCard(
                            item = item,
                            connected = connected,
                            sendingAny = sending,
                            sendingThis = sendingItemId == item.id,
                            isEditing = editingId == item.id,
                            editingText = editingText,
                            onEditingTextChange = { editingText = it },
                            onStartEdit = {
                                if (!sending) {
                                    editingId = item.id
                                    editingText = item.text
                                    clearFeedback()
                                }
                            },
                            onCancelEdit = {
                                editingId = null
                                editingText = ""
                            },
                            onSaveEdit = {
                                val clean = editingText.trim()
                                when {
                                    clean.isEmpty() -> {
                                        errorMessage = "内容不能为空。"
                                        notice = null
                                    }
                                    store.updateText(item.id, clean) -> {
                                        editingId = null
                                        editingText = ""
                                        errorMessage = null
                                        notice = "已修改，内容仍保存在本机收件箱。"
                                    }
                                    else -> {
                                        editingId = null
                                        editingText = ""
                                        errorMessage = "这条灵感已经不在收件箱里了。"
                                        notice = null
                                    }
                                }
                            },
                            onDelete = {
                                if (!sending) {
                                    if (editingId == item.id) {
                                        editingId = null
                                        editingText = ""
                                    }
                                    if (store.remove(item.id)) {
                                        errorMessage = null
                                        notice = "已删除 1 条灵感。"
                                    }
                                }
                            },
                            onSend = { beginSendOne(item) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // 全部发送
            Button(
                onClick = { beginSendAll() },
                enabled = sendAllEnabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (sendingAll) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = if (sendAllEnabled) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(sendingLabel)
                } else {
                    Text("全部发送（$sendableCount 条）")
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "「全部发送」按记录时间从旧到新逐条发送，每条成功后才从收件箱移除；中途失败或断线会停下，" +
                    "剩余条目全部保留，重连后再点一次即可继续。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(14.dp))

            // 隐私 / 磁盘说明
            InboxNoticeCard(
                text = "隐私与存储：灵感文字只保存在本机应用私有存储，不会上传到服务器；只有点「发送」时才会" +
                    "通过局域网写入 Mac 当前输入框。录音只用于系统语音识别、不会保存，识别出文字后才存入收件箱。" +
                    "删除、清空或卸载应用会移除本机内容，删掉后找不回来。",
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空收件箱里的 ${items.size} 条？") },
            text = { Text("删掉后找不回来，还没发送的灵感也会一起删除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val removed = store.clear()
                        confirmClear = false
                        editingId = null
                        editingText = ""
                        if (removed > 0) {
                            errorMessage = null
                            notice = "已清空收件箱（删除 $removed 条）。"
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

/** 私有小提示卡片：离线提示、空态、隐私说明共用。 */
@Composable
private fun InboxNoticeCard(
    text: String,
    modifier: Modifier = Modifier,
    warning: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (warning) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        contentColor = if (warning) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** 队列中的一条：正文/编辑态、时间、失败原因、编辑/删除/发送（重试）。 */
@Composable
private fun InboxItemCard(
    item: InboxItem,
    connected: Boolean,
    sendingAny: Boolean,
    sendingThis: Boolean,
    isEditing: Boolean,
    editingText: String,
    onEditingTextChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSaveEdit: () -> Unit,
    onDelete: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (isEditing) {
                OutlinedTextField(
                    value = editingText,
                    onValueChange = onEditingTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("编辑灵感") },
                    minLines = 2,
                    maxLines = 6,
                    enabled = !sendingAny,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onCancelEdit) { Text("取消") }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = onSaveEdit,
                        enabled = editingText.isNotBlank() && !sendingAny,
                    ) { Text("保存") }
                }
            } else {
                Text(item.text, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(6.dp))

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    val time = formatInboxTime(item.createdAt)
                    if (time.isNotEmpty()) {
                        Text(
                            time,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    when {
                        sendingThis || item.status == InboxStatus.SENDING -> Text(
                            "发送中…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        item.status == InboxStatus.FAILED -> Text(
                            "发送失败",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }

                item.lastError?.takeIf { it.isNotBlank() }?.let { error ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "上次失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (!connected) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "未连接 Mac，连上后才能发送。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(onClick = onStartEdit, enabled = !sendingAny) { Text("编辑") }
                    TextButton(
                        onClick = onDelete,
                        enabled = !sendingAny,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) { Text("删除") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = onSend,
                        enabled = connected && !sendingAny && item.text.isNotBlank(),
                    ) {
                        Text(
                            when {
                                sendingThis -> "发送中…"
                                item.status == InboxStatus.FAILED -> "重试"
                                else -> "发送"
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 语音录入条：按钮状态随 [InboxSpeechState] 变化，并展示聆听中/部分文字/识别中/可读错误。
 * 「开始录音」前由面板检查并申请 RECORD_AUDIO 权限。
 */
@Composable
private fun InboxVoiceBar(
    speechState: InboxSpeechState,
    hasMicPermission: Boolean,
    micDenied: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val finishing = speechState is InboxSpeechState.Finishing
    val label = when (speechState) {
        InboxSpeechState.Idle -> when {
            hasMicPermission -> "开始录音"
            micDenied -> "重新授权麦克风"
            else -> "授权麦克风"
        }
        is InboxSpeechState.Error -> if (hasMicPermission) "重新录音" else "授权麦克风"
        InboxSpeechState.Listening, is InboxSpeechState.Heard -> "停止并识别"
        InboxSpeechState.Finishing -> "正在识别…"
    }
    val enabled = !finishing

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                FilledTonalButton(onClick = onToggle, enabled = enabled) {
                    if (finishing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(label)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "系统语音识别 · 中文（zh-CN）",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        "优先设备本地识别；不可用时回退到系统识别服务。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            when (speechState) {
                InboxSpeechState.Idle -> Text(
                    when {
                        !hasMicPermission && micDenied ->
                            "上次没有授予麦克风权限。可点「重新授权麦克风」，或在系统设置里为本应用开启；也可以直接用上方输入框。"
                        !hasMicPermission ->
                            "语音录入需要麦克风权限（RECORD_AUDIO）。点「授权麦克风」并允许后会自动开始录音；也可以直接用上方输入框。"
                        else ->
                            "按一下「开始录音」说中文，说完按「停止并识别」；识别结果会自动存入上面的收件箱。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                InboxSpeechState.Listening -> Text(
                    "正在聆听，请说中文…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                is InboxSpeechState.Heard -> Text(
                    "正在聆听：${speechState.partial}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                InboxSpeechState.Finishing -> Text(
                    "正在识别…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                is InboxSpeechState.Error -> Text(
                    speechState.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private val INBOX_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/** 条目时间展示（本地时区）；无效时间返回空串。 */
private fun formatInboxTime(millis: Long): String {
    if (millis <= 0L) return ""
    return runCatching {
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(INBOX_TIME_FORMAT)
    }.getOrDefault("")
}
