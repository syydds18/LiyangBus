package com.liyang.bus.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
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
import com.liyang.bus.FavoritesManager
import com.liyang.bus.api.BusApi
import com.liyang.bus.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * 主界面（MUIX Compose，v2.0.1 布局重排）：
 * - 三 Tab HorizontalPager：首页 / 收藏 / 路线图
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
                    onFavoriteClick = { fav -> openLineDetail(fav.lineId, fav.lineName, "") },
                    onFavoritesChange = { uiState.value = uiState.value.copy(favorites = it) },
                    onNearbyClick = { },
                    onSearchClick = {
                        startActivity(Intent(this, SearchActivity::class.java))
                    },
                    onTransferClick = {
                        startActivity(Intent(this, TransferActivity::class.java))
                    },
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
        if (locationResolved) {
            loadNearby()
            loadNextBus()
        }
    }

    // ==================== 定位 ====================

    private fun tryLastKnownLocation() {
        lifecycleScope.launch {
            val loc = withContext(Dispatchers.IO) {
                runCatching {
                    val lm = getSystemService(LOCATION_SERVICE) as LocationManager
                    for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                        if (lm.allProviders.contains(provider)) {
                            lm.getLastKnownLocation(provider)?.let { return@runCatching it }
                        }
                    }
                    null
                }.getOrNull()
            }
            if (loc != null) {
                lat = loc.latitude
                lon = loc.longitude
                setLocationLabel("已定位", true)
            } else {
                setLocationLabel("溧阳（默认位置）", false)
            }
            locationResolved = true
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
     * 取收藏首条线路：找离用户最近的站点 → getNearestBus 拿"剩余站数+距离"。
     * 无收藏时显示占位提示。
     */
    private fun loadNextBus() {
        nextBusJob?.cancel()
        val fav = uiState.value.favorites.firstOrNull() ?: run {
            uiState.value = uiState.value.copy(
                nextBus = MainNextBus(
                    hasFavorite = false,
                    lineName = "收藏线路后显示下一班",
                    status = "点击底部收藏 Tab 添加",
                    ok = true,
                )
            )
            return
        }
        uiState.value = uiState.value.copy(
            nextBus = MainNextBus(
                hasFavorite = true,
                lineName = fav.lineName,
                status = "查询中…",
                ok = true,
            )
        )
        nextBusJob = lifecycleScope.launch {
            try {
                // 收藏线路的首末班（方向 0 用 first/last，方向 1 用 Ls 字段）
                val row = runCatching { BusApi.lineRows().find { it.lineId == fav.lineId } }.getOrNull()
                val isBack = fav.defaultStream == 1
                val first = (if (isBack) row?.firstTimeLs else row?.firstTime).orEmpty()
                    .ifEmpty { (if (isBack) row?.firstTime else row?.firstTimeLs).orEmpty() }
                val last = (if (isBack) row?.lastTimeLs else row?.lastTime).orEmpty()
                    .ifEmpty { (if (isBack) row?.lastTime else row?.lastTimeLs).orEmpty() }
                val firstLast = if (first.isNotEmpty() && last.isNotEmpty()) "$first–$last" else ""
                val stations = BusApi.getLineStations(fav.lineId)
                val nearest = stations.minByOrNull {
                    haversineM(lat, lon, it.lat, it.lon)
                }
                if (nearest == null) {
                    uiState.value = uiState.value.copy(
                        nextBus = MainNextBus(true, fav.lineName, "暂无站点数据", ok = true, firstLast = firstLast)
                    )
                } else {
                    val nb = BusApi.getNearestBus(fav.lineId, nearest.siteId, fav.defaultStream.toString())
                    val text = if (nb != null) {
                        "距 ${nearest.siteName} 约 ${nb.stationsAway} 站"
                    } else {
                        "当前无车运营"
                    }
                    uiState.value = uiState.value.copy(
                        nextBus = MainNextBus(true, fav.lineName, text, ok = nb != null, firstLast = firstLast)
                    )
                }
            } catch (e: Exception) {
                AppLogger.log("Main", "nextBus failed: ${e.message}")
                uiState.value = uiState.value.copy(
                    nextBus = MainNextBus(true, fav.lineName, "查询失败", ok = false)
                )
            }
        }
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

    private fun openLineDetail(lineId: String, lineName: String, siteId: String) {
        val fav = FavoritesManager.getFavorites().find { it.lineId == lineId }
        val stream = (fav?.defaultStream ?: 0).coerceIn(0, 1)
        startActivity(
            Intent(this, LineDetailActivity::class.java).apply {
                putExtra("lineId", lineId)
                putExtra("lineName", lineName)
                putExtra("stream", stream.toString())
                putExtra("siteId", siteId)
            }
        )
    }

    // ==================== 公告（铃铛 + 红点） ====================

    companion object {
        private const val PREFS_NAME = "ly_bus_prefs"
        private const val KEY_NOTICE_SEEN = "notice_last_seen_id"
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
