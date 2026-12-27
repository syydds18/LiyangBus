package com.liyang.bus.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import com.liyang.bus.api.BusApi
import com.liyang.bus.reminder.ReminderEntry
import com.liyang.bus.reminder.ReminderStore
import com.liyang.bus.util.AppLogger
import com.liyang.bus.util.LocationHelper
import com.liyang.bus.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 多路到站提醒监听服务（specialUse 前台服务）。
 *
 * 所有提醒条目的唯一监听源：每 5 秒轮询 ReminderStore 里的全部条目，
 * 逐条计算"距目标站站数"，按各自模式/提前量触发独立通知（通知 ID 按条目错开，互不顶掉）。
 *
 * - 等车模式：最近一班进站车接近目标站时提醒，驶离后自动重新武装等下一班；车到站发"车已到站"
 * - 车上模式：开启时按定位绑定你坐的那辆车，只跟踪它；驶过目的站后该条目自动移除
 *
 * 生命周期：有武装条目才运行（[sync] 对齐）；条目清空后 stopSelf。
 * 持有 PARTIAL_WAKE_LOCK：息屏期间轮询不停（保活服务开启时还有看门狗双保险）。
 */
class ArrivalMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var monitorJob: Job? = null
    private var running = false

    /** 每条目运行时状态（内存态，进程死亡后重建；notified 锁最多漏一次提醒，可接受） */
    private data class EntryState(
        var notified: Boolean = false,      // "还剩 N 站"已提醒
        var arrivedNotified: Boolean = false, // "车已到站"已提醒
        var boundCarNo: String = "",        // 车上模式绑定的车
    )

    private val states = HashMap<Long, EntryState>()
    private val stationCache = HashMap<String, List<BusApi.LineStation>>()
    private var lastNotifiedCount = -1

    private val pm: PowerManager by lazy {
        getSystemService(Context.POWER_SERVICE) as PowerManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 目标站变更：重置该条目 notified 锁后走正常启动流程
        if (intent?.action == ACTION_RESET) {
            val entryId = intent.getLongExtra(EXTRA_ENTRY_ID, 0L)
            if (entryId != 0L) {
                states.remove(entryId)
                AppLogger.log("Monitor", "resetEntry: $entryId 已重置")
            }
        }
        // 条目被清空后的迟到启动：直接退出
        if (ReminderStore.all(this).isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val count = ReminderStore.all(this).size
        startForegroundCompat(count)
        @Suppress("DEPRECATION")
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "liyangbus:arrival-monitor").apply {
            setReferenceCounted(false)
            acquire()
        }
        scheduleWatchdog()
        running = true
        if (monitorJob == null || !monitorJob!!.isActive) {
            monitorJob = scope.launch { monitorLoop() }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(count: Int) {
        NotificationHelper.init(this)
        val n = NotificationHelper.monitorNotification(this, count)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NotificationHelper.ID_MONITOR, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NotificationHelper.ID_MONITOR, n)
            }
        } catch (e: SecurityException) {
            AppLogger.log("Monitor", "startForeground 失败: ${e.message}")
        }
    }

    /** 15 分钟看门狗：进程被杀后重启（开关语义 = 有条目即应运行） */
    private fun scheduleWatchdog() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getService(
            this, WATCHDOG_REQUEST, Intent(this, ArrivalMonitorService::class.java),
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

    // ==================== 主轮询 ====================

    private suspend fun monitorLoop() {
        while (running) {
            delay(5000)
            if (!running) return
            val entries = ReminderStore.all(this)
            if (entries.isEmpty()) {
                AppLogger.log("Monitor", "条目清空，服务退出")
                stopSelf()
                return
            }
            if (entries.size != lastNotifiedCount) {
                lastNotifiedCount = entries.size
                try {
                    NotificationHelper.monitorNotification(this, entries.size).let {
                        (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager)
                            .notify(NotificationHelper.ID_MONITOR, it)
                    }
                } catch (_: Exception) { }
            }
            // 清掉已删除条目的状态
            val alive = entries.map { it.id }.toHashSet()
            states.keys.retainAll(alive)
            for (entry in entries) {
                try {
                    checkEntry(entry)
                } catch (e: Exception) {
                    AppLogger.log("Monitor", "checkEntry ${entry.lineName} 异常: ${e.message}")
                }
            }
        }
    }

    private suspend fun checkEntry(entry: ReminderEntry) {
        val st = states.getOrPut(entry.id) { EntryState() }
        val positions = try {
            BusApi.getBusStatus(entry.lineId, entry.stream)
        } catch (e: Exception) {
            AppLogger.log("Monitor", "${entry.lineName} getBusStatus FAILED: ${e.message}")
            return
        }
        val target = entry.siteId.toIntOrNull() ?: return

        if (entry.mode == NotificationHelper.MODE_WAIT) {
            val nearest = try {
                BusApi.getNearestBus(entry.lineId, entry.siteId, entry.stream)
            } catch (e: Exception) {
                null
            }
            // 车驶离阈值范围（到站/被后续车取代）后自动重新武装，下一班车接近可再次提醒
            if (st.notified && (nearest == null || nearest.stationsAway > entry.threshold)) {
                st.notified = false
            }
            if (nearest != null && !st.notified &&
                nearest.stationsAway in 1..entry.threshold
            ) {
                st.notified = true
                NotificationHelper.showArrivalNotification(
                    this, entry.lineName, nearest.stationsAway,
                    formatDistance(nearest.distance), entry.siteName, entry.mode,
                    NotificationHelper.notifIdFor(entry.id)
                )
                AppLogger.log("Monitor", "${entry.lineName} 到站通知: ${nearest.stationsAway}站 → ${entry.siteName}")
            }
            // "车已到站"二次提醒：有车辆正位于目标站（服务端 nearest 到站后反而为 null）
            val atStop = positions.any { gapToTarget(it, target, entry.stream) == 0 }
            if (st.arrivedNotified && !atStop) st.arrivedNotified = false
            if (atStop && !st.arrivedNotified) {
                st.arrivedNotified = true
                NotificationHelper.showArrivedNotification(
                    this, entry.lineName, entry.siteName, entry.mode,
                    NotificationHelper.notifIdFor(entry.id) + 1
                )
                AppLogger.log("Monitor", "${entry.lineName} 车已到站: ${entry.siteName}")
            }
        } else {
            // 车上模式：只跟踪绑定的车（你坐的那辆），不理会其他车
            if (st.boundCarNo.isEmpty()) {
                st.boundCarNo = bindRideBus(entry, positions)
            }
            val bound = positions.firstOrNull { it.carNo == st.boundCarNo }
            if (bound != null) {
                val gap = gapToTarget(bound, target, entry.stream)
                if (gap in 1..entry.threshold && !st.notified) {
                    st.notified = true
                    val distText = formatDistance(busToTargetMeters(bound, entry, stationsOf(entry)))
                    NotificationHelper.showArrivalNotification(
                        this, entry.lineName, gap, distText, entry.siteName, entry.mode,
                        NotificationHelper.notifIdFor(entry.id)
                    )
                    AppLogger.log("Monitor", "${entry.lineName} 下车通知: ${gap}站 (${bound.carNo} → ${entry.siteName})")
                }
                if (gap <= 0 && !st.arrivedNotified) {
                    st.arrivedNotified = true
                    NotificationHelper.showArrivedNotification(
                        this, entry.lineName, entry.siteName, entry.mode,
                        NotificationHelper.notifIdFor(entry.id) + 1
                    )
                    AppLogger.log("Monitor", "${entry.lineName} 车已到 ${entry.siteName} (${bound.carNo})")
                }
                // 绑定车已驶过目的站：一次性提醒结束，移除该条目
                if (gap < 0) {
                    ReminderStore.remove(this, entry.id)
                    NotificationHelper.cancelEntryNotifications(this, entry.id)
                    states.remove(entry.id)
                    Toast.makeText(this, "${entry.lineName} 到站提醒已完成", Toast.LENGTH_SHORT).show()
                    AppLogger.log("Monitor", "${entry.lineName} 车上提醒结束: ${bound.carNo} 驶过 ${entry.siteName}")
                }
            }
        }
    }

    // ==================== 几何辅助（与详情页同约定） ====================

    /** 方向感知的"距目标站站数"：0=已到站，>0=还剩 N 站，<0=已驶过。 */
    private fun gapToTarget(p: BusApi.BusPosition, target: Int, stream: String): Int {
        val order = p.siteId.toIntOrNull() ?: return Int.MAX_VALUE
        return if (stream == "0") target - order else order - target
    }

    private suspend fun stationsOf(entry: ReminderEntry): List<BusApi.LineStation> =
        stationCache.getOrPut(entry.lineId) {
            runCatching { BusApi.getLineStations(entry.lineId) }.getOrDefault(emptyList())
        }

    private fun busToTargetMeters(p: BusApi.BusPosition, entry: ReminderEntry, stations: List<BusApi.LineStation>): Int {
        val busSt = stations.firstOrNull { it.siteId == p.siteId } ?: return 0
        val targetSt = stations.firstOrNull { it.siteId == entry.siteId } ?: return 0
        return BusApi.haversine(busSt.lat, busSt.lon, targetSt.lat, targetSt.lon).toInt()
    }

    /**
     * 车上模式：绑定"你坐的车" = 离你当前位置最近的站上的车。
     * 无定位时兜底为最接近目的地的车。
     */
    private suspend fun bindRideBus(entry: ReminderEntry, positions: List<BusApi.BusPosition>): String {
        if (positions.isEmpty()) {
            AppLogger.log("Monitor", "bindRideBus ${entry.lineName}: 暂无车辆位置，等待下次轮询补绑")
            return ""
        }
        val target = entry.siteId.toIntOrNull() ?: return ""
        val stations = stationsOf(entry)
        val user = LocationHelper.lastKnown(this)
        val bound = if (user != null) {
            positions.minByOrNull { p ->
                val st = stations.firstOrNull { it.siteId == p.siteId }
                if (st == null) Double.MAX_VALUE
                else BusApi.haversine(user.latitude, user.longitude, st.lat, st.lon)
            }
        } else {
            positions.minByOrNull { gapToTarget(it, target, entry.stream) }
        }
        val carNo = bound?.carNo ?: ""
        AppLogger.log("Monitor", "bindRideBus ${entry.lineName}: ${if (user != null) "已定位" else "无定位(兜底)"} → bound=$carNo")
        return carNo
    }

    private fun formatDistance(distance: Int): String =
        if (distance >= 1000) String.format("%.1fkm", distance / 1000.0) else "${distance}m"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        monitorJob?.cancel()
        scope.cancel()
        super.onDestroy()
        @Suppress("DEPRECATION")
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "liyangbus:arrival-monitor").let {
            if (it.isHeld) runCatching { it.release() }
        }
        cancelWatchdog(this)
        NotificationHelper.cancelNotification(this)
        AppLogger.log("Monitor", "服务销毁")
    }

    companion object {
        private const val WATCHDOG_REQUEST = 1

        /** 按条目状态对齐服务运行态：有条目→拉起，无条目→停止 */
        fun sync(ctx: Context) {
            val hasEntry = ReminderStore.all(ctx).isNotEmpty()
            val running = isRunning(ctx)
            if (hasEntry && !running) {
                ctx.startService(Intent(ctx, ArrivalMonitorService::class.java))
                AppLogger.log("Monitor", "sync: 有条目，拉起监听服务")
            } else if (!hasEntry && running) {
                ctx.stopService(Intent(ctx, ArrivalMonitorService::class.java))
                AppLogger.log("Monitor", "sync: 无条目，停止监听服务")
            }
        }

        /** 目标站变更时重置该条目的 notified 锁（等下一班车重新提醒） */
        fun resetEntry(ctx: Context, entryId: Long) {
            ctx.startService(
                Intent(ctx, ArrivalMonitorService::class.java).apply {
                    action = ACTION_RESET
                    putExtra(EXTRA_ENTRY_ID, entryId)
                }
            )
        }

        fun isRunning(ctx: Context): Boolean {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            for (s in am.getRunningServices(200)) {
                if (s.service.className == ArrivalMonitorService::class.java.name) return true
            }
            return false
        }

        private fun cancelWatchdog(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getService(
                ctx, WATCHDOG_REQUEST,
                Intent(ctx, ArrivalMonitorService::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            am.cancel(pi)
        }

        private const val ACTION_RESET = "com.liyang.bus.action.RESET_ENTRY"
        private const val EXTRA_ENTRY_ID = "entry_id"
    }
}
