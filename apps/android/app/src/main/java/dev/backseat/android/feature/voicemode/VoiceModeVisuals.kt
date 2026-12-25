package dev.backseat.android.feature.voicemode

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.ui.theme.backseatColors
import kotlin.math.PI
import kotlin.math.sin

/**
 * 大按钮的视觉状态（纯视觉，不包含手势）。
 *
 * 手势相关状态由 [VoiceModeScreen] 里的 `TalkGestureState` 映射过来；拆成枚举是为了让
 * 预览和测试可以不依赖真实触摸就渲染「录音中 / 取消区」等画面。
 */
internal enum class VoiceButtonVisual {
    /** 可以按住说话（有权限、已连接、当前没在录音）。 */
    Idle,

    /** 没有麦克风权限：整块按钮变成授权入口。 */
    NeedsPermission,

    /** 没连上 Mac：按住也不会发送，不需要麦克风。 */
    Disconnected,

    /** 已经按下了，但 ViewModel 还没把 recording 置为 true（通常只存在一瞬间）。 */
    Preparing,

    /** 正在按住说话（没进入取消区）。 */
    Holding,

    /** 手指上滑进入取消区，松手会取消这一轮。 */
    CancelArmed,

    /** 松手之后正在把这一轮语音收尾 / 发送给 Mac。 */
    Finishing,

    /** recording 由外部触发（例如无障碍点击开始），手指并不在按钮上：点击按钮结束并发送。 */
    ExternalRecording,
}

/**
 * 按住说话的大按钮视觉：占满调用方给的尺寸，背景 / 文字 / 图标随 [visual] 变化。
 *
 * 页面里由 `VoiceModeScreen` 包上 `Modifier.talkGesture(...)` 和语义后再调用；预览里可以直接用。
 */
@Composable
internal fun VoiceTalkButtonVisual(
    visual: VoiceButtonVisual,
    elapsedSeconds: Int,
    status: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val shape = RoundedCornerShape(32.dp)

    val containerColor: Color = when (visual) {
        VoiceButtonVisual.NeedsPermission -> colors.raised
        VoiceButtonVisual.Disconnected -> colors.key
        VoiceButtonVisual.Preparing,
        VoiceButtonVisual.Holding,
        VoiceButtonVisual.ExternalRecording,
        -> colors.accentFill

        VoiceButtonVisual.CancelArmed -> colors.raised
        VoiceButtonVisual.Finishing -> colors.raised
        VoiceButtonVisual.Idle -> colors.raised
    }
    val borderColor: Color? = when (visual) {
        VoiceButtonVisual.Idle -> colors.raisedLine
        VoiceButtonVisual.NeedsPermission -> colors.raisedLine
        VoiceButtonVisual.Disconnected -> colors.line
        VoiceButtonVisual.CancelArmed -> colors.dangerText.copy(alpha = 0.6f)
        VoiceButtonVisual.Finishing -> colors.raisedLine
        // 录音中 / 开麦中：纯色填充，不要描边。
        VoiceButtonVisual.Preparing,
        VoiceButtonVisual.Holding,
        VoiceButtonVisual.ExternalRecording,
        -> null
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .then(if (borderColor != null) Modifier.border(1.5.dp, borderColor, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        when (visual) {
            VoiceButtonVisual.Idle -> Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(colors.accent.copy(alpha = 0.12f))
                        .border(1.5.dp, colors.accent.copy(alpha = 0.25f), RoundedCornerShape(percent = 50)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(colors.accentFill),
                        contentAlignment = Alignment.Center,
                    ) {
                        MicGlyph(color = Color.White, modifier = Modifier.size(30.dp))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "按住说话",
                    color = colors.text,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "松开结束并发送 · 上滑取消",
                    color = colors.text2,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center,
                )
            }

            VoiceButtonVisual.NeedsPermission -> ButtonMessage(
                icon = { MicGlyph(color = colors.text3, modifier = Modifier.size(44.dp)) },
                title = "需要麦克风权限",
                hint = "点击这里授权，然后按住说话",
                titleColor = colors.text,
                hintColor = colors.text2,
                titleSize = 22.sp,
            )

            VoiceButtonVisual.Disconnected -> ButtonMessage(
                icon = { MicGlyph(color = colors.text3, modifier = Modifier.size(44.dp)) },
                title = "未连接 Mac",
                hint = "连接成功后即可按住说话",
                titleColor = colors.text2,
                hintColor = colors.text3,
                titleSize = 22.sp,
            )

            VoiceButtonVisual.Preparing -> ButtonMessage(
                icon = {
                    CircularProgressIndicator(
                        modifier = Modifier.size(34.dp),
                        color = Color.White,
                        strokeWidth = 3.dp,
                    )
                },
                title = "正在开麦…",
                hint = "松开可取消",
                titleColor = Color.White,
                hintColor = Color.White.copy(alpha = 0.86f),
                titleSize = 24.sp,
            )

            VoiceButtonVisual.Holding -> HoldingContent(
                elapsedSeconds = elapsedSeconds,
                title = "松开 结束",
                subtitle = "↑ 上滑进入取消区",
            )

            VoiceButtonVisual.CancelArmed -> ButtonMessage(
                icon = { XGlyph(color = colors.dangerText, modifier = Modifier.size(36.dp)) },
                title = "松开 取消",
                hint = "滑回来继续说话",
                titleColor = colors.dangerText,
                hintColor = colors.text2,
                titleSize = 28.sp,
            )

            VoiceButtonVisual.Finishing -> ButtonMessage(
                icon = {
                    CircularProgressIndicator(
                        modifier = Modifier.size(34.dp),
                        color = colors.accent,
                        strokeWidth = 3.dp,
                    )
                },
                title = "正在发送…",
                hint = "稍等片刻",
                titleColor = colors.text,
                hintColor = colors.text3,
                titleSize = 22.sp,
            )

            VoiceButtonVisual.ExternalRecording -> HoldingContent(
                elapsedSeconds = null,
                title = if (status.contains("开麦")) "正在开麦…" else "正在说话…",
                subtitle = "点击结束并发送",
            )
        }
    }
}

/** 录音中 / 外部录音时的内容：波形 + 大标题 + 说明（Holding 时还带计时）。 */
@Composable
private fun HoldingContent(
    elapsedSeconds: Int?,
    title: String,
    subtitle: String,
) {
    Column(
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VoiceWaveform(
            color = Color.White,
            modifier = Modifier.size(width = 68.dp, height = 40.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        if (elapsedSeconds != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = formatElapsed(elapsedSeconds),
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            color = Color.White.copy(alpha = 0.86f),
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** 图标在上、标题居中、提示在下的通用按钮内容。 */
@Composable
private fun ButtonMessage(
    icon: @Composable () -> Unit,
    title: String,
    hint: String,
    titleColor: Color,
    hintColor: Color,
    titleSize: TextUnit = 24.sp,
    titleLetterSpacing: TextUnit = 0.sp,
) {
    Column(
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            color = titleColor,
            fontSize = titleSize,
            fontWeight = FontWeight.Bold,
            letterSpacing = titleLetterSpacing,
            textAlign = TextAlign.Center,
        )
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = hint,
                color = hintColor,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 0:07 形式的录音时长。 */
internal fun formatElapsed(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return "${safe / 60}:${(safe % 60).toString().padStart(2, '0')}"
}

// ---------------------------------------------------------------------------
// 自绘图标：不引 material-icons-extended，避免额外依赖，也保持和 iOS SF Symbols 相近的线条感。
// ---------------------------------------------------------------------------

/** 麦克风图标（胶囊话筒 + 弧形支架 + 底座）。 */
@Composable
internal fun MicGlyph(
    color: Color,
    modifier: Modifier = Modifier.size(40.dp),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.085f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.34f, h * 0.06f),
            size = Size(w * 0.32f, h * 0.50f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
        )
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.20f, h * 0.20f),
            size = Size(w * 0.60f, h * 0.50f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(w * 0.50f, h * 0.70f),
            end = Offset(w * 0.50f, h * 0.90f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(w * 0.32f, h * 0.90f),
            end = Offset(w * 0.68f, h * 0.90f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** ✕ 取消图标。 */
@Composable
internal fun XGlyph(
    color: Color,
    modifier: Modifier = Modifier.size(24.dp),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.14f
        drawLine(
            color = color,
            start = Offset(w * 0.22f, h * 0.22f),
            end = Offset(w * 0.78f, h * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(w * 0.78f, h * 0.22f),
            end = Offset(w * 0.22f, h * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** ✓ 已发送图标。 */
@Composable
internal fun CheckGlyph(
    color: Color,
    modifier: Modifier = Modifier.size(16.dp),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.18f, h * 0.52f)
            lineTo(w * 0.40f, h * 0.74f)
            lineTo(w * 0.82f, h * 0.28f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = w * 0.14f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

/** 返回用的左尖括号。 */
@Composable
internal fun ChevronLeftGlyph(
    color: Color,
    modifier: Modifier = Modifier.size(18.dp),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.66f, h * 0.16f)
            lineTo(w * 0.34f, h * 0.50f)
            lineTo(w * 0.66f, h * 0.84f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = w * 0.16f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

/**
 * 录音中的五条波形：用一条线性相位驱动各柱高度，纯 Canvas 绘制（只触发重绘，不重组）。
 */
@Composable
internal fun VoiceWaveform(
    color: Color,
    modifier: Modifier = Modifier.size(width = 64.dp, height = 40.dp),
) {
    val transition = rememberInfiniteTransition(label = "voice-waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
        ),
        label = "voice-waveform-phase",
    )
    Canvas(modifier) {
        val count = 5
        val gap = size.width * 0.07f
        val barWidth = (size.width - gap * (count - 1)) / count
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        for (index in 0 until count) {
            val wave = (sin(phase + index * 0.95f) + 1f) / 2f
            val barHeight = size.height * (0.24f + 0.76f * wave)
            drawRoundRect(
                color = color,
                topLeft = Offset(index * (barWidth + gap), (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 徽标 & 修饰符
// ---------------------------------------------------------------------------

/** 绿底白勾：已发送。 */
@Composable
internal fun CheckBadge(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.backseatColors
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.ok),
        contentAlignment = Alignment.Center,
    ) {
        CheckGlyph(color = Color.White, modifier = Modifier.size(15.dp))
    }
}

/** 警示圆标：错误提示。 */
@Composable
internal fun AlertBadge(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.backseatColors
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.dangerText),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "!",
            color = if (colors.isDark) colors.dangerBg else Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** 灰底 ✕：已取消。 */
@Composable
internal fun CancelBadge(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.backseatColors
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.raised),
        contentAlignment = Alignment.Center,
    ) {
        XGlyph(color = colors.textSoft, modifier = Modifier.size(13.dp))
    }
}

/**
 * 圆角虚线描边（用于取消区的待命态），对应 iOS 的 `StrokeStyle(dash: [6, 6])`。
 * 只在 draw 阶段绘制，不影响布局与命中区域。
 */
internal fun Modifier.dashedBorder(
    color: Color,
    strokeWidth: Dp = 1.5.dp,
    radius: Dp = 24.dp,
    dashLength: Dp = 6.dp,
    gapLength: Dp = 6.dp,
): Modifier = drawBehind {
    val stroke = strokeWidth.toPx()
    val inset = stroke / 2f
    drawRoundRect(
        color = color,
        topLeft = Offset(inset, inset),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
        style = Stroke(
            width = stroke,
            pathEffect = PathEffect.dashPathEffect(
                intervals = floatArrayOf(dashLength.toPx(), gapLength.toPx()),
                phase = 0f,
            ),
        ),
    )
}
