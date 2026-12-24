package dev.backseat.android.feature.notifications

import android.annotation.SuppressLint
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.backseat.android.MainActivity
import dev.backseat.android.data.PendingApproval
import dev.backseat.android.feature.approvals.ApprovalDecision
import dev.backseat.android.feature.approvals.ApprovalRisk
import java.security.MessageDigest

/**
 * 审批通知（T4.2）：Claude Code 待审批列表 → 高优先级通知，可在通知栏直接「允许 / 拒绝 / 交回电脑」。
 *
 * 设计要点：
 * - 一条审批一个通知，通知 ID 由审批 id 稳定派生（[approvalNotificationId]），同一 id 再次显示会原地更新；
 *   点击通知打开 [MainActivity]（extras 带 [EXTRA_APPROVAL_ID] 与 [EXTRA_OPEN_TAB] = [TAB_APPROVALS]，
 *   供 Lead 以后做深链到「审批」tab；当前 MainActivity 尚未读取这些 extras，打开后停留在原 tab）。
 * - 审批正文只包含 project / tool / title / detail 与高风险规则名，**绝不包含 host / port / token**。
 *   内联动作需要的 host/port/token 只放在显式、不可变（`FLAG_IMMUTABLE`）的 PendingIntent extras 里，
 *   由系统 PendingIntent 记录持有，并交给同进程、`exported="false"` 的 [ApprovalActionReceiver]；
 *   不写入通知正文、日志或 SharedPreferences（本类的私有偏好只存审批 ID 与内容的 SHA-256 摘要）。
 * - `syncApprovals()` 幂等，建议在每次成功拿到 `/api/state` 后调用；不要用它传入空列表来表示「断网」，
 *   断网/解除配对时保留现有通知或显式调用 [cancelAllApprovals]。待审批从列表消失时自动取消对应通知。
 * - 无 `POST_NOTIFICATIONS`（Android 13+）或用户关闭通知时：所有方法均为无副作用的空操作，不崩溃；
 *   授权后下一次 [syncApprovals] 会自动补发仍在 pending 的审批（已展示过的同一内容用 `onlyAlertOnce` 防打扰）。
 * - 通知内联动作由 [ApprovalActionReceiver] 直接调用 `BackseatApi.approval(...)`（`goAsync` + 协程），
 *   成功后取消该通知并暂时屏蔽同一 id 的滞后轮询；失败时保留原审批通知，并额外发一条普通优先级提示；
 *   若提示也被关闭，用户手动点开 App 即可回退处理。
 * - 不负责轮询、不持有连接状态；审批数据、host/port/token 全部由调用方传入。
 *
 * @see showApproval
 * @see syncApprovals
 * @see cancelApproval
 * @see cancelAllApprovals
 */
object BackseatNotifications {
    private const val TAG = "BackseatNotifications"

    /** 审批通知渠道：高重要性（可横幅 / 响铃 / 振动）。用户可在系统设置里调整。 */
    const val CHANNEL_ID_APPROVALS: String = "backseat_approvals"

    /** 内联审批动作失败等普通提示使用的渠道（默认重要性）。 */
    const val CHANNEL_ID_STATUS: String = "backseat_status"

    /** 审批通知点击 Intent 的 extra：审批 id（String）。 */
    const val EXTRA_APPROVAL_ID: String = "dev.backseat.android.extra.APPROVAL_ID"

    /** 审批/状态通知点击 Intent 的 extra：希望打开的页面提示；目前值只有 [TAB_APPROVALS]。 */
    const val EXTRA_OPEN_TAB: String = "dev.backseat.android.extra.OPEN_TAB"

    /** [EXTRA_OPEN_TAB] 的取值：审批页。MainActivity 读取后可切到「审批」tab（可选深链）。 */
    const val TAB_APPROVALS: String = "approvals"

    // 仅本 App 内部使用（显式 Intent + exported=false 的 ApprovalActionReceiver）。
    internal const val ACTION_APPROVAL_DECISION: String = "dev.backseat.android.action.APPROVAL_DECISION"
    internal const val EXTRA_DECISION: String = "dev.backseat.android.extra.DECISION"
    internal const val EXTRA_NOTIFICATION_ID: String = "dev.backseat.android.extra.NOTIFICATION_ID"
    internal const val EXTRA_HOST: String = "dev.backseat.android.extra.HOST"
    internal const val EXTRA_PORT: String = "dev.backseat.android.extra.PORT"
    internal const val EXTRA_TOKEN: String = "dev.backseat.android.extra.TOKEN"

    // 通知 ID 规划：语音前台服务 = 1001；审批 = 2000..101999（由 id 哈希派生）；操作失败提示 = 1090。
    private const val APPROVAL_ID_BASE = 2_000
    private const val APPROVAL_ID_SPAN = 100_000
    private const val NOTIFICATION_ID_ACTION_FAILED = 1_090

    private const val REQUEST_CODE_STATUS_OPEN = 30_001
    private const val ACTION_INDEX_ALLOW = 0
    private const val ACTION_INDEX_DENY = 1
    private const val ACTION_INDEX_TERMINAL = 2
    private const val ACTION_INDEX_OPEN = 3

    private const val MAX_DETAIL_CHARS = 600
    private const val HIGH_RISK_COLOR = 0xFFB3261E.toInt()

    private const val PI_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private const val PREFS_NAME = "backseat_notifications"
    private const val KEY_ACTIVE_IDS = "active_approval_ids"
    private const val KEY_DECIDED_IDS = "decided_approval_ids"
    private const val KEY_SIG_PREFIX = "sig_"

    // ---------------------------------------------------------------------------------------------
    // 权限 / 渠道
    // ---------------------------------------------------------------------------------------------

    /**
     * Android 13+ 是否已授予 `POST_NOTIFICATIONS` 运行时权限；Android 12 及以下恒为 true
     * （这些版本没有该运行时权限）。只判断权限，不判断用户是否在系统设置里关闭了通知。
     *
     * MainActivity 可在进入主界面时对 `Build.VERSION.SDK_INT >= 33` 且本函数返回 false 的情况
     * 调用 `ActivityResultContracts.RequestPermission()` 请求 `Manifest.permission.POST_NOTIFICATIONS`。
     */
    @JvmStatic
    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 当前是否可以向通知栏发通知：Android 13+ 已授予 `POST_NOTIFICATIONS`，且 App 级通知开关打开。
     * 为 false 时本类所有展示方法都会安静跳过；取消类方法仍会清理本地记录。
     */
    @JvmStatic
    fun canPostNotifications(context: Context): Boolean {
        if (!hasNotificationPermission(context)) return false
        return try {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 创建审批（高优先级）与状态（普通优先级）通知渠道；幂等。
     * 语音前台服务的「语音输入」渠道由 `VoiceForegroundService.ensureVoiceChannel` 创建。
     * 渠道创建后其重要性只能由用户在系统设置里修改，本方法不会覆盖已有渠道配置。
     */
    @JvmStatic
    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID_APPROVALS) == null) {
            val approvals = NotificationChannel(
                CHANNEL_ID_APPROVALS,
                "审批提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Claude Code 等待审批时立即提醒；可直接在通知里允许、拒绝或交回电脑"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 180, 100, 180)
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                setShowBadge(true)
            }
            manager.createNotificationChannel(approvals)
        }
        if (manager.getNotificationChannel(CHANNEL_ID_STATUS) == null) {
            val status = NotificationChannel(
                CHANNEL_ID_STATUS,
                "审批结果与提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "通知栏里直接处理审批失败时的提示"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(status)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 审批通知
    // ---------------------------------------------------------------------------------------------

    /**
     * 由审批 id 稳定派生的通知 ID（2000..101999）。同 id 的审批始终映射到同一通知，配合
     * `NotificationManager.notify(id, ...)` 实现原地更新；不同 id 理论上可能哈希碰撞（约 1/100000），
     * 对少量待审批几乎不会发生。
     */
    @JvmStatic
    fun approvalNotificationId(approvalId: String): Int {
        val hash = (approvalId.hashCode() and 0x7fffffff) % APPROVAL_ID_SPAN
        return APPROVAL_ID_BASE + hash
    }

    /**
     * 显示或更新一条审批通知。
     *
     * 始终以同一个通知 ID 调用 `notify`（同一审批更新内容而不是新增一条）；如果通知权限/通知开关
     * 不可用则安静返回。内部使用 `onlyAlertOnce=true`，所以内容更新不会反复响铃；新审批（新的 id）
     * 仍会在高优先级渠道上正常提醒。
     *
     * @param context 任意 Context（内部用 applicationContext）。
     * @param approval 待审批条目（来自 `/api/state` 的 pending）。
     * @param host Mac 主机（仅用于内联动作，放入 PendingIntent extras，不进入通知正文）。
     * @param port Mac HTTP 端口（同上）。
     * @param token 鉴权 token（同上；传 null/空则通知不显示内联动作，只保留点击打开 App）。
     * @return 该审批对应的通知 ID（即使因无权限没有实际显示）。
     */
    @JvmStatic
    @JvmOverloads
    fun showApproval(
        context: Context,
        approval: PendingApproval,
        host: String? = null,
        port: Int? = null,
        token: String? = null,
    ): Int {
        val app = context.applicationContext ?: context
        ensureChannels(app)
        postApprovalNotification(app, approval, host, port, token)
        return approvalNotificationId(approval.id)
    }

    /**
     * 用 `/api/state` 返回的完整 pending 列表同步审批通知（推荐每次成功轮询后调用）。
     *
     * 行为：
     * - 列表里新出现的审批 → 高优先级通知（带头像/项目/工具/操作/详情与高风险提示）；
     * - 列表里新出现的审批 → 高优先级通知（带项目/工具/操作/详情与高风险提示）；
     * - 内容变化（或通知被系统/用户清掉后仍 pending）→ 以同一通知 ID 更新/补发；
     * - 已不在列表里的审批 → 取消通知并清理记录；
     * - 通过通知按钮成功处理、但 `/api/state` 还滞后的审批 → 不会重新弹出，等它从 pending 消失后清理记录；
     * - 没有通知权限 → 只清理过期记录，不弹通知，不崩溃。
     *
     * 注意：只能在成功获取 `/api/state` 后调用。断网时不要用空列表调用（会取消所有审批通知）；
     * 解除配对/退出登录时请调用 [cancelAllApprovals]。
     *
     * @param approvals 当前全部待审批条目（空列表表示确实没有待审批）。
     * @param host 见 [showApproval]。
     * @param port 见 [showApproval]。
     * @param token 见 [showApproval]。
     */
    @JvmStatic
    @JvmOverloads
    fun syncApprovals(
        context: Context,
        approvals: List<PendingApproval>,
        host: String? = null,
        port: Int? = null,
        token: String? = null,
    ) {
        val app = context.applicationContext ?: context
        ensureChannels(app)
        val prefs = statePrefs(app)
        val pending = approvals.distinctBy { it.id }
        val pendingIds = pending.mapTo(LinkedHashSet()) { it.id }

        // 已通过通知动作成功提交、但下一次 /api/state 可能还没同步到的审批：先屏蔽，等它从 pending 消失。
        val decidedIds = readIds(prefs, KEY_DECIDED_IDS)
        val decidedStillPending = decidedIds.intersect(pendingIds)
        if (decidedStillPending != decidedIds) {
            prefs.edit().putStringSet(KEY_DECIDED_IDS, decidedStillPending).apply()
        }

        // 取消不再 pending（或已被通知动作处理）的审批通知，并清理记录。
        val activeIds = readIds(prefs, KEY_ACTIVE_IDS)
        val staleActive = activeIds.filter { it !in pendingIds || it in decidedStillPending }
        if (staleActive.isNotEmpty()) {
            val editor = prefs.edit()
            val remaining = activeIds.toMutableSet()
            for (id in staleActive) {
                cancelNotification(app, approvalNotificationId(id))
                editor.remove(signatureKey(id))
                remaining.remove(id)
            }
            editor.putStringSet(KEY_ACTIVE_IDS, remaining).apply()
        }

        if (!canPostNotifications(app)) return

        val shownNotificationIds = activeNotificationIds(app)
        for (approval in pending) {
            if (approval.id in decidedStillPending) continue
            val notificationId = approvalNotificationId(approval.id)
            val signature = approvalSignature(approval, host, port, token)
            val alreadyShownWithSameContent = notificationId in shownNotificationIds &&
                prefs.getString(signatureKey(approval.id), null) == signature
            if (alreadyShownWithSameContent) continue
            postApprovalNotification(app, approval, host, port, token)
        }
    }

    /**
     * 取消单条审批通知（例如审批在 App 内被处理后由调用方主动清理），并移除本地记录。
     * 同时在本地屏蔽该审批 id，直到它从 `/api/state` 的 pending 中消失——这样在 App 内处理成功
     * 后立刻调用本方法，即使下一次轮询结果还滞后，也不会重新弹出。再次调用 [showApproval] 会解除屏蔽；
     * 要完全重置（含已处理屏蔽集合）请用 [cancelAllApprovals]。
     */
    @JvmStatic
    fun cancelApproval(context: Context, approvalId: String) {
        val app = context.applicationContext ?: context
        cancelNotification(app, approvalNotificationId(approvalId))
        val prefs = statePrefs(app)
        prefs.edit()
            .putStringSet(KEY_ACTIVE_IDS, readIds(prefs, KEY_ACTIVE_IDS) - approvalId)
            .putStringSet(KEY_DECIDED_IDS, readIds(prefs, KEY_DECIDED_IDS) + approvalId)
            .remove(signatureKey(approvalId))
            .apply()
    }

    /**
     * 取消所有审批通知与操作失败提示，并清空本类的本地记录（active、签名、已处理屏蔽）。
     * 用于解除配对 / 退出登录 / 清空数据；之后重新连接时仍在 pending 的审批会重新通知。
     */
    @JvmStatic
    fun cancelAllApprovals(context: Context) {
        val app = context.applicationContext ?: context
        val prefs = statePrefs(app)
        val ids = HashSet<String>()
        ids += readIds(prefs, KEY_ACTIVE_IDS)
        ids += readIds(prefs, KEY_DECIDED_IDS)
        prefs.all.keys
            .filter { it.startsWith(KEY_SIG_PREFIX) }
            .mapTo(ids) { it.removePrefix(KEY_SIG_PREFIX) }
        for (id in ids) cancelNotification(app, approvalNotificationId(id))
        cancelNotification(app, NOTIFICATION_ID_ACTION_FAILED)
        prefs.edit().clear().apply()
    }

    // ---------------------------------------------------------------------------------------------
    // 供 ApprovalActionReceiver 调用（internal，避免被其它模块误用）
    // ---------------------------------------------------------------------------------------------

    internal fun isInlineDecision(decision: String): Boolean = when (decision) {
        ApprovalDecision.ALLOW, ApprovalDecision.DENY, ApprovalDecision.TERMINAL -> true
        else -> false
    }

    /**
     * 通知里的审批动作 POST `/api/approval` 成功后调用：取消该通知、清掉 active/签名，并把审批 id
     * 放入 decided 集合——这样在 `/api/state` 下一次（滞后的）轮询里它不会重新弹出。
     */
    internal fun onDecisionSubmitted(context: Context, approvalId: String) {
        val app = context.applicationContext ?: context
        cancelNotification(app, approvalNotificationId(approvalId))
        val prefs = statePrefs(app)
        prefs.edit()
            .putStringSet(KEY_ACTIVE_IDS, readIds(prefs, KEY_ACTIVE_IDS) - approvalId)
            .putStringSet(KEY_DECIDED_IDS, readIds(prefs, KEY_DECIDED_IDS) + approvalId)
            .remove(signatureKey(approvalId))
            .apply()
    }

    /**
     * 通知内联动作失败时的提示（普通优先级渠道，同一通知 ID 覆盖）。原审批通知保留，用户可重试或点开 App。
     * 没有通知权限时安静返回。
     */
    @SuppressLint("MissingPermission") // 调用前已检查 POST_NOTIFICATIONS 与通知开关
    internal fun notifyDecisionFailure(context: Context, decision: String, error: String) {
        val app = context.applicationContext ?: context
        ensureChannels(app)
        if (!canPostNotifications(app)) return
        val label = ApprovalDecision.label(decision)
        val message = error.trim().ifEmpty { "网络错误" }

        val openIntent = openAppIntent(app).apply {
            putExtra(EXTRA_OPEN_TAB, TAB_APPROVALS)
        }
        val contentIntent = PendingIntent.getActivity(
            app,
            REQUEST_CODE_STATUS_OPEN,
            openIntent,
            PI_FLAGS,
        )
        val notification = NotificationCompat.Builder(app, CHANNEL_ID_STATUS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("审批操作未提交")
            .setContentText("「$label」失败：$message · 点按打开 Backseat 重试")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "「$label」提交失败：$message\n点按打开 Backseat 重试，或重新处理这条审批。",
                ),
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        try {
            NotificationManagerCompat.from(app).notify(NOTIFICATION_ID_ACTION_FAILED, notification)
        } catch (e: Exception) {
            Log.w(TAG, "显示审批失败提示失败", e)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 内部实现
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission") // 调用前已检查 POST_NOTIFICATIONS 与通知开关
    private fun postApprovalNotification(
        app: Context,
        approval: PendingApproval,
        host: String?,
        port: Int?,
        token: String?,
    ): Boolean {
        if (!canPostNotifications(app)) return false
        val notification = buildApprovalNotification(app, approval, host, port, token)
        return try {
            NotificationManagerCompat.from(app).notify(approvalNotificationId(approval.id), notification)
            val prefs = statePrefs(app)
            prefs.edit()
                .putStringSet(KEY_ACTIVE_IDS, readIds(prefs, KEY_ACTIVE_IDS) + approval.id)
                .putStringSet(KEY_DECIDED_IDS, readIds(prefs, KEY_DECIDED_IDS) - approval.id)
                .putString(signatureKey(approval.id), approvalSignature(approval, host, port, token))
                .apply()
            true
        } catch (e: Exception) {
            Log.w(TAG, "显示审批通知失败（approval=${approval.id}）", e)
            false
        }
    }

    private fun buildApprovalNotification(
        context: Context,
        approval: PendingApproval,
        host: String?,
        port: Int?,
        token: String?,
    ): Notification {
        val notificationId = approvalNotificationId(approval.id)
        val project = approval.project.trim()
        val tool = approval.tool.trim()
        val title = approval.title.trim()
        val detail = approval.detail.trim()

        // 复用审批页的高风险规则（只读引用），仅在通知里做视觉/文案警示，不影响任何权限或提交逻辑。
        val riskHits = ApprovalRisk.scanApproval(approval)
        val highRisk = riskHits.isNotEmpty()

        val subject = project.ifBlank { tool.ifBlank { "Claude Code" } }
        val contentTitle = if (highRisk) "⚠ 高风险审批 · $subject" else "需要审批 · $subject"
        val compactText = buildList {
            if (tool.isNotBlank()) add(tool)
            if (title.isNotBlank()) add(title)
        }.joinToString("：").ifBlank {
            detail.lineSequence().firstOrNull()?.trim().orEmpty().ifBlank { "点按查看并处理" }
        }
        val detailForNotification = if (detail.length > MAX_DETAIL_CHARS) {
            detail.take(MAX_DETAIL_CHARS) + "…"
        } else {
            detail
        }
        val canActInline = canActInline(host, port, token)
        val bigText = buildList {
            if (project.isNotBlank()) add("项目：$project")
            if (tool.isNotBlank()) add("工具：$tool")
            if (title.isNotBlank()) add("操作：$title")
            if (detailForNotification.isNotBlank()) add("详情：$detailForNotification")
            if (highRisk) add("⚠ 命中高风险规则：${riskHits.joinToString("、") { it.rule }}")
            add(
                if (canActInline) {
                    "点按打开 Backseat；也可以直接用下方按钮处理"
                } else {
                    "点按打开 Backseat 查看并处理"
                },
            )
        }.joinToString("\n")

        val openIntent = openAppIntent(context).apply {
            putExtra(EXTRA_APPROVAL_ID, approval.id)
            putExtra(EXTRA_OPEN_TAB, TAB_APPROVALS)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId * 4 + ACTION_INDEX_OPEN,
            openIntent,
            PI_FLAGS,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_APPROVALS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(contentTitle)
            .setContentText(compactText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
        if (highRisk) builder.setColor(HIGH_RISK_COLOR)

        if (canActInline && host != null && port != null && token != null) {
            builder.addAction(
                android.R.drawable.ic_menu_view,
                "允许",
                decisionPendingIntent(
                    context, notificationId, ACTION_INDEX_ALLOW,
                    approval.id, ApprovalDecision.ALLOW, host, port, token,
                ),
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "拒绝",
                decisionPendingIntent(
                    context, notificationId, ACTION_INDEX_DENY,
                    approval.id, ApprovalDecision.DENY, host, port, token,
                ),
            )
            builder.addAction(
                android.R.drawable.ic_menu_revert,
                "交回电脑",
                decisionPendingIntent(
                    context, notificationId, ACTION_INDEX_TERMINAL,
                    approval.id, ApprovalDecision.TERMINAL, host, port, token,
                ),
            )
            builder.setSubText("可在通知栏直接处理")
        } else {
            builder.setSubText("点按打开 Backseat 处理")
        }
        return builder.build()
    }

    private fun canActInline(host: String?, port: Int?, token: String?): Boolean =
        !host.isNullOrBlank() && port != null && port in 1..65535 && !token.isNullOrBlank()

    private fun decisionPendingIntent(
        context: Context,
        notificationId: Int,
        actionIndex: Int,
        approvalId: String,
        decision: String,
        host: String,
        port: Int,
        token: String,
    ): PendingIntent {
        val intent = Intent(context, ApprovalActionReceiver::class.java).apply {
            setAction(ACTION_APPROVAL_DECISION)
            putExtra(EXTRA_APPROVAL_ID, approvalId)
            putExtra(EXTRA_DECISION, decision)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(EXTRA_HOST, host)
            putExtra(EXTRA_PORT, port)
            putExtra(EXTRA_TOKEN, token)
        }
        return PendingIntent.getBroadcast(context, notificationId * 4 + actionIndex, intent, PI_FLAGS)
    }

    private fun openAppIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    private fun statePrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readIds(prefs: SharedPreferences, key: String): Set<String> =
        prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()

    private fun signatureKey(approvalId: String): String = KEY_SIG_PREFIX + approvalId

    /**
     * 审批内容 + 动作参数的 SHA-256 摘要（十六进制）。只用于判断「通知内容 / 动作参数是否变化」，
     * 不在磁盘上保存 token 或命令正文的副本。
     */
    private fun approvalSignature(
        approval: PendingApproval,
        host: String?,
        port: Int?,
        token: String?,
    ): String {
        val raw = buildString {
            append(approval.id).append('\u0000')
            append(approval.tool).append('\u0000')
            append(approval.title).append('\u0000')
            append(approval.detail).append('\u0000')
            append(approval.project).append('\u0000')
            append(approval.ts).append('\u0000')
            append(host.orEmpty()).append('\u0000')
            append(port?.toString().orEmpty()).append('\u0000')
            append(token.orEmpty())
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun activeNotificationIds(context: Context): Set<Int> = try {
        NotificationManagerCompat.from(context).activeNotifications.mapTo(HashSet()) { it.id }
    } catch (_: Exception) {
        emptySet()
    }

    private fun cancelNotification(context: Context, notificationId: Int) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }.onFailure { Log.w(TAG, "取消通知失败（id=$notificationId）", it) }
    }
}
