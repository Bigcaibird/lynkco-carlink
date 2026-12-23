package com.lynkco.carlink.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.lynkco.carlink.LynkcoCarLinkApp
import com.lynkco.carlink.ui.MainActivity

/**
 * 监听系统开机广播 (BOOT_COMPLETED / QUICKBOOT)，根据用户设置项决定是否开机自启
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        Log.i(TAG, "onReceive broadcast action: $action")

        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == ACTION_QUICKBOOT_POWERON ||
            action == ACTION_HTC_QUICKBOOT_POWERON
        ) {
            val autoStart = try {
                LynkcoCarLinkApp.app.prefs.autoStartOnBoot
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read prefs from app instance, falling back to direct SharedPreferences", e)
                context.getSharedPreferences("lynkco_carlink_prefs", Context.MODE_PRIVATE)
                    .getBoolean("auto_start_on_boot", false)
            }

            Log.i(TAG, "System boot detected, autoStartOnBoot = $autoStart")

            if (autoStart) {
                // 1. 启动车机互联核心前台服务 (SoftAP / Wi-Fi P2P / BLE / Cluster Presentation)
                try {
                    CarLinkForegroundService.start(context)
                    Log.i(TAG, "CarLinkForegroundService started successfully on boot")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to start CarLinkForegroundService on boot", e)
                }

                // 2. 拉起主界面至前台供驾驶员直接操作连接
                try {
                    val mainIntent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    }
                    context.startActivity(mainIntent)
                    Log.i(TAG, "MainActivity launched successfully on boot")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to launch MainActivity on boot", e)
                }
            } else {
                Log.i(TAG, "autoStartOnBoot is disabled, ignoring boot broadcast")
            }
        }
    }

    companion object {
        private const val TAG = "CarLink_BootReceiver"
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
