package dev.backseat.android.feature.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.backseat.android.data.BackseatApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 审批通知里「允许 / 拒绝 / 交回电脑」按钮的广播接收器（T4.2）。
 *
 * 触发路径只有一条：`BackseatNotifications` 用**显式、不可变**的 PendingIntent（`FLAG_IMMUTABLE`）
 * 指向本接收器；Manifest 中本接收器 `exported="false"`，其它 App 无法直接调用。
 *
 * 处理流程：校验 action / decision / 参数 → `goAsync()` 争取后台执行时间 → 在 `Dispatchers.IO`
 * 用 `BackseatApi.approval(host, port, token, approvalId, decision)` POST `/api/approval`。
 * - 成功：取消该审批通知，并记下 [BackseatNotifications.onDecisionSubmitted] 防止滞后轮询重新弹；
 * - 失败：保留原审批通知，另发一条普通优先级提示（点按打开 App 重试）；即便通知被关闭也不影响
 *   用户从 App 内处理；
 * - `/api/approval` 自带 8 秒超时，在 `goAsync()` 允许的窗口内；`pendingResult.finish()` 在 finally
 *   中保证调用。
 *
 * host / port / token 从 Intent extras 读取，不打印、不落盘。日志只记录 decision 与异常类型/消息
 * （`ApiException` 的消息来自 Mac 返回的 error 字段或通用网络错误，不含 token）。
 */
class ApprovalActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BackseatNotifications.ACTION_APPROVAL_DECISION) return

        val approvalId = intent.getStringExtra(BackseatNotifications.EXTRA_APPROVAL_ID).orEmpty()
        val decision = intent.getStringExtra(BackseatNotifications.EXTRA_DECISION).orEmpty()
        val host = intent.getStringExtra(BackseatNotifications.EXTRA_HOST).orEmpty()
        val port = intent.getIntExtra(BackseatNotifications.EXTRA_PORT, -1)
        val token = intent.getStringExtra(BackseatNotifications.EXTRA_TOKEN).orEmpty()

        if (!BackseatNotifications.isInlineDecision(decision)) {
            Log.w(TAG, "忽略未知的审批 decision")
            return
        }
        val missingParams = approvalId.isBlank() ||
            host.isBlank() ||
            port !in 1..65535 ||
            token.isBlank()
        if (missingParams) {
            // 通知被系统恢复但 extras 丢失等异常情况：不崩溃，提示打开 App 处理。
            BackseatNotifications.notifyDecisionFailure(
                context,
                decision,
                "通知里的连接参数不完整，请打开 Backseat 重试",
            )
            return
        }

        val appContext = context.applicationContext ?: context
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                BackseatApi().approval(host, port, token, approvalId, decision)
                BackseatNotifications.onDecisionSubmitted(appContext, approvalId)
                Log.i(TAG, "已通过通知提交审批：decision=$decision")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "通过通知提交审批失败：decision=$decision", e)
                BackseatNotifications.notifyDecisionFailure(
                    appContext,
                    decision,
                    e.message ?: "网络错误",
                )
            } finally {
                try {
                    pendingResult?.finish()
                } catch (_: Exception) {
                    // 接收器生命周期已结束：忽略。
                }
            }
        }
    }

    private companion object {
        const val TAG = "ApprovalActionReceiver"
    }
}
