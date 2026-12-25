package dev.backseat.android.data

import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Mac 端高频输入通道（WebSocket，默认 8788）的连接状态。
 *
 * 该通道只承载“指针/按键类”输入；HTTP 8787 仍是唯一的数据接口。
 */
sealed interface InputSocketState {
    /** 尚未调用 connect()。 */
    data object Idle : InputSocketState

    /** 正在建立 WebSocket 连接（或等待 hello 写出）。 */
    data object Connecting : InputSocketState

    /** 已连接并且 hello 鉴权消息已写出。 */
    data class Connected(val socketPort: Int) : InputSocketState

    /**
     * 当前未连接：要么正在等待退避后的自动重连（[retryInMs] > 0），
     * 要么配置无效/需要手动调用 connect()（[retryInMs] == 0）。
     */
    data class Disconnected(
        val reason: String? = null,
        val retryInMs: Long = 0L,
        val attempt: Int = 0,
    ) : InputSocketState

    /** 已调用 close()，不会再重连。 */
    data object Closed : InputSocketState

    val isConnected: Boolean get() = this is Connected
}

/**
 * InputSocket.swift 里定义的 WebSocket 文本帧协议（与 Mac 端一一对应）。
 *
 * 第一条消息固定是 `{"t":"hello","token":…}`；之后每条一个 JSON：
 *  - `{"t":"mouse","dx":…,"dy":…}`   相对移动指针（Mac 端 clamp 到 ±3000）
 *  - `{"t":"scroll","dx":…,"dy":…}`  手指拖动时的直接滚动
 *  - `{"t":"fling","dx":…,"dy":…}`   松手后的惯性滚动（Mac 端平滑减速）
 *  - `{"t":"zoom","d":…}`            捏合缩放（>0 放大，Mac 端 clamp 到 ±400）
 *  - `{"t":"click","right":…,"state":1|2|3}`  左/右键点击（state=连击次数）
 *  - `{"t":"down"}` / `{"t":"up"}`   按下 / 抬起左键（长按拖拽）
 *  - `{"t":"key","key":…}`、`{"t":"open","app":…}` 由按键面板使用，不在本客户端封装。
 */
object InputSocketProtocol {
    const val DEFAULT_HTTP_PORT = 8787
    const val SOCKET_PORT_OFFSET = 1

    /** 与 InputSocket.swift 的 clamp 上限一致。 */
    const val MAX_DELTA = 3000

    /** 与 InputSocket.swift 的 clamp 上限一致。 */
    const val MAX_ZOOM = 400

    const val MAX_CLICK_STATE = 3

    /** 传入 HTTP 端口，返回 WebSocket 端口（Mac 端固定为 HTTP 端口 + 1，默认 8788）。 */
    fun socketPort(httpPort: Int): Int = httpPort + SOCKET_PORT_OFFSET

    fun hello(token: String): String = JSONObject()
        .put("t", "hello")
        .put("token", token)
        .toString()

    fun mouse(dx: Int, dy: Int): String = vector("mouse", dx, dy)

    fun scroll(dx: Int, dy: Int): String = vector("scroll", dx, dy)

    fun fling(dx: Int, dy: Int): String = vector("fling", dx, dy)

    private fun vector(type: String, dx: Int, dy: Int): String = JSONObject()
        .put("t", type)
        .put("dx", dx.coerceIn(-MAX_DELTA, MAX_DELTA))
        .put("dy", dy.coerceIn(-MAX_DELTA, MAX_DELTA))
        .toString()

    fun zoom(d: Int): String = JSONObject()
        .put("t", "zoom")
        .put("d", d.coerceIn(-MAX_ZOOM, MAX_ZOOM))
        .toString()

    fun click(right: Boolean, state: Int): String = JSONObject()
        .put("t", "click")
        .put("right", right)
        .put("state", state.coerceIn(1, MAX_CLICK_STATE))
        .toString()

    const val DOWN = """{"t":"down"}"""
    const val UP = """{"t":"up"}"""

    /** 订阅或取消订阅 Mac 输入框实时推送（仅新版本 Mac 响应，原版 iOS 不发该消息）。 */
    fun watchInput(on: Boolean): String = JSONObject()
        .put("t", "watch_input")
        .put("on", on)
        .toString()

    /** 通过 WebSocket 发送按键；focus = true 时 Mac 会先确保光标位于输入框。 */
    fun key(key: String, focus: Boolean = false): String = JSONObject()
        .put("t", "key")
        .put("key", key)
        .apply { if (focus) put("focus", true) }
        .toString()

    /** 通过 WebSocket 直接向当前 Mac 输入框插入文本（例如中文逗号/句号）。 */
    fun text(text: String): String = JSONObject()
        .put("t", "text")
        .put("text", text)
        .toString()

    /** 安全解析 Mac 端推送的 `{"t":"input",...}` 实时快照；非 input 帧或损坏 JSON 返回 null。 */
    fun parseInputPush(raw: String): InputPushEvent? {
        return try {
            val json = JSONObject(raw)
            if (json.optString("t") != "input") return null
            val rawCursor = json.optInt("cursor", -1)
            InputPushEvent(
                ok = json.optBoolean("ok"),
                text = json.optString("text"),
                cursor = if (rawCursor >= 0) rawCursor else null,
                rev = json.optLong("rev", 0L),
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** Mac 端 InputSocket 主动推送的输入框实时快照（`{"t":"input",...}`）。 */
data class InputPushEvent(
    val ok: Boolean,
    val text: String,
    val cursor: Int?,
    val rev: Long,
)

/**
 * Backseat Mac 端 InputSocket.swift 的 Android 客户端。
 *
 * 生命周期：`connect()` → 自动重连（退避 0.5s/1s/2s/4s/8s，±15% 抖动，上限 10s）→ `close()`。
 *  - 连接地址：`ws://<host>:<HTTP 端口 + 1>/`（OkHttp 的 newWebSocket 使用 http URL 完成 Upgrade，
 *    这等价于 `ws://…`；wss 未使用，Mac 端是局域网明文）。
 *  - 首条消息：`{"t":"hello","token":…}`；Mac 端不返回确认，写出 hello 后即进入 [InputSocketState.Connected]。
 *    鉴权失败时 Mac 会直接断开，表现为 onFailure → 退避重连。
 *  - [state] 是可收集的 StateFlow，UI 据此展示连接态；所有回调里的异常都被吞掉，不会崩溃。
 *  - [send] 线程安全（内部锁 + OkHttp 的发送队列），只在已连接时返回 true；未连接/队列关闭返回 false，
 *    由调用方决定是否回退 HTTP。
 *  - [close] 取消重连协程、关闭连接并释放专用 OkHttpClient 资源；之后不再重连。
 *
 * 独立 OkHttpClient：长读超时（0），与 HTTP 的 12s 超时互不影响。
 * 不启用客户端 WebSocket ping：Mac 的 NWProtocolWebSocket 在 `autoReplyPing` 下与 OkHttp ping
 * 组合会每约 20s 以 EOFException 断开（真机日志实测 12:40:51 / 12:41:11 / 12:41:32），
 * 断线期间的滚动会退回 HTTP 产生卡顿；局域网连接改为依赖 TCP 断线检测与自动重连。
 */
class InputSocketClient(
    host: String,
    httpPort: Int,
    private val token: String,
    private val onTextMessage: ((String) -> Unit)? = null,
) {
    private val cleanHost: String = normalizeHost(host)
    private val httpPort: Int = httpPort
    private val socketPort: Int = InputSocketProtocol.socketPort(httpPort)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<InputSocketState>(InputSocketState.Idle)
    val state: StateFlow<InputSocketState> = _state.asStateFlow()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val lock = Any()

    @Volatile
    private var closed = false

    // 以下字段只在持有 lock 时读写。
    private var webSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var attempt = 0
    private var generation = 0L

    /**
     * 发起连接。已连接/连接中时是空操作；在等待退避重连或已断开时立即尝试一次。
     * 配置无效（空 host / 空 token / 端口越界）时只更新状态为 Disconnected，不抛异常。
     */
    fun connect() {
        synchronized(lock) {
            if (closed) return
            val invalid = configError()
            if (invalid != null) {
                publishLocked(InputSocketState.Disconnected(reason = invalid))
                return
            }
            if (webSocket != null) return
            reconnectJob?.cancel()
            reconnectJob = null
            openLocked()
        }
    }

    /**
     * 发送一条文本帧。只在 WebSocket 已连接（hello 已写出）时返回 true。
     * 线程安全：多线程同时 send 时按进入锁的顺序写出，不会与 hello 抢跑。
     * 任何异常/队列关闭都返回 false，不抛出。
     */
    fun send(text: String): Boolean {
        if (text.isEmpty()) return false
        synchronized(lock) {
            if (closed || _state.value !is InputSocketState.Connected) return false
            val ws = webSocket ?: return false
            return try {
                ws.send(text)
            } catch (_: Exception) {
                false
            }
        }
    }

    /** 手动断开并清理（幂等）。离开 Composable 时调用。 */
    fun close() {
        val ws: WebSocket?
        synchronized(lock) {
            if (closed) return
            closed = true
            reconnectJob?.cancel()
            reconnectJob = null
            ws = webSocket
            webSocket = null
            generation++
            publishLocked(InputSocketState.Closed)
        }
        if (ws != null) {
            try {
                ws.close(CLOSE_CODE_NORMAL, "bye")
            } catch (_: Exception) {
                // 已断开：忽略，下面的 cancel 兜底。
            }
            // 给关闭帧一点写出时间，再强制取消，避免服务端不回 close 时残留一条长连接。
            // 不能在调用线程（通常是主线程）里 sleep，所以用一个短命守护线程。
            Thread({
                try {
                    Thread.sleep(CLOSE_GRACE_MS)
                } catch (_: InterruptedException) {
                    // 提前唤醒也继续 cancel。
                }
                try {
                    ws.cancel()
                } catch (_: Exception) {
                    // 已关闭。
                }
            }, "backseat-ws-close").apply {
                isDaemon = true
                start()
            }
        }
        scope.cancel()
        try {
            client.dispatcher.executorService.shutdown()
        } catch (_: Exception) {
        }
        try {
            client.connectionPool.evictAll()
        } catch (_: Exception) {
        }
    }

    /** 必须在持有 lock 时调用。 */
    private fun openLocked() {
        val url: HttpUrl = try {
            // OkHttp 的 WebSocket 握手使用 http(s) URL；Request.Builder.url("ws://…") 内部也是转成 http://。
            HttpUrl.Builder()
                .scheme("http")
                .host(cleanHost)
                .port(socketPort)
                .encodedPath("/")
                .build()
        } catch (e: Exception) {
            publishLocked(InputSocketState.Disconnected(reason = "地址无效：${e.describe()}"))
            return
        }
        publishLocked(InputSocketState.Connecting)
        val gen = ++generation
        val request = Request.Builder().url(url).build()
        try {
            webSocket = client.newWebSocket(request, listener(gen))
        } catch (e: Exception) {
            webSocket = null
            scheduleReconnectLocked(gen, "无法连接：${e.describe()}")
        }
    }

    private fun listener(gen: Long): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            var helloOk = false
            synchronized(lock) {
                if (!closed && gen == generation && this@InputSocketClient.webSocket === webSocket) {
                    helloOk = try {
                        webSocket.send(InputSocketProtocol.hello(token))
                    } catch (_: Exception) {
                        false
                    }
                    if (helloOk) {
                        publishLocked(InputSocketState.Connected(socketPort))
                        // 只有连接稳定存活一小段时间后才清零重试计数：
                        // 鉴权失败时 Mac 会在 hello 后立刻断开，此时握手虽然成功，但退避仍应继续增长。
                        scope.launch {
                            delay(STABLE_CONNECTION_MS)
                            synchronized(lock) {
                                if (!closed && gen == generation && this@InputSocketClient.webSocket === webSocket) {
                                    attempt = 0
                                }
                            }
                        }
                    }
                }
            }
            if (!helloOk) {
                // 旧连接/已关闭：静默取消。当前连接 hello 失败：cancel 会触发 onFailure 并走重连。
                try {
                    webSocket.cancel()
                } catch (_: Exception) {
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            runCatching { onTextMessage?.invoke(text) }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            // 回应服务端的关闭帧；随后 onClosed 会调度重连。
            try {
                webSocket.close(CLOSE_CODE_NORMAL, null)
            } catch (_: Exception) {
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            handleClosed(gen, reason.ifBlank { "连接已关闭" })
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            handleClosed(gen, t.describe())
        }
    }

    private fun handleClosed(gen: Long, reason: String?) {
        synchronized(lock) {
            if (closed || gen != generation) return
            webSocket = null
            scheduleReconnectLocked(gen, reason ?: "连接已断开")
        }
    }

    /** 必须在持有 lock 时调用。 */
    private fun scheduleReconnectLocked(gen: Long, reason: String) {
        attempt += 1
        val base = (BASE_RETRY_DELAY_MS shl (attempt - 1).coerceAtMost(MAX_BACKOFF_SHIFT))
            .coerceAtMost(MAX_RETRY_DELAY_MS)
        val delayMs = (base * Random.nextDouble(0.85, 1.15)).toLong().coerceAtLeast(100L)
        publishLocked(
            InputSocketState.Disconnected(
                reason = reason,
                retryInMs = delayMs,
                attempt = attempt,
            ),
        )
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            synchronized(lock) {
                if (closed || gen != generation || webSocket != null) return@launch
                openLocked()
            }
        }
    }

    /** 必须在持有 lock 时调用。 */
    private fun publishLocked(newState: InputSocketState) {
        _state.value = newState
    }

    private fun configError(): String? = when {
        cleanHost.isBlank() -> "未配置 Mac 地址"
        token.isBlank() -> "尚未配对（缺少 token）"
        socketPort !in 1..65535 -> "端口无效（HTTP $httpPort）"
        else -> null
    }

    private fun Throwable.describe(): String =
        message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

    private companion object {
        const val CONNECT_TIMEOUT_SECONDS = 5L
        const val WRITE_TIMEOUT_SECONDS = 8L
        const val BASE_RETRY_DELAY_MS = 500L
        const val MAX_BACKOFF_SHIFT = 5
        const val MAX_RETRY_DELAY_MS = 10_000L
        const val CLOSE_CODE_NORMAL = 1000
        const val CLOSE_GRACE_MS = 250L

        /** 连接稳定存活这么久才把重试计数清零（避免“握手成功但立刻被踢”导致退避失效）。 */
        const val STABLE_CONNECTION_MS = 2_000L

        fun normalizeHost(host: String): String = host.trim()
            .removePrefix("ws://")
            .removePrefix("wss://")
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
    }
}
