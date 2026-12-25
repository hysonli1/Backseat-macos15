package dev.backseat.android.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import dev.backseat.android.data.ApiException
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.MicResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt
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
 * @property capturedBytes 本轮从 AudioRecord 读到的总 PCM 字节数
 * @property droppedBytes 因发送队列满而丢弃的 PCM 字节数
 * @property maxQueuedChunks 采集期间队列达到的最大积压分片数
 * @property coalescedBatches 发送端因积压而合并发送的批次次数
 * @property recordingMs 本轮实际采集时长（毫秒）
 */
data class VoiceSessionStats(
    val level: Float = 0f,
    val peakLevel: Float = 0f,
    val chunksSent: Int = 0,
    val bytesSent: Long = 0L,
    val active: Boolean = false,
    val chunkError: String? = null,
    val readError: String? = null,
    val capturedBytes: Long = 0L,
    val droppedBytes: Long = 0L,
    val maxQueuedChunks: Int = 0,
    val coalescedBatches: Int = 0,
    val recordingMs: Long = 0L,
)

/**
 * 录音期间持有低延迟 Wi-Fi 锁，尽量避免平板/手机进入 DTIM 省电周期放大上行耗时。
 */
class VoiceWifiLock(context: Context) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var wifiLock: WifiManager.WifiLock? = null

    fun acquire() {
        synchronized(lock) {
            runCatching {
                if (wifiLock == null) {
                    val manager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        @Suppress("DEPRECATION")
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = manager.createWifiLock(mode, "backseat:voice").apply {
                        setReferenceCounted(false)
                    }
                }
                wifiLock?.let { if (!it.isHeld) it.acquire() }
            }
        }
    }

    fun release() {
        synchronized(lock) {
            runCatching {
                wifiLock?.let { if (it.isHeld) it.release() }
            }
        }
    }
}

/**
 * 纯 JVM 音频上传队列：将采集读循环与网络发送解耦，并在网络抖动积压时合并多个 PCM 分片为单次请求。
 */
internal class MicUploadPipeline(
    private val sendChunk: suspend (seq: Int, pcm: ByteArray) -> Unit,
    private val maxQueuedChunks: Int = 256,
    private val maxBatchBytes: Int = 32_768,
) {
    private val channel = Channel<ByteArray>(capacity = maxQueuedChunks)
    private val queuedChunks = AtomicInteger(0)
    private val maxQueuedChunksSeen = AtomicInteger(0)
    private val nextSeq = AtomicInteger(0)
    private val chunksSentCount = AtomicInteger(0)
    private val coalescedBatchesCount = AtomicInteger(0)
    private val capturedBytesCount = AtomicLong(0L)
    private val bytesSentCount = AtomicLong(0L)
    private val droppedBytesCount = AtomicLong(0L)
    @Volatile
    private var uploadJob: Job? = null

    val capturedBytes: Long get() = capturedBytesCount.get()
    val droppedBytes: Long get() = droppedBytesCount.get()
    val maxQueuedSeen: Int get() = maxQueuedChunksSeen.get()
    val chunksSent: Int get() = chunksSentCount.get()
    val bytesSent: Long get() = bytesSentCount.get()
    val coalescedBatches: Int get() = coalescedBatchesCount.get()

    fun enqueue(chunk: ByteArray): Boolean {
        capturedBytesCount.addAndGet(chunk.size.toLong())
        val result = channel.trySend(chunk)
        return if (result.isSuccess) {
            val depth = queuedChunks.incrementAndGet()
            while (true) {
                val prev = maxQueuedChunksSeen.get()
                if (depth <= prev || maxQueuedChunksSeen.compareAndSet(prev, depth)) break
            }
            true
        } else {
            droppedBytesCount.addAndGet(chunk.size.toLong())
            false
        }
    }

    fun start(
        scope: CoroutineScope,
        onSent: (chunksSent: Int, bytesSent: Long, coalescedBatches: Int) -> Unit,
        onError: (String) -> Unit,
    ) {
        uploadJob = scope.launch(Dispatchers.IO) {
            var carry: ByteArray? = null
            while (true) {
                val first = if (carry != null) {
                    val c = carry
                    carry = null
                    c
                } else {
                    val received = channel.receiveCatching().getOrNull() ?: break
                    queuedChunks.decrementAndGet()
                    received
                }
                var totalBytes = first.size
                var merged: ByteArrayOutputStream? = null
                var count = 1
                while (true) {
                    val next = channel.tryReceive().getOrNull() ?: break
                    queuedChunks.decrementAndGet()
                    if (totalBytes + next.size > maxBatchBytes) {
                        carry = next
                        break
                    }
                    if (merged == null) {
                        merged = ByteArrayOutputStream(maxOf(maxBatchBytes, totalBytes + next.size)).apply {
                            write(first)
                        }
                    }
                    merged.write(next)
                    totalBytes += next.size
                    count++
                }
                val payload = merged?.toByteArray() ?: first
                if (count > 1) {
                    coalescedBatchesCount.incrementAndGet()
                }
                val seq = nextSeq.getAndIncrement()
                try {
                    sendChunk(seq, payload)
                    val sent = chunksSentCount.incrementAndGet()
                    val sentBytes = bytesSentCount.addAndGet(payload.size.toLong())
                    onSent(sent, sentBytes, coalescedBatchesCount.get())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e.message?.takeIf { msg -> msg.isNotBlank() } ?: "分片发送失败")
                    break
                }
            }
        }
    }

    fun finishInput() {
        channel.close()
    }

    suspend fun awaitDrain(timeoutMs: Long = 5_000L) {
        val job = uploadJob ?: return
        if (withTimeoutOrNull(timeoutMs) { job.join() } == null) {
            job.cancel()
        }
    }

    fun cancelNow() {
        channel.close()
        uploadJob?.cancel()
    }

    fun lastSeq(): Int = nextSeq.get() - 1
}

/**
 * 评估本轮音频上传完整性：短按 (<800ms) 不提示；丢包或上传占比低于 70% 时返回可读告警文案。
 */
internal fun assessAudioIntegrity(
    recordingMs: Long,
    capturedBytes: Long,
    sentBytes: Long,
    droppedBytes: Long,
): String? {
    if (recordingMs < 800L) return null
    val expectedBytes = (recordingMs * VoiceSession.SAMPLE_RATE * 2L) / 1000L
    if (sentBytes <= 0L) return "未上传到任何音频，可能无法识别"
    val ratio = sentBytes.toDouble() / expectedBytes.coerceAtLeast(1L).toDouble()
    if (droppedBytes > 0L || ratio < 0.70) {
        val lossPct = ((1.0 - ratio.coerceIn(0.0, 1.0)) * 100.0).roundToInt().coerceAtLeast(1)
        return "网络较慢，音频丢失约 ${lossPct}%，可能影响识别"
    }
    return null
}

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
    context: Context? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wifiLock = context?.let { VoiceWifiLock(it) }
    private var record: AudioRecord? = null
    private var readJob: Job? = null
    private var uploadPipeline: MicUploadPipeline? = null
    private var recordingStartMs = 0L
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
            max(minBuffer * 4, SAMPLE_RATE * 2),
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

        wifiLock?.acquire()
        record = recorder
        running = true
        recordingStartMs = SystemClock.elapsedRealtime()
        val pipeline = MicUploadPipeline(
            sendChunk = { seq, pcm -> api.sendMicChunk(host, port, token, id, seq, pcm) },
        )
        uploadPipeline = pipeline
        _stats.value = VoiceSessionStats(active = true)

        pipeline.start(
            scope = scope,
            onSent = { chunksSent, bytesSent, coalescedBatches ->
                _stats.update {
                    it.copy(
                        chunksSent = chunksSent,
                        bytesSent = bytesSent,
                        coalescedBatches = coalescedBatches,
                    )
                }
            },
            onError = { message ->
                _stats.update { it.copy(chunkError = message) }
                running = false
                pipeline.finishInput()
            },
        )

        readJob = scope.launch {
            val buffer = ByteArray(CHUNK_BYTES)
            try {
                while (running && isActive) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count > 0) {
                        val level = pcm16NormalizedLevel(buffer, count)
                        pipeline.enqueue(buffer.copyOf(count))
                        _stats.update {
                            it.copy(
                                level = level,
                                peakLevel = max(it.peakLevel, level),
                                capturedBytes = pipeline.capturedBytes,
                                droppedBytes = pipeline.droppedBytes,
                                maxQueuedChunks = pipeline.maxQueuedSeen,
                            )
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
                pipeline.finishInput()
                val elapsedMs = if (recordingStartMs > 0L) {
                    (SystemClock.elapsedRealtime() - recordingStartMs).coerceAtLeast(0L)
                } else {
                    0L
                }
                _stats.update {
                    it.copy(
                        level = 0f,
                        recordingMs = if (it.recordingMs > 0L) it.recordingMs else elapsedMs,
                    )
                }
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
        val elapsedMs = if (recordingStartMs > 0L) {
            (SystemClock.elapsedRealtime() - recordingStartMs).coerceAtLeast(0L)
        } else {
            0L
        }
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
        val pipeline = uploadPipeline
        pipeline?.finishInput()
        pipeline?.awaitDrain(5_000L)
        val lastSeq = pipeline?.lastSeq() ?: -1
        _stats.update {
            it.copy(
                active = false,
                level = 0f,
                recordingMs = elapsedMs,
                capturedBytes = pipeline?.capturedBytes ?: it.capturedBytes,
                droppedBytes = pipeline?.droppedBytes ?: it.droppedBytes,
                maxQueuedChunks = pipeline?.maxQueuedSeen ?: it.maxQueuedChunks,
                chunksSent = pipeline?.chunksSent ?: it.chunksSent,
                bytesSent = pipeline?.bytesSent ?: it.bytesSent,
                coalescedBatches = pipeline?.coalescedBatches ?: it.coalescedBatches,
            )
        }
        try {
            api.endMic(host, port, token, id, lastSeq, submit = false, cancel = false)
        } finally {
            _stats.update { it.copy(level = 0f, active = false, recordingMs = elapsedMs) }
            wifiLock?.release()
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
        val pipeline = uploadPipeline
        pipeline?.cancelNow()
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
        val lastSeq = pipeline?.lastSeq() ?: -1
        val notified = try {
            api.endMic(host, port, token, id, lastSeq, submit = false, cancel = true)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } finally {
            _stats.update { it.copy(level = 0f, active = false) }
            wifiLock?.release()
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
        uploadPipeline?.cancelNow()
        wifiLock?.release()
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
