package dev.backseat.android.feature.keys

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.feature.home.CompactSubpage
import dev.backseat.android.ui.theme.IosSettingsDivider
import dev.backseat.android.ui.theme.IosSettingsSection
import dev.backseat.android.ui.theme.backseatColors

/**
 * 设置页「快捷短语」的 iOS 风格全屏管理页（对应 `apps/Phone/Panels.swift` 的 `PhrasesSettings`）：
 * 左上返回圆钮 + 居中标题，列表行内直接编辑文字，↑ ↓ 调整顺序，删除立即生效，底部添加新短语。
 *
 * 当前 Android 的 [Phrase] 没有 iOS 的 enabled 字段，因此这一版先对齐页面/列表的展开形式，
 * 尚未加入「显示」开关；短语仍然全部显示在主屏。
 */
@Composable
internal fun PhraseSettingsPage(
    store: PhraseStore,
    onDismiss: () -> Unit,
) {
    val phrases by store.phrases.collectAsStateWithLifecycle()
    val colors = MaterialTheme.backseatColors

    CompactSubpage(title = "快捷短语", onBack = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                IosSettingsSection(
                    footer = "点文字直接修改；↑ ↓ 调整顺序；删除立即生效。当前版本所有短语都会显示在主屏。",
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
                            PhraseSettingsRow(
                                phrase = phrase,
                                isFirst = index == 0,
                                isLast = index == phrases.lastIndex,
                                onUpdate = { id, text -> store.update(id, text) },
                                onMove = { id, up -> if (up) store.moveUp(id) else store.moveDown(id) },
                                onDelete = { id -> store.remove(id) },
                            )
                            if (index != phrases.lastIndex) IosSettingsDivider()
                        }
                    }
                    IosSettingsDivider()
                    IosSettingsRowAdd(
                        onClick = { store.add("新短语") },
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun PhraseSettingsRow(
    phrase: Phrase,
    isFirst: Boolean,
    isLast: Boolean,
    onUpdate: (id: String, text: String) -> Boolean,
    onMove: (id: String, up: Boolean) -> Unit,
    onDelete: (id: String) -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    val focusManager = LocalFocusManager.current
    var text by remember(phrase.id) { mutableStateOf(phrase.text) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { value ->
                text = value
                if (value.isNotBlank()) onUpdate(phrase.id, value)
            },
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { state ->
                    if (!state.isFocused && text.isBlank()) text = phrase.text
                },
            textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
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
        TextButton(
            onClick = { onMove(phrase.id, true) },
            enabled = !isFirst,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.heightIn(min = 40.dp).widthIn(min = 32.dp),
        ) {
            Text("↑", color = if (isFirst) colors.text3.copy(alpha = 0.4f) else colors.text2, fontSize = 16.sp)
        }
        TextButton(
            onClick = { onMove(phrase.id, false) },
            enabled = !isLast,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.heightIn(min = 40.dp).widthIn(min = 32.dp),
        ) {
            Text("↓", color = if (isLast) colors.text3.copy(alpha = 0.4f) else colors.text2, fontSize = 16.sp)
        }
        TextButton(
            onClick = { onDelete(phrase.id) },
            contentPadding = PaddingValues(horizontal = 6.dp),
            modifier = Modifier.heightIn(min = 40.dp),
        ) {
            Text("删除", color = colors.dangerText, fontSize = 13.sp)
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
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
