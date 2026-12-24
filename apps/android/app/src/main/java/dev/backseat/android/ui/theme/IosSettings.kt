package dev.backseat.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * iOS「设置」分组列表的基础组件：组标题在外、圆角卡片包住行、说明文字在卡片下面。
 * 对齐 `apps/Phone/Panels.swift` 的 SettingsPage（SwiftUI Form / Section / LabeledContent）。
 */
@Composable
fun IosSettingsSection(
    title: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 18.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                color = colors.text2,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 7.dp),
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = colors.card,
            contentColor = colors.text,
        ) {
            Column(Modifier.fillMaxWidth()) {
                content()
            }
        }
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                color = colors.text2,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 7.dp),
            )
        }
    }
}

/** 设置行之间的一条缩进分隔线（两端留 16dp，对齐 iOS inset grouped 列表）。 */
@Composable
fun IosSettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(1.dp)
            .background(MaterialTheme.backseatColors.line.copy(alpha = 0.75f)),
    )
}

/**
 * iOS 设置行：左边标题，右边当前值 + 可选 chevron（点击进入下一层/选择器）。
 * 传入 [onClick] 时整行可点（48dp+ 触控高度）；[trailing] 可用于自定义 Switch 等。
 */
@Composable
fun IosSettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    titleColor: Color = Color.Unspecified,
    valueColor: Color = Color.Unspecified,
    showChevron: Boolean = onClick != null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.backseatColors
    val effectiveTitleColor = if (titleColor == Color.Unspecified) colors.text else titleColor
    val effectiveValueColor = if (valueColor == Color.Unspecified) colors.text2 else valueColor
    val clickModifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(clickModifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = effectiveTitleColor,
            fontSize = 17.sp,
            fontWeight = FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (!value.isNullOrEmpty()) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = value,
                color = effectiveValueColor,
                fontSize = 17.sp,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1.35f, fill = false),
            )
        }
        trailing?.invoke()
        if (showChevron) {
            Spacer(Modifier.width(7.dp))
            Text(
                text = "›",
                color = colors.text3,
                fontSize = 21.sp,
                fontWeight = FontWeight.Light,
                lineHeight = 21.sp,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
    }
}

/** 带 Switch 的 iOS 设置行（整行可点，Switch 只展示）。 */
@Composable
fun IosSettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = colors.text,
            fontSize = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = colors.accentFill,
                checkedBorderColor = colors.accentFill,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = colors.key,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}
