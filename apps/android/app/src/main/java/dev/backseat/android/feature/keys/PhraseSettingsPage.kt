package dev.backseat.android.feature.keys

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.feature.home.CompactSubpage
import dev.backseat.android.ui.theme.IosSettingsDivider
import dev.backseat.android.ui.theme.IosSettingsSection
import dev.backseat.android.ui.theme.backseatColors
import kotlin.math.roundToInt

/**
 * 设置页「快捷短语」的 iOS 风格全屏管理页（对应 `apps/Phone/Panels.swift` 的 `PhrasesSettings`）：
 * 左上返回圆钮 + 居中标题；每行 = 红色减号删除 + 行内文字编辑 + 「显示」开关 + 右侧拖动把手；
 * 底部「添加短语」追加空行，行内直接输入。开关关闭的短语不会出现在主屏。
 *
 * 对齐 iOS 的操作方式：添加时追加空行（不是塞「新短语」占位文字），删除用红色减号，
 * 排序用拖动把手（拖动结束后提交一次 move），开关默认关闭新短语，旧数据默认显示。
 */
@Composable
internal fun PhraseSettingsPage(
    store: PhraseStore,
    onDismiss: () -> Unit,
) {
    CompactSubpage(title = "快捷短语", onBack = onDismiss) {
        PhraseSettingsContent(store = store, modifier = Modifier.fillMaxSize())
    }
}

/** 快捷短语管理列表主体（不含外框，供全屏子页与平板抽屉共用）。 */
@Composable
internal fun PhraseSettingsContent(
    store: PhraseStore,
    modifier: Modifier = Modifier,
) {
    val phrases by store.phrases.collectAsStateWithLifecycle()
    val colors = MaterialTheme.backseatColors

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            IosSettingsSection(
                footer = "打开开关才显示在主屏；拖右侧把手排序。",
            ) {
                if (phrases.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "还没有快捷短语，点下面「添加短语」。",
                            color = colors.text2,
                            fontSize = 15.sp,
                        )
                    }
                } else {
                    phrases.forEachIndexed { index, phrase ->
                        key(phrase.id) {
                            PhraseSettingsRow(
                                phrase = phrase,
                                index = index,
                                lastIndex = phrases.lastIndex,
                                onUpdate = { id, text -> store.setText(id, text) },
                                onToggle = { id, enabled -> store.setEnabled(id, enabled) },
                                onDelete = { id -> store.remove(id) },
                                onMove = { id, toIndex ->
                                    val from = phrases.indexOfFirst { it.id == id }
                                    if (from >= 0) store.move(from, toIndex)
                                },
                            )
                        }
                        if (index != phrases.lastIndex) IosSettingsDivider()
                    }
                }
                IosSettingsDivider()
                IosSettingsRowAdd(onClick = { store.addEmpty() })
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PhraseSettingsRow(
    phrase: Phrase,
    index: Int,
    lastIndex: Int,
    onUpdate: (id: String, text: String) -> Boolean,
    onToggle: (id: String, enabled: Boolean) -> Boolean,
    onDelete: (id: String) -> Unit,
    onMove: (id: String, toIndex: Int) -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    val focusManager = LocalFocusManager.current
    val rowHeightPx = with(LocalDensity.current) { 56.dp.toPx() }
    var text by remember(phrase.id) { mutableStateOf(phrase.text) }
    var dragging by remember { mutableStateOf(false) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer { translationY = if (dragging) dragOffsetY else 0f }
            .heightIn(min = 56.dp)
            .padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // iOS 编辑模式里的红色减号（删除立即生效，和 iOS onDelete 一致）。
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(Color(0xFFFF3B30))
                .clickable(role = Role.Button, onClickLabel = "删除", onClick = { onDelete(phrase.id) })
                .semantics { contentDescription = "删除：${phrase.text}" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "−",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 19.sp,
            )
        }

        BasicTextField(
            value = text,
            onValueChange = { value ->
                text = value
                onUpdate(phrase.id, value)
            },
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            textStyle = TextStyle(
                color = if (phrase.enabled) colors.text else colors.text3,
                fontSize = 17.sp,
            ),
            cursorBrush = SolidColor(colors.accent),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            decorationBox = { inner ->
                if (text.isEmpty()) {
                    Text("短语内容", color = colors.text3, fontSize = 17.sp)
                }
                inner()
            },
        )

        Switch(
            checked = phrase.enabled,
            onCheckedChange = { enabled -> onToggle(phrase.id, enabled) },
            modifier = Modifier.semantics {
                contentDescription = "显示：${phrase.text}"
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = colors.accentFill,
                checkedBorderColor = colors.accentFill,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = colors.key,
                uncheckedBorderColor = Color.Transparent,
            ),
        )

        // iOS 一直处于编辑模式，右侧是拖动把手；这里只拖动把手本身，避免和文字输入/滚动冲突。
        Box(
            modifier = Modifier
                .size(32.dp)
                .pointerInput(phrase.id, index, lastIndex) {
                    detectDragGestures(
                        onDragStart = {
                            dragging = true
                            dragOffsetY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragOffsetY += dragAmount.y
                        },
                        onDragEnd = {
                            val target = (index + (dragOffsetY / rowHeightPx).roundToInt())
                                .coerceIn(0, lastIndex)
                            dragging = false
                            dragOffsetY = 0f
                            if (target != index) onMove(phrase.id, target)
                        },
                        onDragCancel = {
                            dragging = false
                            dragOffsetY = 0f
                        },
                    )
                }
                .semantics {
                    role = Role.Button
                    contentDescription = "拖动排序：${phrase.text}"
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "≡",
                color = colors.text3,
                fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun IosSettingsRowAdd(onClick: () -> Unit) {
    val colors = MaterialTheme.backseatColors
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        Text(
            text = "＋ 添加短语",
            color = colors.accent,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
