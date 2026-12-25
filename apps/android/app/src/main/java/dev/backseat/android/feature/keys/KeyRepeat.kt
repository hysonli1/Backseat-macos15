package dev.backseat.android.feature.keys

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 退格键的「按住连续删除」手势：按下立即触发一次，按住 400ms 后每 80ms 触发一次，
 * 松手 / 系统取消 / 按钮禁用 / 离开界面时立刻停止。与 iOS BackspaceKey 的节奏一致。
 *
 * 只负责手势与节奏；真正发 `backspace` 和震动由 [onPress] / [onRepeat] 完成。
 */
@Composable
fun Modifier.repeatableKeyPress(
    enabled: Boolean,
    onPress: () -> Unit,
    onRepeat: () -> Unit = onPress,
    initialDelayMs: Long = 400L,
    intervalMs: Long = 80L,
): Modifier {
    val currentOnPress by rememberUpdatedState(onPress)
    val currentOnRepeat by rememberUpdatedState(onRepeat)
    var pressed by remember { mutableStateOf(false) }

    LaunchedEffect(pressed, enabled) {
        if (!pressed || !enabled) return@LaunchedEffect
        delay(initialDelayMs)
        while (isActive) {
            currentOnRepeat()
            delay(intervalMs)
        }
    }

    return this.then(
        Modifier.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                pressed = true
                currentOnPress()
                try {
                    waitForUpOrCancellation()
                } finally {
                    pressed = false
                }
            }
        },
    )
}
