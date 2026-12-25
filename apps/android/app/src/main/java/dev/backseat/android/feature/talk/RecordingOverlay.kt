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
 */
@Composable
internal fun RecordingOverlay(
    gesture: TalkGestureState,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = gesture.pressed,
        enter = fadeIn(tween(80)),
        exit = fadeOut(tween(160)),
        modifier = modifier.fillMaxSize(),
    ) {
        RecordingOverlayContent(gesture)
    }
}

@Composable
private fun RecordingOverlayContent(gesture: TalkGestureState) {
    val colors = MaterialTheme.backseatColors
    val cancelling = gesture.cancelArmed
    val elapsed by produceState(initialValue = 0) {
        val startedAt = SystemClock.elapsedRealtime()
        while (true) {
            value = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
            delay(200)
        }
    }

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
        targetValue = if (cancelling) 92.dp else 76.dp,
        animationSpec = tween(180),
        label = "recording-cancel-size",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.82f))
            .clearAndSetSemantics {},
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))

            Column(
                modifier = Modifier
                    .width(230.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(cardColor)
                    .padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VoiceWaveform(
                    color = Color.White,
                    modifier = Modifier.size(width = 64.dp, height = 48.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = formatElapsed(elapsed),
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = if (cancelling) "松开手指，取消并删掉这一轮的字" else "正在听，文字会进入电脑输入框",
                color = Color(0xFFC9C9CF),
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )

            Spacer(Modifier.weight(1f))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(bottom = 40.dp),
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
                        strokeWidth = 3.dp,
                    )
                    XGlyph(
                        color = if (cancelling) Color.White else Color(0xFFC9C9CF),
                        modifier = Modifier.size(if (cancelling) 34.dp else 28.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (cancelling) "松开 取消" else "上滑到这里取消",
                    color = if (cancelling) Color(0xFFFF8A80) else Color(0xFFD6D6DB),
                    fontSize = 14.sp,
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
                        shape = RoundedCornerShape(topStart = 70.dp, topEnd = 70.dp),
                    )
                    .navigationBarsPadding()
                    .padding(top = 10.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MicGlyph(
                    color = colors.accent,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (cancelling) "手指在上方" else "松开 结束",
                    color = if (cancelling) Color(0xFF9A9AA2) else Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (cancelling) "滑回来继续说" else "文字进电脑输入框，点 ↑ 才发送",
                    color = Color(0xFF9A9AA2),
                    fontSize = 13.sp,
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
