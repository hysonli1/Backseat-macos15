package dev.backseat.android.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.rememberAppSettings
import dev.backseat.android.feature.keys.KeyKind
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/** Backseat 统一交互反馈语义。 */
enum class FeedbackCue {
    /** 普通按键、空格、方向键、退格、面板切换。 */
    KEY_TAP,

    /** 长按连发触发时的轻短音。 */
    KEY_REPEAT,

    /** 确认类操作：回车、⌘⏎、发送。 */
    CONFIRM,

    /** 撤回、清空、上滑进入取消区。 */
    UNDO_CANCEL,

    /** 轻微提示：二段确认首次轻点、从取消区滑回。 */
    LIGHT_TICK,

    /** 开始按住说话（仅震动，不播放提示音以免被麦克风录入）。 */
    VOICE_START,
}

/** 纯 JVM 合成短促、不刺耳的键盘触觉音效波形，并封装为 PCM16 单声道 WAV。 */
internal object KeySoundSynth {
    const val SAMPLE_RATE = 44_100
    internal const val TAP_DURATION_MS = 14
    internal const val CONFIRM_DURATION_MS = 24
    internal const val CANCEL_DURATION_MS = 22

    internal fun expectedWavSize(durationMs: Int, sampleRate: Int = SAMPLE_RATE): Int =
        44 + ((sampleRate * durationMs) / 1000) * 2

    fun synthesizeTap(): ShortArray = render(durationMs = TAP_DURATION_MS) { t, dur ->
        val progress = t / dur
        val env = attackRelease(progress, attackEnd = 0.06) * exp(-t * 210.0)
        val wave = 0.72 * sin(2.0 * PI * 1250.0 * t) + 0.28 * sin(2.0 * PI * 2400.0 * t)
        wave * env * 0.42
    }

    fun synthesizeConfirm(): ShortArray = render(durationMs = CONFIRM_DURATION_MS) { t, dur ->
        val progress = t / dur
        val env = attackRelease(progress, attackEnd = 0.05) * exp(-t * 120.0)
        val wave = 0.70 * sin(2.0 * PI * 920.0 * t) + 0.30 * sin(2.0 * PI * 1840.0 * t)
        wave * env * 0.50
    }

    fun synthesizeUndoCancel(): ShortArray = render(durationMs = CANCEL_DURATION_MS) { t, dur ->
        val progress = t / dur
        val env = attackRelease(progress, attackEnd = 0.06) * exp(-t * 135.0)
        // 频率由 520Hz 平滑滑落至 410Hz（瞬时相位积分）。
        val phase = 2.0 * PI * (520.0 * t - 55.0 * (t * t / dur))
        sin(phase) * env * 0.46
    }

    fun buildWav(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataSize = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM fmt chunk size
        buf.putShort(1) // AudioFormat PCM
        buf.putShort(1) // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2) // byteRate = sampleRate * channels * bytesPerSample
        buf.putShort(2) // blockAlign
        buf.putShort(16) // bitsPerSample
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (sample in samples) {
            buf.putShort(sample)
        }
        return buf.array()
    }

    private inline fun render(durationMs: Int, generator: (t: Double, dur: Double) -> Double): ShortArray {
        val total = (SAMPLE_RATE * durationMs) / 1000
        val dur = durationMs / 1000.0
        val out = ShortArray(total)
        for (i in 0 until total) {
            val t = i.toDouble() / SAMPLE_RATE
            val v = generator(t, dur).coerceIn(-1.0, 1.0)
            out[i] = (v * Short.MAX_VALUE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun attackRelease(progress: Double, attackEnd: Double): Double {
        if (progress < attackEnd) {
            return 0.5 * (1.0 - cos(PI * (progress / attackEnd)))
        }
        if (progress > 0.85) {
            val tail = ((progress - 0.85) / 0.15).coerceIn(0.0, 1.0)
            return 0.5 * (1.0 + cos(PI * tail))
        }
        return 1.0
    }
}

/** 按键提示音限频器：避免快速连点/长按连发刺耳。 */
internal object KeySoundThrottle {
    enum class Decision { SKIP, SOFT, NORMAL }

    fun decide(nowMs: Long, lastPlayMs: Long, cue: FeedbackCue): Decision = when (cue) {
        FeedbackCue.VOICE_START -> Decision.SKIP
        FeedbackCue.LIGHT_TICK -> Decision.SOFT
        FeedbackCue.KEY_REPEAT -> if (lastPlayMs > 0L && nowMs - lastPlayMs < 50L) {
            Decision.SKIP
        } else {
            Decision.SOFT
        }
        FeedbackCue.KEY_TAP -> when {
            lastPlayMs > 0L && nowMs - lastPlayMs < 50L -> Decision.SKIP
            lastPlayMs > 0L && nowMs - lastPlayMs < 130L -> Decision.SOFT
            else -> Decision.NORMAL
        }
        FeedbackCue.CONFIRM, FeedbackCue.UNDO_CANCEL -> Decision.NORMAL
    }
}

/**
 * 进程级按键提示音播放器（SoundPool + 内存生成的短 WAV）。
 *
 * 使用 `USAGE_ASSISTANCE_SONIFICATION`，不抢占音频焦点、不影响背景视频/音乐播放，
 * 也不受系统 `sound_effects_enabled=0` 影响。
 */
class KeySoundPlayer private constructor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preloadStarted = AtomicBoolean(false)
    private val loadedIds = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var soundPool: SoundPool? = null
    @Volatile
    private var tapId = 0
    @Volatile
    private var confirmId = 0
    @Volatile
    private var cancelId = 0
    @Volatile
    private var lastPlayMs = 0L

    val hasVibrator: Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager != null && manager.vibratorIds.isNotEmpty() && manager.defaultVibrator.hasVibrator()
        } else {
            @Suppress("DEPRECATION")
            val vibrator = appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vibrator?.hasVibrator() == true
        }
    }.getOrDefault(false)

    fun preload() {
        if (!preloadStarted.compareAndSet(false, true)) return
        ioScope.launch {
            runCatching {
                val pool = SoundPool.Builder()
                    .setMaxStreams(4)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .build()
                pool.setOnLoadCompleteListener { _, sampleId, status ->
                    if (status == 0) loadedIds += sampleId
                }
                val dir = File(appContext.cacheDir, "backseat_sfx").apply { mkdirs() }
                val tapFile = ensureWav(dir, "key_tap_v1.wav", KeySoundSynth.TAP_DURATION_MS) {
                    KeySoundSynth.synthesizeTap()
                }
                val confirmFile = ensureWav(dir, "key_confirm_v1.wav", KeySoundSynth.CONFIRM_DURATION_MS) {
                    KeySoundSynth.synthesizeConfirm()
                }
                val cancelFile = ensureWav(dir, "key_cancel_v1.wav", KeySoundSynth.CANCEL_DURATION_MS) {
                    KeySoundSynth.synthesizeUndoCancel()
                }
                tapId = pool.load(tapFile.absolutePath, 1)
                confirmId = pool.load(confirmFile.absolutePath, 1)
                cancelId = pool.load(cancelFile.absolutePath, 1)
                soundPool = pool
            }.onFailure {
                preloadStarted.set(false)
            }
        }
    }

    fun play(cue: FeedbackCue) {
        if (cue == FeedbackCue.VOICE_START) return
        val now = SystemClock.elapsedRealtime()
        val decision = KeySoundThrottle.decide(now, lastPlayMs, cue)
        if (decision == KeySoundThrottle.Decision.SKIP) return
        if (!preloadStarted.get()) preload()
        val pool = soundPool ?: return
        val sampleId = when (cue) {
            FeedbackCue.CONFIRM -> confirmId
            FeedbackCue.UNDO_CANCEL -> cancelId
            FeedbackCue.KEY_TAP, FeedbackCue.KEY_REPEAT, FeedbackCue.LIGHT_TICK -> tapId
            FeedbackCue.VOICE_START -> 0
        }
        if (sampleId == 0 || !loadedIds.contains(sampleId)) return
        val volume = if (decision == KeySoundThrottle.Decision.SOFT) 0.48f else 0.85f
        runCatching {
            val streamId = pool.play(sampleId, volume, volume, 1, 0, 1f)
            if (streamId != 0) {
                lastPlayMs = now
            }
        }
    }

    private fun ensureWav(dir: File, name: String, durationMs: Int, synth: () -> ShortArray): File {
        val file = File(dir, name)
        val expectedSize = KeySoundSynth.expectedWavSize(durationMs).toLong()
        if (file.exists() && file.length() == expectedSize) {
            return file
        }
        val wav = KeySoundSynth.buildWav(synth())
        file.writeBytes(wav)
        return file
    }

    companion object {
        @Volatile
        private var instance: KeySoundPlayer? = null

        fun get(context: Context): KeySoundPlayer =
            instance ?: synchronized(this) {
                instance ?: KeySoundPlayer(context).also { instance = it }
            }
    }
}

/** 统一触觉 + 音效反馈入口：同时尊重 [AppSettings.hapticEnabled] 与 [AppSettings.soundFeedbackMode]。 */
class BackseatFeedback(
    private val haptic: HapticFeedback,
    private val soundPlayer: KeySoundPlayer,
    private val appSettings: AppSettings,
) {
    fun perform(cue: FeedbackCue) {
        val cfg = appSettings.snapshot()
        if (cfg.hapticEnabled) {
            val hapticType = when (cue) {
                FeedbackCue.LIGHT_TICK, FeedbackCue.KEY_REPEAT -> HapticFeedbackType.TextHandleMove
                FeedbackCue.KEY_TAP, FeedbackCue.CONFIRM, FeedbackCue.UNDO_CANCEL, FeedbackCue.VOICE_START ->
                    HapticFeedbackType.LongPress
            }
            haptic.performHapticFeedback(hapticType)
        }
        if (cue != FeedbackCue.VOICE_START && cfg.soundFeedbackMode.isActive(soundPlayer.hasVibrator)) {
            soundPlayer.play(cue)
        }
    }

    fun performForKey(kind: KeyKind) {
        val cue = when (kind) {
            KeyKind.ENTER, KeyKind.CMD_ENTER -> FeedbackCue.CONFIRM
            else -> FeedbackCue.KEY_TAP
        }
        perform(cue)
    }
}

@Composable
fun rememberBackseatFeedback(): BackseatFeedback {
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val appSettings = rememberAppSettings(context)
    val soundPlayer = remember(context.applicationContext) {
        KeySoundPlayer.get(context).also { it.preload() }
    }
    return remember(haptic, soundPlayer, appSettings) {
        BackseatFeedback(haptic, soundPlayer, appSettings)
    }
}
