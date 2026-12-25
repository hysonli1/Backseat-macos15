package dev.backseat.android.feature.trackpad

import android.os.SystemClock
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.InputSocketClient
import dev.backseat.android.data.InputSocketProtocol
import dev.backseat.android.data.InputSocketState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 触控板的网络发送器（v2：WebSocket 8788 优先，HTTP 8787 回退）。
 *
 * - 手势回调只做浮点累积，不直接发请求；
 * - 最多每 [SOCKET_FLUSH_INTERVAL_MS]（WS 已连接，约 60fps）或 [HTTP_FLUSH_INTERVAL_MS]（HTTP 回退，约 30fps）
 *   把累积量取整成一帧，经单个 worker 按 FIFO 顺序发送，既避免“每像素一次请求”，也保证
 *   “先移动到位再点击 / 先移动到位再抬起”的顺序；
 * - [Command.Mouse] / [Command.Scroll] / [Command.Click] 优先走 WebSocket，发送失败（未连接、队列满）时回退
 *   [BackseatApi] 的 HTTP 接口；HTTP 回退期间状态文案带“（HTTP 回退）”；
 * - [Command.Down] / [Command.Up] / [Command.Zoom] / [Command.Fling] 仅 WebSocket 支持，断开时丢弃，不做 HTTP 回退；
 * - 三/四指轻扫（[multiFinger]）：按键优先走 WS 的 key 帧，断开时回退 HTTP `/api/key`；
 *   打开 App（`app:` 前缀，Mac 端仅允许 Mission Control / Apps）仅 WebSocket 支持，断开时通过 onError 提示；
 * - 长按拖拽按下后（[mouseDown]）到抬起（[mouseUp]）之间，移动帧与 up 只走 WebSocket：
 *   如果此时连接断开，不会回退 HTTP（避免没有按下按钮就移动指针，或让 Mac 一直处于按下状态）。
 *   连接断开期间即使是手势层晚一步才发现，[Command.Down] 过但未发出 [Command.Up]，重连成功后会先补发一次 `up`，
 *   防止 Mac 端左键卡在按下状态；
 * - 所有协程都在调用方传入的 scope（rememberCoroutineScope 创建）里运行；
 * - 网络慢时最多排队 [MAX_QUEUED_MOTION] 帧移动/滚动/缩放，其余先留在累积量里等 worker 腾出空位；
 * - 离开界面时调用 [close]：尽量先补发 `up`，再取消 worker、待发送帧、队列与 socket 状态监听。
 */
internal class TrackpadInputSender(
    private val api: BackseatApi,
    private val host: String,
    private val port: Int,
    private val token: String,
    private val socket: InputSocketClient,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private sealed interface Command {
        data class Mouse(val dx: Int, val dy: Int) : Command
        data class Scroll(val dx: Int, val dy: Int) : Command
        data class Click(val right: Boolean, val state: Int) : Command
        data class Zoom(val d: Int) : Command
        data class Fling(val dx: Int, val dy: Int) : Command
        data object Down : Command
        data object Up : Command
        data class Key(val key: String) : Command
        data class OpenApp(val app: String) : Command
    }

    private val lock = Any()

    // 以下累积量都只在持有 lock 时读写。
    private var mouseX = 0f
    private var mouseY = 0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var zoomAcc = 0f
    private var flushJob: Job? = null
    private var lastFlushAt = 0L
    private var queuedMotion = 0

    /** 已调用 [mouseDown]、尚未调用 [mouseUp]。 */
    private var dragActive = false

    /** Mac 端可能仍处于按下状态（down 可能已经发出，但 up 还没确认发出）：重连后要补发 up。 */
    private var releaseNeeded = false

    /** 重连时已经替当前拖拽补发过 up，但手势层还没结束：此期间丢弃移动帧，等手势层调 [mouseUp]。 */
    private var dragBroken = false

    @Volatile
    private var closed = false

    private val queue = Channel<Command>(Channel.UNLIMITED)

    /** 当前是否可以用仅 WebSocket 支持的手势（长按拖拽 / 捏合缩放 / 惯性）。 */
    val socketReady: Boolean
        get() = !closed && socket.state.value is InputSocketState.Connected

    private val monitor: Job = scope.launch {
        socket.state.collect { state ->
            trackpadLog("socket state=$state")
            if (state is InputSocketState.Connected) {
                onSocketConnected()
            } else if (state is InputSocketState.Disconnected) {
                // 断开即丢弃尚未发出的缩放余量，避免重连后突然补放大/缩小。
                synchronized(lock) { zoomAcc = 0f }
            }
        }
    }

    private val worker: Job = scope.launch {
        for (command in queue) {
            if (closed) break
            try {
                handle(command)
            } catch (e: CancellationException) {
                // 离开界面 / scope 取消：不要吞掉取消，也不要报成网络错误。
                throw e
            } catch (e: Exception) {
                trackpadLog("command error ${command::class.simpleName}: ${e.message}")
                onError(e.message ?: "网络错误")
            } finally {
                onCommandDone(command)
            }
        }
    }

    private suspend fun handle(command: Command) {
        when (command) {
            is Command.Mouse -> {
                if (isDragBroken()) return // 重连时已替本次拖拽补发 up：残余位移丢弃，直到手势层结束拖拽。
                val sent = socketSend(InputSocketProtocol.mouse(command.dx, command.dy))
                when {
                    sent -> onStatus(if (isDragActive()) "拖拽中" else "移动指针")
                    isDragActive() -> Unit // 拖拽中只走 WS；断线时不回退 HTTP，也不报错刷屏。
                    else -> {
                        api.mouse(host, port, token, command.dx, command.dy)
                        onStatus("移动指针（HTTP 回退）")
                    }
                }
            }

            is Command.Scroll -> {
                val sent = socketSend(InputSocketProtocol.scroll(command.dx, command.dy))
                trackpadLog(
                    "send scroll dx=${command.dx} dy=${command.dy} via=${if (sent) "ws" else "http"} " +
                        "socket=${socket.state.value::class.simpleName} t=${SystemClock.uptimeMillis()}",
                )
                if (sent) {
                    onStatus("滚动")
                } else {
                    api.scroll(host, port, token, dx = command.dx, dy = command.dy)
                    onStatus("滚动（HTTP 回退）")
                }
            }

            is Command.Click -> {
                val label = clickLabel(command)
                if (socketSend(InputSocketProtocol.click(command.right, command.state))) {
                    onStatus(label)
                } else {
                    api.click(host, port, token, right = command.right, state = command.state)
                    onStatus("$label（HTTP 回退）")
                }
            }

            is Command.Zoom -> {
                // 仅 WebSocket：断开时直接丢弃，UI 已明示禁用。
                if (socketSend(InputSocketProtocol.zoom(command.d))) onStatus("缩放")
            }

            is Command.Fling -> {
                // 仅 WebSocket：HTTP 回退发送大段 fling 会变成一次性大滚动，没有平滑惯性。
                val sent = socketSend(InputSocketProtocol.fling(command.dx, command.dy))
                trackpadLog(
                    "send fling dx=${command.dx} dy=${command.dy} via=${if (sent) "ws" else "dropped"} " +
                        "t=${SystemClock.uptimeMillis()}",
                )
                if (sent) onStatus("惯性滚动")
            }

            Command.Down -> {
                if (socketSend(InputSocketProtocol.DOWN)) {
                    synchronized(lock) { dragBroken = false }
                    onStatus("按住拖拽")
                }
            }

            Command.Up -> {
                if (socketSend(InputSocketProtocol.UP)) {
                    synchronized(lock) { releaseNeeded = false }
                    onStatus("结束拖拽")
                }
            }

            is Command.Key -> {
                // 三/四指轻扫的按键动作：WS 已连接优先走 WS 的 key 帧，断开时回退 HTTP /api/key。
                val label = "快捷键：${command.key}"
                if (socketSend(MultiFingerSocketProtocol.key(command.key))) {
                    onStatus(label)
                } else {
                    api.key(host, port, token, command.key)
                    onStatus("$label（HTTP 回退）")
                }
            }

            is Command.OpenApp -> {
                // 打开 Mac 系统界面（如调度中心）没有 HTTP 接口，只能走 WebSocket 的 open 帧。
                if (socketSend(MultiFingerSocketProtocol.open(command.app))) {
                    onStatus("打开 ${command.app}")
                } else {
                    onError("打开「${command.app}」需要 WebSocket 连接")
                }
            }
        }
    }

    /** 累加一次单指位移（像素，未乘灵敏度）。 */
    fun moveBy(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        synchronized(lock) {
            if (closed) return
            mouseX += dx
            mouseY += dy
            scheduleFlushLocked()
        }
    }

    /** 累加一次双指滚动位移（像素，已乘增益并换向）。 */
    fun scrollBy(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        synchronized(lock) {
            if (closed) return
            scrollX += dx
            scrollY += dy
            scheduleFlushLocked()
        }
    }

    /** 累加一次捏合缩放量（已乘增益；>0 放大）。仅 WS 可用时才会真正发出。 */
    fun zoomBy(amount: Float) {
        if (amount == 0f || amount.isNaN() || amount.isInfinite()) return
        synchronized(lock) {
            if (closed) return
            zoomAcc += amount
            scheduleFlushLocked()
        }
    }

    /** 手势结束：立刻把还没到发送时刻的累积量取整入队。 */
    fun flushNow() {
        synchronized(lock) {
            if (closed) return
            cancelFlushLocked()
            enqueueMotionLocked(force = true)
        }
    }

    /** 点击：先把未发出的移动入队，再排入点击，保持 FIFO 顺序。 */
    fun click(right: Boolean, state: Int) {
        synchronized(lock) {
            if (closed) return
            cancelFlushLocked()
            enqueueMotionLocked(force = true)
            queue.trySend(Command.Click(right = right, state = state.coerceIn(1, 3)))
        }
    }

    /**
     * 按住拖拽：先把未发出的移动/滚动入队，再发 `down`。
     * 调用前应确认 [socketReady]（断开时 UI 禁用该手势）；即使这里连接刚好断开，也不会改走 HTTP。
     */
    fun mouseDown() {
        synchronized(lock) {
            if (closed) return
            cancelFlushLocked()
            enqueueMotionLocked(force = true)
            dragActive = true
            dragBroken = false
            releaseNeeded = true
            queue.trySend(Command.Down)
        }
    }

    /**
     * 松手：先把残余位移入队，再发 `up`。`up` 没发出去时会保持 [releaseNeeded]，
     * 等 WebSocket 重连后自动补发，避免 Mac 左键卡在按下状态。
     */
    fun mouseUp() {
        synchronized(lock) {
            if (closed) return
            dragActive = false
            dragBroken = false
            cancelFlushLocked()
            enqueueMotionLocked(force = true)
            queue.trySend(Command.Up)
        }
    }

    /**
     * 双指松开：先冲刷残余滚动，再发 `fling`（dx/dy 为惯性位移，服务端 clamp 到 ±3000）。
     * 传 0,0 用于让 Mac 端结束本次滚动手势；仅 WS 可用时有效。
     */
    fun fling(dx: Int, dy: Int) {
        synchronized(lock) {
            if (closed) return
            cancelFlushLocked()
            enqueueMotionLocked(force = true)
            queue.trySend(
                Command.Fling(
                    dx = dx.coerceIn(-InputSocketProtocol.MAX_DELTA, InputSocketProtocol.MAX_DELTA),
                    dy = dy.coerceIn(-InputSocketProtocol.MAX_DELTA, InputSocketProtocol.MAX_DELTA),
                ),
            )
        }
    }

    /**
     * 三/四指轻扫：先把未发出的移动帧入队，再按 FIFO 发送按键或打开 App。
     * 按键在 WS 断开时回退 HTTP `/api/key`；打开 App 仅 WebSocket 支持（Mac 端只允许 Mission Control / Apps）。
     */
    fun multiFinger(command: MultiFingerCommand) {
        synchronized(lock) {
            if (closed) return
            cancelFlushLocked()
            enqueueMotionLocked(force = true)
            queue.trySend(
                when (command) {
                    is MultiFingerCommand.Key -> Command.Key(command.key)
                    is MultiFingerCommand.OpenApp -> Command.OpenApp(command.app)
                },
            )
        }
    }

    /** 离开 Composable 时清理：尽量补发 up，然后取消未发送帧、worker、监听与队列，不阻塞 UI 线程。 */
    fun close() {
        val shouldReleaseUp: Boolean
        synchronized(lock) {
            if (closed) return
            shouldReleaseUp = dragActive || releaseNeeded || dragBroken
            closed = true
            dragActive = false
            dragBroken = false
            flushJob?.cancel()
            flushJob = null
            mouseX = 0f
            mouseY = 0f
            scrollX = 0f
            scrollY = 0f
            zoomAcc = 0f
        }
        // 尽量让 Mac 端松手；真正的连接关闭由调用方随后执行 socket.close()。
        if (shouldReleaseUp) {
            try {
                socket.send(InputSocketProtocol.UP)
            } catch (_: Exception) {
            }
        }
        queue.close()
        worker.cancel()
        monitor.cancel()
    }

    private fun socketSend(text: String): Boolean = !closed && socket.send(text)
    private fun isDragActive(): Boolean = synchronized(lock) { dragActive || dragBroken }

    private fun isDragBroken(): Boolean = synchronized(lock) { dragBroken }

    /** WebSocket 重连成功：若之前 down 过而 up 未送达，先补一个 up。 */
    private fun onSocketConnected() {
        synchronized(lock) {
            if (closed) return
            if (dragActive) dragBroken = true
            if (releaseNeeded || dragActive || dragBroken) {
                mouseX = 0f
                mouseY = 0f
                flushJob?.cancel()
                flushJob = null
                queue.trySend(Command.Up)
            }
        }
    }

    /** 必须在持有 lock 时调用。 */
    private fun cancelFlushLocked() {
        flushJob?.cancel()
        flushJob = null
    }

    /** 必须在持有 lock 时调用。 */
    private fun scheduleFlushLocked() {
        if (flushJob?.isActive == true) return
        // 距上一帧已经够久就立即发这一帧（手势第一帧不额外等待），否则等够剩余间隔。
        // WS 已连接时间隔更短（约 60fps）；HTTP 回退沿用原来的 33ms（约 30fps）。
        val now = SystemClock.uptimeMillis()
        val interval = if (socketReady) SOCKET_FLUSH_INTERVAL_MS else HTTP_FLUSH_INTERVAL_MS
        val wait = (interval - (now - lastFlushAt)).coerceAtLeast(0L)
        if (wait == 0L) {
            enqueueMotionLocked()
            return
        }
        flushJob = scope.launch {
            delay(wait)
            synchronized(lock) {
                flushJob = null
                if (!closed) enqueueMotionLocked()
            }
        }
    }

    /** 必须在持有 lock 时调用；取整数部分发送，小数零头留给下一帧，避免累积漂移。 */
    private fun enqueueMotionLocked(force: Boolean = false) {
        // 背压：网络慢时队列里最多保留 MAX_QUEUED_MOTION 个移动帧，其余先留在累积量里，
        // 等 worker 完成一条命令后再合并发送；否则断网/卡顿期间拖拽会把队列越堆越长。
        if (!force && queuedMotion >= MAX_QUEUED_MOTION) return
        val mdx = mouseX.toInt()
        val mdy = mouseY.toInt()
        if (mdx != 0 || mdy != 0) {
            mouseX -= mdx
            mouseY -= mdy
            queuedMotion += 1
            queue.trySend(Command.Mouse(dx = mdx, dy = mdy))
        }
        val sdx = scrollX.toInt()
        val sdy = scrollY.toInt()
        if (sdx != 0 || sdy != 0) {
            scrollX -= sdx
            scrollY -= sdy
            queuedMotion += 1
            queue.trySend(Command.Scroll(dx = sdx, dy = sdy))
        }
        if (zoomAcc != 0f) {
            if (!socketReady) {
                // 缩放仅 WebSocket 可用：断开时丢弃累积量，避免重连后突然来一次大缩放。
                zoomAcc = 0f
            } else if (queuedMotion < MAX_QUEUED_MOTION || force) {
                val z = zoomAcc.toInt()
                    .coerceIn(-InputSocketProtocol.MAX_ZOOM, InputSocketProtocol.MAX_ZOOM)
                if (z != 0) {
                    zoomAcc -= z
                    queuedMotion += 1
                    queue.trySend(Command.Zoom(z))
                } else if (abs(zoomAcc) >= 1f) {
                    // 超过单帧上限的余量留在 zoomAcc，等下一帧继续发（实际很难达到）。
                }
            }
        }
        lastFlushAt = SystemClock.uptimeMillis()
    }

    private fun hasPendingMotionLocked(): Boolean =
        mouseX.toInt() != 0 || mouseY.toInt() != 0 ||
            scrollX.toInt() != 0 || scrollY.toInt() != 0 ||
            (socketReady && zoomAcc.toInt() != 0)

    /** worker 每完成一条命令（成功或失败）后调用：移动帧腾出空位就继续发送累积量。 */
    private fun onCommandDone(command: Command) {
        synchronized(lock) {
            if (command is Command.Mouse || command is Command.Scroll || command is Command.Zoom) {
                queuedMotion = (queuedMotion - 1).coerceAtLeast(0)
            }
            if (closed) return
            if (queuedMotion < MAX_QUEUED_MOTION && hasPendingMotionLocked()) {
                scheduleFlushLocked()
            }
        }
    }

    private fun clickLabel(click: Command.Click): String = when {
        click.right -> "右键单击"
        click.state <= 1 -> "左键单击"
        click.state == 2 -> "左键双击"
        else -> "左键 ${click.state} 连击"
    }

    private companion object {
        /** WebSocket 每帧最小间隔（约 60fps）：常连接发送很快，贴近 iOS 的 12–16ms 节流。 */
        const val SOCKET_FLUSH_INTERVAL_MS = 16L

        /** HTTP 回退每帧最小间隔（约 30fps）：沿用 v1 的 33ms，避免每个请求都新建连接。 */
        const val HTTP_FLUSH_INTERVAL_MS = 33L

        const val MAX_QUEUED_MOTION = 2
    }
}
