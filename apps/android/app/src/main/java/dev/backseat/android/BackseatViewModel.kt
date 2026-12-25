package dev.backseat.android

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.backseat.android.audio.VoiceSession
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.PendingApproval
import dev.backseat.android.feature.notifications.BackseatNotifications
import dev.backseat.android.service.VoiceForegroundService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

enum class AppScreen { PAIR, MAIN }

private const val VOICE_LOG_TAG = "BackseatVoice"

/** 语音链路逐次诊断日志：只在 debug 构建输出，release 不刷 logcat。 */
private fun voiceLog(message: String) {
    if (BuildConfig.DEBUG) Log.d(VOICE_LOG_TAG, message)
}

data class AppUiState(
    val screen: AppScreen = AppScreen.PAIR,
    val host: String = "",
    val port: String = "8787",
    val code: String = "",
    val tokenOverride: String = "",
    val token: String = "",
    val frontApp: String = "",
    val pendingApprovals: Int = 0,
    val pending: List<PendingApproval> = emptyList(),
    val remote: Boolean = false,
    val workingProject: String? = null,
    val workingSince: String? = null,
    val lastKind: String = "",
    val lastProject: String = "",
    val lastBody: String = "",
    val connected: Boolean = false,
    val busy: Boolean = false,
    val recording: Boolean = false,
    val status: String = "",
    val error: String? = null,
    val lastText: String? = null,
    /** 最近一次语音输入或未提交插入后，Mac 输入框里是否有待发送的草稿（语音模式清空/发送用）。 */
    val hasDraft: Boolean = false,
)

class BackseatViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("backseat", Application.MODE_PRIVATE)
    private val appSettings = AppSettings.get(application)
    val api = BackseatApi()

    private val _ui = MutableStateFlow(loadInitialState())
    val ui: StateFlow<AppUiState> = _ui.asStateFlow()

    private var pollJob: Job? = null
    private var startJob: Job? = null
    private var voice: VoiceSession? = null
    private var voiceEngine: String? = null
    private var held = false
    private var talkGeneration = 0

    private fun loadInitialState(): AppUiState {
        val host = prefs.getString("host", "") ?: ""
        val port = prefs.getString("port", "8787") ?: "8787"
        val token = prefs.getString("token", "") ?: ""
        return if (token.isBlank()) {
            AppUiState(host = host, port = port)
        } else {
            AppUiState(
                screen = AppScreen.MAIN,
                host = host,
                port = port,
                token = token,
            )
        }
    }

    init {
        VoiceForegroundService.setTalkActionListener(object : VoiceForegroundService.TalkActionListener {
            override fun onStopRequested() = stopTalk()
            override fun onCancelRequested() = cancelTalk()
        })
        if (_ui.value.token.isNotBlank()) startPolling()
    }

    fun updateHost(value: String) = _ui.update { it.copy(host = value, error = null) }
    fun updatePort(value: String) = _ui.update { it.copy(port = value, error = null) }
    fun updateCode(value: String) = _ui.update { it.copy(code = value, error = null) }
    fun updateTokenOverride(value: String) = _ui.update { it.copy(tokenOverride = value, error = null) }
    fun clearError() = _ui.update { it.copy(error = null) }

    fun pair() {
        val s = _ui.value
        val host = s.host.trim()
        val port = s.port.trim().toIntOrNull()
        val override = s.tokenOverride.trim()
        if (host.isBlank()) {
            _ui.update { it.copy(error = "请填 Mac 的局域网 IP 或主机名") }
            return
        }
        if (port == null || port !in 1..65535) {
            _ui.update { it.copy(error = "端口不对") }
            return
        }
        if (override.isBlank() && s.code.isBlank()) {
            _ui.update { it.copy(error = "请填 4 位配对码，或展开高级填 token") }
            return
        }
        if (_ui.value.busy) return

        _ui.update { it.copy(busy = true, error = null, status = "正在连接…") }
        viewModelScope.launch {
            try {
                val token = if (override.isNotBlank()) {
                    override
                } else {
                    api.pair(host, port, s.code.trim()).token
                }
                // 配对成功不等于 token 可用；拿一次 state 验证，也顺便填上前台 App。
                val mac = api.state(host, port, token)
                prefs.edit()
                    .putString("host", host)
                    .putString("port", port.toString())
                    .putString("token", token)
                    .apply()
                _ui.update {
                    it.copy(
                        screen = AppScreen.MAIN,
                        host = host,
                        port = port.toString(),
                        token = token,
                        tokenOverride = "",
                        code = "",
                        connected = true,
                        busy = false,
                        frontApp = mac.frontApp,
                        pendingApprovals = mac.pending.size,
                        pending = mac.pending,
                        remote = mac.remote,
                        status = "已连接",
                        error = null,
                    )
                }
                val working = mac.sessions.firstOrNull { it.working }
                val lastStatus = mac.events.lastOrNull { it.kind == "done" || it.kind == "idle" }
                _ui.update {
                    it.copy(
                        workingProject = working?.project,
                        workingSince = working?.since,
                        lastKind = lastStatus?.kind.orEmpty(),
                        lastProject = lastStatus?.project.orEmpty(),
                        lastBody = lastStatus?.body.orEmpty(),
                    )
                }
                BackseatNotifications.syncApprovals(getApplication(), mac.pending, host, port, token)
                startPolling()
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        busy = false,
                        connected = false,
                        error = e.message ?: "连接失败",
                        status = "",
                    )
                }
            }
        }
    }

    fun disconnect() {
        VoiceForegroundService.stop(getApplication())
        BackseatNotifications.cancelAllApprovals(getApplication())
        pollJob?.cancel()
        pollJob = null
        talkGeneration++
        held = false
        voice?.abort()
        voice = null
        startJob?.cancel()
        startJob = null
        prefs.edit().remove("token").apply()
        _ui.update {
            it.copy(
                screen = AppScreen.PAIR,
                token = "",
                tokenOverride = "",
                connected = false,
                recording = false,
                busy = false,
                status = "",
                error = null,
                lastText = null,
                frontApp = "",
                pendingApprovals = 0,
                pending = emptyList(),
                workingProject = null,
                workingSince = null,
                lastKind = "",
                lastProject = "",
                lastBody = "",
                hasDraft = false,
            )
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (isActive) {
                val s = _ui.value
                if (s.screen != AppScreen.MAIN || s.token.isBlank()) break
                val port = s.port.toIntOrNull()
                if (port != null) {
                    try {
                        val mac = api.state(s.host, port, s.token)
                        val working = mac.sessions.firstOrNull { it.working }
                        val lastStatus = mac.events.lastOrNull { it.kind == "done" || it.kind == "idle" }
                        _ui.update {
                            it.copy(
                                connected = true,
                                frontApp = mac.frontApp,
                                pendingApprovals = mac.pending.size,
                                pending = mac.pending,
                                remote = mac.remote,
                                workingProject = working?.project,
                                workingSince = working?.since,
                                lastKind = lastStatus?.kind.orEmpty(),
                                lastProject = lastStatus?.project.orEmpty(),
                                lastBody = lastStatus?.body.orEmpty(),
                            )
                        }
                        BackseatNotifications.syncApprovals(getApplication(), mac.pending, s.host, port, s.token)
                    } catch (_: Exception) {
                        _ui.update { it.copy(connected = false) }
                    }
                }
                delay(2_000)
            }
        }
    }

    fun startTalk() {
        val s = _ui.value
        if (held || s.recording || s.token.isBlank()) return
        val port = s.port.toIntOrNull() ?: return
        if (s.host.isBlank()) return

        held = true
        val generation = ++talkGeneration
        val id = UUID.randomUUID().toString()
        _ui.update {
            it.copy(
                recording = true,
                error = null,
                lastText = null,
                status = "正在开麦…",
            )
        }
        startJob = viewModelScope.launch {
            var micStarted = false
            try {
                val engine = api.startMic(s.host, port, s.token, id)
                voiceEngine = engine
                voiceLog("mic/start id=$id engine=$engine targetHost=${s.host}:${port}")
                micStarted = true

                if (!held || generation != talkGeneration) {
                    if (generation == talkGeneration) VoiceForegroundService.stop(getApplication())
                    api.endMic(s.host, port, s.token, id, -1, cancel = true)
                    return@launch
                }

                val session = VoiceSession(api, s.host, port, s.token, id)
                session.startRecording()
                voiceLog("recording started engine=$engine")

                if (!held || generation != talkGeneration) {
                    try {
                        session.stop()
                    } catch (_: Exception) {
                    }
                    if (generation == talkGeneration) VoiceForegroundService.stop(getApplication())
                    return@launch
                }

                voice = session
                _ui.update {
                    it.copy(
                        recording = true,
                        status = if (engine == "ime") "正在说话…（手机声音 → Mac 输入法）" else "正在说话…（Mac 内置识别）",
                    )
                }
                // 只有真正开始采集后才启动前台服务；快速点按不会触发 start/stop 竞争。
                VoiceForegroundService.start(getApplication()) { message ->
                    _ui.update { it.copy(error = message) }
                }
            } catch (e: Exception) {
                if (micStarted) {
                    try {
                        api.endMic(s.host, port, s.token, id, -1, cancel = true)
                    } catch (_: Exception) {
                    }
                }
                if (generation == talkGeneration) {
                    held = false
                    VoiceForegroundService.stop(getApplication())
                    Log.w(VOICE_LOG_TAG, "startTalk failed: ${e.message}")
                    _ui.update {
                        it.copy(
                            recording = false,
                            error = e.message ?: "开麦失败",
                            status = "",
                        )
                    }
                }
            }
        }
    }

    fun stopTalk() {
        if (!held) return
        held = false
        VoiceForegroundService.stop(getApplication())
        val session = voice
        if (session == null) {
            _ui.update { it.copy(recording = false, status = "已取消") }
            return
        }
        voice = null
        val stats = session.stats.value
        voiceLog(
            "stopTalk engine=$voiceEngine chunks=${stats.chunksSent} bytes=${stats.bytesSent} " +
                "peak=${stats.peakLevel} chunkError=${stats.chunkError} readError=${stats.readError}",
        )
        _ui.update { it.copy(recording = true, status = "正在收尾…") }
        viewModelScope.launch {
            try {
                val result = session.stopDetailed()
                val clean = result?.text?.trim().orEmpty()
                voiceLog(
                    "mic/end resultEngine=${result?.engine} target=${result?.target} " +
                        "textLen=${result?.text?.length ?: -1} cleanLen=${clean.length}",
                )
                _ui.update {
                    it.copy(
                        recording = false,
                        lastText = clean.ifBlank { null },
                        status = if (clean.isBlank()) "已发送" else "识别结果：$clean",
                        hasDraft = true,
                    )
                }
            } catch (e: Exception) {
                Log.w(VOICE_LOG_TAG, "mic/end failed: ${e.message}")
                _ui.update {
                    it.copy(
                        recording = false,
                        error = e.message ?: "识别失败",
                        status = "",
                    )
                }
            }
        }
    }

    /// 上滑取消：丢弃这一轮，不把文字发到 Mac。
    fun cancelTalk() {
        if (!held) return
        held = false
        voiceLog("cancelTalk engine=$voiceEngine")
        VoiceForegroundService.stop(getApplication())
        talkGeneration++
        val session = voice
        voice = null
        _ui.update { it.copy(recording = false, status = "已取消", error = null) }
        if (session != null) {
            viewModelScope.launch {
                try {
                    val toldMac = session.cancelRound()
                    if (!toldMac) {
                        _ui.update { it.copy(error = "已取消，但没能通知 Mac 丢弃这一轮") }
                    }
                } catch (e: Exception) {
                    _ui.update { it.copy(error = e.message ?: "取消失败") }
                }
            }
        }
    }

    fun sendKey(key: String) {
        val s = _ui.value
        val port = s.port.toIntOrNull() ?: return
        if (s.token.isBlank()) return
        viewModelScope.launch {
            try {
                api.key(s.host, port, s.token, key)
                _ui.update {
                    it.copy(
                        error = null,
                        status = "已发送按键：$key",
                        hasDraft = if (key == "enter") false else it.hasDraft,
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "按键失败") }
            }
        }
    }

    fun sendPrompt(text: String) {
        val s = _ui.value
        val port = s.port.toIntOrNull() ?: return
        if (s.token.isBlank() || text.isBlank()) return
        viewModelScope.launch {
            try {
                api.prompt(s.host, port, s.token, text, submit = false)
                _ui.update { it.copy(error = null, status = "已把文字输入 Mac", hasDraft = true) }
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "输入失败") }
            }
        }
    }

    /** 语音模式左下「清空」：清掉 Mac 当前输入框（不发送）。 */
    fun clearMacInput() {
        val s = _ui.value
        val port = s.port.toIntOrNull() ?: return
        if (s.token.isBlank()) return
        viewModelScope.launch {
            try {
                api.setInput(s.host, port, s.token, "", submit = false)
                _ui.update { it.copy(error = null, status = "已清空", hasDraft = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "清空失败") }
            }
        }
    }

    /** 所有「发送」按钮共用的组合键（设置 → 快捷操作 → 发送快捷键）。 */
    private fun sendKey(): String = appSettings.state.value.sendShortcut.key

    /** 语音模式右下「发送」：按设置中的发送快捷键提交当前输入框内容（默认 Enter，与 iOS 一致）。 */
    fun sendMacInput() {
        val s = _ui.value
        val port = s.port.toIntOrNull() ?: return
        if (s.token.isBlank()) return
        viewModelScope.launch {
            try {
                api.key(s.host, port, s.token, sendKey())
                _ui.update { it.copy(error = null, status = "已发送", hasDraft = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "发送失败") }
            }
        }
    }

    fun decideApproval(approval: PendingApproval, decision: String) {
        val s = _ui.value
        val port = s.port.toIntOrNull() ?: return
        if (s.token.isBlank()) return
        viewModelScope.launch {
            try {
                api.approval(s.host, port, s.token, approval.id, decision)
                BackseatNotifications.cancelApproval(getApplication(), approval.id)
                _ui.update {
                    it.copy(
                        pending = it.pending.filterNot { item -> item.id == approval.id },
                        pendingApprovals = maxOf(0, it.pendingApprovals - 1),
                        error = null,
                        status = when (decision) {
                            "allow" -> "已允许：${approval.title}"
                            "deny" -> "已拒绝：${approval.title}"
                            else -> "已交回电脑：${approval.title}"
                        },
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "审批失败") }
            }
        }
    }

    fun setRemote(on: Boolean) {
        val s = _ui.value
        val port = s.port.toIntOrNull() ?: return
        if (s.token.isBlank()) return
        viewModelScope.launch {
            try {
                api.setMode(s.host, port, s.token, on)
                _ui.update {
                    it.copy(
                        remote = on,
                        status = if (on) "已进入离开电脑模式" else "已回到电脑审批",
                        error = null,
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "切换模式失败") }
            }
        }
    }

    /// 快捷短语：输入并回车发送。
    fun sendPhrase(text: String) {
        val s = _ui.value
        val port = s.port.toIntOrNull() ?: return
        if (s.token.isBlank() || text.isBlank()) return
        viewModelScope.launch {
            try {
                api.prompt(s.host, port, s.token, text, submit = true, sendKey = sendKey())
                _ui.update { it.copy(error = null, status = "已发送短语：$text") }
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "发送短语失败") }
            }
        }
    }

    override fun onCleared() {
        talkGeneration++
        held = false
        VoiceForegroundService.stop(getApplication())
        VoiceForegroundService.setTalkActionListener(null)
        pollJob?.cancel()
        startJob?.cancel()
        voice?.abort()
        voice = null
        super.onCleared()
    }
}
