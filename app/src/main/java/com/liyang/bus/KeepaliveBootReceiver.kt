package com.liyang.bus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 开机自启：按"保活机制"开关状态恢复保活服务（用户关过则不启动） */
class KeepaliveBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        // QUICKBOOT_POWERON：小米/紫米电源键重启后的开机广播
        if (action == Intent.ACTION_BOOT_COMPLETED || action == ACTION_QUICKBOOT_POWERON) {
            KeepaliveHelper.onBoot(context)
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
