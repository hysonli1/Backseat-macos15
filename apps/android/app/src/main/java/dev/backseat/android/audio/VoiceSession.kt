package dev.backseat.android.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.backseat.android.data.ApiException
import dev.backseat.android.data.BackseatApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * 负责从 Android 麦克风采集 16kHz / mono / PCM16，并按 seq 发到 Mac。
 * /api/mic/start 和 /api/mic/end 由 ViewModel 管理，因为这个类只负责一段录音。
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
        readJob = scope.launch {
            val buffer = ByteArray(CHUNK_BYTES)
            try {
                while (running && isActive) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count > 0) {
                        val seq = sequence++
                        try {
                            api.sendMicChunk(host, port, token, id, seq, buffer.copyOf(count))
                        } catch (_: Exception) {
                            // 网络断了一次就停止采集；/api/mic/end 仍然会上报最后收到的 seq。
                            break
                        }
                    } else if (count < 0) {
                        break
                    }
                }
            } finally {
                running = false
            }
        }
    }

    /// 停止采集并发送 /api/mic/end。返回 apple 模式下识别出的文字；ime 模式一般为空串。
    suspend fun stop(): String? = withContext(Dispatchers.IO) {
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
            api.endMic(host, port, token, id, lastSeq, submit = false, cancel = false).text
        } finally {
            scope.cancel()
        }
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
        scope.cancel()
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_BYTES = 2_048 // 64 ms
    }
}
