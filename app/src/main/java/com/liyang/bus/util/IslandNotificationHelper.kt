package com.liyang.bus.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * 小米超级岛到站提醒（移植自「您是哪位领导」来电岛配方，Xiaomi 18 Pro / 澎湃OS 实测定案）。
 *
 * 原理：
 * 1. 通知标记 promoted ongoing（android.requestPromotedOngoing + setOngoing +
 *    普通权限 POST_PROMOTED_NOTIFICATIONS）→ SystemUI 焦点通知鉴权直接通过，免云端白名单。
 * 2. 推广路径下系统用 recoverBuilder().createBigContentView() 生成岛视图：
 *    smallIcon=公交车图标，title=线路号（左），contentText=目标站名（右），
 *    BigTextStyle=剩余站距。要求：无自定义 view、非 groupSummary、
 *    无 colorized、有 title、渠道 importance>1。
 * 3. ongoing 通知不可滑动删除：点岛本体（contentIntent）→ IslandDismissReceiver 收起，
 *    或按设置页档位 10s/30s 自动收起。
 *
 * 与来电岛的差异：无头像（bus 无 largeIcon）、无飞书跳转按钮、内容固定为到站信息。
 */
object IslandNotificationHelper {

    private const val CHANNEL_ID = "island_bus_arrival"
    const val NOTIFICATION_ID = 2101

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    @Volatile
    private var supportedCache: Boolean? = null

    /**
     * 本机是否支持超级岛 / 实时活动通知。
     *
     * 判定标准 = AOSP 标准 promoted 通知 API（setRequestPromotedOngoing，
     * Android 15 / API 35 起随 Google Live Updates 落地，各厂商 ROM 通用）：
     * - 小米/Redmi：渲染为屏幕顶部超级岛（灵动岛）
     * - Pixel 及其他 ROM（vivo/荣耀/OPPO 等）：渲染为系统实时活动 / 常驻焦点通知
     * API 35 以下（无任何厂商的对应实现）→ 隐藏该选项。
     */
    fun isSupported(context: Context): Boolean {
        supportedCache?.let { return it }
        val result = try {
            Notification.Builder::class.java.getMethod(
                "setRequestPromotedOngoing", Boolean::class.javaPrimitiveType
            )
            true
        } catch (e: NoSuchMethodException) {
            false
        }
        supportedCache = result
        return result
    }

    /**
     * 显示到站超级岛。
     *
     * @param lineName    线路名，如 "101路"
     * @param stationName 目标站点名（用户所选站），空则只显示线路
     * @param stationInfo 站距描述，如 "还剩 2 站（约 0.8km）"
     * @param vibrateLong 是否长震动（设置页开关）
     * @param ride        车上模式：文案切换为"即将到达 X，请准备下车"
     */
    fun show(
        context: Context,
        lineName: String,
        stationName: String = "",
        stationInfo: String,
        vibrateLong: Boolean = false,
        ride: Boolean = false,
    ) {
        if (!isSupported(context)) {
            AppLogger.log("Island", "本机型不支持超级岛/实时活动通知，跳过")
            return
        }
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "超级岛到站提醒", NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "公交到站提醒显示在屏幕顶部超级岛（灵动岛）/ 实时活动"
                    enableVibration(true)
                    setSound(null, null)
                }
            )

            // 岛收缩态布局（用户要求）：左 = 公交车图标(smallIcon) + 线路号(title)，右 = 站点名(contentText)
            val title = lineName.ifEmpty { "公交" }
            val bigBody = when {
                stationName.isEmpty() -> stationInfo
                ride -> "即将到达 $stationName，$stationInfo，请准备下车"
                else -> "当前目标站 $stationName，$stationInfo"
            }
            val contentText = when {
                stationName.isEmpty() -> stationInfo
                ride -> "即将到达 $stationName"
                else -> stationName
            }
            val summaryText = if (ride) "公交下车提醒" else "公交到站提醒"

            val builder = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(com.liyang.bus.R.drawable.ic_island_bus)
                .setContentTitle(title)
                .setContentText(contentText)
                .setOngoing(true)
                .setAutoCancel(false)
                .setGroup("island_bus")
                .setWhen(System.currentTimeMillis())
                .setStyle(
                    Notification.BigTextStyle()
                        .setBigContentTitle(title)
                        .setSummaryText(summaryText)
                        .bigText(bigBody)
                )

            // AOSP 15+ 标准实时活动标记（非小米 ROM 走这条渲染）；
            // 小米超级岛走下方 extras 的 promoted ongoing + focus 鉴权路径
            try {
                builder.javaClass.getMethod(
                    "setRequestPromotedOngoing", Boolean::class.javaPrimitiveType
                ).invoke(builder, true)
            } catch (_: Exception) {
            }

            // 长震动开关（到站提醒统一）
            builder.setVibrate(if (vibrateLong) longArrayOf(0, 1200) else longArrayOf())

            // 点击岛本体 = 手动收起
            val dismissPi = PendingIntent.getBroadcast(
                context, 43,
                Intent(context, IslandDismissReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(dismissPi)

            val n = builder.build()
            n.extras.putBoolean("miui.focus.isFocus", true)
            n.extras.putBoolean("android.requestPromotedOngoing", true)
            nm.notify(NOTIFICATION_ID, n)
            AppLogger.log("Island", "超级岛到站提醒已发送: $title | $bigBody")

            // 自动收起档位（设置页可调）：10秒 / 30秒 / 手动（默认 30 秒）
            val mode = context.getSharedPreferences(NotificationHelper.PREFS_NAME, 0)
                .getString(NotificationHelper.KEY_DISMISS_MODE, "30") ?: "30"
            val dismissMs = when (mode) {
                "10" -> 10_000L
                "30" -> 30_000L
                else -> 0L
            }
            if (dismissMs > 0) {
                handler.removeCallbacksAndMessages(null)
                handler.postDelayed({
                    nm.cancel(NOTIFICATION_ID)
                    AppLogger.log("Island", "超级岛已自动收起(${mode}秒)")
                }, dismissMs)
            }
        } catch (e: Exception) {
            AppLogger.log("Island", "超级岛发送失败: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** 收起岛（提醒关闭/切换线路时调用） */
    fun cancel(context: Context) {
        handler.removeCallbacksAndMessages(null)
        try {
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }
}

/** 点岛本体收起（ongoing 通知不可滑动删除，只能通过点击取消） */
class IslandDismissReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        IslandNotificationHelper.cancel(context)
        AppLogger.log("Island", "超级岛已手动收起")
    }
}
