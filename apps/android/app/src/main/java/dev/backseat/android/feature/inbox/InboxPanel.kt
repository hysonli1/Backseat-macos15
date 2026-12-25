package dev.backseat.android.feature.inbox

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.audio.FeedbackCue
import dev.backseat.android.audio.rememberBackseatFeedback
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class InboxTab { PENDING, SENT }

private data class InboxUndoState(
    val label: String,
    val items: List<InboxItem>,
    val singleIndex: Int? = null,
)

/**
 * 灵感收件箱（本机瞬时灵感工具箱，按需决定是否发送）：
 * - 记下来的灵感只保存在本机，不会自动发送到 Mac；
 * - 等时机合适时，可自由选择「填入 Mac」（`submit = false` 不回车、保留在待处理列表）、
 *   「直接发送」（`submit = true` 并归入「已发送」留档）、或「复制」；
 * - 支持系统中文语音转文字（需 Manifest `<queries>` 声明 `RecognitionService`）与手动文本录入；
 * - 删除 / 清空提供顶部「撤销」恢复条，避免误删。
 */
@Composable
fun InboxPanel(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    connected: Boolean,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    quickDraftText: String? = null,
    onSaveQuickDraft: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.backseatColors
    val feedback = rememberBackseatFeedback()
    val context = LocalContext.current
    val appContext = context.applicationContext
    val store = remember(appContext) { InboxStore.get(appContext) }
    val appSettings = remember(appContext) { AppSettings.get(appContext) }
    val sender = remember(api, store, appSettings) {
        InboxSender(api, store) { appSettings.state.value.sendShortcut.key }
    }
    val items by store.items.collectAsStateWithLifecycle()
    val pendingItems = remember(items) { items.filter { it.isPending } }
    val sentItems = remember(items) { items.filterNot { it.isPending } }
    val scope = rememberCoroutineScope()
    val latestConnected = rememberUpdatedState(connected)

    val speech = remember(appContext) { InboxSpeechRecognizer(appContext) }
    val speechState by speech.state.collectAsStateWithLifecycle()
    DisposableEffect(speech) {
        onDispose { speech.destroy() }
    }

    var activeTab by remember { mutableStateOf(InboxTab.PENDING) }
    var draft by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingText by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var busyActionLabel by remember { mutableStateOf<String?>(null) }
    var merging by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var undoState by remember { mutableStateOf<InboxUndoState?>(null) }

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
            errorMessage = "没有麦克风权限，无法语音转文字；也可以直接用输入法语音键盘或打字记录。"
            notice = null
        }
    }

    // 如果已发送历史被清空，自动回到待处理页签。
    LaunchedEffect(sentItems.isEmpty(), activeTab) {
        if (activeTab == InboxTab.SENT && sentItems.isEmpty()) {
            activeTab = InboxTab.PENDING
        }
    }

    val busy = merging || busyItemId != null

    fun clearFeedback() {
        errorMessage = null
        notice = null
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("灵感", text))
        feedback.perform(FeedbackCue.KEY_TAP)
        errorMessage = null
        notice = "已复制到手机剪贴板"
    }

    fun recordSpeechResult(text: String) {
        if (draft.isBlank()) {
            when (store.add(text)) {
                is InboxAddResult.Added -> {
                    activeTab = InboxTab.PENDING
                    errorMessage = null
                    notice = "语音已识别并存入本机（共 ${store.pendingCount} 条待处理）"
                }
                InboxAddResult.Empty -> {
                    errorMessage = "没有识别到内容，请再说一次，或直接输入文字。"
                    notice = null
                }
                InboxAddResult.Full -> {
                    draft = text
                    errorMessage = "收件箱已满（最多 ${InboxStore.MAX_ITEMS} 条），识别文字已放进输入框。"
                    notice = null
                }
            }
        } else {
            draft = "${draft.trimEnd()}\n$text"
            errorMessage = null
            notice = "语音结果已追加到输入框，确认后点「存入收件箱」"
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
            errorMessage = "写点东西再存入收件箱。"
            notice = null
            return
        }
        when (store.add(text)) {
            is InboxAddResult.Added -> {
                feedback.perform(FeedbackCue.KEY_TAP)
                draft = ""
                activeTab = InboxTab.PENDING
                errorMessage = null
                notice = "已存入本机（不会自动发送到 Mac）"
            }
            InboxAddResult.Empty -> {
                errorMessage = "写点东西再存入收件箱。"
                notice = null
            }
            InboxAddResult.Full -> {
                errorMessage = "收件箱已满（最多 ${InboxStore.MAX_ITEMS} 条），请先清理部分条目。"
                notice = null
            }
        }
    }

    fun commitPendingEdit(): Boolean {
        val id = editingId ?: return true
        val clean = editingText.trim()
        if (clean.isEmpty()) {
            errorMessage = "正在编辑的内容不能为空，请先保存或取消。"
            notice = null
            return false
        }
        store.updateText(id, clean)
        editingId = null
        editingText = ""
        return true
    }

    fun beginInsertOne(item: InboxItem) {
        if (busy) return
        if (!latestConnected.value) {
            errorMessage = "当前离线，灵感仍安全保存在本机；连上 Mac 后可填入。"
            notice = null
            return
        }
        if (!commitPendingEdit()) return
        val fresh = store.items.value.firstOrNull { it.id == item.id } ?: return
        busyItemId = fresh.id
        busyActionLabel = "填入中…"
        clearFeedback()
        scope.launch {
            try {
                if (fresh.status == InboxStatus.SENT) {
                    api.prompt(
                        host, port, token, fresh.text,
                        submit = false,
                        sendKey = appSettings.state.value.sendShortcut.key,
                    )
                    notice = "已再次填入 Mac 输入框（未发送）"
                } else {
                    when (val result = sender.insertOne(host, port, token, fresh)) {
                        InboxSendResult.Inserted -> {
                            notice = "已填入 Mac 输入框（未发送，条目已保留）"
                        }
                        InboxSendResult.Sent -> {
                            notice = "已填入 Mac"
                        }
                        is InboxSendResult.Failed -> {
                            errorMessage = "填入失败：${result.message}，条目仍在本机。"
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = "填入失败：${e.message?.takeIf { it.isNotBlank() } ?: "网络错误"}"
            } finally {
                busyItemId = null
                busyActionLabel = null
            }
        }
    }

    fun beginSendOne(item: InboxItem) {
        if (busy) return
        if (!latestConnected.value) {
            errorMessage = "当前离线，灵感仍安全保存在本机；连上 Mac 后可发送。"
            notice = null
            return
        }
        if (!commitPendingEdit()) return
        val fresh = store.items.value.firstOrNull { it.id == item.id } ?: return
        busyItemId = fresh.id
        busyActionLabel = "发送中…"
        clearFeedback()
        scope.launch {
            try {
                when (val result = sender.sendOne(host, port, token, fresh)) {
                    InboxSendResult.Sent -> {
                        notice = "已发送，并归入「已发送」留档"
                    }
                    InboxSendResult.Inserted -> {
                        notice = "已填入 Mac 输入框"
                    }
                    is InboxSendResult.Failed -> {
                        errorMessage = "发送失败：${result.message}，内容仍保留在待处理。"
                    }
                }
            } finally {
                busyItemId = null
                busyActionLabel = null
            }
        }
    }

    fun beginMergeInsert() {
        if (busy) return
        if (!latestConnected.value) {
            errorMessage = "当前离线，灵感仍安全保存在本机；连上 Mac 后可合并填入。"
            notice = null
            return
        }
        if (!commitPendingEdit()) return
        val count = pendingItems.count { it.isSendable }
        if (count == 0) return
        merging = true
        clearFeedback()
        scope.launch {
            try {
                val (n, result) = sender.mergeInsertPending(host, port, token)
                when (result) {
                    InboxSendResult.Inserted, InboxSendResult.Sent -> {
                        notice = "已将 $n 条待处理灵感合并填入 Mac 输入框（未发送，本机条目全部保留）"
                    }
                    is InboxSendResult.Failed -> {
                        errorMessage = "合并填入失败：${result.message}"
                    }
                }
            } finally {
                merging = false
            }
        }
    }

    fun deleteItem(item: InboxItem) {
        if (busy) return
        val index = store.items.value.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        if (editingId == item.id) {
            editingId = null
            editingText = ""
        }
        if (store.remove(item.id)) {
            feedback.perform(FeedbackCue.UNDO_CANCEL)
            undoState = InboxUndoState(
                label = "已删除 1 条灵感",
                items = listOf(item),
                singleIndex = index,
            )
            errorMessage = null
            notice = null
        }
    }

    fun performUndo() {
        val undo = undoState ?: return
        undoState = null
        feedback.perform(FeedbackCue.KEY_TAP)
        if (undo.singleIndex != null && undo.items.size == 1) {
            val restored = store.restore(undo.items.first(), undo.singleIndex)
            notice = if (restored) "已恢复刚才删除的灵感" else "无法恢复（队列已满或已存在）"
        } else {
            val restored = store.restoreAll(undo.items)
            notice = if (restored > 0) "已恢复 $restored 条灵感" else "没有可恢复的灵感"
        }
        errorMessage = null
    }

    LaunchedEffect(pendingStart, hasMicPermission) {
        if (pendingStart && hasMicPermission) {
            pendingStart = false
            startListening()
        }
    }

    val shownItems = if (activeTab == InboxTab.PENDING) pendingItems else sentItems
    val pendingSendableCount = remember(pendingItems) { pendingItems.count { it.isSendable } }
    val clearLabel = if (activeTab == InboxTab.PENDING) "清空待处理" else "清空已发送"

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
            // 标题栏 + 本机计数 + 清空
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (showTitle) {
                    Text(
                        text = "灵感收件箱",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(
                        text = "仅存本机 · ${items.size}/${InboxStore.MAX_ITEMS}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.text2,
                        modifier = Modifier.weight(1f),
                    )
                }
                TextButton(
                    onClick = { confirmClear = true },
                    enabled = shownItems.isNotEmpty() && !busy,
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.text2),
                ) {
                    Text(clearLabel, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(6.dp))

            // 离线冷静提示（不是报错，记录功能完全正常）
            if (!connected) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.sunken,
                    border = BorderStroke(1.dp, colors.line.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "仅本机暂存 · 连上 Mac 后可按需填入或发送",
                        color = colors.text2,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            // 来自纯语音模式草稿的一键转存条
            if (!quickDraftText.isNullOrBlank() && onSaveQuickDraft != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.accent.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "当前编辑框有未发送草稿",
                                color = colors.text,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = quickDraftText.replace('\n', ' ').trim(),
                                color = colors.text2,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(
                            onClick = {
                                feedback.perform(FeedbackCue.KEY_TAP)
                                onSaveQuickDraft()
                                activeTab = InboxTab.PENDING
                                notice = "已将当前草稿存为本机灵感"
                                errorMessage = null
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentFill,
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("存为灵感", fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            // 撤销条（删除 / 清空后可一键恢复）
            undoState?.let { undo ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.raised,
                    border = BorderStroke(1.dp, colors.line),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = undo.label,
                            color = colors.text,
                            fontSize = 12.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = ::performUndo,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("撤销", color = colors.accent, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            // 快速记灵感卡片（暖色风格）
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = colors.card, contentColor = colors.text),
                border = BorderStroke(1.dp, colors.line.copy(alpha = 0.7f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                "记一条瞬时灵感，只存在本机，不会自动发到电脑…",
                                color = colors.text3,
                                fontSize = 13.5.sp,
                            )
                        },
                        minLines = 2,
                        maxLines = 6,
                        shape = RoundedCornerShape(13.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent.copy(alpha = 0.65f),
                            unfocusedBorderColor = colors.line,
                            focusedTextColor = colors.text,
                            unfocusedTextColor = colors.text,
                            cursorColor = colors.accentFill,
                        ),
                    )
                    InboxVoiceStatusLine(speechState = speechState, hasMicPermission = hasMicPermission)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val finishing = speechState is InboxSpeechState.Finishing
                        val listening = speechState is InboxSpeechState.Listening || speechState is InboxSpeechState.Heard
                        val voiceLabel = when (speechState) {
                            InboxSpeechState.Idle -> when {
                                hasMicPermission -> "语音转文字"
                                micDenied -> "重新授权"
                                else -> "授权语音"
                            }
                            is InboxSpeechState.Error -> if (hasMicPermission) "重新录音" else "授权语音"
                            InboxSpeechState.Listening, is InboxSpeechState.Heard -> "停止识别"
                            InboxSpeechState.Finishing -> "识别中…"
                        }
                        OutlinedButton(
                            onClick = {
                                when (speechState) {
                                    InboxSpeechState.Idle, is InboxSpeechState.Error -> startListening()
                                    InboxSpeechState.Listening, is InboxSpeechState.Heard -> {
                                        clearFeedback()
                                        speech.stop()
                                    }
                                    InboxSpeechState.Finishing -> Unit
                                }
                            },
                            enabled = !finishing,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (listening) colors.accent.copy(alpha = 0.65f) else colors.line,
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (listening) colors.accent.copy(alpha = 0.12f) else colors.card,
                                contentColor = if (listening) colors.accent else colors.text,
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                        ) {
                            if (finishing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accent,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(voiceLabel, fontSize = 13.sp, maxLines = 1)
                        }
                        Button(
                            onClick = ::addDraft,
                            enabled = draft.isNotBlank(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentFill,
                                contentColor = Color.White,
                                disabledContainerColor = colors.sunken,
                                disabledContentColor = colors.text3,
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                        ) {
                            Text("存入收件箱", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    Text(
                        text = "提示：也可以直接点输入框，用手机输入法自带语音键盘录入。",
                        color = colors.text3,
                        fontSize = 11.sp,
                    )
                }
            }

            errorMessage?.let { message ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.dangerBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        message,
                        color = colors.dangerText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            notice?.let { message ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.ok.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        message,
                        color = colors.okText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 列表头部：仅当有已发送历史时展示切换胶囊
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (sentItems.isNotEmpty() || activeTab == InboxTab.SENT) {
                    InboxTabChip(
                        label = "待处理 (${pendingItems.size})",
                        selected = activeTab == InboxTab.PENDING,
                        onClick = { activeTab = InboxTab.PENDING },
                    )
                    InboxTabChip(
                        label = "已发送 (${sentItems.size})",
                        selected = activeTab == InboxTab.SENT,
                        onClick = { activeTab = InboxTab.SENT },
                    )
                } else {
                    Text(
                        "待处理灵感",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                    Text(
                        "${pendingItems.size} 条",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.text2,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (showTitle) {
                    Text(
                        "${items.size}/${InboxStore.MAX_ITEMS}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.text3,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            if (shownItems.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.line.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (activeTab == InboxTab.PENDING) {
                            "还没有暂存的灵感。随手记下来，等想发的时候再填入或发送。"
                        } else {
                            "暂无已发送记录。"
                        },
                        color = colors.text2,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                    )
                }
            } else {
                shownItems.forEach { item ->
                    key(item.id) {
                        InboxItemCard(
                            item = item,
                            isSentTab = activeTab == InboxTab.SENT,
                            connected = connected,
                            busyAny = busy,
                            busyThisLabel = if (busyItemId == item.id) busyActionLabel else null,
                            isEditing = editingId == item.id,
                            editingText = editingText,
                            onEditingTextChange = { editingText = it },
                            onStartEdit = {
                                if (!busy) {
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
                                        notice = "已修改，仍保存在本机"
                                    }
                                    else -> {
                                        editingId = null
                                        editingText = ""
                                        errorMessage = "这条灵感已不在列表中。"
                                        notice = null
                                    }
                                }
                            },
                            onCopy = { copyToClipboard(item.text) },
                            onDelete = { deleteItem(item) },
                            onInsert = { beginInsertOne(item) },
                            onSend = { beginSendOne(item) },
                            onRestorePending = {
                                if (store.markReady(item.id)) {
                                    feedback.perform(FeedbackCue.KEY_TAP)
                                    notice = "已放回待处理列表"
                                    errorMessage = null
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                        )
                    }
                }
            }

            if (activeTab == InboxTab.PENDING && pendingSendableCount >= 2) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = ::beginMergeInsert,
                    enabled = connected && !busy,
                    shape = RoundedCornerShape(13.dp),
                    border = BorderStroke(1.dp, if (connected) colors.accent.copy(alpha = 0.5f) else colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.card,
                        contentColor = colors.accent,
                        disabledContainerColor = colors.sunken,
                        disabledContentColor = colors.text3,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                ) {
                    if (merging) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在填入 Mac…")
                    } else {
                        Text(
                            "合并填入 Mac（$pendingSendableCount 条 · 不发送）",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }

    if (confirmClear) {
        val isPendingTab = activeTab == InboxTab.PENDING
        val targetCount = if (isPendingTab) pendingItems.size else sentItems.size
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = {
                Text(if (isPendingTab) "清空待处理的 $targetCount 条灵感？" else "清空 $targetCount 条已发送记录？")
            },
            text = {
                Text("清空后可通过顶部提示条立即撤销恢复。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        editingId = null
                        editingText = ""
                        val removed = if (isPendingTab) store.clearPending() else store.clearSent()
                        if (removed.isNotEmpty()) {
                            feedback.perform(FeedbackCue.UNDO_CANCEL)
                            undoState = InboxUndoState(
                                label = "已清空 ${removed.size} 条${if (isPendingTab) "待处理灵感" else "已发送记录"}",
                                items = removed,
                            )
                            errorMessage = null
                            notice = null
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.dangerText),
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun InboxTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else colors.card)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.accent else colors.text2,
            maxLines = 1,
        )
    }
}

@Composable
private fun InboxVoiceStatusLine(
    speechState: InboxSpeechState,
    hasMicPermission: Boolean,
) {
    val colors = MaterialTheme.backseatColors
    when (speechState) {
        InboxSpeechState.Idle -> if (!hasMicPermission) {
            Text(
                "使用系统语音转文字需授权麦克风",
                color = colors.text3,
                fontSize = 11.5.sp,
            )
        }
        InboxSpeechState.Listening -> Text(
            "正在聆听，请说中文…",
            color = colors.accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        is InboxSpeechState.Heard -> Text(
            "正在聆听：${speechState.partial}",
            color = colors.accent,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        InboxSpeechState.Finishing -> Text(
            "正在识别…",
            color = colors.text2,
            fontSize = 12.sp,
        )
        is InboxSpeechState.Error -> Text(
            speechState.message,
            color = colors.dangerText,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun InboxItemCard(
    item: InboxItem,
    isSentTab: Boolean,
    connected: Boolean,
    busyAny: Boolean,
    busyThisLabel: String?,
    isEditing: Boolean,
    editingText: String,
    onEditingTextChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSaveEdit: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onInsert: () -> Unit,
    onSend: () -> Unit,
    onRestorePending: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card, contentColor = colors.text),
        border = BorderStroke(1.dp, colors.line.copy(alpha = 0.65f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
        ) {
            if (isEditing) {
                OutlinedTextField(
                    value = editingText,
                    onValueChange = onEditingTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("编辑灵感") },
                    minLines = 2,
                    maxLines = 6,
                    enabled = !busyAny,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent.copy(alpha = 0.65f),
                        unfocusedBorderColor = colors.line,
                        cursorColor = colors.accentFill,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onCancelEdit,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.line),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSoft),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                    ) { Text("取消", fontSize = 12.5.sp) }
                    Button(
                        onClick = onSaveEdit,
                        enabled = editingText.isNotBlank() && !busyAny,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accentFill,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp),
                    ) { Text("保存", fontSize = 12.5.sp) }
                }
            } else {
                Text(
                    text = item.text,
                    color = colors.text,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(6.dp))

                // 次级信息 + 轻操作行
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val ts = if (isSentTab) item.sentAt ?: item.createdAt else item.createdAt
                    val time = formatInboxTime(ts)
                    if (time.isNotEmpty()) {
                        Text(time, fontSize = 11.5.sp, color = colors.text3)
                    }
                    when {
                        busyThisLabel != null || item.status == InboxStatus.SENDING -> InboxStatusPill(
                            text = busyThisLabel ?: "处理中…",
                            bg = colors.accent.copy(alpha = 0.14f),
                            fg = colors.accent,
                        )
                        isSentTab -> InboxStatusPill(
                            text = "已发送",
                            bg = colors.ok.copy(alpha = 0.14f),
                            fg = colors.okText,
                        )
                        item.status == InboxStatus.FAILED -> InboxStatusPill(
                            text = "失败",
                            bg = colors.dangerBg,
                            fg = colors.dangerText,
                        )
                        item.insertedAt != null -> InboxStatusPill(
                            text = "已填入",
                            bg = colors.sunken,
                            fg = colors.text2,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = onStartEdit,
                        enabled = !busyAny,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                    ) { Text("编辑", fontSize = 12.sp, color = colors.text2) }
                    TextButton(
                        onClick = onCopy,
                        enabled = !busyAny,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                    ) { Text("复制", fontSize = 12.sp, color = colors.text2) }
                    TextButton(
                        onClick = onDelete,
                        enabled = !busyAny,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                    ) { Text("删除", fontSize = 12.sp, color = colors.dangerText) }
                }

                item.lastError?.takeIf { it.isNotBlank() && !isSentTab }?.let { error ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "上次失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.dangerText,
                    )
                }

                Spacer(Modifier.height(8.dp))
                // 主操作并排两列
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isSentTab) {
                        OutlinedButton(
                            onClick = onRestorePending,
                            enabled = !busyAny,
                            shape = RoundedCornerShape(11.dp),
                            border = BorderStroke(1.dp, colors.line),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp),
                        ) {
                            Text("放回待处理", fontSize = 12.5.sp, maxLines = 1)
                        }
                        Button(
                            onClick = onInsert,
                            enabled = connected && !busyAny && item.text.isNotBlank(),
                            shape = RoundedCornerShape(11.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.raised,
                                contentColor = colors.text,
                                disabledContainerColor = colors.sunken,
                                disabledContentColor = colors.text3,
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp),
                        ) {
                            Text("再次填入", fontSize = 12.5.sp, maxLines = 1)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onInsert,
                            enabled = connected && !busyAny && item.text.isNotBlank(),
                            shape = RoundedCornerShape(11.dp),
                            border = BorderStroke(
                                1.dp,
                                if (connected) colors.accent.copy(alpha = 0.55f) else colors.line,
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = colors.card,
                                contentColor = colors.accent,
                                disabledContentColor = colors.text3,
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp),
                        ) {
                            Text("填入 Mac", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                        Button(
                            onClick = onSend,
                            enabled = connected && !busyAny && item.text.isNotBlank(),
                            shape = RoundedCornerShape(11.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentFill,
                                contentColor = Color.White,
                                disabledContainerColor = colors.sunken,
                                disabledContentColor = colors.text3,
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp),
                        ) {
                            Text(
                                when {
                                    busyThisLabel != null -> busyThisLabel
                                    item.status == InboxStatus.FAILED -> "重试发送"
                                    else -> "直接发送"
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxStatusPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text = text, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

private val INBOX_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

private fun formatInboxTime(millis: Long): String {
    if (millis <= 0L) return ""
    return runCatching {
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(INBOX_TIME_FORMAT)
    }.getOrDefault("")
}
