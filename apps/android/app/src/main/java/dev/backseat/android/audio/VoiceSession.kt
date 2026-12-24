package dev.backseat.android.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.backseat.android.data.ApiException
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.MicResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 一次录音的实时诊断数据（麦克风测试页/调试 UI 用，不影响原有上传协议）。
 *
 * @property level 最近一个 64ms 分片的归一化 RMS 电平，0..1（-60 dBFS → 0，0 dBFS → 1）
 * @property peakLevel 本次录音开始以来的最高 [level]
 * @property chunksSent 已成功发到 Mac 的分片数
 * @property bytesSent 已成功发出的 PCM 字节数
 * @property active 采集读循环是否仍在运行（正常停止、网络失败或读失败后变 false）
 * @property chunkError 分片发送失败的描述；没有网络错误时为 null
 * @property readError AudioRecord 读取出错的描述；没有音频错误时为 null
 */
data class VoiceSessionStats(
    val level: Float = 0f,
    val peakLevel: Float = 0f,
    val chunksSent: Int = 0,
    val bytesSent: Long = 0L,
    val active: Boolean = false,
    val chunkError: String? = null,
    val readError: String? = null,
)

/**
 * 负责从 Android 麦克风采集 16kHz / mono / PCM16，并按 seq 发到 Mac。
 * /api/mic/start 和 /api/mic/end 由 ViewModel 管理，因为这个类只负责一段录音。
 *
 * 向后兼容的新增能力：
 * - [stats]：实时电平、已发送分片/字节数、采集与网络错误（[StateFlow]，主线程/任意线程均可收集）；
 * - [stopDetailed]：和 [stop] 一样结束并调用 /api/mic/end，但返回完整 [MicResult]（engine / text / target）；
 * - [cancelRound]：立即停止麦克风并通知 Mac 丢弃这一轮（cancel=true）。
 *
 * 原有签名 [startRecording]、[stop]、[abort] 与采样率/分片大小保持不变。
 */
class VoiceSession(
    private val api: BackseatApi,
    private val host: String,
    private val port: Int,
    private val token: String,
    private val id: String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var record: AudioRecord? = null
    private var readJob: Job? = null
    private var sequence = 0

    @Volatile
    private var running = false

    private val _stats = MutableStateFlow(VoiceSessionStats())

    /** 实时采集/发送诊断；每次 [startRecording] 会重置。 */
    val stats: StateFlow<VoiceSessionStats> = _stats.asStateFlow()

    @SuppressLint("MissingPermission")
    suspend fun startRecording() = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) throw ApiException("手机不支持 16kHz 单声道录音")

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBuffer, CHUNK_BYTES * 2),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw ApiException("麦克风初始化失败")
        }

        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            recorder.release()
            throw ApiException("麦克风没有启动")
        }

        record = recorder
        running = true
        sequence = 0
        _stats.value = VoiceSessionStats(active = true)

        readJob = scope.launch {
            val buffer = ByteArray(CHUNK_BYTES)
            try {
                while (running && isActive) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count > 0) {
                        val level = pcm16NormalizedLevel(buffer, count)
                        _stats.update { it.copy(level = level, peakLevel = max(it.peakLevel, level)) }
                        val seq = sequence++
                        try {
                            api.sendMicChunk(host, port, token, id, seq, buffer.copyOf(count))
                            _stats.update { it.copy(chunksSent = it.chunksSent + 1, bytesSent = it.bytesSent + count) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // 网络断了一次就停止采集；/api/mic/end 仍然会上报最后收到的 seq。
                            _stats.update {
                                it.copy(chunkError = e.message?.takeIf { msg -> msg.isNotBlank() } ?: "分片发送失败")
                            }
                            break
                        }
                    } else if (count < 0) {
                        // stop()/abort() 主动停止时 read() 也会返回负值；只有仍在采集时才算音频错误。
                        if (running) {
                            _stats.update { it.copy(readError = "AudioRecord 读取失败（code=$count）") }
                        }
                        break
                    }
                }
            } finally {
                running = false
                _stats.update { it.copy(active = false, level = 0f) }
            }
        }
    }

    /// 停止采集并发送 /api/mic/end。返回 apple 模式下识别出的文字；ime 模式一般为空串。
    suspend fun stop(): String? = stopDetailed()?.text

    /**
     * 与 [stop] 完全相同的收尾流程（停止采集 → 等读循环结束 → /api/mic/end cancel=false），
     * 但返回 Mac 的完整结果（engine / text / target）。结束后本实例的 scope 会被取消。
     */
    suspend fun stopDetailed(): MicResult? = withContext(Dispatchers.IO) {
        running = false
        val recorder = record
        record = null
        if (recorder != null) {
            try {
                recorder.stop()
            } catch (_: IllegalStateException) {
                // 已经停止
            }
        }
        try {
            readJob?.join()
        } finally {
            recorder?.release()
            readJob = null
        }
        val lastSeq = sequence - 1
        try {
            api.endMic(host, port, token, id, lastSeq, submit = false, cancel = false)
        } finally {
            _stats.update { it.copy(level = 0f, active = false) }
            scope.cancel()
        }
    }

    /**
     * 取消这一轮：立即取消读循环、停止并释放麦克风，然后尽力通知 Mac 丢弃这一轮
     * （/api/mic/end cancel=true，lastSeq 用已经递增到的最后序号）。
     *
     * 和 [stop] 不同，这里不等待进行中的分片请求（最多等 250ms 让读循环退出），
     * 所以网络慢时取消也能很快返回。
     *
     * @return true 表示 Mac 已收到取消请求；false 表示通知失败（网络错误等）。
     */
    suspend fun cancelRound(): Boolean = withContext(Dispatchers.IO) {
        running = false
        val recorder = record
        record = null
        val job = readJob
        readJob = null
        job?.cancel()
        if (recorder != null) {
            try {
                recorder.stop()
            } catch (_: Exception) {
                // 已经停止
            }
            // 先让阻塞中的 read() 退出，再 release()，尽量避免边读边释放。
            withTimeoutOrNull(250) { job?.join() }
            try {
                recorder.release()
            } catch (_: Exception) {
            }
        } else {
            withTimeoutOrNull(250) { job?.join() }
        }
        val lastSeq = sequence - 1
        val notified = try {
            api.endMic(host, port, token, id, lastSeq, submit = false, cancel = true)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } finally {
            _stats.update { it.copy(level = 0f, active = false) }
            scope.cancel()
        }
        notified
    }

    /// 取消时尽量通知 Mac 丢弃这一轮；不等待识别结果。
    fun abort() {
        running = false
        val recorder = record
        record = null
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        readJob?.cancel()
        _stats.update { it.copy(level = 0f, active = false) }
        scope.cancel()
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_BYTES = 2_048 // 64 ms
    }
}

/**
 * 把一段 PCM16 little-endian 单声道数据换算成 0..1 的归一化 RMS 电平：
 * -60 dBFS → 0，0 dBFS → 1；静音或不足一个采样时返回 0。
 *
 * 只用于本地显示/诊断，不改变发往 Mac 的 PCM 数据。
 */
internal fun pcm16NormalizedLevel(buffer: ByteArray, count: Int): Float {
    val samples = count / 2
    if (samples <= 0) return 0f
    var sum = 0.0
    var i = 0
    while (i + 1 < count) {
        val low = buffer[i].toInt() and 0xFF
        val high = buffer[i + 1].toInt()
        val sample = ((high shl 8) or low).toShort().toInt()
        sum += sample.toDouble() * sample.toDouble()
        i += 2
    }
    val rms = sqrt(sum / samples)
    if (rms <= 1.0) return 0f
    val db = 20.0 * kotlin.math.log10(rms / 32768.0)
    return ((db + 60.0) / 60.0).coerceIn(0.0, 1.0).toFloat()
}
