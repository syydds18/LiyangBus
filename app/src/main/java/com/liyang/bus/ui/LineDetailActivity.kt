package com.liyang.bus.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.liyang.bus.FavoritesManager
import com.liyang.bus.KeepaliveHelper
import com.liyang.bus.api.BusApi
import com.liyang.bus.reminder.ReminderEntry
import com.liyang.bus.reminder.ReminderStore
import com.liyang.bus.service.ArrivalMonitorService
import com.liyang.bus.util.AppLogger
import com.liyang.bus.util.NotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * 线路详情（MUIX Compose 重构，v2.0.0）。
 * 数据循环：loadData（线路信息+站点）→ refreshData（实时车+最近一班，5s 一次）。
 */
class LineDetailActivity : AppCompatActivity() {

    private var lineId by mutableStateOf("")
    private var lineName by mutableStateOf("")
    private var stream by mutableStateOf("0")
    private var selectedSiteId by mutableStateOf("")

    private val uiState = mutableStateOf(DetailUiState())
    // 时刻表弹窗
    private var timetableVisible by mutableStateOf(false)
    private var timetableTimes by mutableStateOf<List<BusApi.BusTimeEntry>>(emptyList())
    private var timetableLoading by mutableStateOf(false)
    // 全天时刻表按方向缓存：同一方向二次打开不重新请求（消除"卡一下"）
    private val timetableCache = HashMap<String, List<BusApi.BusTimeEntry>>()
    // 提醒阈值/模式弹窗（长按铃铛）
    private var thresholdDialogVisible by mutableStateOf(false)

    private var reminderActive by mutableStateOf(false)
    private var reminderThreshold by mutableStateOf(1)
    private var reminderMode by mutableStateOf(NotificationHelper.MODE_WAIT)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 沉浸式：内容延伸到状态栏/导航栏下（领导 app 同款）
        WindowCompat.setDecorFitsSystemWindows(window, false)

        lineId = intent.getStringExtra("lineId") ?: ""
        lineName = intent.getStringExtra("lineName") ?: ""
        stream = intent.getStringExtra("stream") ?: "0"
        selectedSiteId = intent.getStringExtra("siteId") ?: ""

        val rp = getSharedPreferences(NotificationHelper.PREFS_REMINDER, MODE_PRIVATE)
        reminderThreshold = rp.getInt(NotificationHelper.KEY_THRESHOLD, 1)
        reminderMode = rp.getInt(NotificationHelper.KEY_MODE, NotificationHelper.MODE_WAIT)
        // 恢复本线路提醒状态（多路提醒存储：lineId+方向 一条；轮询由后台监听服务接管）
        ReminderStore.byLine(this, lineId, stream)?.let { entry ->
            reminderActive = true
            reminderThreshold = entry.threshold
            reminderMode = entry.mode
        }
        uiState.value = uiState.value.copy(isFavorite = FavoritesManager.isFavorite(lineId, stream.toIntOrNull() ?: 0))

        setContent {
            val baseStyles = MiuixTheme.textStyles
            val scaledStyles = baseStyles.copy(
                headline1 = baseStyles.headline1.copy(fontSize = 16.sp),
                body2 = baseStyles.body2.copy(fontSize = 13.sp),
            )
            MiuixTheme(
                controller = ThemeController(colorSchemeMode = ColorSchemeMode.System),
                textStyles = scaledStyles,
            ) {
                val isLight = !isSystemInDarkTheme()
                WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = isLight
                WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = isLight

                LineDetailScreen(
                    state = uiState.value,
                    onBack = { finish() },
                    onDirectionToggle = ::toggleDirection,
                    onStationClick = { siteId ->
                        // 点站点 = 只切换目标站（看车还有多远），不再自动弹提醒弹窗
                        selectedSiteId = siteId
                        uiState.value = uiState.value.copy(selectedSiteId = siteId)
                        // 本线路已设提醒且换了目标站：更新条目 + 重置监听服务的提醒锁
                        val entry = ReminderStore.byLine(this, lineId, stream)
                        if (entry != null && siteId.isNotEmpty()) {
                            val siteName = uiState.value.stations
                                .firstOrNull { it.siteId == siteId }?.siteName.orEmpty()
                            ReminderStore.upsert(this, entry.copy(siteId = siteId, siteName = siteName))
                            ArrivalMonitorService.resetEntry(this, entry.id)
                        }
                        refreshData()
                    },
                    onBannerReminderClick = {
                        // 距离色块右侧「提醒」按钮：手动打开提醒设置弹窗
                        thresholdDialogVisible = true
                    },
                    onFavoriteToggle = ::onFavoriteToggle,
                    onShare = ::shareLine,
                    onMap = ::openMap,
                    onTimetable = ::showTimetable,
                    timetableVisible = timetableVisible,
                    timetableTimes = timetableTimes,
                    timetableLoading = timetableLoading,
                    onTimetableDismiss = { timetableVisible = false },
                    thresholdDialogVisible = thresholdDialogVisible,
                    reminderThreshold = reminderThreshold,
                    reminderMode = reminderMode,
                    onReminderConfigConfirm = ::onReminderConfigConfirm,
                    onReminderConfigDismiss = { thresholdDialogVisible = false },
                    onReminderOff = ::offLineReminder,
                )
            }
        }

        AppLogger.log("Detail", "onCreate lineId=$lineId siteId=$selectedSiteId stream=$stream lineName=$lineName")
        loadData()
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    // ==================== 数据加载 ====================

    private fun loadData() {
        uiState.value = uiState.value.copy(loading = true, error = null)
        lifecycleScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { BusApi.getLineInfo(lineId) }
                lineName = info.lineName
                uiState.value = uiState.value.copy(lineInfo = info)

                val stList = withContext(Dispatchers.IO) { BusApi.getLineStations(lineId) }
                AppLogger.log("Detail", "Got ${stList.size} stations")
                uiState.value = uiState.value.copy(
                    stations = stList,
                    loading = false,
                    stream = stream,
                    selectedSiteId = selectedSiteId,
                )

                refreshData()

                // 周期刷新（仅 RESUMED）
                launch {
                    repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        while (isActive) {
                            delay(5000)
                            if (isActive) refreshData()
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.log("Detail", "loadData ERROR: ${e.javaClass.simpleName}: ${e.message}")
                uiState.value = uiState.value.copy(
                    loading = false,
                    error = "加载失败: ${e.message}",
                )
            }
        }
    }

    private fun refreshData() {
        lifecycleScope.launch {
            val positions = try {
                withContext(Dispatchers.IO) { BusApi.getBusStatus(lineId, stream) }
            } catch (e: Exception) {
                AppLogger.log("Detail", "getBusStatus FAILED: ${e.message}")
                emptyList()
            }
            val nearest = if (selectedSiteId.isNotEmpty()) {
                try {
                    withContext(Dispatchers.IO) { BusApi.getNearestBus(lineId, selectedSiteId, stream) }
                } catch (e: Exception) {
                    AppLogger.log("Detail", "getNearestBus FAILED: ${e.message}")
                    null
                }
            } else null
            if (nearest != null) {
                AppLogger.log("Detail", "Nearest bus: ${nearest.distance}m, ${nearest.stationsAway}站")
            }

            uiState.value = uiState.value.copy(
                busPositions = positions,
                nearest = nearest,
                stream = stream,
                selectedSiteId = selectedSiteId,
            )
        }
    }

    // ==================== 交互 ====================

    private fun toggleDirection() {
        stream = if (stream == "0") "1" else "0"
        // 方向切换 = 换了一条提醒记录（lineId+方向）：同步本方向提醒状态
        val entry = ReminderStore.byLine(this, lineId, stream)
        reminderActive = entry != null
        if (entry != null) {
            reminderThreshold = entry.threshold
            reminderMode = entry.mode
        }
        // 方向级收藏：切方向 tab 只刷新星标状态，不改动已收藏的方向
        uiState.value = uiState.value.copy(
            stream = stream,
            reminderActive = reminderActive,
            isFavorite = FavoritesManager.isFavorite(lineId, stream.toIntOrNull() ?: 0),
        )
        refreshData()
    }

    private fun onFavoriteToggle() {
        // 收藏当前方向（切到另一方向 tab 可再收藏另一方向）
        val nowFav = FavoritesManager.toggleFavorite(lineId, lineName, stream.toIntOrNull() ?: 0)
        uiState.value = uiState.value.copy(isFavorite = nowFav)
        Toast.makeText(this, if (nowFav) "已收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
    }

    /** 弹窗"确定"：写入多路提醒存储并拉起后台监听服务（目标站=当前点选的站点） */
    private fun onReminderConfigConfirm(mode: Int, pick: Int) {
        reminderThreshold = pick
        reminderMode = mode
        getSharedPreferences(NotificationHelper.PREFS_REMINDER, MODE_PRIVATE)
            .edit()
            .putInt(NotificationHelper.KEY_THRESHOLD, pick)
            .putInt(NotificationHelper.KEY_MODE, mode)
            .apply()
        thresholdDialogVisible = false

        val site = uiState.value.stations.firstOrNull { it.siteId == selectedSiteId }
        if (site == null || site.siteId.isEmpty()) {
            Toast.makeText(this, "请先在下方点选一个站点作为提醒目标", Toast.LENGTH_LONG).show()
            return
        }
        reminderActive = true
        val existing = ReminderStore.byLine(this, lineId, stream)
        val entry = ReminderEntry(
            id = existing?.id ?: System.currentTimeMillis(),
            lineId = lineId,
            lineName = lineName,
            stream = stream,
            siteId = site.siteId,
            siteName = site.siteName,
            mode = mode,
            threshold = pick,
        )
        ReminderStore.upsert(this, entry)
        ArrivalMonitorService.sync(this)
        ArrivalMonitorService.resetEntry(this, entry.id)
        uiState.value = uiState.value.copy(reminderActive = true)
        requestReminderPermissions()
        val channels = channelNames()
        val channelHint = if (channels.isEmpty()) "（渠道全关：设置→到站提醒 里至少开一个）" else ""
        val keepaliveHint = if (!KeepaliveHelper.isEnabled(this)) "（保活未开：设置→保活机制，息屏时提醒更稳）" else ""
        Toast.makeText(
            this,
            "到站提醒已开启（${NotificationHelper.modeLabel(mode)} · 提前${pick}站 · 目标：${site.siteName}）$channelHint$keepaliveHint",
            Toast.LENGTH_LONG
        ).show()
    }

    /** 关闭本线路的到站提醒（多路提醒管理入口） */
    private fun offLineReminder() {
        val entry = ReminderStore.byLine(this, lineId, stream) ?: return
        ReminderStore.remove(this, entry.id)
        NotificationHelper.cancelEntryNotifications(this, entry.id)
        ArrivalMonitorService.sync(this)
        reminderActive = false
        uiState.value = uiState.value.copy(reminderActive = false)
        Toast.makeText(this, "已关闭 ${lineName} 的到站提醒", Toast.LENGTH_SHORT).show()
    }

    private fun channelNames(): List<String> = listOf(
        if (NotificationHelper.islandEnabled(this)) "超级岛" else null,
        if (NotificationHelper.barEnabled(this)) "通知栏" else null,
        if (NotificationHelper.floatEnabled(this)) "悬浮窗" else null,
        if (NotificationHelper.toastEnabled(this)) "Toast" else null,
    ).filterNotNull()

    private fun requestReminderPermissions() {
        // 只请求实际开启渠道所需的权限（不再无差别要悬浮窗）
        if (NotificationHelper.barEnabled(this) || NotificationHelper.islandEnabled(this)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1002
                )
            }
        }
        // 悬浮窗渠道开启但未授权：只提示，不强跳系统设置
        if (NotificationHelper.floatEnabled(this) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this)
        ) {
            Toast.makeText(
                this,
                "悬浮窗权限未授权，悬浮窗提醒暂不生效（系统设置→显示在其他应用上层）",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showTimetable() {
        timetableVisible = true
        // 缓存命中：秒开，无网络请求（切换方向后换方向时同样秒开）
        timetableCache[stream]?.let {
            timetableTimes = it
            timetableLoading = false
            return
        }
        timetableLoading = true
        timetableTimes = emptyList()
        lifecycleScope.launch {
            // 主数据源：toLineDetails4Detail2New 的全天班次（64 班/方向，夜里有数据）
            // 旧数据源 getLinePlanAll（剩余班次）深夜返回空，且响应慢
            val times = try {
                withContext(Dispatchers.IO) { BusApi.getFullTimetable(lineId, if (stream == "1") "1" else "0") }
            } catch (e: Exception) {
                AppLogger.log("Detail", "getFullTimetable FAILED: ${e.message}")
                emptyList()
            }
            val final = if (times.isNotEmpty()) {
                times
            } else {
                // 兜底：剩余班次
                try {
                    withContext(Dispatchers.IO) { BusApi.getBusTimeList(lineId, stream) }
                } catch (_: Exception) {
                    emptyList()
                }
            }
            if (final.isNotEmpty()) timetableCache[stream] = final
            if (timetableVisible) {
                timetableTimes = final
                timetableLoading = false
            }
        }
    }

    private fun shareLine() {
        val info = uiState.value.lineInfo
        if (info == null) {
            Toast.makeText(this, "线路信息加载中，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        val isForward = stream == "0"
        val direction = if (isForward) {
            "▶ ${info.startSiteName} → ${info.endSiteName}"
        } else {
            "◀ ${info.startSiteName1} → ${info.endSiteName1}"
        }
        val firstTime = if (isForward) info.firstTime1.ifEmpty { "--" } else info.firstTime2.ifEmpty { "--" }
        val lastTime = if (isForward) info.lastTime1.ifEmpty { "--" } else info.lastTime2.ifEmpty { "--" }
        val allStations = uiState.value.stations
        val filtered = allStations.filter { it.stream.toString() == stream }.sortedBy { it.orderNo }
        val stationList = (filtered.ifEmpty { allStations.sortedBy { it.orderNo } })
            .mapIndexed { idx, s -> "${idx + 1}. ${s.siteName}" }.joinToString("\n")

        val shareText = buildString {
            appendLine("溧阳公交 · ${info.lineName}")
            appendLine("━━━━━━━━━━━━━━━━")
            appendLine("方向：$direction")
            appendLine("首班：$firstTime　末班：$lastTime")
            appendLine("票价：¥${info.price}")
            appendLine("")
            appendLine("站点列表（共${filtered.size}站）：")
            appendLine(stationList)
            appendLine("")
            appendLine("—— 来自「溧阳公交」APP")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
            putExtra(Intent.EXTRA_SUBJECT, "溧阳公交 · ${info.lineName}")
        }
        try {
            startActivity(Intent.createChooser(intent, "分享线路信息"))
        } catch (e: Exception) {
            Toast.makeText(this, "分享失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMap() {
        startActivity(
            Intent(this, MapActivity::class.java).apply {
                putExtra("lineId", lineId)
                putExtra("lineName", lineName)
                putExtra("stream", stream)
            }
        )
    }
}
