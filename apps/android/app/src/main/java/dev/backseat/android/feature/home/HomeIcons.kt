package dev.backseat.android.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * compact 主屏的自绘线条图标。
 *
 * App 没有引入 material-icons-extended（见 ui/theme/SettingsAppearance.kt、feature/voicemode/VoiceModeVisuals.kt
 * 的同类说明），这里用 Canvas 画少量 iOS SF Symbols 风格的图标；颜色由调用方从
 * `MaterialTheme.backseatColors` 传入，深浅主题自动跟随。图标本身不带语义，按钮负责 contentDescription。
 */

/** 语音波形（极致语音模式入口）。 */
@Composable
internal fun WaveformGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.13f).coerceAtLeast(1.4.dp.toPx())
        val heights = floatArrayOf(0.42f, 0.78f, 1f, 0.66f, 0.38f)
        val xs = floatArrayOf(0.12f, 0.31f, 0.5f, 0.69f, 0.88f)
        for (i in heights.indices) {
            val half = h * heights[i] / 2f
            drawLine(
                color = color,
                start = Offset(w * xs[i], h / 2f - half),
                end = Offset(w * xs[i], h / 2f + half),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** 收件箱托盘（与 iOS `tray.full` 的轮廓相近）。 */
@Composable
internal fun InboxGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.10f).coerceAtLeast(1.3.dp.toPx())
        val style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val tray = Path().apply {
            moveTo(w * 0.14f, h * 0.48f)
            lineTo(w * 0.28f, h * 0.16f)
            lineTo(w * 0.72f, h * 0.16f)
            lineTo(w * 0.86f, h * 0.48f)
            lineTo(w * 0.86f, h * 0.84f)
            lineTo(w * 0.14f, h * 0.84f)
            close()
        }
        drawPath(tray, color, style = style)
        val lip = Path().apply {
            moveTo(w * 0.14f, h * 0.48f)
            lineTo(w * 0.36f, h * 0.48f)
            lineTo(w * 0.43f, h * 0.63f)
            lineTo(w * 0.57f, h * 0.63f)
            lineTo(w * 0.64f, h * 0.48f)
            lineTo(w * 0.86f, h * 0.48f)
        }
        drawPath(lip, color, style = style)
    }
}

/** 三条滑杆（设置入口）；[knockout] 用来在滑杆线上「挖」出旋钮的底。 */
@Composable
internal fun SlidersGlyph(modifier: Modifier = Modifier, color: Color, knockout: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.10f).coerceAtLeast(1.3.dp.toPx())
        val ys = floatArrayOf(0.24f, 0.50f, 0.76f)
        val knobs = floatArrayOf(0.64f, 0.34f, 0.70f)
        val knobRadius = w * 0.095f
        for (i in ys.indices) {
            val cy = h * ys[i]
            drawLine(
                color = color,
                start = Offset(w * 0.12f, cy),
                end = Offset(w * 0.88f, cy),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            val center = Offset(w * knobs[i], cy)
            drawCircle(knockout, radius = knobRadius * 1.9f, center = center)
            drawCircle(color, radius = knobRadius, center = center)
        }
    }
}

/** 麦克风（按住说话条）。 */
@Composable
internal fun MicGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val s = size.minDimension
        val cx = size.width / 2f
        val stroke = (s * 0.10f).coerceAtLeast(1.3.dp.toPx())
        val capWidth = s * 0.30f
        val capHeight = s * 0.48f
        drawRoundRect(
            color = color,
            topLeft = Offset(cx - capWidth / 2f, s * 0.08f),
            size = Size(capWidth, capHeight),
            cornerRadius = CornerRadius(capWidth / 2f, capWidth / 2f),
        )
        val radius = s * 0.30f
        val arcCenterY = s * 0.40f
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(cx - radius, arcCenterY - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(cx, arcCenterY + radius),
            end = Offset(cx, s * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(cx - s * 0.16f, s * 0.88f),
            end = Offset(cx + s * 0.16f, s * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** 走路的人（离开电脑 / 遥控中开关，对应 iOS `figure.walk`）。 */
@Composable
internal fun WalkGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val s = size.minDimension
        val cx = size.width / 2f
        val stroke = (s * 0.11f).coerceAtLeast(1.2.dp.toPx())
        drawCircle(color, radius = s * 0.10f, center = Offset(cx, s * 0.14f))
        drawLine(color, Offset(cx, s * 0.28f), Offset(cx - s * 0.02f, s * 0.54f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(cx - s * 0.07f, s * 0.40f), Offset(cx + s * 0.20f, s * 0.34f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(cx - s * 0.16f, s * 0.38f), Offset(cx - s * 0.26f, s * 0.50f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(cx - s * 0.02f, s * 0.54f), Offset(cx - s * 0.24f, s * 0.86f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(cx - s * 0.02f, s * 0.54f), Offset(cx + s * 0.22f, s * 0.72f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(cx + s * 0.22f, s * 0.72f), Offset(cx + s * 0.20f, s * 0.88f), stroke, cap = StrokeCap.Round)
    }
}

/** 返回箭头（子页左上角）。 */
@Composable
internal fun BackChevronGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.15f).coerceAtLeast(1.6.dp.toPx())
        val chevron = Path().apply {
            moveTo(w * 0.62f, h * 0.20f)
            lineTo(w * 0.32f, h * 0.50f)
            lineTo(w * 0.62f, h * 0.80f)
        }
        drawPath(
            chevron,
            color,
            style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** 双向水平互换箭头（平板横屏双栏交接顶点 ⇄ 按钮）。 */
@Composable
internal fun SwapArrowsGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.11f).coerceAtLeast(1.4.dp.toPx())
        // 左箭头（上行向左）
        drawLine(color, Offset(w * 0.18f, h * 0.34f), Offset(w * 0.82f, h * 0.34f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.18f, h * 0.34f), Offset(w * 0.34f, h * 0.18f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.18f, h * 0.34f), Offset(w * 0.34f, h * 0.50f), stroke, cap = StrokeCap.Round)
        // 右箭头（下行向右）
        drawLine(color, Offset(w * 0.18f, h * 0.66f), Offset(w * 0.82f, h * 0.66f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.82f, h * 0.66f), Offset(w * 0.66f, h * 0.50f), stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.82f, h * 0.66f), Offset(w * 0.66f, h * 0.82f), stroke, cap = StrokeCap.Round)
    }
}

/** 收起全屏图标（四个向内折角，全屏触控板右上角「退出全屏」）。 */
@Composable
internal fun CollapseGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val s = size.minDimension
        val stroke = (s * 0.11f).coerceAtLeast(1.2.dp.toPx())
        val inner = s * 0.38f
        val edge = s * 0.14f
        val cap = StrokeCap.Round
        // 左上
        drawLine(color, Offset(edge, inner), Offset(inner, inner), stroke, cap = cap)
        drawLine(color, Offset(inner, edge), Offset(inner, inner), stroke, cap = cap)
        // 右上
        drawLine(color, Offset(s - edge, inner), Offset(s - inner, inner), stroke, cap = cap)
        drawLine(color, Offset(s - inner, edge), Offset(s - inner, inner), stroke, cap = cap)
        // 左下
        drawLine(color, Offset(edge, s - inner), Offset(inner, s - inner), stroke, cap = cap)
        drawLine(color, Offset(inner, s - edge), Offset(inner, s - inner), stroke, cap = cap)
        // 右下
        drawLine(color, Offset(s - edge, s - inner), Offset(s - inner, s - inner), stroke, cap = cap)
        drawLine(color, Offset(s - inner, s - edge), Offset(s - inner, s - inner), stroke, cap = cap)
    }
}

/** 撤回本段弯曲箭头（↶，底栏左侧「撤回本段」按钮）。 */
@Composable
internal fun UndoGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.11f).coerceAtLeast(1.4.dp.toPx())
        val style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val arc = Path().apply {
            moveTo(w * 0.22f, h * 0.36f)
            lineTo(w * 0.62f, h * 0.36f)
            cubicTo(w * 0.86f, h * 0.36f, w * 0.86f, h * 0.78f, w * 0.60f, h * 0.78f)
            lineTo(w * 0.44f, h * 0.78f)
        }
        drawPath(arc, color, style = style)
        val head = Path().apply {
            moveTo(w * 0.38f, h * 0.18f)
            lineTo(w * 0.18f, h * 0.36f)
            lineTo(w * 0.38f, h * 0.54f)
        }
        drawPath(head, color, style = style)
    }
}

/** 水平方向小箭头（中缝录音键位置微柄指示目标栏方向）。 */
@Composable
internal fun SmallArrowGlyph(pointingLeft: Boolean, modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (h * 0.13f).coerceAtLeast(1.2.dp.toPx())
        val cy = h / 2f
        drawLine(color, Offset(w * 0.16f, cy), Offset(w * 0.84f, cy), stroke, cap = StrokeCap.Round)
        if (pointingLeft) {
            drawLine(color, Offset(w * 0.16f, cy), Offset(w * 0.42f, h * 0.20f), stroke, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.16f, cy), Offset(w * 0.42f, h * 0.80f), stroke, cap = StrokeCap.Round)
        } else {
            drawLine(color, Offset(w * 0.84f, cy), Offset(w * 0.58f, h * 0.20f), stroke, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.84f, cy), Offset(w * 0.58f, h * 0.80f), stroke, cap = StrokeCap.Round)
        }
    }
}
