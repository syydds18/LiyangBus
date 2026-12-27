package com.liyang.bus.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.liyang.bus.R
import com.liyang.bus.service.FloatingWindowService

/**
 * 到站提醒统一分发：四种通知渠道（超级岛 / 通知栏 / 悬浮窗 / Toast），
 * 各自独立开关，设置页（SettingsTab）可逐项调。开关存 ly_bus_prefs。
 */
object NotificationHelper {

    private const val CHANNEL_ID = "bus_arrival"
    private const val CHANNEL_NAME = "公交到站提醒"
    private const val NOTIFICATION_ID = 1001
    private const val NOTIFICATION_ID_ARRIVED = 1002
    const val ID_KEEPALIVE = 1003
    const val ID_MONITOR = 1004

    const val PREFS_NAME = "ly_bus_prefs"
    const val KEY_ISLAND = "notify_island"
    const val KEY_BAR = "notify_bar"
    const val KEY_FLOAT = "notify_float"
    const val KEY_TOAST = "notify_toast"
    const val KEY_DISMISS_MODE = "island_dismiss_mode"   // "10" / "30" / "manual"
    const val KEY_VIBRATE_LONG = "vibrate_long"           // 长震动开关
    const val KEY_KEEPALIVE = "keepalive"                 // 后台保活开关

    /** 提醒模式：0=等车（车快到所选站时提醒）1=车上（到目的地前提醒准备下车） */
    const val MODE_WAIT = 0
    const val MODE_RIDE = 1
    const val PREFS_REMINDER = "reminder_prefs"
    const val KEY_MODE = "mode"
    const val KEY_THRESHOLD = "threshold"
    const val KEY_ENABLED = "reminder_enabled"            // 提醒已开启（首页预览卡片用）
    const val KEY_LINE_NAME = "reminder_line_name"
    const val KEY_SITE_NAME = "reminder_site_name"

    fun reminderMode(context: Context): Int =
        context.getSharedPreferences(PREFS_REMINDER, Context.MODE_PRIVATE)
            .getInt(KEY_MODE, MODE_WAIT)

    fun modeLabel(mode: Int): String = if (mode == MODE_RIDE) "车上" else "等车"

    private val SHORT_VIBRATE = longArrayOf(0, 500, 200, 500, 200, 500)
    private val LONG_VIBRATE = longArrayOf(0, 1200)

    /** Call once in Application.onCreate() to create the notification channel + 首装默认开关. */
    /** 保活前台通知：低重要性纯文字，点击回首页 */
    fun keepaliveNotification(ctx: Context): Notification {
        val open = PendingIntent.getActivity(
            ctx, 3,
            Intent(ctx, com.liyang.bus.ui.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("溧阳公交")
            .setContentText("正在运行中")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
    }

    /** 到站监听前台通知：多路提醒监听服务运行中，点击回首页 */
    fun monitorNotification(ctx: Context, lineCount: Int): Notification {
        val open = PendingIntent.getActivity(
            ctx, 4,
            Intent(ctx, com.liyang.bus.ui.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("溧阳公交")
            .setContentText(if (lineCount > 1) "正在监听 ${lineCount} 路车到站" else "到站提醒监听中")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
    }

    /** 条目通知 ID 基址：与固定 ID（1001-1004）错开，多路提醒互不顶掉；+1 留给"车已到站" */
    fun notifIdFor(entryId: Long): Int = 10000 + (entryId % 100000).toInt()

    /** 撤掉某个提醒条目发出的两条通知（还剩N站 + 车已到站） */
    fun cancelEntryNotifications(ctx: Context, entryId: Long) {
        val base = notifIdFor(entryId)
        NotificationManagerCompat.from(ctx).cancel(base)
        NotificationManagerCompat.from(ctx).cancel(base + 1)
    }

    fun init(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "公交车到站距离提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 500)
            }
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
        // 首装默认（领导 app 同款）：支持超级岛→开岛+关通知栏；不支持→开通知栏。悬浮窗/Toast 默认开。
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!p.contains(KEY_ISLAND) || !p.contains(KEY_BAR)) {
            val islandOk = IslandNotificationHelper.isSupported(context)
            p.edit()
                .putBoolean(KEY_ISLAND, islandOk)
                .putBoolean(KEY_BAR, !islandOk)
                .putBoolean(KEY_FLOAT, true)
                .putBoolean(KEY_TOAST, true)
                .putString(KEY_DISMISS_MODE, "30")
                .apply()
            AppLogger.log("Notify", "首装默认: 超级岛=${if (islandOk) "开" else "不支持"} 通知栏=${if (islandOk) "关" else "开"} 悬浮窗=开 Toast=开")
        }
    }

    // ==================== 开关读取 ====================

    fun islandEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ISLAND, false) && IslandNotificationHelper.isSupported(context)

    fun barEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_BAR, true)

    fun floatEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_FLOAT, true)

    fun toastEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_TOAST, true)

    /** 长震动开关（默认关 = 短震动三连） */
    fun vibrateLong(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_VIBRATE_LONG, false)

    fun vibratePattern(context: Context): LongArray =
        if (vibrateLong(context)) LONG_VIBRATE else SHORT_VIBRATE

    // ==================== 权限 ====================

    fun hasOverlayPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }
    }

    fun hasPostPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    // ==================== 主入口 ====================

    /**
     * 到站提醒（按设置页开关分发到已开启的渠道）。
     *
     * @param lineName      bus line name, e.g. "101路"
     * @param stationsAway  number of stations remaining
     * @param distance      distance string, e.g. "0.8km"
     * @param stationName   目标站点名（用户所选站），空则不带站点
     * @param mode          MODE_WAIT=等车 / MODE_RIDE=车上（文案切换）
     */
    fun showArrivalNotification(
        context: Context,
        lineName: String,
        stationsAway: Int,
        distance: String,
        stationName: String = "",
        mode: Int = MODE_WAIT,
        notifId: Int = NOTIFICATION_ID,
    ) {
        val appCtx = context.applicationContext
        val stationInfo = "还剩 ${stationsAway} 站（约 $distance）"
        val ride = mode == MODE_RIDE
        val target = stationName.ifEmpty { "目的地" }
        val longVibrate = vibrateLong(appCtx)
        val p = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        if (p.getBoolean(KEY_TOAST, true)) {
            sendToast(appCtx, lineName, target, stationInfo, ride)
        }
        if (p.getBoolean(KEY_FLOAT, true)) {
            sendFloating(appCtx, lineName, target, stationInfo, ride)
        }
        if (p.getBoolean(KEY_BAR, true) && hasPostPermission(appCtx)) {
            sendBar(appCtx, lineName, target, stationInfo, ride, longVibrate, notifId)
        }
        if (p.getBoolean(KEY_ISLAND, false) &&
            IslandNotificationHelper.isSupported(appCtx) && hasPostPermission(appCtx)
        ) {
            IslandNotificationHelper.show(appCtx, lineName, stationName, stationInfo, longVibrate, ride)
        }
    }

    /**
     * "车已到站"二次提醒（车已到达目标站/目的站，紧跟在"还剩 N 站"之后）。
     * 等车模式：请上车；车上模式：请下车。
     */
    fun showArrivedNotification(
        context: Context,
        lineName: String,
        stationName: String,
        mode: Int = MODE_WAIT,
        notifId: Int = NOTIFICATION_ID_ARRIVED,
    ) {
        val appCtx = context.applicationContext
        val ride = mode == MODE_RIDE
        val target = stationName.ifEmpty { if (ride) "目的地" else "站点" }
        val longVibrate = vibrateLong(appCtx)
        val p = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        if (p.getBoolean(KEY_TOAST, true)) {
            Toast.makeText(
                appCtx,
                if (ride) "$lineName 已到达 $target，请下车" else "$lineName 已到达 $target，请上车",
                Toast.LENGTH_LONG
            ).show()
        }
        if (p.getBoolean(KEY_FLOAT, true)) {
            try {
                FloatingWindowService.showFloatingWindow(
                    appCtx,
                    lineName,
                    if (ride) "已到达目的站" else "已到达",
                    if (ride) "车已到 $target，请下车" else "车已到 $target，请上车"
                )
            } catch (e: Exception) {
                AppLogger.log("Notify", "悬浮窗失败: ${e.message}")
            }
        }
        if (p.getBoolean(KEY_BAR, true) && hasPostPermission(appCtx)) {
            val text = if (ride) "$lineName 已到达 $target，请下车" else "$lineName 已到达 $target"
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(if (ride) "公交下车提醒" else "公交到站提醒")
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setVibrate(if (longVibrate) LONG_VIBRATE else SHORT_VIBRATE)
                .build()
            NotificationManagerCompat.from(appCtx).notify(notifId, notification)
        }
        if (p.getBoolean(KEY_ISLAND, false) &&
            IslandNotificationHelper.isSupported(appCtx) && hasPostPermission(appCtx)
        ) {
            IslandNotificationHelper.show(appCtx, lineName, target, "车已到站", longVibrate, ride)
        }
    }

    fun cancelNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_ARRIVED)
        IslandNotificationHelper.cancel(context)
    }

    // ==================== 各渠道实现 ====================

    fun sendToast(context: Context, lineName: String, target: String, stationInfo: String, ride: Boolean = false) {
        val msg = if (ride) {
            "$lineName 即将到达 $target，$stationInfo，请准备下车"
        } else {
            "$lineName 即将到站，$stationInfo"
        }
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    fun sendFloating(context: Context, lineName: String, target: String, stationInfo: String, ride: Boolean = false) {
        if (!hasOverlayPermission(context)) return
        try {
            FloatingWindowService.showFloatingWindow(
                context,
                lineName,
                if (ride) "即将下车" else "即将到站",
                if (ride) "距 $target $stationInfo" else stationInfo
            )
        } catch (e: Exception) {
            AppLogger.log("Notify", "悬浮窗失败: ${e.message}")
        }
    }

    fun sendBar(
        context: Context,
        lineName: String,
        target: String,
        stationInfo: String,
        ride: Boolean = false,
        longVibrate: Boolean = false,
        notifId: Int = NOTIFICATION_ID,
    ) {
        val text = if (ride) {
            "$lineName 即将到达 $target，$stationInfo，请准备下车"
        } else {
            "$lineName $stationInfo"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (ride) "公交下车提醒" else "公交到站提醒")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setVibrate(if (longVibrate) LONG_VIBRATE else SHORT_VIBRATE)
            .build()
        NotificationManagerCompat.from(context).notify(notifId, notification)
    }

    // ==================== 设置页预览 ====================

    /** 开关打开时发一条真实提醒让用户看效果（按当前提醒模式渲染文案，渠道权限缺失时静默跳过）。 */
    fun preview(context: Context, channel: String) {
        val demoLine = "101路"
        val demoStation = "胪昌路"
        val demoInfo = "还剩 2 站（约 0.8km）"
        val appCtx = context.applicationContext
        val ride = reminderMode(appCtx) == MODE_RIDE
        val target = demoStation
        when (channel) {
            "toast" -> sendToast(appCtx, demoLine, target, demoInfo, ride)
            "float" -> sendFloating(appCtx, demoLine, target, demoInfo, ride)
            "bar" -> if (hasPostPermission(appCtx)) sendBar(appCtx, demoLine, target, demoInfo, ride, vibrateLong(appCtx))
            "island" -> if (hasPostPermission(appCtx)) {
                IslandNotificationHelper.show(appCtx, demoLine, demoStation, demoInfo, vibrateLong(appCtx), ride)
            }
        }
    }
}
