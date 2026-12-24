package dev.backseat.android.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.backseat.android.ui.theme.backseatColors

/**
 * compact 普通模式的全屏子页外壳（对齐 iOS 设置页的「左上返回圆钮 + 居中标题」样式）：
 *
 * - 自己处理状态栏 / 导航栏 / IME 内边距（宿主不再套 Scaffold）；
 * - 中间标题 + 左上角返回圆钮；返回键由宿主（MainActivity）自己挂 BackHandler，
 *   这样「返回」的统一行为（回到单页并同步 tab）只有一处；
 * - [content] 填满剩余高度，放现有面板（SettingsTab / ApprovalsTab / InboxPanel / MacInputSyncPanel / TrackpadScreen）。
 */
@Composable
fun CompactSubpage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 10.dp),
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = colors.card,
                contentColor = colors.text,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(40.dp)
                    .semantics {
                        contentDescription = "返回"
                        role = Role.Button
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    BackChevronGlyph(Modifier.size(18.dp), colors.text)
                }
            }
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            content()
        }
    }
}
