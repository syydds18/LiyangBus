package com.liyang.bus.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.liyang.bus.FavLine
import com.liyang.bus.FavoritesManager
import com.liyang.bus.api.BusApi
import com.liyang.bus.api.Realtime
import com.liyang.bus.reminder.ReminderStore
import com.liyang.bus.service.ArrivalMonitorService
import com.liyang.bus.util.AppLogger
import com.liyang.bus.util.IslandNotificationHelper
import com.liyang.bus.util.LocationHelper
import com.liyang.bus.util.NotificationHelper
import com.liyang.bus.util.SimLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * 主界面（MUIX Compose，v2.0.1 布局重排）：
 * - 两 Tab HorizontalPager：首页 / 设置（收藏入口在首页分组 + 详情页星标）
 * - 液态玻璃底部胶囊 Tab（GlassNavigationBar，领导 app 同款）
 * - edge-to-edge 沉浸（WindowCompat.setDecorFitsSystemWindows(false)，领导 app 同款）
 * 状态持有 + 数据加载全部在本 Activity，MainScreen 只做渲染。
 */
class MainActivity : AppCompatActivity() {

    private val uiState = mutableStateOf(MainUiState())
    private var noticeUnread by mutableStateOf(false)
    private var latestNoticeId by mutableStateOf("")

    // 三 Tab
    private var currentPage by mutableIntStateOf(0)

    // 设置页（通知渠道开关）
    private val settingsState = mutableStateOf(SettingsUiState())

    // 定位
    private var lat by mutableStateOf(31.5630)
    private var lon by mutableStateOf(119.4780)
    private var locationResolved by mutableStateOf(false)

    // 附近站点展开
    private var expandedSiteId by mutableStateOf<String?>(null)
    private var expandedLines by mutableStateOf<List<BusApi.LineResult>>(emptyList())
    private var stationLinesLoading by mutableStateOf(false)

    private var nearbyJob: Job? = null
    private var nextBusJob: Job? = null

    private val locationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            tryLastKnownLocation()
        } else {
            locationResolved = true
            setLocationLabel("默认位置（未授权定位）", false)
            loadNearby()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 沉浸式：内容延伸到状态栏/导航栏下（您是哪位领导 MainActivity 同款）
        WindowCompat.setDecorFitsSystemWindows(window, false)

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

                MainScreen(
                    state = uiState.value,
                    currentPage = currentPage,
                    onPageSelect = { currentPage = it },
                    expandedSiteId = expandedSiteId,
                    expandedLines = expandedLines,
                    stationLinesLoading = stationLinesLoading,
                    onStationClick = ::onStationClick,
                    onStationLineClick = ::openLineDetail,
                    onFavoriteClick = { fav -> openLineDetail(fav.lineId, fav.lineName, "", fav.defaultStream.coerceIn(0, 1)) },
                    onNearbyClick = { },
                    onSearchClick = {
                        startActivity(Intent(this, SearchActivity::class.java))
                    },
                    onTransferClick = {
                        startActivity(Intent(this, TransferActivity::class.java))
                    },
                    settingsState = settingsState.value,
                    settingsCallbacks = buildSettingsCallbacks(),
                    noticeUnread = noticeUnread,
                    onBellClick = {
                        // 点铃铛进公告页：打开即视为已读，红点消除
                        if (latestNoticeId.isNotEmpty()) {
                            prefs().edit().putString(KEY_NOTICE_SEEN, latestNoticeId).apply()
                            noticeUnread = false
                        }
                        startActivity(Intent(this, NoticeActivity::class.java))
                    },
                )
            }
        }

        uiState.value = uiState.value.copy(favorites = FavoritesManager.getFavorites())
        checkNotice()
        loadSettingsState()

        // 数据源连通性（顺带统计线路总数给"总线路"色块）
        lifecycleScope.launch {
            val rows = runCatching { BusApi.lineRows() }.getOrNull()
            val ok = rows != null
            uiState.value = uiState.value.copy(
                lineCount = rows?.size ?: -1,
                data = MainDataStatus(
                    ok = ok,
                    title = if (ok) "连接正常" else "连接失败",
                    hint = if (ok) "实时数据可用" else "点击站点可重试",
                )
            )
        }
        // 定位
        lifecycleScope.launch {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            } else {
                locationResolved = true
                setLocationLabel("溧阳", true)
                loadNearby()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 从详情页（收藏操作）/ 搜索等返回时刷新收藏，避免"需要重启 APP 才出现"
        uiState.value = uiState.value.copy(favorites = FavoritesManager.getFavorites())
        refreshReminderState()
        if (locationResolved) {
            loadNearby()
            loadNextBus()
        }
    }

    /** 读取多路到站提醒列表（首页预览卡片 + 设置页管理列表用） */
    private fun refreshReminderState() {
        val entries = ReminderStore.all(this)
        uiState.value = uiState.value.copy(
            reminderActive = entries.isNotEmpty(),
            reminderEntries = entries
        )
    }

    // ==================== 定位 ====================

    private fun tryLastKnownLocation() {
        lifecycleScope.launch {
            val loc = withContext(Dispatchers.IO) {
                LocationHelper.lastKnown(this@MainActivity)
            }
            if (loc != null && loc.provider == "simulated") {
                lat = loc.latitude
                lon = loc.longitude
                setLocationLabel("模拟定位 · ${SimLocation.label(this@MainActivity)}", true)
            } else if (loc != null) {
                lat = loc.latitude
                lon = loc.longitude
                setLocationLabel("已定位", true)
            } else {
                // 无真实定位（且模拟已关闭）：回退默认坐标，避免残留上一次的模拟坐标
                lat = 31.5630
                lon = 119.4780
                setLocationLabel("溧阳（默认位置）", false)
            }
            locationResolved = true
            loadNearby()
            loadNextBus()
        }
    }

    /** 调试模拟定位变更后刷新：直接采用模拟坐标并重载依赖定位的数据 */
    private fun applySimLocation() {
        SimLocation.get(this)?.let { (simLat, simLon) ->
            lat = simLat
            lon = simLon
            setLocationLabel("模拟定位 · ${SimLocation.label(this)}", true)
            loadNearby()
            loadNextBus()
        }
    }

    private fun setLocationLabel(label: String, ok: Boolean) {
        uiState.value = uiState.value.copy(locationLabel = label, locationOk = ok)
    }

    // ==================== 附近站点 ====================

    private fun loadNearby() {
        nearbyJob?.cancel()
        uiState.value = uiState.value.copy(nearbyCount = -1, nearby = emptyList())
        nearbyJob = lifecycleScope.launch {
            val list = try {
                BusApi.getNearby(lat, lon)
            } catch (e: Exception) {
                AppLogger.log("Main", "getNearby failed: ${e.message}")
                emptyList()
            }
            uiState.value = uiState.value.copy(nearbyCount = list.size, nearby = list)
            uiState.value = uiState.value.copy(
                data = MainDataStatus(
                    ok = true,
                    title = "连接正常",
                    hint = "实时数据可用",
                )
            )
        }
    }

    // ==================== 下一班车（色块大块） ====================

    /**
     * 收藏色块：每条收藏（线路+方向）按各自收藏方向算"下一班/剩站/距离"，
     * 首页收藏行逐条展示自己的状态；首条同时供大卡展示。
     * 无收藏时显示占位提示。
     */
    private fun loadNextBus() {
        nextBusJob?.cancel()
        val favs = uiState.value.favorites.take(5)
        if (favs.isEmpty()) {
            uiState.value = uiState.value.copy(
                nextBus = MainNextBus(
                    hasFavorite = false,
                    lineName = "收藏线路后显示下一班",
                    status = "点击底部收藏 Tab 添加",
                    ok = true,
                ),
                nextBuses = emptyMap(),
            )
            return
        }
        val keyOf = { fav: FavLine -> "${fav.lineId}:${fav.defaultStream.coerceIn(0, 1)}" }
        val placeholder = { fav: FavLine ->
            MainNextBus(
                hasFavorite = true,
                lineName = fav.lineName,
                status = "查询中…",
                ok = true,
                nextDepTitle = if (fav.defaultStream == 1) "回程下一班" else "去程下一班",
            )
        }
        uiState.value = uiState.value.copy(
            nextBuses = favs.associate { fav -> keyOf(fav) to placeholder(fav) },
            nextBus = placeholder(favs.first()),
        )
        nextBusJob = lifecycleScope.launch {
            try {
                val results = withContext(Dispatchers.IO) {
                    favs.map { fav ->
                        async {
                            try {
                                computeNextBus(fav)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                AppLogger.log("Main", "nextBus failed ${fav.lineId}:stream=${fav.defaultStream}: ${e.message}")
                                MainNextBus(true, fav.lineName, "查询失败", ok = false)
                            }
                        }
                    }.awaitAll()
                }
                uiState.value = uiState.value.copy(
                    nextBuses = favs.zip(results).associate { (f, r) -> keyOf(f) to r },
                    nextBus = results.first(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.log("Main", "nextBus failed: ${e.message}")
                uiState.value = uiState.value.copy(
                    nextBus = MainNextBus(true, favs.first().lineName, "查询失败", ok = false),
                )
            }
        }
    }

    /** 单条收藏：按收藏方向找离用户最近的站点 → getNearestBus 拿"剩余站数+距离"。 */
    private suspend fun computeNextBus(fav: FavLine): MainNextBus {
        val stream = if (fav.defaultStream == 1) "1" else "0"
        val depTitle = if (stream == "1") "回程下一班" else "去程下一班"
        val stations = BusApi.getLineStations(fav.lineId)
        val nearest = stations.minByOrNull {
            haversineM(lat, lon, it.lat, it.lon)
        }
        if (nearest == null) {
            return MainNextBus(true, fav.lineName, "暂无站点数据", ok = true,
                secondBus = "—", nextDepTitle = depTitle, nextDep = nextDeparture(fav.lineId, stream))
        }
        val nb = BusApi.getNearestBus(fav.lineId, nearest.siteId, stream)
        val text: String
        val ok: Boolean
        when {
            nb != null -> {
                // 站数 + 距离（米→m/km）；distance<=0 表示车正在该站，不追加距离
                val d = if (nb.distance > 0) " · ${fmtKm(nb.distance)}" else ""
                text = "距 ${nearest.siteName} 约 ${nb.stationsAway} 站$d"
                ok = true
            }
            else -> {
                // 区分"整线无车"与"本方向暂无来车"：两个方向的实时位置都空才算无车运营
                val otherStream = if (stream == "1") "0" else "1"
                val anyBusOnLine = runCatching {
                    Realtime.session(fav.lineId, stream).positions.isNotEmpty() ||
                        Realtime.session(fav.lineId, otherStream).positions.isNotEmpty()
                }.getOrDefault(false)
                text = if (anyBusOnLine) "本方向暂无来车" else "当前无车运营"
                ok = false
            }
        }
        val second = secondBusInfo(fav.lineId, stream, nearest.siteId)
        val dep = nextDeparture(fav.lineId, stream)
        return MainNextBus(true, fav.lineName, text, ok = ok,
            secondBus = second, nextDepTitle = depTitle, nextDep = dep)
    }

    /** 米 → "800m" / "3.2km" */
    private fun fmtKm(m: Int): String =
        if (m < 1000) "${m}m" else String.format("%.1fkm", m / 1000.0)

    /**
     * 第二辆车：同方向、用户站后方由近及远排第二的那辆。
     * 返回 "在XX站 · 3.2km"（当前所在站 + 距用户站距离）或 "暂无后车"。
     */
    private suspend fun secondBusInfo(lineId: String, stream: String, siteId: String): String {
        val s = try { Realtime.session(lineId, stream) } catch (e: Exception) { return "—" }
        if (!s.hasData()) return "暂无后车"
        // 第二辆 = 来车列表（由近及远）的第 2 辆，与详情页"距X站"同源，修复色块长期"暂无后车"
        val (meters, _, orderNo) = s.incoming(siteId, stream).getOrNull(1) ?: return "暂无后车"
        val stName = s.stations.firstOrNull { it.orderNo == orderNo }?.name
            ?: s.stations.filter { it.orderNo > 0 && it.orderNo <= orderNo }.maxByOrNull { it.orderNo }?.name
        if (stName == null && meters <= 0) return "暂无后车"
        val dist = if (meters >= 1000) "%.1fkm".format(meters / 1000.0) else "${meters}m"
        return if (stName != null) "在$stName · $dist" else dist
    }

    /**
     * 指定方向下一班次发车时间：当天剩余班次（getLinePlanAll）里取第一个晚于当前时间的。
     * 正好是首班时显示 "首班 HH:mm"；没有剩余班次 "今日已收班"。
     */
    private suspend fun nextDeparture(lineId: String, stream: String): String {
        val list = runCatching { BusApi.getBusTimeList(lineId, stream) }.getOrNull() ?: return "—"
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val times = list.mapNotNull { parseTimeMinutes(it.busTime) }
        val next = times.filter { it >= nowMin }.minOrNull() ?: return "今日已收班"
        val first = runCatching {
            val row = BusApi.lineRows().find { it.lineId == lineId } ?: return@runCatching null
            val t = if (stream == "1") row.firstTimeLs.ifEmpty { row.firstTime }
                    else row.firstTime.ifEmpty { row.firstTimeLs }
            parseTimeMinutes(t)
        }.getOrNull()
        val hhmm = "%02d:%02d".format(next / 60, next % 60)
        return if (first != null && next == first) "首班 $hhmm" else hhmm
    }

    /** "HH:mm" → 分钟数；解析失败返回 null（容忍 "12:30" 前后带空格/日期前缀） */
    private fun parseTimeMinutes(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim().substringAfterLast(" ")
        val m = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$").find(t) ?: return null
        return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }

    private fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    // ==================== 站点展开 / 跳转 ====================

    private fun onStationClick(site: BusApi.StationResult) {
        if (expandedSiteId == site.siteId) {
            expandedSiteId = null
            expandedLines = emptyList()
            stationLinesLoading = false
            return
        }
        expandedSiteId = site.siteId
        expandedLines = emptyList()
        stationLinesLoading = true
        lifecycleScope.launch {
            val lines = try {
                BusApi.getLinesByStation(site.siteName, site.siteId)
            } catch (e: Exception) {
                AppLogger.log("Main", "getLinesByStation failed: ${e.message}")
                emptyList()
            }
            if (expandedSiteId == site.siteId) {
                expandedLines = lines
                stationLinesLoading = false
            }
        }
    }

    private fun openLineDetail(lineId: String, lineName: String, siteId: String, stream: Int? = null) {
        // 收藏行带方向进来；其他入口回退到该线路已收藏的方向
        val favStream = FavoritesManager.getFavorites().find { it.lineId == lineId }?.defaultStream?.coerceIn(0, 1)
        val stream = (stream ?: favStream ?: 0).toString()
        startActivity(
            Intent(this, LineDetailActivity::class.java).apply {
                putExtra("lineId", lineId)
                putExtra("lineName", lineName)
                putExtra("stream", stream.toString())
                putExtra("siteId", siteId)
            }
        )
    }

    // ==================== 设置页（到站提醒通知渠道） ====================

    /** 从 ly_bus_prefs 装载设置状态（开关 + 岛收起档位） */
    private fun loadSettingsState() {
        val p = prefs()
        val islandSupported = IslandNotificationHelper.isSupported(this)
        settingsState.value = SettingsUiState(
            islandSupported = islandSupported,
            notifyIsland = islandSupported && p.getBoolean(NotificationHelper.KEY_ISLAND, false),
            islandDismissMode = p.getString(NotificationHelper.KEY_DISMISS_MODE, "30") ?: "30",
            notifyBar = p.getBoolean(NotificationHelper.KEY_BAR, true),
            notifyFloat = p.getBoolean(NotificationHelper.KEY_FLOAT, true),
            notifyToast = p.getBoolean(NotificationHelper.KEY_TOAST, true),
            vibrateLong = p.getBoolean(NotificationHelper.KEY_VIBRATE_LONG, false),
            keepalive = com.liyang.bus.KeepaliveHelper.isEnabled(this),
            reminderEntries = ReminderStore.all(this),
            debugMode = p.getBoolean(KEY_DEBUG_MODE, false),
            simEnabled = SimLocation.isEnabled(this),
            simLabel = SimLocation.label(this),
            simCoords = SimLocation.coordsText(this),
        )
    }

    /** 设置页回调：写 prefs + 权限引导 + 打开开关时发一条真实提醒看效果（领导 app 同款） */
    private fun buildSettingsCallbacks() = SettingsCallbacks(
        onIslandToggle = { on ->
            prefs().edit().putBoolean(NotificationHelper.KEY_ISLAND, on).apply()
            settingsState.value = settingsState.value.copy(notifyIsland = on)
            if (on) ensurePostPermission { NotificationHelper.preview(this, "island") }
        },
        onIslandDismissModePick = { mode ->
            prefs().edit().putString(NotificationHelper.KEY_DISMISS_MODE, mode).apply()
            settingsState.value = settingsState.value.copy(islandDismissMode = mode)
        },
        onBarToggle = { on ->
            prefs().edit().putBoolean(NotificationHelper.KEY_BAR, on).apply()
            settingsState.value = settingsState.value.copy(notifyBar = on)
            if (on) ensurePostPermission { NotificationHelper.preview(this, "bar") }
        },
        onFloatToggle = { on ->
            prefs().edit().putBoolean(NotificationHelper.KEY_FLOAT, on).apply()
            settingsState.value = settingsState.value.copy(notifyFloat = on)
            if (on) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                    !android.provider.Settings.canDrawOverlays(this)
                ) {
                    android.widget.Toast.makeText(
                        this, "请允许悬浮窗权限以开启悬浮窗提醒",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    startActivity(
                        Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:$packageName")
                        )
                    )
                } else {
                    NotificationHelper.preview(this, "float")
                }
            }
        },
        onToastToggle = { on ->
            prefs().edit().putBoolean(NotificationHelper.KEY_TOAST, on).apply()
            settingsState.value = settingsState.value.copy(notifyToast = on)
            if (on) NotificationHelper.preview(this, "toast")
        },
        onVibrateLongToggle = { on ->
            prefs().edit().putBoolean(NotificationHelper.KEY_VIBRATE_LONG, on).apply()
            settingsState.value = settingsState.value.copy(vibrateLong = on)
        },
        onKeepaliveToggle = { on ->
            com.liyang.bus.KeepaliveHelper.setEnabled(this, on)
            settingsState.value = settingsState.value.copy(keepalive = on)
        },
        onReminderRemove = { id ->
            ReminderStore.remove(this, id)
            NotificationHelper.cancelEntryNotifications(this, id)
            ArrivalMonitorService.sync(this)
            loadSettingsState()
            refreshReminderState()
        },
        onBatteryOptimizationClick = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.onFailure {
                    runCatching {
                        startActivity(
                            Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:$packageName")
                            )
                        )
                    }
                }
            }
        },
        onDebugUnlock = {
            prefs().edit().putBoolean(KEY_DEBUG_MODE, true).apply()
            loadSettingsState()
            android.widget.Toast.makeText(this, "调试模式已开启", android.widget.Toast.LENGTH_SHORT).show()
        },
        onDebugLock = {
            prefs().edit().putBoolean(KEY_DEBUG_MODE, false).apply()
            SimLocation.clear(this)
            loadSettingsState()
            tryLastKnownLocation()
            android.widget.Toast.makeText(this, "调试模式已关闭", android.widget.Toast.LENGTH_SHORT).show()
        },
        onSimToggle = { on ->
            if (on) {
                if (SimLocation.get(this) == null) {
                    // 尚无模拟坐标：默认溧阳市中心
                    SimLocation.set(this, 31.5630, 119.4780, "默认位置")
                }
            } else {
                SimLocation.clear(this)
            }
            loadSettingsState()
            if (on) applySimLocation() else tryLastKnownLocation()
        },
        onSimStationPick = { lat, lon, name ->
            SimLocation.set(this, lat, lon, name)
            loadSettingsState()
            applySimLocation()
        },
        onSimCoordsApply = { lat, lon ->
            SimLocation.set(this, lat, lon, "自定义坐标")
            loadSettingsState()
            applySimLocation()
        },
    )

    /** Android 13+ 通知权限：已授权直接执行，否则发起申请（授权后再次打开开关即可看效果） */
    private fun ensurePostPermission(onGranted: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onGranted()
            return
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            onGranted()
        } else {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
    }

    // ==================== 公告（铃铛 + 红点） ====================

    companion object {
        private const val PREFS_NAME = "ly_bus_prefs"
        private const val KEY_NOTICE_SEEN = "notice_last_seen_id"
        private const val KEY_DEBUG_MODE = "debug_mode"
    }

    private fun prefs() = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

    /** 拉最新公告，与本地"已读 id"比对，决定是否亮红点 */
    private fun checkNotice() {
        lifecycleScope.launch(Dispatchers.IO) {
            val latest = runCatching { BusApi.getNoticeList(1, 1).firstOrNull() }.getOrNull()
            if (latest != null) {
                latestNoticeId = latest.id
                val seen = prefs().getString(KEY_NOTICE_SEEN, "") ?: ""
                val unread = latest.id.isNotEmpty() && latest.id != seen
                withContext(Dispatchers.Main) {
                    noticeUnread = unread
                }
                AppLogger.log("Main", "notice latest=${latest.id} seen=$seen unread=$unread")
            }
        }
    }
}
