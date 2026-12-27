package com.liyang.bus

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.liyang.bus.util.NotificationHelper

/**
 * 保活服务（specialUse）：前台保活，供到站提醒/超级岛在锁屏·息屏期间存活。
 * 仅由 [KeepaliveHelper] 按用户开关拉起；不绑定任何具体业务，
 * 提醒轮询本身在各 Activity 内运行，本服务只负责进程存活。
 */
class KeepaliveService : Service() {

    private val pm: PowerManager by lazy {
        getSystemService(Context.POWER_SERVICE) as PowerManager
    }

    /** 系统要求 5 秒内调用 startForeground（targetSdk 34），onStartCommand 第一件事就是拉起前台通知 */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_KEEPALIVE, false)) {
            // 开关已关：清掉还在排的看门狗闹钟，避免空转
            cancelWatchdog(this)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        // 亮屏唤醒锁（PARTIAL_WAKE_LOCK）：提醒触发时 CPU 可用，避免深睡漏提醒
        @Suppress("DEPRECATION")
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "liyangbus:keepalive").apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_MS)
        }
        scheduleWatchdog()
        return START_STICKY
    }

    /** 15 分钟看门狗：AlarmManager 复查服务存活（开关开着但进程被杀则重启） */
    private fun scheduleWatchdog() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getService(
            this, WATCHDOG_REQUEST, Intent(this, KeepaliveService::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val t = SystemClock.elapsedRealtime() + 15 * 60 * 1000L
        if (Build.VERSION.SDK_INT >= 23) {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, t, pi)
        } else {
            @Suppress("DEPRECATION")
            am.set(AlarmManager.ELAPSED_REALTIME, t, pi)
        }
    }

    private fun startForegroundCompat() {
        NotificationHelper.init(this)
        val n = NotificationHelper.keepaliveNotification(this)
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NotificationHelper.ID_KEEPALIVE, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NotificationHelper.ID_KEEPALIVE, n)
            }
        } catch (e: SecurityException) {
            // 极端情况权限缺失：静默失败，App 主功能不受影响
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        // 停止唤醒锁
        @Suppress("DEPRECATION")
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "liyangbus:keepalive").let {
            if (it.isHeld) runCatching { it.release() }
        }
    }

    companion object {
        const val PREFS = "ly_bus_prefs"
        const val KEY_KEEPALIVE = "keepalive"
        private const val WAKE_LOCK_MS = 15 * 60 * 1000L
        private const val WATCHDOG_REQUEST = 0

        fun prefs(ctx: Context): SharedPreferences =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_KEEPALIVE, false)

        /** 按开关状态对齐服务运行态（Settings 切换 / 启动自检共用） */
        fun sync(ctx: Context) {
            val on = isEnabled(ctx)
            val running = isRunning(ctx)
            if (on && !running) ctx.startService(Intent(ctx, KeepaliveService::class.java))
            if (!on) {
                cancelWatchdog(ctx)
                if (running) ctx.stopService(Intent(ctx, KeepaliveService::class.java))
            }
        }

        /** 取消看门狗闹钟（开关关闭时调用，避免残留闹钟空转） */
        fun cancelWatchdog(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getService(
                ctx, WATCHDOG_REQUEST,
                Intent(ctx, KeepaliveService::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            am.cancel(pi)
        }

        /** 通过 ActivityManager 判断是否正在运行（只读查询，无副作用） */
        fun isRunning(ctx: Context): Boolean {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            for (s in am.getRunningServices(200)) {
                if (s.service.className == KeepaliveService::class.java.name) return true
            }
            return false
        }
    }
}

/** 保活开关读写（UI 与后台共用，避免 key 散落） */
object KeepaliveHelper {

    fun setEnabled(ctx: Context, on: Boolean) {
        KeepaliveService.prefs(ctx).edit().putBoolean(KeepaliveService.KEY_KEEPALIVE, on).apply()
        KeepaliveService.sync(ctx)
    }

    fun isEnabled(ctx: Context): Boolean = KeepaliveService.isEnabled(ctx)

    fun isRunning(ctx: Context): Boolean = KeepaliveService.isRunning(ctx)

    /** 开机自启后按开关状态恢复（保活 + 到站监听） */
    fun onBoot(ctx: Context) {
        KeepaliveService.sync(ctx)
        com.liyang.bus.service.ArrivalMonitorService.sync(ctx)
    }

    /** 当前是否持有"忽略电池优化"豁免（决定 UI 上的提示行） */
    fun isIgnoringBatteryOptimizations(ctx: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 23) return true
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }
}
