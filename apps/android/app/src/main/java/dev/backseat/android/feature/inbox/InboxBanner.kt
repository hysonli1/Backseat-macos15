package dev.backseat.android.feature.inbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 取进程级 [InboxStore] 单例并记住它（供宿主在任意 Composable 里读队列数量、显示 [InboxBanner]）。
 * 用法：`val inbox = rememberInboxStore()`。
 */
@Composable
fun rememberInboxStore(): InboxStore {
    val appContext = LocalContext.current.applicationContext
    return remember(appContext) { InboxStore.get(appContext) }
}

/**
 * 主屏上的收件箱提示条（对应 iOS 的 InboxBanner）：只有队列非空时才渲染，点击通常跳转到收件箱 tab。
 *
 * 用法：
 * ```kotlin
 * val inbox = rememberInboxStore()
 * InboxBanner(store = inbox, connected = state.connected, onClick = { tab = MainTab.INBOX })
 * ```
 *
 * @param count 队列条数；`<= 0` 时不显示。
 * @param connected 是否已连上 Mac，仅影响副标题「可以发送到 Mac 了 / 连上 Mac 后发送」。
 * @param onClick 点击整条提示时回调（由宿主切换页面）。
 * @param modifier 作用于提示条外层（内部已 `fillMaxWidth`）。
 */
@Composable
fun InboxBanner(
    count: Int,
    connected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .clickable(onClick = onClick)
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "灵感收件箱 $count 条",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (connected) "可以发送到 Mac 了" else "连上 Mac 后发送",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (connected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Text(
                "查看 ›",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 便捷重载：直接订阅 [store] 的队列数量并显示提示条。 */
@Composable
fun InboxBanner(
    store: InboxStore,
    connected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val items by store.items.collectAsStateWithLifecycle()
    InboxBanner(count = items.size, connected = connected, onClick = onClick, modifier = modifier)
}
