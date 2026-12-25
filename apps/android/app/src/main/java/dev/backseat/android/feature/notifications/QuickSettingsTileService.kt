package dev.backseat.android.feature.notifications

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import dev.backseat.android.MainActivity

/**
 * 快捷设置磁贴（T2.5 / P6 的 Android 侧快捷入口）：点一下打开 Backseat。
 *
 * 用户需要自己在系统快捷设置编辑页里把「Backseat」磁贴拖进下拉面板；本类不申请任何运行时权限。
 * Manifest 声明：`exported="true"` + `android:permission="android.permission.BIND_QUICK_SETTINGS_TILE"`
 * + `android.service.quicksettings.action.QS_TILE` intent-filter（系统绑定所需）。
 *
 * 行为：
 * - 磁贴显示固定为 INACTIVE（它不是开关，只是「打开 App」的快捷方式），label = "Backseat"；
 * - 锁屏时先调用 `unlockAndRun` 解锁后再打开；API 34+ 使用系统推荐的 `startActivityAndCollapse(PendingIntent)`，
 *   API 26–33 回退到旧的 Intent 重载；
 * - 打开失败（极少数系统限制）时 Toast 提示，从桌面启动即可，不会崩溃。
 */
class QuickSettingsTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { openBackseat() }
        } else {
            openBackseat()
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = "Backseat"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = "打开 App"
        }
        try {
            tile.icon = Icon.createWithResource(this, android.R.drawable.ic_btn_speak_now)
        } catch (e: Exception) {
            Log.w(TAG, "设置快捷设置磁贴图标失败", e)
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openBackseat() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // API 34+：TileService.startActivityAndCollapse(Intent) 已废弃，使用 PendingIntent 重载。
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Log.w(TAG, "快捷设置磁贴打开 Backseat 失败", e)
            runCatching {
                Toast.makeText(
                    applicationContext,
                    "无法打开 Backseat，请从桌面启动",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private companion object {
        const val TAG = "QuickSettingsTile"
    }
}
