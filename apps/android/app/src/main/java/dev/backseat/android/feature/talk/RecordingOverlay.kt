package dev.backseat.android.feature.talk

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.feature.voicemode.MicGlyph
import dev.backseat.android.feature.voicemode.VoiceWaveform
import dev.backseat.android.feature.voicemode.XGlyph
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.delay

/**
 * 普通说话条（主屏底部 / 宽屏 TalkTab）按住录音时的全屏遮罩，对应 iOS `RecordingOverlay`。
 *
 * 只在 [TalkGestureState.pressed] 时显示；根节点没有任何 pointerInput，触摸事件会穿透到下面
 * 仍然持有手势的说话条，所以上滑取消、滑回来继续说话都不受影响。读屏语义也清空，避免重复播报。
 *
 * 遮罩根据可用高度自适应：竖屏用完整的大卡片、计时、取消圈和底部面板；横屏 TalkTab 等矮区域
 * 用紧凑尺寸，避免取消圈和提示互相重叠。
 */
@Composable
internal fun RecordingOverlay(
    gesture: TalkGestureState,
    modifier: Modifier = Modifier,
    scoped: Boolean = false,
) {
    AnimatedVisibility(
        visible = gesture.pressed,
        enter = fadeIn(tween(80)),
        exit = fadeOut(tween(160)),
        modifier = modifier
            .fillMaxSize()
            .then(if (scoped) Modifier.clip(RoundedCornerShape(20.dp)) else Modifier),
    ) {
        RecordingOverlayContent(gesture, scoped = scoped)
    }
}

@Composable
private fun RecordingOverlayContent(gesture: TalkGestureState, scoped: Boolean) {
    val colors = MaterialTheme.backseatColors
    val cancelling = gesture.cancelArmed
    val elapsed by produceState(initialValue = 0) {
        val startedAt = SystemClock.elapsedRealtime()
        while (true) {
            value = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
            delay(200)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.82f))
            .clearAndSetSemantics {},
    ) {
        val compact = maxHeight < 520.dp
        val cardWidth = if (compact) 176.dp else 230.dp
        val cardPadding = if (compact) 10.dp else 24.dp
        val waveformWidth = if (compact) 48.dp else 64.dp
        val waveformHeight = if (compact) 30.dp else 48.dp
        val timerSize = if (compact) 19.sp else 24.sp
        val hintSize = if (compact) 11.sp else 14.sp
        val hintPadding = if (compact) 8.dp else 16.dp
        val circleIdle = if (compact) 56.dp else 76.dp
        val circleArmed = if (compact) 68.dp else 92.dp
        val cancelBottomPadding = if (compact) 8.dp else 40.dp
        val cancelLabelSize = if (compact) 12.sp else 14.sp
        val bottomTopPadding = if (compact) 4.dp else 10.dp
        val bottomBottomPadding = if (compact) 8.dp else 24.dp
        val micSize = if (compact) 16.dp else 22.dp
        val bottomTitleSize = if (compact) 14.sp else 17.sp
        val bottomHintSize = if (compact) 11.sp else 13.sp
        val bottomSpacing = if (compact) 2.dp else 4.dp

        val cardColor by animateColorAsState(
            targetValue = if (cancelling) Color(0xFF3B3B3F) else colors.accentFill,
            animationSpec = tween(180),
            label = "recording-card-color",
        )
        val circleColor by animateColorAsState(
            targetValue = if (cancelling) Color(0xFFE85D55) else Color(0xFF2B2B2F),
            animationSpec = tween(180),
            label = "recording-cancel-color",
        )
        val circleSize by animateDpAsState(
            targetValue = if (cancelling) circleArmed else circleIdle,
            animationSpec = tween(180),
            label = "recording-cancel-size",
        )

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))

            Column(
                modifier = Modifier
                    .width(cardWidth)
                    .clip(RoundedCornerShape(if (compact) 22.dp else 28.dp))
                    .background(cardColor)
                    .padding(vertical = cardPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VoiceWaveform(
                    color = Color.White,
                    modifier = Modifier.size(width = waveformWidth, height = waveformHeight),
                )
                Spacer(Modifier.height(if (compact) 3.dp else 10.dp))
                Text(
                    text = formatElapsed(elapsed),
                    color = Color.White,
                    fontSize = timerSize,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                )
            }

            if (cancelling) {
                Spacer(Modifier.height(if (compact) 6.dp else 16.dp))
                Text(
                    text = "松开手指，取消并删掉这一轮的字",
                    color = Color(0xFFC9C9CF),
                    fontSize = hintSize,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = hintPadding),
                )
            }

            Spacer(Modifier.weight(1f))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(bottom = cancelBottomPadding),
            ) {
                Box(
                    modifier = Modifier
                        .size(circleSize)
                        .clip(CircleShape)
                        .background(circleColor),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        progress = { gesture.cancelProgress },
                        modifier = Modifier.fillMaxSize(),
                        color = if (cancelling) Color.White else colors.accent,
                        trackColor = Color.Transparent,
                        strokeWidth = if (compact) 2.dp else 3.dp,
                    )
                    XGlyph(
                        color = if (cancelling) Color.White else Color(0xFFC9C9CF),
                        modifier = Modifier.size(if (compact) 22.dp else if (cancelling) 34.dp else 28.dp),
                    )
                }
                Spacer(Modifier.height(if (compact) 3.dp else 10.dp))
                Text(
                    text = if (cancelling) "松开 取消" else "上滑到这里取消",
                    color = if (cancelling) Color(0xFFFF8A80) else Color(0xFFD6D6DB),
                    fontSize = cancelLabelSize,
                    fontWeight = if (cancelling) FontWeight.SemiBold else FontWeight.Normal,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        brush = Brush.verticalGradient(
                            listOf(Color(0xFF3B3B3F), Color(0xFF2B2B2F)),
                        ),
                        shape = RoundedCornerShape(
                            topStart = if (compact) 40.dp else 70.dp,
                            topEnd = if (compact) 40.dp else 70.dp,
                        ),
                    )
                    .then(if (scoped) Modifier else Modifier.navigationBarsPadding())
                    .padding(top = bottomTopPadding, bottom = bottomBottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MicGlyph(
                    color = colors.accent,
                    modifier = Modifier.size(micSize),
                )
                Spacer(Modifier.height(if (compact) 2.dp else 8.dp))
                Text(
                    text = if (cancelling) "手指在上方" else "松开 结束",
                    color = if (cancelling) Color(0xFF9A9AA2) else Color.White,
                    fontSize = bottomTitleSize,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(bottomSpacing))
                Text(
                    text = if (cancelling) "滑回来继续说" else "松手后文字进入电脑输入框",
                    color = Color(0xFF9A9AA2),
                    fontSize = bottomHintSize,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun formatElapsed(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return "%02d:%02d".format(safe / 60, safe % 60)
}
