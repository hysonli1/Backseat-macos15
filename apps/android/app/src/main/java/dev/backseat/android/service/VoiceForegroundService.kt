package dev.backseat.android.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.backseat.android.MainActivity

/**
 * 按住说话期间的麦克风前台服务（T2.5）。
 *
 * 职责只有一个：在 App 按住说话时把进程提升为 `microphone` 类型的前台服务，并显示一条
 * 常驻通知，让 Android 14+（targetSdk 35）在切后台/息屏时仍允许短时间内继续录音。
 * 真正的录音 / 上传仍由 `BackseatViewModel` 与 `VoiceSession` 负责，本服务不持有 token、
 * 不访问网络、不自行开始或结束麦克风。
 *
 * 接线方式（Lead 在 ViewModel / Activity 中完成）：
 * 1. `startTalk()` 通过权限校验后调用 [start]；`stopTalk()` / `cancelTalk()` / 出错 / 断开 /
 *    `onCleared()` 时调用 [stop]。**不要**在 Activity onPause/onStop 时调用 [stop]，否则切后台
 *    或息屏时前台服务会立刻消失。
 * 2. 在 ViewModel 中注册 [setTalkActionListener]，把通知里的「结束并发送」「取消」翻译成
 *    `stopTalk()` / `cancelTalk()`；`onCleared()` 时传 `null` 反注册。没有注册 listener 时，
 *    通知动作只会关闭通知/服务，不会通知 ViewModel 结束或取消这一轮录音。
 * 3. Manifest 已声明：`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、
 *    `POST_NOTIFICATIONS` 权限与 `.service.VoiceForegroundService`
 *    （`foregroundServiceType="microphone"`, `exported="false"`）。
 *
 * 兼容性：
 * - API 29+ 使用带 [ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE] 的 `startForeground`；
 *   API 26–28 使用两参数版本（manifest 中的 microphone 类型会被旧系统忽略）。
 * - API 33+ 未授予 `POST_NOTIFICATIONS` 时仍可启动前台服务（系统只隐藏通知，任务管理器里仍可见），
 *   因此 [start] 不把通知权限作为启动前提；[onError] 会收到任何启动失败的可读原因。
 * - API 31+ 从后台调用 `startForegroundService` 可能抛 `ForegroundServiceStartNotAllowedException`；
 *   API 34+ 缺少类型/权限可能抛 `SecurityException`。这些都在 [start] / [onStartCommand] 内捕获，
 *   从不崩溃，并通过返回值 / [onError] 上报。
 * - 本服务要求调用方已有 `RECORD_AUDIO` 运行时权限（[start] 会预检）。
 */
class VoiceForegroundService : Service() {

    /**
     * 通知动作回调。与 [VoiceForegroundService] 同进程；ViewModel 注册后应保留到 `onCleared()`。
     *
     * 回调在服务的主线程触发，ViewModel 中直接调用 `stopTalk()` / `cancelTalk()` 即可
     * （它们本身是线程安全的：只更新 StateFlow 并启动协程）。回调抛出的异常会被捕获并记录，
     * 不会导致服务崩溃。
     */
    interface TalkActionListener {
        /** 用户点了通知里的「结束并发送」：对应 ViewModel 的 `stopTalk()`。 */
        fun onStopRequested()

        /** 用户点了通知里的「取消」：对应 ViewModel 的 `cancelTalk()`（通知 Mac 丢弃这一轮）。 */
        fun onCancelRequested()
    }

    override fun onCreate() {
        super.onCreate()
        ensureVoiceChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startVoiceForeground()
            ACTION_REQUEST_STOP -> {
                dispatchStopRequested()
                finishService()
            }
            ACTION_REQUEST_CANCEL -> {
                dispatchCancelRequested()
                finishService()
            }
            else -> {
                // 未知动作或系统以 null intent 重建（本服务返回 START_NOT_STICKY，正常不会发生）：
                // 不在缺少正在进行的录音时强行留在前台。
                finishService()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务里划掉 App：取消这一轮并结束通知，避免残留麦克风前台服务。
        // 若 ViewModel 已经被销毁，listener 可能为 null，此时仅完成服务清理。
        dispatchCancelRequested()
        finishService()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        cancelVoiceNotification(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startVoiceForeground() {
        val notification = buildVoiceNotification(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID_VOICE,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID_VOICE, notification)
            }
            running = true
            // 启动成功后不再需要错误回调，避免静态引用长期持有 ViewModel。
            errorCallback = null
        } catch (e: Exception) {
            running = false
            val message = "语音前台服务启动失败：${e.message ?: e.javaClass.simpleName}"
            Log.w(TAG, message, e)
            finishService()
            reportError(message)
        }
    }

    private fun finishService() {
        running = false
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }.onFailure { Log.w(TAG, "stopForeground 失败", it) }
        cancelVoiceNotification(this)
        stopSelf()
    }

    private fun dispatchStopRequested() {
        val listener = talkActionListener
        if (listener == null) {
            Log.w(TAG, "未注册 TalkActionListener，忽略通知中的「结束并发送」")
            return
        }
        runCatching { listener.onStopRequested() }
            .onFailure { Log.w(TAG, "TalkActionListener.onStopRequested 抛出异常", it) }
    }

    private fun dispatchCancelRequested() {
        val listener = talkActionListener
        if (listener == null) {
            Log.w(TAG, "未注册 TalkActionListener，忽略通知中的「取消」")
            return
        }
        runCatching { listener.onCancelRequested() }
            .onFailure { Log.w(TAG, "TalkActionListener.onCancelRequested 抛出异常", it) }
    }

    companion object {
        private const val TAG = "VoiceFgService"

        /** 语音输入通知渠道（重要性 LOW：常驻、安静、不打断）。 */
        const val CHANNEL_ID_VOICE: String = "backseat_voice"

        /** 语音前台服务通知 ID；审批通知使用 2000+ 区间，互不冲突。 */
        const val NOTIFICATION_ID_VOICE: Int = 1001

        /** 由 [start] 发出，进入前台并显示「正在说话」。 */
        const val ACTION_START: String = "dev.backseat.android.service.action.START_VOICE"

        /** 通知动作「结束并发送」；只通过 PendingIntent 发回本服务。 */
        const val ACTION_REQUEST_STOP: String = "dev.backseat.android.service.action.REQUEST_STOP_VOICE"

        /** 通知动作「取消」；只通过 PendingIntent 发回本服务。 */
        const val ACTION_REQUEST_CANCEL: String = "dev.backseat.android.service.action.REQUEST_CANCEL_VOICE"

        private const val REQUEST_CODE_OPEN = 1
        private const val REQUEST_CODE_STOP = 2
        private const val REQUEST_CODE_CANCEL = 3

        private const val PI_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        /** 最近一次 [start] 传入的错误回调；启动成功或服务停止后清空，不持有 Activity。 */
        @Volatile
        private var errorCallback: ((String) -> Unit)? = null

        /** 通知动作回调；由 ViewModel 通过 [setTalkActionListener] 注册 / 反注册。 */
        @Volatile
        private var talkActionListener: TalkActionListener? = null

        @Volatile
        private var running: Boolean = false

        /**
         * 启动（或刷新）语音前台服务。应在用户按住说话且 App 仍处于前台时调用。
         *
         * 同步失败（缺少 `RECORD_AUDIO`、系统拒绝从后台启动等）会直接调用 [onError] 并返回 false；
         * 服务内部 `startForeground` 异步失败时，同样通过最近一次传入的 [onError] 回调上报，
         * 并自动停止服务。回调可能在主线程或调用线程触发，请不要在其中做阻塞操作。
         * 回调仅保存到本次启动成功/失败或 [stop] 为止，不要让它捕获 Activity 或 View。
         *
         * @param context 任意 Context（内部使用 applicationContext）。
         * @param onError 可选；收到可读的中文错误文案，用于更新 ViewModel 的 error/status。
         * @return true 表示已把启动请求交给系统（并不代表 `startForeground` 已完成）；
         *   false 表示同步预检或请求失败，错误原因已通过 [onError] 给出（若提供）。
         */
        @JvmStatic
        @JvmOverloads
        fun start(context: Context, onError: ((String) -> Unit)? = null): Boolean {
            val app = context.applicationContext ?: context
            errorCallback = onError
            if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                running = false
                reportError("缺少麦克风权限（RECORD_AUDIO），无法启动语音前台服务")
                return false
            }
            return try {
                val intent = Intent(app, VoiceForegroundService::class.java).setAction(ACTION_START)
                // 只会在 Activity 前台按住说话时调用；用 startService 而不是
                // startForegroundService，避免「启动后立刻松手 → stopService()」
                // 触发 ForegroundServiceDidNotStartInTimeException。服务在
                // onStartCommand 内立即 startForeground()，之后切后台仍保持前台服务。
                app.startService(intent)
                true
            } catch (e: Exception) {
                // API 31+: ForegroundServiceStartNotAllowedException；其它版本：SecurityException 等。
                running = false
                reportError("无法启动语音前台服务：${e.message ?: e.javaClass.simpleName}")
                false
            }
        }

        /**
         * 停止语音前台服务并移除通知。可在任何线程、任何位置（包括 ViewModel.onCleared）调用；
         * 服务未运行时是安全的空操作。不会结束 ViewModel 的录音逻辑——调用方负责先/同时结束它。
         */
        @JvmStatic
        fun stop(context: Context) {
            val app = context.applicationContext ?: context
            running = false
            errorCallback = null
            try {
                app.stopService(Intent(app, VoiceForegroundService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "停止语音前台服务失败", e)
            }
            cancelVoiceNotification(app)
        }

        /**
         * 注册 / 反注册通知动作回调。ViewModel `init` 中注册，`onCleared()` 中传 `null`。
         * 进程内生效；不持久化，进程重启后由新的 ViewModel 重新注册。
         */
        @JvmStatic
        fun setTalkActionListener(listener: TalkActionListener?) {
            talkActionListener = listener
        }

        /**
         * 当前进程内语音前台服务是否处于运行态（尽力而为，仅用于 UI/调试）。
         * 服务刚被请求启动但尚未进入 `onStartCommand` 时可能短暂为 false。
         */
        @JvmStatic
        fun isRunning(): Boolean = running

        /** 创建「语音输入」通知渠道（幂等）。首次调用一般在 `onCreate`。 */
        @JvmStatic
        fun ensureVoiceChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID_VOICE) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID_VOICE,
                "语音输入",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "按住说话期间显示，表示 Backseat 正在使用麦克风"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }

        private fun reportError(message: String) {
            val callback = errorCallback
            errorCallback = null
            if (callback != null) {
                runCatching { callback(message) }
                    .onFailure { Log.w(TAG, "语音前台服务错误回调抛出异常", it) }
            }
        }

        private fun cancelVoiceNotification(context: Context) {
            runCatching {
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_VOICE)
            }.onFailure { Log.w(TAG, "移除语音通知失败", it) }
        }

        private fun buildVoiceNotification(context: Context): Notification {
            ensureVoiceChannel(context)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE_OPEN,
                openIntent,
                PI_FLAGS,
            )

            val stopIntent = Intent(context, VoiceForegroundService::class.java)
                .setAction(ACTION_REQUEST_STOP)
            val stopPendingIntent = PendingIntent.getService(
                context,
                REQUEST_CODE_STOP,
                stopIntent,
                PI_FLAGS,
            )

            val cancelIntent = Intent(context, VoiceForegroundService::class.java)
                .setAction(ACTION_REQUEST_CANCEL)
            val cancelPendingIntent = PendingIntent.getService(
                context,
                REQUEST_CODE_CANCEL,
                cancelIntent,
                PI_FLAGS,
            )

            return NotificationCompat.Builder(context, CHANNEL_ID_VOICE)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("正在说话")
                .setContentText("Backseat 正在使用麦克风 · 点按返回")
                .setContentIntent(openPendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(
                    android.R.drawable.ic_menu_send,
                    "结束并发送",
                    stopPendingIntent,
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "取消",
                    cancelPendingIntent,
                )
                .addAction(
                    android.R.drawable.ic_menu_view,
                    "打开 Backseat",
                    openPendingIntent,
                )
                .build()
        }
    }
}
