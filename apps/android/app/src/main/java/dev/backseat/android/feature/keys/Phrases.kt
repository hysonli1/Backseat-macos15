package dev.backseat.android.feature.keys

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 在 Compose 里创建 / 记住一个 [PhraseStore]（用 applicationContext，旋转等配置变化不重读磁盘）。
 *
 * ```kotlin
 * val phraseStore = rememberPhraseStore()
 * PhraseSection(store = phraseStore, onPhrase = { text -> vm.sendPhrase(text) })
 * ```
 */
@Composable
fun rememberPhraseStore(): PhraseStore {
    val context = LocalContext.current.applicationContext
    return remember(context) { PhraseStore(context) }
}

/**
 * 快捷短语网格（Material3）：默认两列等宽卡片，[Phrase.text] 单行省略。
 *
 * 只展示 + 回调，不读写存储、不发网络请求；数据可来自 [PhraseStore]（[PhraseSection] 已接好）。
 * 传了 [onLongClick] 时支持长按（[PhraseSection] 用它做「长按删除」确认）。
 *
 * @param phrases 要展示的短语（按顺序）。
 * @param onPhrase 点击短语回调其文字；宿主通常用 `BackseatApi.prompt(..., submit = true)` 发送。
 * @param modifier 作用于整个网格。
 * @param enabled 传 false 时所有短语按钮禁用（例如未连接 Mac）。
 * @param columns 列数（1..4，默认 2）。
 * @param onLongClick 可选：长按某条短语回调（删除 / 编辑入口）。
 */
@Composable
fun PhraseGrid(
    phrases: List<Phrase>,
    onPhrase: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    columns: Int = 2,
    onLongClick: ((Phrase) -> Unit)? = null,
    compact: Boolean = false,
) {
    if (phrases.isEmpty()) return
    val safeColumns = columns.coerceIn(1, 4)
    val gap = if (compact) 6.dp else 8.dp
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        phrases.chunked(safeColumns).forEach { rowPhrases ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                rowPhrases.forEach { phrase ->
                    PhraseChip(
                        phrase = phrase,
                        onClick = { onPhrase(phrase.text) },
                        modifier = Modifier.weight(1f),
                        enabled = enabled,
                        onLongClick = onLongClick?.let { callback -> { callback(phrase) } },
                        fillWidth = true,
                        compact = compact,
                    )
                }
                repeat(safeColumns - rowPhrases.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * 快捷短语条（Material3）：单行横向滚动，一个短语一个圆角胶囊，适合贴在主屏触控板下面。
 *
 * 只展示 + 回调，不读写存储、不发网络请求。
 *
 * @param phrases 要展示的短语（按顺序）。
 * @param onPhrase 点击短语回调其文字。
 * @param modifier 作用于整行（横向滚动）。
 * @param enabled 传 false 时禁用。
 * @param onLongClick 可选：长按某条短语回调。
 */
@Composable
fun PhraseBar(
    phrases: List<Phrase>,
    onPhrase: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: ((Phrase) -> Unit)? = null,
) {
    if (phrases.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        phrases.forEach { phrase ->
            PhraseChip(
                phrase = phrase,
                onClick = { onPhrase(phrase.text) },
                enabled = enabled,
                onLongClick = onLongClick?.let { callback -> { callback(phrase) } },
                fillWidth = false,
            )
        }
    }
}

/**
 * 管理快捷短语对话框（接 [PhraseStore] 的一步到位版本）：
 * 添加、点文字修改、删除、↑ ↓ 排序，全部立即写入 SharedPreferences（JSON），重启保留。
 *
 * 对话框关闭用「完成」或点外面；在 [PhraseSection] 里点「管理」会自动打开。
 * [PhraseSection] 里长按短语也能删除（带确认），本对话框的删除是立即生效。
 */
@Composable
fun PhraseEditDialog(
    store: PhraseStore,
    onDismiss: () -> Unit,
) {
    // 对齐 iOS PhrasesSettings：不再用 Material AlertDialog，而是全屏导航页
    // （左上返回圆钮 + 居中标题 + grouped 列表，行内直接编辑）。
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        PhraseSettingsPage(store = store, onDismiss = onDismiss)
    }
}

/**
 * [PhraseEditDialog] 的纯界面主体（不碰存储，操作全走回调），方便 Preview / 测试 / 自定义托管。
 *
 * @param phrases 当前短语（按显示顺序）。
 * @param onAdd 添加；返回 false 表示没有添加成功。
 * @param onUpdate 修改文字；返回 false 表示没改成（例如已被删除）。
 * @param onDelete 按 id 删除。
 * @param onMove 上移（up = true）/ 下移。
 */
@Composable
internal fun PhraseEditBody(
    phrases: List<Phrase>,
    onAdd: (String) -> Boolean,
    onUpdate: (String, String) -> Boolean,
    onDelete: (String) -> Unit,
    onMove: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf("") } // "" = 新增
    var error by remember { mutableStateOf<String?>(null) }

    fun resetInput() {
        input = ""
        editingId = ""
        error = null
    }

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = input,
            onValueChange = { value ->
                input = value
                if (error != null) error = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (editingId.isEmpty()) "新短语" else "修改短语") },
            placeholder = { Text("例如：继续") },
            isError = error != null,
            maxLines = 3,
            shape = RoundedCornerShape(12.dp),
        )
        if (error != null) {
            Text(
                text = error.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editingId.isNotEmpty()) {
                TextButton(onClick = { resetInput() }) { Text("取消修改") }
            }
            Button(
                onClick = {
                    val clean = input.trim()
                    if (clean.isEmpty()) {
                        error = "短语不能为空"
                    } else {
                        val saved = if (editingId.isEmpty()) onAdd(clean) else onUpdate(editingId, clean)
                        if (saved) {
                            resetInput()
                        } else {
                            error = "没有保存成功：这条短语可能已被删除"
                        }
                    }
                },
                enabled = input.isNotBlank(),
                contentPadding = PaddingValues(horizontal = 18.dp),
            ) {
                Text(if (editingId.isEmpty()) "添加" else "保存")
            }
        }
        Spacer(Modifier.height(4.dp))
        HorizontalDivider()
        if (phrases.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "还没有快捷短语，在上面输入后点「添加」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 4.dp),
            ) {
                phrases.forEachIndexed { index, phrase ->
                    PhraseEditRow(
                        phrase = phrase,
                        isFirst = index == 0,
                        isLast = index == phrases.lastIndex,
                        editing = editingId == phrase.id,
                        onEdit = {
                            editingId = phrase.id
                            input = phrase.text
                            error = null
                        },
                        onDelete = {
                            onDelete(phrase.id)
                            if (editingId == phrase.id) resetInput()
                        },
                        onMoveUp = { onMove(phrase.id, true) },
                        onMoveDown = { onMove(phrase.id, false) },
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "点短语文字可修改；↑ ↓ 调整顺序；删除立即生效。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 一条短语的编辑行：[文字（点一下修改）] [↑ 上移] [↓ 下移] [删除]。
 * 三个操作都是 48×48dp 的触控目标。
 */
@Composable
private fun PhraseEditRow(
    phrase: Phrase,
    isFirst: Boolean,
    isLast: Boolean,
    editing: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = phrase.text,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = "修改短语", onClick = onEdit)
                .padding(horizontal = 4.dp, vertical = 14.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (editing) FontWeight.SemiBold else FontWeight.Normal,
            color = if (editing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        PhraseRowAction(
            label = "↑",
            description = "上移：${phrase.text}",
            enabled = !isFirst,
            onClick = onMoveUp,
        )
        PhraseRowAction(
            label = "↓",
            description = "下移：${phrase.text}",
            enabled = !isLast,
            onClick = onMoveDown,
        )
        PhraseRowAction(
            label = "删除",
            description = "删除：${phrase.text}",
            enabled = true,
            onClick = onDelete,
            tint = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun PhraseRowAction(
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color? = null,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .width(48.dp)
            .height(48.dp)
            .semantics { contentDescription = description },
        contentPadding = PaddingValues(0.dp),
        colors = if (tint == null) {
            ButtonDefaults.textButtonColors()
        } else {
            ButtonDefaults.textButtonColors(contentColor = tint)
        },
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/**
 * 可嵌入的「快捷短语」区（Material3 卡片）：标题 + 短语网格；点短语回调 [onPhrase]；
 * 长按短语弹确认后删除；点「管理」打开 [PhraseEditDialog] 添加 / 修改 / 排序 / 删除。
 *
 * 数据来自 [PhraseStore]（默认空、SharedPreferences JSON 持久化），[PhraseSection] 自己收集
 * `store.phrases`，宿主只需要提供一个发送回调：
 *
 * ```kotlin
 * val phraseStore = rememberPhraseStore()
 * PhraseSection(
 *     store = phraseStore,
 *     onPhrase = { text -> vm.sendPhrase(text) }, // 建议 /api/prompt(text, submit = true)
 *     enabled = state.connected,
 * )
 * ```
 *
 * @param store 快捷短语存储（用 [rememberPhraseStore] 创建）。
 * @param onPhrase 点击短语回调其文字；与 iOS 一致，建议宿主用
 *   `BackseatApi.prompt(host, port, token, text, submit = true)` 发送。
 * @param modifier 作用于整个区域（卡片 + 对话框）。
 * @param enabled 传 false 时短语按钮禁用（未连接 Mac）；仍可打开管理对话框编辑本地短语。
 * @param title 卡片标题，默认「快捷短语」。
 * @param allowEditing 是否允许管理 / 长按删除（默认允许）；设置页只读预览可传 false。
 */
@Composable
fun PhraseSection(
    store: PhraseStore,
    onPhrase: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    title: String = "快捷短语",
    allowEditing: Boolean = true,
) {
    val allPhrases by store.phrases.collectAsStateWithLifecycle()
    val phrases = remember(allPhrases) {
        allPhrases.filter { it.enabled && it.text.isNotBlank() }
    }
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Phrase?>(null) }

    Box(modifier = modifier.fillMaxWidth()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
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
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.weight(1f))
                    if (allowEditing) {
                        TextButton(
                            onClick = { showEditor = true },
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text("管理")
                        }
                    }
                }
                if (phrases.isEmpty()) {
                    Text(
                        text = if (allowEditing) {
                            "还没有快捷短语。点「管理」添加常用回复，点一下就会发到 Mac。"
                        } else {
                            "还没有快捷短语。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                } else {
                    Spacer(Modifier.height(4.dp))
                    PhraseGrid(
                        phrases = phrases,
                        onPhrase = onPhrase,
                        enabled = enabled,
                        onLongClick = if (allowEditing) {
                            { phrase -> pendingDelete = phrase }
                        } else {
                            null
                        },
                    )
                    if (allowEditing) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (enabled) "点一下直接发送；长按可删除。" else "连接 Mac 后才能发送；长按可删除。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (showEditor) {
            PhraseEditDialog(store = store, onDismiss = { showEditor = false })
        }
        pendingDelete?.let { phrase ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text("删除快捷短语？") },
                text = { Text("「${phrase.text}」删除后无法恢复。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            store.remove(phrase.id)
                            pendingDelete = null
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("删除")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) { Text("取消") }
                },
            )
        }
    }
}

/**
 * 一条短语胶囊：圆角 12dp、最小高度 48dp。
 * 网格里撑满父宽（[fillWidth] = true）；PhraseBar 里按内容宽度（最长 240dp）横向滚动。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhraseChip(
    phrase: Phrase,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    fillWidth: Boolean = false,
    compact: Boolean = false,
) {
    val container = if (enabled) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val content = if (enabled) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(if (compact) 10.dp else 12.dp),
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = if (compact) 44.dp else 48.dp)
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.widthIn(max = 240.dp))
                .combinedClickable(
                    enabled = enabled,
                    onClickLabel = "发送短语",
                    role = Role.Button,
                    onLongClickLabel = if (onLongClick != null) "删除短语" else null,
                    onLongClick = onLongClick,
                    onClick = onClick,
                )
                .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = phrase.text,
                style = MaterialTheme.typography.bodyMedium,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
