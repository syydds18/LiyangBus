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
import com.liyang.bus.api.BusApi
import com.liyang.bus.util.AppLogger
import com.liyang.bus.util.LocationHelper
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
    private var reminderNotified by mutableStateOf(false)   // "还剩 N 站"已提醒
    private var arrivedNotified by mutableStateOf(false)    // "车已到站"已提醒
    private var reminderThreshold by mutableStateOf(1)
    private var reminderMode by mutableStateOf(NotificationHelper.MODE_WAIT)
    // 车上模式：绑定"你坐的那辆车"（开启时按定位锁定 carNo，之后只跟踪它）
    private var boundCarNo = ""
    private var lastPositions: List<BusApi.BusPosition> = emptyList()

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
        uiState.value = uiState.value.copy(isFavorite = FavoritesManager.isFavorite(lineId))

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
                        reminderNotified = false
                        arrivedNotified = false
                        uiState.value = uiState.value.copy(selectedSiteId = siteId)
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
                )
            }
        }

        AppLogger.log("Detail", "onCreate lineId=$lineId siteId=$selectedSiteId stream=$stream lineName=$lineName")
        loadData()
    }

    override fun onDestroy() {
        super.onDestroy()
        NotificationHelper.cancelNotification(this)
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
            lastPositions = positions

            // 到站提醒检查（目标站 = 点选的站点：等车=所在站，车上=目的站）
            if (reminderActive && selectedSiteId.isNotEmpty()) {
                val target = selectedSiteId.toIntOrNull()
                val siteName = uiState.value.stations
                    .firstOrNull { it.siteId == selectedSiteId }?.siteName ?: ""
                if (target != null) {
                    if (reminderMode == NotificationHelper.MODE_WAIT) {
                        // 等车模式：车驶离阈值范围（到站/被后续车取代）后自动重新武装，下一班车接近可再次提醒
                        if (reminderNotified &&
                            (nearest == null || nearest.stationsAway > reminderThreshold)
                        ) {
                            reminderNotified = false
                        }
                        if (nearest != null && !reminderNotified &&
                            nearest.stationsAway in 1..reminderThreshold
                        ) {
                            reminderNotified = true
                            val distText = formatDistance(nearest.distance)
                            NotificationHelper.showArrivalNotification(
                                this@LineDetailActivity, lineName, nearest.stationsAway, distText, siteName,
                                reminderMode
                            )
                            AppLogger.log("Detail", "Arrival notification sent: ${nearest.stationsAway}站 (等车 → $siteName)")
                        }
                        // "车已到站"二次提醒：有车辆正位于目标站（客户端 gap==0，服务端 nearest 到站后反而为 null）
                        val atStop = lastPositions.any { gapToTarget(it, target) == 0 }
                        if (arrivedNotified && !atStop) arrivedNotified = false
                        if (atStop && !arrivedNotified) {
                            arrivedNotified = true
                            NotificationHelper.showArrivedNotification(
                                this@LineDetailActivity, lineName, siteName, reminderMode
                            )
                            AppLogger.log("Detail", "Arrived notification sent: 车已到站 ($siteName)")
                        }
                    } else {
                        // 车上模式：只跟踪绑定的车（你坐的那辆），不理会其他车
                        if (boundCarNo.isEmpty()) {
                            boundCarNo = bindRideBus()
                        }
                        val bound = lastPositions.firstOrNull { it.carNo == boundCarNo }
                        if (bound != null) {
                            val gap = gapToTarget(bound, target)
                            if (gap in 1..reminderThreshold && !reminderNotified) {
                                reminderNotified = true
                                val distText = formatDistance(busToTargetMeters(bound))
                                NotificationHelper.showArrivalNotification(
                                    this@LineDetailActivity, lineName, gap, distText, siteName, reminderMode
                                )
                                AppLogger.log("Detail", "Ride notification sent: ${gap}站 (${bound.carNo} → $siteName)")
                            }
                            if (gap <= 0 && !arrivedNotified) {
                                arrivedNotified = true
                                NotificationHelper.showArrivedNotification(
                                    this@LineDetailActivity, lineName, siteName, reminderMode
                                )
                                AppLogger.log("Detail", "Ride arrived notification: 车已到 $siteName (${bound.carNo})")
                            }
                            // 绑定车已驶过目的站：一次性提醒结束
                            if (gap < 0) {
                                reminderActive = false
                                uiState.value = uiState.value.copy(reminderActive = false)
                                // 同步清持久化状态，否则首页"到站提醒"卡片残留
                                persistReminderState(false, null)
                                AppLogger.log("Detail", "Ride reminder finished: ${bound.carNo} passed target")
                            }
                        }
                    }
                }
            }
        }
    }

    // ==================== 提醒辅助 ====================

    /**
     * 方向感知的"距目标站站数"：0=已到站，>0=还剩 N 站，<0=已驶过。
     * 与 Realtime.nearest 同约定：stream "0" 车从 orderNo 小端驶来，"1" 从大端驶来。
     */
    private fun gapToTarget(p: BusApi.BusPosition, target: Int): Int {
        val order = p.siteId.toIntOrNull() ?: return Int.MAX_VALUE
        return if (stream == "0") target - order else order - target
    }

    private fun busToTargetMeters(p: BusApi.BusPosition): Int {
        val stations = uiState.value.stations
        val busSt = stations.firstOrNull { it.siteId == p.siteId } ?: return 0
        val targetSt = stations.firstOrNull { it.siteId == selectedSiteId } ?: return 0
        return BusApi.haversine(busSt.lat, busSt.lon, targetSt.lat, targetSt.lon).toInt()
    }

    /**
     * 车上模式：绑定"你坐的车" = 离你当前位置最近的站上的车。
     * 无定位时兜底为最接近目的地的车（旧行为）。
     */
    private fun bindRideBus(): String {
        val positions = lastPositions
        val target = selectedSiteId.toIntOrNull() ?: return ""
        if (positions.isEmpty()) {
            AppLogger.log("Detail", "bindRideBus: 暂无车辆位置，等待下次轮询补绑")
            return ""
        }
        val user = LocationHelper.lastKnown(this)
        val bound = if (user != null) {
            val stations = uiState.value.stations
            positions.minByOrNull { p ->
                val st = stations.firstOrNull { it.siteId == p.siteId }
                if (st == null) Double.MAX_VALUE
                else BusApi.haversine(user.latitude, user.longitude, st.lat, st.lon)
            }
        } else {
            positions.minByOrNull { gapToTarget(it, target) }
        }
        val carNo = bound?.carNo ?: ""
        AppLogger.log("Detail", "bindRideBus: ${if (user != null) "已定位" else "无定位(兜底)"} → bound=$carNo")
        return carNo
    }

    // ==================== 交互 ====================

    private fun toggleDirection() {
        stream = if (stream == "0") "1" else "0"
        reminderNotified = false
        arrivedNotified = false
        boundCarNo = ""  // 方向变了车也变了；车上模式激活时由下次轮询重新绑定
        // 已收藏的线路：方向 tab 切换即更新收藏方向（首页色块按此方向取下一班）
        if (FavoritesManager.isFavorite(lineId)) FavoritesManager.setDefaultStream(lineId, stream.toIntOrNull() ?: 0)
        uiState.value = uiState.value.copy(stream = stream)
        refreshData()
    }

    private fun onFavoriteToggle() {
        val nowFav = FavoritesManager.toggleFavorite(lineId, lineName)
        if (nowFav) FavoritesManager.setDefaultStream(lineId, stream.toIntOrNull() ?: 0)
        uiState.value = uiState.value.copy(isFavorite = nowFav)
        Toast.makeText(this, if (nowFav) "已收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
    }

    /** 弹窗"确定"：保存模式+提前量，并直接武装到站提醒（目标站=当前点选的站点） */
    private fun onReminderConfigConfirm(mode: Int, pick: Int) {
        reminderThreshold = pick
        reminderMode = mode
        getSharedPreferences(NotificationHelper.PREFS_REMINDER, MODE_PRIVATE)
            .edit()
            .putInt(NotificationHelper.KEY_THRESHOLD, pick)
            .putInt(NotificationHelper.KEY_MODE, mode)
            .apply()
        thresholdDialogVisible = false

        if (selectedSiteId.isEmpty()) {
            Toast.makeText(this, "请先在下方点选一个站点作为提醒目标", Toast.LENGTH_LONG).show()
            return
        }
        reminderActive = true
        reminderNotified = false
        arrivedNotified = false
        if (mode == NotificationHelper.MODE_RIDE) {
            boundCarNo = bindRideBus()  // 车上模式：锁定你坐的车（无位置数据时下次轮询补绑）
        } else {
            boundCarNo = ""
        }
        uiState.value = uiState.value.copy(reminderActive = reminderActive)
        requestReminderPermissions()
        val siteName = uiState.value.stations
            .firstOrNull { it.siteId == selectedSiteId }?.siteName ?: "所选站点"
        persistReminderState(true, siteName)
        val bindHint = if (mode == NotificationHelper.MODE_RIDE && boundCarNo.isNotEmpty()) {
            "，已锁定 $boundCarNo"
        } else ""
        val channels = channelNames()
        val channelHint = if (channels.isEmpty()) "（渠道全关：设置→到站提醒 里至少开一个）" else ""
        Toast.makeText(
            this,
            "到站提醒已开启（${NotificationHelper.modeLabel(mode)} · 提前${pick}站 · 目标：$siteName）$bindHint$channelHint",
            Toast.LENGTH_LONG
        ).show()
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

    private fun toggleReminder() {
        reminderActive = !reminderActive
        reminderNotified = false
        arrivedNotified = false
        if (reminderActive) {
            // 等车/车上都必须有点选的目标站（等车=所在站，车上=目的站）
            if (selectedSiteId.isEmpty()) {
                reminderActive = false
                persistReminderState(false, null)
                Toast.makeText(this, "请先在下方点选一个站点作为提醒目标", Toast.LENGTH_LONG).show()
                uiState.value = uiState.value.copy(reminderActive = reminderActive)
                return
            }
            if (reminderMode == NotificationHelper.MODE_RIDE && boundCarNo.isEmpty()) {
                boundCarNo = bindRideBus()  // 无位置数据时由轮询补绑
            }
            persistReminderState(
                true,
                uiState.value.stations.firstOrNull { it.siteId == selectedSiteId }?.siteName ?: "目标站点"
            )
            val channels = channelNames()

            if (channels.isEmpty()) {
                Toast.makeText(
                    this,
                    "到站监听已开启，但提醒渠道全部关闭：设置→到站提醒 里打开至少一个渠道",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                val siteName = uiState.value.stations
                    .firstOrNull { it.siteId == selectedSiteId }?.siteName ?: "所选站点"
                Toast.makeText(
                    this,
                    "到站提醒已开启（${NotificationHelper.modeLabel(reminderMode)}，${reminderThreshold}站内提醒，目标：$siteName，渠道：${channels.joinToString("、")}）",
                    Toast.LENGTH_LONG
                ).show()
            }
            requestReminderPermissions()
        } else {
            persistReminderState(false, null)
            Toast.makeText(this, "到站提醒已关闭", Toast.LENGTH_SHORT).show()
            NotificationHelper.cancelNotification(this)
        }
        uiState.value = uiState.value.copy(reminderActive = reminderActive)
    }

    /** 持久化提醒开启状态（供首页预览卡片读取；纯数据，无 UI） */
    private fun persistReminderState(enabled: Boolean, siteName: String?) {
        getSharedPreferences(NotificationHelper.PREFS_REMINDER, MODE_PRIVATE).edit()
            .putBoolean(NotificationHelper.KEY_ENABLED, enabled)
            .putString(NotificationHelper.KEY_LINE_NAME, lineName)
            .also { e -> if (siteName != null) e.putString(NotificationHelper.KEY_SITE_NAME, siteName) }
            .apply()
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

    private fun formatDistance(distance: Int): String =
        if (distance >= 1000) String.format("%.1fkm", distance / 1000.0) else "${distance}m"
}
