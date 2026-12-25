package dev.backseat.android.feature.mictest

import android.os.SystemClock
import dev.backseat.android.audio.VoiceSession
import dev.backseat.android.audio.VoiceSessionStats
import dev.backseat.android.audio.assessAudioIntegrity
import dev.backseat.android.data.BackseatApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/** 麦克风测试页的轮次阶段。 */
enum class MicTestPhase {
    /** 还没开始 / 被重置。 */
    Idle,

    /** 正在向 Mac 请求开麦（/api/mic/start），或正在启动手机麦克风。 */
    Starting,

    /** 正在录音并实时发送分片。 */
    Recording,

    /** 已停止录音，正在等 /api/mic/end 返回（apple 模式会等转写，可能需要几秒）。 */
    Stopping,

    /** 正常完成，[MicTestState.lastResult] 有 engine / 文字 / 耗时。 */
    Completed,

    /** 用户取消，内容已尽量通知 Mac 丢弃。 */
    Cancelled,

    /** 出错（开麦失败、麦克风启动失败、结束失败等）。 */
    Failed,
}

/** 最近一轮麦克风测试的结果。 */
data class MicTestResult(
    /** Mac 实际使用的引擎：`ime`（Mac 输入法直接上屏）或 `apple`（内置识别后粘贴）。 */
    val engine: String = "",
    /** apple 模式识别出的文字；ime 模式通常为空串。 */
    val text: String = "",
    /** 本次说话的目标 App（Mac 返回，可能为空）。 */
    val target: String = "",
    /** 整轮耗时：从点「开始测试」到收到结果/失败/取消（毫秒）。 */
    val durationMs: Long = 0L,
    /** 实际录音时长（毫秒）。 */
    val recordingMs: Long = 0L,
    /** 已成功发到 Mac 的分片数。 */
    val chunksSent: Int = 0,
    /** 已成功发到 Mac 的 PCM 字节数。 */
    val bytesSent: Long = 0L,
    /** 是否被取消（取消时 [error] 非空表示取消请求没送到 Mac）。 */
    val cancelled: Boolean = false,
    /** 失败或取消未送达时的错误描述；成功时为 null。 */
    val error: String? = null,
    val finishedAtMillis: Long = System.currentTimeMillis(),
)

/** 麦克风测试页的完整可观察状态。 */
data class MicTestState(
    val phase: MicTestPhase = MicTestPhase.Idle,
    /** 当前/最近一轮的 Mac 引擎（ime / apple），开麦前为空。 */
    val engine: String = "",
    /** 实时输入电平 0..1（归一化 RMS，-60 dBFS → 0，0 dBFS → 1）。 */
    val level: Float = 0f,
    /** 本次录音开始以来的最高电平。 */
    val peakLevel: Float = 0f,
    /** 录音计时（毫秒）：录音中实时增长；结束后保留最近一轮的录音时长。 */
    val elapsedMs: Long = 0L,
    /** 本轮已成功发到 Mac 的分片数。 */
    val chunksSent: Int = 0,
    /** 本轮已成功发到 Mac 的字节数。 */
    val bytesSent: Long = 0L,
    /** 音频读循环是否仍在运行。 */
    val streamActive: Boolean = false,
    /** 分片发送或 AudioRecord 读取的错误描述。 */
    val streamError: String? = null,
    /** 面向用户的状态文案。 */
    val status: String = "点「开始测试」并对着手机说话",
    /** 当前错误（开始新一轮时清空）；最近一次错误也会保存在 [lastResult] 中。 */
    val error: String? = null,
    /** 进行中或最近一轮的会话 id。 */
    val roundId: String? = null,
    /** 最近一轮结果；开始新一轮时保留上一轮结果，直到新一轮结束。 */
    val lastResult: MicTestResult? = null,
) {
    val isBusy: Boolean
        get() = phase == MicTestPhase.Starting || phase == MicTestPhase.Recording || phase == MicTestPhase.Stopping

    /** 当前是否允许开始新一轮（与权限无关，权限由页面判断）。 */
    val canStart: Boolean get() = !isBusy
}

/** Mac 引擎的显示名。 */
fun micTestEngineLabel(engine: String): String = when (engine) {
    "ime" -> "Mac 语音输入法（ime）"
    "apple" -> "Mac 内置识别（apple）"
    "" -> "等待 Mac 选择引擎"
    else -> engine
}

/**
 * 独立麦克风测试控制器：开始/停止/取消一轮测试、实时电平、最近一轮 engine/文字/耗时/错误、清理。
 *
 * 走的正是现有按住说话的上传链路：
 * `POST /api/mic/start`（拿到 engine）→ [VoiceSession.startRecording]（16 kHz / mono / PCM16，64ms 分片）
 * → `POST /api/mic/chunk` → `POST /api/mic/end`（submit=false，不自动回车）。
 *
 * 注意：测试和按住说话一样会真的把声音写进 Mac 当前输入框（ime 直接上屏；apple 粘贴识别文字），
 * 不是静默测试。
 *
 * 线程约定：所有公开方法（[start]/[stop]/[cancel]/[dispose]）应在主线程调用（Compose/ViewModel 默认即是）。
 * 离开页面时必须调用 [dispose]：[MicTestScreen] 已经在 DisposableEffect 里处理。
 *
 * [dispose] 的行为：如果正有一轮在启动/录音/收尾，会请求它取消并等它自己收尾（包括通知 Mac 丢弃这一轮、
 * 释放麦克风），不会在请求发到一半时强行打断协程；看到 `disposed` 后协程会取消内部 scope。
 */
class MicTestController(
    private val api: BackseatApi,
    private val host: String,
    private val port: Int,
    private val token: String,
    private val elapsedClock: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClock: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(MicTestState())

    /** 可观察的页面状态；在 Compose 里用 collectAsStateWithLifecycle() 收集。 */
    val state: StateFlow<MicTestState> = _state.asStateFlow()

    private var round: Round? = null
    private var disposed = false

    private class Round(val id: String) {
        /**
         * 停止信号：true = 取消并通知 Mac 丢弃这一轮；false = 正常结束并等待 Mac 结果。
         * 只会在主线程 complete 一次。
         */
        val stopSignal = CompletableDeferred<Boolean>()

        /** /api/mic/start 是否已经成功返回（Mac 上已经开了这一轮）。 */
        var macOpen = false

        /** 是否已经发出过 /api/mic/end（任何 kind）。同一个 id 绝不发第二次，避免 apple 模式重复粘贴。 */
        var endDispatched = false
    }

    private class MicTestFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

    /**
     * 开始一轮测试。正在启动/录音/收尾时重复调用会被忽略（不会出现两轮并发）。
     * 不会清掉 [MicTestState.lastResult]：上一轮结果一直显示到新一轮结束。
     */
    fun start() {
        if (disposed || round != null) return
        val r = Round(UUID.randomUUID().toString())
        round = r
        _state.update {
            it.copy(
                phase = MicTestPhase.Starting,
                engine = "",
                level = 0f,
                peakLevel = 0f,
                elapsedMs = 0L,
                chunksSent = 0,
                bytesSent = 0L,
                streamActive = false,
                streamError = null,
                status = "正在向 Mac 请求开麦…",
                error = null,
                roundId = r.id,
            )
        }
        scope.launch { runRound(r) }
    }

    /**
     * 停止当前一轮：
     * - Recording → 正常结束，调用 /api/mic/end（submit=false）并等待识别结果；
     * - Starting（Mac 开麦/麦克风还没就绪）→ 这一轮直接取消并通知 Mac 丢弃；
     * - Stopping → 已经在收尾，忽略；
     * - Idle/Completed/Cancelled/Failed → 忽略。
     */
    fun stop() {
        val r = round ?: return
        if (r.stopSignal.isCompleted) return
        val ready = _state.value.phase == MicTestPhase.Recording
        r.stopSignal.complete(!ready)
    }

    /**
     * 取消当前一轮（任何阶段都可以），不等待识别结果：立即停麦克风并通知 Mac 丢弃这一轮。
     * 没有进行中的轮次时忽略。
     */
    fun cancel() {
        val r = round ?: return
        r.stopSignal.complete(true)
    }

    /**
     * 释放本控制器：停止内部 scope，取消进行中的测试并清理麦克风。
     * 幂等；调用后 [start] 不再生效。
     */
    fun dispose() {
        if (disposed) return
        disposed = true
        val r = round
        if (r != null) {
            // 不直接取消正在运行的协程：让 runRound 完成取消/结束请求并通知 Mac，最后它自己取消 scope。
            r.stopSignal.complete(true)
        } else {
            scope.cancel()
        }
    }

    private suspend fun runRound(r: Round) {
        val roundStartedAt = elapsedClock()
        var session: VoiceSession? = null
        var startedAt: Long? = null
        var ticker: Job? = null
        var statsJob: Job? = null
        var engine = ""
        var localStopped = false

        try {
            engine = try {
                api.startMic(host, port, token, r.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw MicTestFailure("Mac 开麦失败：${e.readableMessage()}", e)
            }
            r.macOpen = true
            _state.update {
                it.copy(engine = engine, status = "${micTestEngineLabel(engine)} · 正在启动手机麦克风…")
            }

            if (r.stopSignal.isCompleted) {
                // 等 Mac 开麦时已经点了停止/取消：还没开始录音，直接让 Mac 丢弃并结束这一轮。
                r.endDispatched = true
                localStopped = true
                val notified = notifyMacCancel(r.id)
                finishCancelled(r, engine, totalMs = elapsedSince(roundStartedAt), recordingMs = 0L, notified = notified)
                return
            }

            val s = VoiceSession(api, host, port, token, r.id)
            session = s
            try {
                s.startRecording()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw MicTestFailure("手机麦克风启动失败：${e.readableMessage()}", e)
            }
            val recordingStartedAt = elapsedClock()
            startedAt = recordingStartedAt

            if (r.stopSignal.isCompleted) {
                // 麦克风初始化期间点了停止/取消：Mac 会话已经打开，通知它丢弃这一轮。
                r.endDispatched = true
                localStopped = true
                val notified = cancelSession(s)
                finishCancelled(
                    r,
                    engine,
                    totalMs = elapsedSince(roundStartedAt),
                    recordingMs = elapsedSince(startedAt),
                    notified = notified,
                )
                return
            }

            _state.update {
                it.copy(
                    phase = MicTestPhase.Recording,
                    engine = engine,
                    status = "${micTestEngineLabel(engine)} · 正在录音，说完点「停止并发送」",
                    streamActive = true,
                    streamError = null,
                    elapsedMs = 0L,
                )
            }

            statsJob = scope.launch {
                s.stats.collect { stats -> onStats(r, stats) }
            }
            ticker = scope.launch {
                while (isActive) {
                    if (round === r) {
                        _state.update { it.copy(elapsedMs = elapsedSince(recordingStartedAt)) }
                    }
                    delay(TICK_MS)
                }
            }

            val cancelRequested = r.stopSignal.await()
            ticker.cancel()
            ticker = null
            statsJob.cancel()
            statsJob = null

            if (cancelRequested) {
                r.endDispatched = true
                localStopped = true
                val notified = cancelSession(s)
                finishCancelled(
                    r,
                    engine,
                    totalMs = elapsedSince(roundStartedAt),
                    recordingMs = elapsedSince(startedAt),
                    notified = notified,
                )
                return
            }

            _state.update {
                it.copy(
                    phase = MicTestPhase.Stopping,
                    status = "正在收尾，等待 Mac 返回结果…",
                    streamActive = false,
                    level = 0f,
                )
            }
            r.endDispatched = true
            val result = try {
                s.stopDetailed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw MicTestFailure("结束录音失败：${e.readableMessage()}", e)
            }
            localStopped = true

            val recordingMs = elapsedSince(startedAt)
            val totalMs = elapsedSince(roundStartedAt)
            val snapshot = _state.value
            val finalStats = s.stats.value
            val finalEngine = result?.engine?.takeIf { it.isNotBlank() } ?: engine
            val outcome = MicTestResult(
                engine = finalEngine,
                text = result?.text.orEmpty().trim(),
                target = result?.target.orEmpty(),
                durationMs = totalMs,
                recordingMs = recordingMs,
                chunksSent = maxOf(snapshot.chunksSent, finalStats.chunksSent),
                bytesSent = maxOf(snapshot.bytesSent, finalStats.bytesSent),
                finishedAtMillis = wallClock(),
            )
            _state.update {
                it.copy(
                    phase = MicTestPhase.Completed,
                    engine = finalEngine,
                    level = 0f,
                    elapsedMs = recordingMs,
                    chunksSent = outcome.chunksSent,
                    bytesSent = outcome.bytesSent,
                    streamActive = false,
                    streamError = null,
                    status = completedStatus(outcome),
                    error = null,
                    lastResult = outcome,
                )
            }
        } catch (e: CancellationException) {
            // 兜底：scope 被强行取消时，停掉本地麦克风并异步通知 Mac 丢弃这一轮。
            if (!localStopped) {
                runCatching { session?.abort() }
                if (r.macOpen && !r.endDispatched) {
                    r.endDispatched = true
                    notifyMacCancelAsync(r.id)
                }
            }
            throw e
        } catch (e: Exception) {
            var message = e.message?.takeIf { it.isNotBlank() } ?: "测试失败"
            if (!localStopped) {
                runCatching { session?.abort() }
                if (r.macOpen && !r.endDispatched) {
                    r.endDispatched = true
                    val notified = try {
                        notifyMacCancel(r.id)
                    } catch (_: CancellationException) {
                        notifyMacCancelAsync(r.id)
                        false
                    }
                    if (!notified) message = "$message（且未能通知 Mac 结束这一轮）"
                }
            }
            val recordingMs = startedAt?.let { elapsedSince(it) } ?: 0L
            val totalMs = elapsedSince(roundStartedAt)
            val snapshot = _state.value
            val finalEngine = engine.ifBlank { snapshot.engine }
            val outcome = MicTestResult(
                engine = finalEngine,
                text = "",
                durationMs = totalMs,
                recordingMs = recordingMs,
                chunksSent = snapshot.chunksSent,
                bytesSent = snapshot.bytesSent,
                error = message,
                finishedAtMillis = wallClock(),
            )
            _state.update {
                it.copy(
                    phase = MicTestPhase.Failed,
                    engine = finalEngine,
                    level = 0f,
                    elapsedMs = recordingMs,
                    chunksSent = outcome.chunksSent,
                    bytesSent = outcome.bytesSent,
                    streamActive = false,
                    streamError = null,
                    status = "测试失败",
                    error = message,
                    lastResult = outcome,
                )
            }
        } finally {
            ticker?.cancel()
            statsJob?.cancel()
            if (round === r) round = null
            // dispose 之后不强行打断进行中的开麦/收尾请求；等这一轮自然结束再释放 scope。
            if (disposed) scope.cancel()
        }
    }

    private fun onStats(r: Round, stats: VoiceSessionStats) {
        if (round !== r) return
        val streamError = stats.chunkError ?: stats.readError
        _state.update { cur ->
            if (cur.phase != MicTestPhase.Recording) {
                cur
            } else {
                cur.copy(
                    level = stats.level.coerceIn(0f, 1f),
                    peakLevel = maxOf(cur.peakLevel, stats.peakLevel.coerceIn(0f, 1f)),
                    chunksSent = stats.chunksSent,
                    bytesSent = stats.bytesSent,
                    streamActive = stats.active,
                    streamError = streamError,
                    status = when {
                        streamError != null -> "采集中断：$streamError"
                        !stats.active -> "采集已停止"
                        else -> cur.status
                    },
                )
            }
        }
    }

    private fun finishCancelled(r: Round, engine: String, totalMs: Long, recordingMs: Long, notified: Boolean) {
        if (round !== r) return
        val snapshot = _state.value
        val outcome = MicTestResult(
            engine = engine,
            text = "",
            durationMs = totalMs,
            recordingMs = recordingMs,
            chunksSent = snapshot.chunksSent,
            bytesSent = snapshot.bytesSent,
            cancelled = true,
            error = if (notified) null else CANCEL_NOT_DELIVERED,
            finishedAtMillis = wallClock(),
        )
        _state.update {
            it.copy(
                phase = MicTestPhase.Cancelled,
                engine = engine,
                level = 0f,
                elapsedMs = recordingMs,
                chunksSent = outcome.chunksSent,
                bytesSent = outcome.bytesSent,
                streamActive = false,
                streamError = null,
                status = if (notified) "已取消，Mac 已丢弃这一轮" else "已取消，但未能通知 Mac 丢弃这一轮",
                error = if (notified) null else "取消请求未能送达 Mac（这一轮可能仍会被 Mac 处理）",
                lastResult = outcome,
            )
        }
    }

    private suspend fun notifyMacCancel(id: String): Boolean = try {
        api.endMic(host, port, token, id, -1, submit = false, cancel = true)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun notifyMacCancelAsync(id: String) {
        // 独立 scope：本控制器离开后仍尽力把「丢弃这一轮」的请求送到 Mac；失败静默（页面已消失）。
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                api.endMic(host, port, token, id, -1, submit = false, cancel = true)
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun cancelSession(session: VoiceSession): Boolean = try {
        session.cancelRound()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun elapsedSince(stamp: Long): Long = (elapsedClock() - stamp).coerceAtLeast(0L)

    private fun completedStatus(result: MicTestResult): String {
        if (result.chunksSent == 0) {
            return "已结束，但本轮没有成功发出任何音频分片，Mac 很可能没有收到声音"
        }
        val integrityWarning = assessAudioIntegrity(
            recordingMs = result.recordingMs,
            capturedBytes = result.bytesSent,
            sentBytes = result.bytesSent,
            droppedBytes = 0L,
        )
        return when {
            integrityWarning != null -> integrityWarning
            result.engine == "ime" -> "已完成：Mac 输入法已直接把文字上屏（ime 模式不回传文字）"
            result.engine == "apple" -> if (result.text.isBlank()) {
                "已完成，但 Mac 没有返回识别文字"
            } else {
                "已完成：识别文字已粘贴到 Mac"
            }
            result.text.isBlank() -> "已完成"
            else -> "已完成：${result.text}"
        }
    }

    private fun Exception.readableMessage(): String =
        message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName.ifBlank { "未知错误" }

    private companion object {
        const val TICK_MS = 100L
        const val CANCEL_NOT_DELIVERED = "取消请求未能送达 Mac"
    }
}
