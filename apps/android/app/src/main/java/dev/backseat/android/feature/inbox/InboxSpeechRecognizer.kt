package dev.backseat.android.feature.inbox

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 语音录入界面状态（由 [InboxSpeechRecognizer.state] 提供，UI 直接展示）。 */
sealed interface InboxSpeechState {
    /** 未在录音，可以开始；上次结果已通过回调交付。 */
    data object Idle : InboxSpeechState

    /** 已启动识别，正在聆听（还没有部分结果）。 */
    data object Listening : InboxSpeechState

    /** 已经听到部分文字，仍在聆听；用户可以继续等或手动「停止并识别」。 */
    data class Heard(val partial: String) : InboxSpeechState

    /** 已停止聆听，等待系统返回最终识别结果。 */
    data object Finishing : InboxSpeechState

    /** 识别失败或不可用；[message] 可以直接展示给用户，[kind] 便于界面做额外提示。 */
    data class Error(val message: String, val kind: InboxSpeechErrorKind) : InboxSpeechState
}

/** 语音识别失败的分类（只用于界面提示/埋点，不影响重试）。 */
enum class InboxSpeechErrorKind {
    /** 设备上没有可用的语音识别服务，或服务无法启动。 */
    UNAVAILABLE,
    /** 缺少 RECORD_AUDIO 权限，或被系统拒绝。 */
    PERMISSION,
    /** 需要网络或中文离线语音包而当前不可用。 */
    NETWORK_OR_OFFLINE,
    /** 没听清 / 没有说话 / 结果为空。 */
    NO_SPEECH,
    /** 识别服务忙或请求过于频繁。 */
    BUSY,
    /** 系统语音服务不支持/缺少中文。 */
    LANGUAGE,
    /** 其他错误（麦克风被占用、客户端中断等）。 */
    OTHER,
}

/** 中文之间、标点前多余的空格（与 iOS 版 Inbox 的清理规则一致）。 */
private val SPACE_BEFORE_PUNCT = Regex("\\s+(?=[，。！？、；：,.!?])")
private val SPACE_BETWEEN_HAN = Regex("(?<=\\p{IsHan})\\s+(?=\\p{IsHan})")

/** 停止聆听后等待最终识别结果的兜底超时（个别 ROM 可能不再回调 onResults/onError）。 */
private const val FINISH_TIMEOUT_MS: Long = 15_000L

/** 清理系统识别结果里的多余空格；最终结果与部分结果都走这里。 */
internal fun normalizeTranscript(raw: String): String =
    raw.trim()
        .replace(SPACE_BEFORE_PUNCT, "")
        .replace(SPACE_BETWEEN_HAN, "")
        .trim()

/**
 * 系统语音识别封装（Android `SpeechRecognizer`，中文 `zh-CN`）。
 *
 * 策略：
 * 1. 优先「设备本地识别」：API 31+ 且 `isOnDeviceRecognitionAvailable` 为 true 时使用
 *    `createOnDeviceSpeechRecognizer`；若本地识别报语言不支持/未下载/网络类错误，自动回退一次到
 *    系统默认识别服务（可走网络）。
 * 2. 否则使用系统默认 `SpeechRecognizer`（在线识别；设备没网时通常回 ERROR_NETWORK）。
 * 3. 设备没有任何识别服务、无麦克风权限、无网络且无中文离线包等情况都转成
 *    [InboxSpeechState.Error] 里的可读中文原因，不崩溃；界面另有手动文本输入兜底。
 *
 * 线程：`SpeechRecognizer` 要求在带主 Looper 的线程创建和调用，所以所有公开方法都可从任意线程调用，
 * 内部统一 post 到主线程；事件回调、`onFinal` 也只在主线程触发。创建/销毁开销通常不大，
 * 界面用 `remember { InboxSpeechRecognizer(context) }` 并在 `DisposableEffect.onDispose` 调 [destroy]。
 *
 * 不保存原始音频：系统识别只回传文字（无文件转写 API），识别失败时录音不会保留，用户可重试或
 * 直接输入文字。
 *
 * @param preferOnDevice 是否优先尝试设备本地识别（默认 true）；退化为 false 时直接用系统默认识别。
 */
class InboxSpeechRecognizer(
    context: Context,
    private val preferOnDevice: Boolean = true,
) {
    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow<InboxSpeechState>(InboxSpeechState.Idle)

    /** 当前语音录入状态。 */
    val state: StateFlow<InboxSpeechState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null

    /** 当前会话的 listener；用它做实例校验，旧识别器的迟到回调会被忽略。 */
    private var listener: RecognitionListener? = null
    private var usingOnDevice: Boolean = false

    /** 本轮尝试是否已经从「本地识别」回退到系统默认识别（每轮最多回退一次，避免死循环）。 */
    private var fellBackToSystem: Boolean = false
    private var onFinal: ((String) -> Unit)? = null
    private var destroyed: Boolean = false
    private var session: Int = 0
    private var finishingTimeout: Runnable? = null

    /**
     * 开始一轮识别。
     *
     * @param onFinal 收到非空最终文字时回调（主线程）。取消/失败/空结果不会回调。
     *   若已经在识别，会先取消旧的一轮再重新开始。
     */
    fun start(onFinal: (String) -> Unit) {
        onMain {
            if (destroyed) return@onMain
            this.onFinal = onFinal
            fellBackToSystem = false
            startOnMain()
        }
    }

    /**
     * 结束聆听并等待最终结果（通常在用户点「停止并识别」时调用）。
     * 只有在 [InboxSpeechState.Listening] / [InboxSpeechState.Heard] 时才生效；结果仍通过 [start] 的
     * `onFinal` 回调交付。
     */
    fun stop() {
        onMain {
            if (destroyed) return@onMain
            val r = recognizer ?: return@onMain
            if (listener == null) return@onMain
            val current = _state.value
            if (current is InboxSpeechState.Listening || current is InboxSpeechState.Heard) {
                enterFinishing()
                try {
                    r.stopListening()
                } catch (_: Throwable) {
                    fail("停止语音识别时出错，请重试，或直接输入文字。", InboxSpeechErrorKind.OTHER)
                    scheduleRelease()
                }
            }
        }
    }

    /** 取消当前识别并回到 [InboxSpeechState.Idle]；不会触发 `onFinal`。 */
    fun cancel() {
        onMain {
            if (destroyed) return@onMain
            session += 1
            onFinal = null
            fellBackToSystem = false
            releaseRecognizer(cancel = true)
            _state.value = InboxSpeechState.Idle
        }
    }

    /**
     * 释放系统识别器并终止识别；之后这个实例不能再 [start]。可重复调用。
     * 界面在离开时（`DisposableEffect` 的 `onDispose`）调用，避免泄漏识别服务。
     */
    fun destroy() {
        onMain {
            if (destroyed) return@onMain
            destroyed = true
            session += 1
            onFinal = null
            releaseRecognizer(cancel = true)
            _state.value = InboxSpeechState.Idle
        }
    }

    // ---- 主线程内部实现 ----

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun isCurrent(sessionValue: Int, l: RecognitionListener): Boolean =
        sessionValue == session && listener === l

    private fun startOnMain() {
        if (destroyed) return
        clearFinishingTimeout()
        session += 1
        val currentSession = session
        releaseRecognizer(cancel = true)

        if (!isAnyRecognitionAvailable()) {
            fail(
                "此设备没有可用的语音识别服务。请在系统设置里启用语音识别/语音服务，或直接用文字输入。",
                InboxSpeechErrorKind.UNAVAILABLE,
            )
            return
        }

        val wantOnDevice = preferOnDevice && isOnDeviceAvailable() && !fellBackToSystem
        var created: SpeechRecognizer? = null
        var usingDevice = false
        if (wantOnDevice) {
            created = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
            usingDevice = created != null
        }
        if (created == null) {
            created = try {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            } catch (_: Throwable) {
                null
            }
        }
        if (created == null) {
            fail(
                "无法启动系统语音识别服务（设备没有可用的识别服务，或服务正忙）。请稍后重试，或直接用文字输入。",
                InboxSpeechErrorKind.UNAVAILABLE,
            )
            return
        }

        usingOnDevice = usingDevice
        val l = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!isCurrent(currentSession, this)) return
                _state.value = InboxSpeechState.Listening
            }

            override fun onBeginningOfSpeech() {
                if (!isCurrent(currentSession, this)) return
                _state.value = InboxSpeechState.Listening
            }

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (!isCurrent(currentSession, this)) return
                val s = _state.value
                if (s is InboxSpeechState.Listening || s is InboxSpeechState.Heard) {
                    enterFinishing()
                }
            }

            override fun onError(error: Int) {
                if (!isCurrent(currentSession, this)) return
                handleError(error)
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent(currentSession, this)) return
                val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = texts?.firstOrNull { !it.isNullOrBlank() } ?: texts?.firstOrNull().orEmpty()
                val cleaned = normalizeTranscript(best)
                val callback = onFinal
                onFinal = null
                scheduleRelease()
                if (cleaned.isBlank()) {
                    _state.value = InboxSpeechState.Error(
                        "没有识别出内容，请再说一次，或直接用上方输入框记录。",
                        InboxSpeechErrorKind.NO_SPEECH,
                    )
                } else {
                    _state.value = InboxSpeechState.Idle
                    callback?.invoke(cleaned)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent(currentSession, this)) return
                if (_state.value is InboxSpeechState.Finishing) return
                val texts = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partial = normalizeTranscript(
                    texts?.firstOrNull { !it.isNullOrBlank() }.orEmpty(),
                )
                if (partial.isNotBlank()) _state.value = InboxSpeechState.Heard(partial)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }

        listener = l
        recognizer = created
        created.setRecognitionListener(l)
        _state.value = InboxSpeechState.Listening
        try {
            created.startListening(buildIntent(usingDevice))
        } catch (e: SecurityException) {
            fail(
                "没有麦克风权限，无法语音录入。请授权麦克风，或直接输入文字。",
                InboxSpeechErrorKind.PERMISSION,
            )
            scheduleRelease()
        } catch (e: Exception) {
            fail(
                "无法开始语音识别：${e.message?.trim()?.takeIf { it.isNotEmpty() } ?: "未知错误"}。可以重试，或直接输入文字。",
                InboxSpeechErrorKind.OTHER,
            )
            scheduleRelease()
        }
    }

    private fun handleError(error: Int) {
        clearFinishingTimeout()
        if (shouldFallbackFromOnDevice(error)) {
            fellBackToSystem = true
            session += 1
            val fallbackSession = session
            val old = recognizer
            listener = null
            recognizer = null
            // 保持「正在聆听」的界面状态，无缝切换到系统默认识别服务后再实际重启。
            _state.value = InboxSpeechState.Listening
            mainHandler.post {
                releaseSpecific(old, cancel = true)
                if (!destroyed && session == fallbackSession) startOnMain()
            }
            return
        }
        val failure = describeError(error)
        fail(failure.first, failure.second)
        scheduleRelease()
    }

    private fun shouldFallbackFromOnDevice(error: Int): Boolean {
        if (!usingOnDevice || fellBackToSystem) return false
        return when (error) {
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
            -> true
            else -> false
        }
    }

    private fun buildIntent(useOnDevice: Boolean): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // 本地识别器强制离线；系统默认识别器不强制离线，设备没网时由系统尽量走离线包，
            // 失败则回 ERROR_NETWORK，界面给出「检查网络或安装中文离线包」的可读提示。
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, useOnDevice)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        }

    private fun isAnyRecognitionAvailable(): Boolean =
        try {
            SpeechRecognizer.isRecognitionAvailable(appContext) || isOnDeviceAvailable()
        } catch (_: Throwable) {
            false
        }

    private fun isOnDeviceAvailable(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 进入「等待最终结果」并启动兜底超时：个别厂商 ROM 在 stopListening / onEndOfSpeech 后可能不再
     * 回调 onResults/onError，超时后把状态转成可重试的错误，避免界面卡在「正在识别…」。
     */
    private fun enterFinishing() {
        _state.value = InboxSpeechState.Finishing
        val expectedSession = session
        clearFinishingTimeout()
        val timeout = Runnable {
            if (!destroyed && session == expectedSession && _state.value is InboxSpeechState.Finishing) {
                fail("等待识别结果超时，请重试，或直接输入文字。", InboxSpeechErrorKind.OTHER)
                scheduleRelease()
            }
        }
        finishingTimeout = timeout
        mainHandler.postDelayed(timeout, FINISH_TIMEOUT_MS)
    }

    private fun clearFinishingTimeout() {
        val timeout = finishingTimeout ?: return
        finishingTimeout = null
        mainHandler.removeCallbacks(timeout)
    }

    private fun fail(message: String, kind: InboxSpeechErrorKind) {
        clearFinishingTimeout()
        onFinal = null
        _state.value = InboxSpeechState.Error(message, kind)
    }

    /** 同步释放当前识别器（只在主线程、且不在系统回调栈里时调用）。 */
    private fun releaseRecognizer(cancel: Boolean) {
        clearFinishingTimeout()
        listener = null
        val r = recognizer
        recognizer = null
        releaseSpecific(r, cancel)
    }

    private fun releaseSpecific(r: SpeechRecognizer?, cancel: Boolean) {
        if (r == null) return
        if (cancel) {
            try {
                r.cancel()
            } catch (_: Throwable) {
                // 识别器可能已被系统回收（例如服务崩溃）；忽略即可。
            }
        }
        try {
            r.destroy()
        } catch (_: Throwable) {
            // 同上：清理阶段不向用户抛异常。
        }
    }

    /**
     * 在系统回调（onResults/onError）里先摘下当前识别器，等回调返回后再销毁它，
     * 避免在回调栈内 destroy 触发厂商 ROM 的异常；已摘下的旧识别器不再接收任何回调。
     */
    private fun scheduleRelease() {
        clearFinishingTimeout()
        listener = null
        val r = recognizer
        recognizer = null
        if (r == null) return
        mainHandler.post { releaseSpecific(r, cancel = true) }
    }

    private fun describeError(error: Int): Pair<String, InboxSpeechErrorKind> = when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "语音识别失败：当前没有网络，或设备未安装中文离线语音包。请检查网络/系统语音服务设置，或直接用上方输入框记录。" to
                InboxSpeechErrorKind.NETWORK_OR_OFFLINE
        SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
            "系统语音识别服务出错或已断开，请稍后重试，或直接输入文字。" to InboxSpeechErrorKind.OTHER
        SpeechRecognizer.ERROR_NO_MATCH ->
            "没有听清，请再说一次（也可以直接用上方输入框记录）。" to InboxSpeechErrorKind.NO_SPEECH
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "没有检测到说话，请重试，或直接输入文字。" to InboxSpeechErrorKind.NO_SPEECH
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
            "系统语音识别正忙，请稍等几秒再试，或直接输入文字。" to InboxSpeechErrorKind.BUSY
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "没有麦克风权限，无法语音录入。请授权麦克风，或直接输入文字。" to InboxSpeechErrorKind.PERMISSION
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
            "当前系统语音服务不支持中文（zh-CN）识别。可在系统设置中安装/切换语音服务，或直接输入文字。" to
                InboxSpeechErrorKind.LANGUAGE
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "中文语音识别不可用：设备缺少中文离线语音包，且当前可能没有网络。可在系统语音设置中下载中文离线包，或在有网络时重试，或直接输入文字。" to
                InboxSpeechErrorKind.LANGUAGE
        SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT ->
            "系统语音服务无法检查语言支持情况，请重试，或直接输入文字。" to InboxSpeechErrorKind.LANGUAGE
        SpeechRecognizer.ERROR_AUDIO ->
            "无法读取麦克风音频，请检查是否被其他应用占用或系统权限，然后重试，或直接输入文字。" to
                InboxSpeechErrorKind.OTHER
        SpeechRecognizer.ERROR_CLIENT ->
            "语音识别被系统中断，请重试，或直接输入文字。" to InboxSpeechErrorKind.OTHER
        else ->
            "语音识别失败（错误码 $error），请重试，或直接输入文字。" to InboxSpeechErrorKind.OTHER
    }
}
