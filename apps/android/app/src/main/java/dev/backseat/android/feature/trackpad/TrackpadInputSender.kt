package dev.backseat.android.feature.trackpad

import android.os.SystemClock
import dev.backseat.android.data.BackseatApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 触控板的网络发送器（HTTP v1）。
 *
 * - 手势回调只做浮点累积，不直接发请求；
 * - 最多每 [FLUSH_INTERVAL_MS] 毫秒把累积量取整成一帧，经单个 worker 串行调用 [BackseatApi]，
 *   既避免“每像素一次请求”，也避免同一手势的旧请求晚于新请求到达 Mac；
 * - 点击前先把尚未发出的移动立即入队，保证“先移动到位再点击”的顺序；
 * - 所有协程都在调用方传入的 scope（rememberCoroutineScope 创建）里运行，
 * - 网络慢时最多排队 [MAX_QUEUED_MOTION] 帧移动，其余先留在累积量里等 worker 腾出空位；
 *   点击前和手势结束用 force 冲刷，保证顺序，也避免断网期间堆出海量过期位移；
 *   离开界面时调用 [close] 取消 worker、待发送帧和队列。
 */
internal class TrackpadInputSender(
    private val api: BackseatApi,
    private val host: String,
    private val port: Int,
    private val token: String,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private sealed interface Command {
        data class Mouse(val dx: Int, val dy: Int) : Command
        data class Scroll(val dx: Int, val dy: Int) : Command
        data class Click(val right: Boolean, val state: Int) : Command
    }

    private val lock = Any()

    // 以下累积量都只在持有 lock 时读写。
    private var mouseX = 0f
    private var mouseY = 0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var flushJob: Job? = null
    private var lastFlushAt = 0L
    private var queuedMotion = 0

    @Volatile
    private var closed = false

    private val queue = Channel<Command>(Channel.UNLIMITED)

    private val worker: Job = scope.launch {
        for (command in queue) {
            if (closed) break
            try {
                when (command) {
                    is Command.Mouse -> {
                        api.mouse(host, port, token, command.dx, command.dy)
                        onStatus("移动指针")
                    }
                    is Command.Scroll -> {
                        api.scroll(host, port, token, dx = command.dx, dy = command.dy)
                        onStatus("滚动")
                    }
                    is Command.Click -> {
                        api.click(host, port, token, right = command.right, state = command.state)
                        onStatus(clickLabel(command))
                    }
                }
            } catch (e: CancellationException) {
                // 离开界面 / scope 取消：不要吞掉取消，也不要报成网络错误。
                throw e
            } catch (e: Exception) {
                onError(e.message ?: "网络错误")
            }
            finally {
                onCommandDone(command)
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

    /** 手势结束：立刻把还没到发送时刻的累积量取整入队。 */
    fun flushNow() {
        synchronized(lock) {
            if (closed) return
            flushJob?.cancel()
            flushJob = null
            enqueueMotionLocked(force = true)
        }
    }

    /** 点击：先把未发出的移动入队，再排入点击，保持 FIFO 顺序。 */
    fun click(right: Boolean, state: Int) {
        synchronized(lock) {
            if (closed) return
            flushJob?.cancel()
            flushJob = null
            enqueueMotionLocked(force = true)
            queue.trySend(Command.Click(right = right, state = state.coerceIn(1, 3)))
        }
    }

    /** 离开 Composable 时清理：取消未发送帧、worker 与队列，不阻塞 UI 线程。 */
    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            flushJob?.cancel()
            flushJob = null
            mouseX = 0f
            mouseY = 0f
            scrollX = 0f
            scrollY = 0f
        }
        queue.close()
        worker.cancel()
    }

    /** 必须在持有 lock 时调用。 */
    private fun scheduleFlushLocked() {
        if (flushJob?.isActive == true) return
        // 距上一帧已经够久就立即发这一帧（手势第一帧不额外等待），否则等够剩余间隔。
        val now = SystemClock.uptimeMillis()
        val wait = (FLUSH_INTERVAL_MS - (now - lastFlushAt)).coerceAtLeast(0L)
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
        lastFlushAt = SystemClock.uptimeMillis()
    }

    private fun hasPendingMotionLocked(): Boolean =
        mouseX.toInt() != 0 || mouseY.toInt() != 0 || scrollX.toInt() != 0 || scrollY.toInt() != 0

    /** worker 每完成一条命令（成功或失败）后调用：移动帧腾出空位就继续发送累积量。 */
    private fun onCommandDone(command: Command) {
        synchronized(lock) {
            if (command is Command.Mouse || command is Command.Scroll) {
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
        /**
         * 两帧之间的最小间隔（约 30 fps）。HTTP 每个请求一条连接，比 WebSocket 慢；
         * 33ms 一帧足以让指针跟手，同时把请求量压到几十次/秒以内。
         */
        const val FLUSH_INTERVAL_MS = 33L
        const val MAX_QUEUED_MOTION = 2
    }
}
