package com.liyang.bus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 电源变化 / 应用更新时按开关状态拉起保活服务。
 *
 * 背景：小米等 ROM 在充电/断电、系统重启瞬间常杀掉后台进程，
 * 来电识别 APP（PhoneBookPro）同款机制：电源事件是系统广播，
 * 接收方处于系统白名单窗口内，startForegroundService 不受
 * Android 12+ 后台启动限制。
 */
class KeepalivePowerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_POWER_CONNECTED,
            Intent.ACTION_POWER_DISCONNECTED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> KeepaliveHelper.onBoot(context)
        }
    }
}
