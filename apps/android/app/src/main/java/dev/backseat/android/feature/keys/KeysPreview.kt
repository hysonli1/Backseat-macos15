package dev.backseat.android.feature.keys

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

private val previewPhrases: List<Phrase> = listOf(
    Phrase(id = "preview-1", text = "继续"),
    Phrase(id = "preview-2", text = "按你的方案做"),
    Phrase(id = "preview-3", text = "跑测试，失败就修"),
    Phrase(id = "preview-4", text = "提交代码并上线"),
)

/** 与 MainActivity 里的 BackseatTheme 对齐，仅用于 Compose Preview。 */
@Composable
private fun KeysPreviewTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF0B7A5A),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFD2F4E5),
            onPrimaryContainer = Color(0xFF002117),
            secondary = Color(0xFF4E6357),
            background = Color(0xFFF6F8F6),
            surface = Color.White,
            error = Color(0xFFB3261E),
        ),
        content = content,
    )
}

@Preview(name = "全按键面板（纵向网格）", showBackground = true, widthDp = 390, heightDp = 760)
@Composable
private fun AllKeysGridPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                AllKeysPanel(onAction = {}, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Preview(name = "全按键面板（横向滚动）", showBackground = true, widthDp = 390, heightDp = 130)
@Composable
private fun AllKeysRowPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            AllKeysPanel(
                onAction = {},
                layout = KeysLayout.Row,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Preview(name = "按键区（展开全部按键）", showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun KeysSectionPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                KeysSection(onAction = {}, initiallyExpanded = true)
            }
        }
    }
}

@Preview(name = "按键区（折叠，只显示常用键）", showBackground = true, widthDp = 390, heightDp = 170)
@Composable
private fun KeysSectionCollapsedPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                KeysSection(onAction = {})
            }
        }
    }
}

@Preview(name = "快捷短语（网格 + 空态提示）", showBackground = true, widthDp = 390, heightDp = 240)
@Composable
private fun PhraseGridPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                Text("点一下直接发送；长按可删除。", style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                PhraseGrid(phrases = previewPhrases, onPhrase = {})
            }
        }
    }
}

@Preview(name = "快捷短语条（横向滚动）", showBackground = true, widthDp = 390, heightDp = 110)
@Composable
private fun PhraseBarPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                PhraseBar(phrases = previewPhrases, onPhrase = {})
            }
        }
    }
}

@Preview(name = "管理快捷短语（对话框主体）", showBackground = true, widthDp = 390, heightDp = 560)
@Composable
private fun PhraseEditBodyPreview() {
    KeysPreviewTheme {
        Surface(color = Color(0xFFE9EEEA)) {
            Column(Modifier.padding(20.dp)) {
                Surface(
                    modifier = Modifier.width(330.dp),
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 6.dp,
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text("管理快捷短语", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(12.dp))
                        PhraseEditBody(
                            phrases = previewPhrases,
                            onAdd = { true },
                            onUpdate = { _, _ -> true },
                            onDelete = {},
                            onMove = { _, _ -> },
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "Mac 输入框（已读取，用户已修改）", showBackground = true, widthDp = 390, heightDp = 600)
@Composable
private fun MacInputDirtyPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                MacInputSyncPanelContent(
                    state = MacInputUiState(
                        draft = "帮我把这段代码改成 Kotlin 协程，顺便补上测试。",
                        macText = "帮我把这段代码改成 Kotlin，顺便补上测试。",
                        fetched = true,
                        readable = true,
                        notice = "已读取：Mac 输入框有 23 字",
                    ),
                    onDraftChange = {},
                    onRefresh = {},
                    onWrite = {},
                    onSend = {},
                    onClear = {},
                )
            }
        }
    }
}

@Preview(name = "Mac 输入框（读不到输入框 ok=false）", showBackground = true, widthDp = 390, heightDp = 560)
@Composable
private fun MacInputUnreadablePreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                MacInputSyncPanelContent(
                    state = MacInputUiState(fetched = true, readable = false),
                    onDraftChange = {},
                    onRefresh = {},
                    onWrite = {},
                    onSend = {},
                    onClear = {},
                )
            }
        }
    }
}

@Preview(name = "Mac 输入框（空）", showBackground = true, widthDp = 390, heightDp = 560)
@Composable
private fun MacInputEmptyPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                MacInputSyncPanelContent(
                    state = MacInputUiState(
                        fetched = true,
                        readable = true,
                        notice = "已读取：Mac 输入框是空的",
                    ),
                    onDraftChange = {},
                    onRefresh = {},
                    onWrite = {},
                    onSend = {},
                    onClear = {},
                )
            }
        }
    }
}

@Preview(name = "Mac 输入框（发送中 / 失败）", showBackground = true, widthDp = 390, heightDp = 620)
@Composable
private fun MacInputBusyAndErrorPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                MacInputSyncPanelContent(
                    state = MacInputUiState(
                        draft = "这条消息会发送失败",
                        macText = "旧的 Mac 输入框内容",
                        fetched = true,
                        readable = true,
                        pendingAction = MacInputAction.SEND,
                    ),
                    onDraftChange = {},
                    onRefresh = {},
                    onWrite = {},
                    onSend = {},
                    onClear = {},
                )
                Spacer(Modifier.height(16.dp))
                MacInputSyncPanelContent(
                    state = MacInputUiState(
                        draft = "这条消息会发送失败",
                        macText = "旧的 Mac 输入框内容",
                        fetched = true,
                        readable = true,
                        error = "发送失败：连接超时",
                    ),
                    onDraftChange = {},
                    onRefresh = {},
                    onWrite = {},
                    onSend = {},
                    onClear = {},
                )
            }
        }
    }
}

@Preview(name = "Mac 输入框（未连接）", showBackground = true, widthDp = 390, heightDp = 560)
@Composable
private fun MacInputDisabledPreview() {
    KeysPreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                MacInputSyncPanelContent(
                    state = MacInputUiState(),
                    onDraftChange = {},
                    onRefresh = {},
                    onWrite = {},
                    onSend = {},
                    onClear = {},
                    enabled = false,
                )
            }
        }
    }
}
