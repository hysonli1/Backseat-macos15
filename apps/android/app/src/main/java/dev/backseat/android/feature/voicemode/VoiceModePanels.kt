package dev.backseat.android.feature.voicemode

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.feature.talk.TalkGestureState
import dev.backseat.android.ui.theme.backseatColors
import kotlin.math.roundToInt

/**
 * 大按钮上方那 1/3 的内容区：
 * - 手指按住时 → 上滑取消区（实时进度 / 取消确认）；
 * - 松手后还在发送 → 发送中卡片；
 * - recording 由外部触发（手指不在按钮上）→ 录音中卡片；
 * - 其余 → 最近一次反馈（已发送文字 / 错误 / 已取消 / 使用提示）。
 *
 * 只读 [gesture] 的状态，不改它；真正的开始 / 结束回调都在 [VoiceModeScreen] 的按钮上。
 */
@Composable
internal fun VoiceInfoPanel(
    gesture: TalkGestureState,
    finishing: Boolean,
    externalRecording: Boolean,
    connected: Boolean,
    hasMicPermission: Boolean,
    status: String,
    lastText: String?,
    error: String?,
    macText: String? = "",
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        when {
            gesture.pressed -> VoiceCancelZoneVisual(
                armed = gesture.cancelArmed,
                progress = gesture.cancelProgress,
                modifier = Modifier.fillMaxSize(),
            )

            finishing || externalRecording -> VoiceBusyPanel(
                externalRecording = externalRecording,
                status = status,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )

            else -> VoiceInputPreviewCard(
                macText = macText,
                connected = connected,
                hasMicPermission = hasMicPermission,
                error = error,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/**
 * 语音模式顶部的「电脑输入框」预览卡（对齐 iOS `VoiceModeView.preview`）：
 * 读得到就显示 Mac 输入框（太长只留最后几行，实际实现给最多 5 行并省略）；
 * 读不到（终端等）显示「这个应用读不出输入框里的字，请看电脑」；空输入框显示「空的」。
 *
 * [macText] 为 null 表示当前 App 读不出输入框，空串表示读到了但输入框为空。
 */
@Composable
internal fun VoiceInputPreviewCard(
    macText: String?,
    connected: Boolean,
    hasMicPermission: Boolean,
    error: String?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Text(
                text = "电脑输入框",
                color = colors.text3,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            val body = when {
                !connected -> "正在连接 Mac…"
                !hasMicPermission -> "还没有麦克风权限，点下方按钮授权后就可以说话"
                macText == null -> "这个应用读不出输入框里的字，请看电脑"
                macText.isEmpty() -> "空的"
                else -> macText
            }
            val bodyColor = when {
                !connected || !hasMicPermission || macText.isNullOrEmpty() -> colors.text2
                else -> colors.text
            }
            Text(
                text = body,
                color = bodyColor,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = error,
                    color = colors.dangerText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 上滑取消区（纯视觉，可预览）。
 *
 * [progress] 来自 `TalkGestureState.cancelProgress`（0..1）；到 1 或 [armed] 为 true 时
 * 整块变成危险色并显示「松开 取消」。未进入取消区时画虚线圆角框 + 进度条 + 百分比，
 * 让「还要上滑多少」一眼可见。
 */
@Composable
internal fun VoiceCancelZoneVisual(
    armed: Boolean,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val shape = RoundedCornerShape(24.dp)
    val clamped = progress.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .clip(shape)
            .background(if (armed) colors.dangerBg else colors.card)
            .then(
                if (armed) {
                    Modifier.border(1.5.dp, colors.dangerText.copy(alpha = 0.45f), shape)
                } else {
                    Modifier.dashedBorder(
                        color = colors.raisedLine,
                        strokeWidth = 1.5.dp,
                        radius = 24.dp,
                    )
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(if (armed) 56.dp else 48.dp)
                    .clip(CircleShape)
                    .background(if (armed) colors.dangerText else colors.raised),
                contentAlignment = Alignment.Center,
            ) {
                XGlyph(
                    color = if (armed) Color.White else colors.textSoft,
                    modifier = Modifier.size(if (armed) 22.dp else 19.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (armed) "松开 取消" else "上滑到这里取消",
                color = if (armed) colors.dangerText else colors.textSoft,
                fontSize = if (armed) 20.sp else 16.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (armed) "滑回按钮可以继续说话" else "已上滑 ${(clamped * 100).roundToInt()}%",
                color = if (armed) colors.text2 else colors.text3,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { clamped },
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = if (armed) colors.dangerText else colors.accent,
                trackColor = if (armed) Color.White.copy(alpha = 0.35f) else colors.raised,
            )
        }
    }
}

/** 松手后的「正在发送…」或外部开始录音时的「正在说话…」卡片。 */
@Composable
private fun VoiceBusyPanel(
    externalRecording: Boolean,
    status: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    VoiceFeedbackCard(containerColor = colors.card, modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (externalRecording) {
                    VoiceWaveform(
                        color = colors.accent,
                        modifier = Modifier.size(width = 56.dp, height = 36.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (status.contains("开麦")) "正在开麦…" else "正在录音",
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "点击下方大按钮结束并发送",
                        color = colors.text2,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(30.dp),
                        color = colors.accent,
                        strokeWidth = 3.dp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "正在发送…",
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "正在把这一轮语音交给 Mac",
                        color = colors.text2,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** 待机 / 反馈面板：错误 > 最近识别文字 > 已发送 / 已取消 / 其他状态 > 使用提示。 */
@Composable
private fun VoiceFeedbackPanel(
    connected: Boolean,
    hasMicPermission: Boolean,
    status: String,
    lastText: String?,
    error: String?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val trimmedError = error?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedText = lastText?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedStatus = status.trim()

    when {
        trimmedError != null -> VoiceFeedbackCard(
            containerColor = colors.dangerBg,
            borderColor = colors.dangerText.copy(alpha = 0.35f),
            modifier = modifier,
        ) {
            FeedbackMessage(
                icon = { AlertBadge() },
                title = "出错了",
                detail = trimmedError,
                titleColor = colors.dangerText,
                detailColor = colors.dangerText,
            )
        }

        trimmedText != null -> SentCard(text = trimmedText, modifier = modifier)

        trimmedStatus == "已发送" -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            FeedbackMessage(
                icon = { CheckBadge() },
                title = "已发送",
                detail = "文字已进入电脑输入框",
                titleColor = colors.text,
                detailColor = colors.text2,
            )
        }

        trimmedStatus == "已取消" -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            FeedbackMessage(
                icon = { CancelBadge() },
                title = "已取消",
                detail = "这一轮没有发送到 Mac",
                titleColor = colors.text,
                detailColor = colors.text2,
            )
        }

        trimmedStatus.isNotEmpty() -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = trimmedStatus,
                    color = colors.textSoft,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }

        else -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            IdleHint(connected = connected, hasMicPermission = hasMicPermission)
        }
    }
}

/** 「已发送」卡片：顶部勾 + 标题，下面是可滚动的识别文字（字多时只在这个框里滚动）。 */
@Composable
private fun SentCard(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    VoiceFeedbackCard(containerColor = colors.card, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckBadge()
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "已发送",
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "文字已进入电脑输入框",
                        color = colors.text3,
                        fontSize = 12.sp,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.sunken),
            ) {
                Text(
                    text = text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.text,
                )
            }
        }
    }
}

/** 待机提示：未授权 / 未连接时给出原因，其余情况给出简短操作说明。 */
@Composable
private fun IdleHint(
    connected: Boolean,
    hasMicPermission: Boolean,
) {
    val colors = MaterialTheme.backseatColors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                !hasMicPermission -> {
                    Text(
                        text = "需要麦克风权限",
                        color = colors.textSoft,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "点击下方大按钮授权",
                        color = colors.text3,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                !connected -> {
                    Text(
                        text = "未连接 Mac",
                        color = colors.textSoft,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "请确认 Mac 端 Backseat 正在运行，且手机与 Mac 在同一 Wi-Fi",
                        color = colors.text3,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                else -> {
                    Text(
                        text = "准备就绪",
                        color = colors.text3,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 2.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "按住下方按钮说话，松手后文字会进入 Mac 输入框；说话时上滑可取消这一轮。",
                        color = colors.textSoft,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** 居中的图标 + 标题 + 详情（错误 / 已发送 / 已取消的通用排版）。 */
@Composable
private fun FeedbackMessage(
    icon: @Composable () -> Unit,
    title: String,
    detail: String,
    titleColor: Color,
    detailColor: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = titleColor,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = detail,
                color = detailColor,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** iOS 风格 24dp 大圆角卡片容器。 */
@Composable
private fun VoiceFeedbackCard(
    containerColor: Color,
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .then(if (borderColor != null) Modifier.border(1.5.dp, borderColor, shape) else Modifier),
        content = content,
    )
}
