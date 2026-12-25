package com.liyang.bus.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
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
 * 主界面（MUIX Compose 重构，v2.0.0）：
 * 状态持有 + 数据加载全部在本 Activity，MainScreen 只做渲染。
 */
class MainActivity : AppCompatActivity() {

    private val uiState = mutableStateOf(MainUiState())
    private val searchState = mutableStateOf(MainSearchState())
    private var aboutVisible by mutableStateOf(false)
    private var aboutText by mutableStateOf("")

    // 定位
    private var lat by mutableStateOf(31.5630)
    private var lon by mutableStateOf(119.4780)
    private var locationResolved by mutableStateOf(false)

    // 附近站点展开
    private var expandedSiteId by mutableStateOf<String?>(null)
    private var expandedLines by mutableStateOf<List<BusApi.LineResult>>(emptyList())

    private var searchJob: Job? = null
    private var nearbyJob: Job? = null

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
                    search = searchState.value,
                    onQueryChange = ::onQueryChange,
                    onSearch = ::doSearch,
                    expandedSiteId = expandedSiteId,
                    expandedLines = expandedLines,
                    onStationClick = ::onStationClick,
                    onStationLineClick = ::openLineDetail,
                    onFavoriteClick = { fav -> openLineDetail(fav.lineId, fav.lineName, "") },
                    onNearbyClick = { },
                    onAbout = ::showAbout,
                    aboutVisible = aboutVisible,
                    aboutText = aboutText,
                    onAboutDismiss = { aboutVisible = false },
                )
            }
        }

        uiState.value = uiState.value.copy(favorites = FavoritesManager.getFavorites())

        // 数据源连通性
        lifecycleScope.launch {
            val ok = runCatching {
                BusApi.lineRows()
            }.isSuccess
            uiState.value = uiState.value.copy(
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
        if (locationResolved) loadNearby()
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

    // ==================== 搜索 ====================

    private fun onQueryChange(query: String) {
        searchState.value = searchState.value.copy(query = query)
        searchJob?.cancel()
        if (query.isBlank()) {
            searchState.value = searchState.value.copy(results = emptyList(), searching = false)
            return
        }
        searchJob = lifecycleScope.launch {
            delay(400) // debounce
            doSearch()
        }
    }

    private fun doSearch() {
        val query = searchState.value.query.trim()
        if (query.isEmpty()) return
        searchState.value = searchState.value.copy(searching = true)
        searchJob = lifecycleScope.launch {
            val results = try {
                BusApi.search(query)
            } catch (e: Exception) {
                AppLogger.log("Main", "search failed: ${e.message}")
                emptyList()
            }
            searchState.value = searchState.value.copy(results = results, searching = false)
        }
    }

    // ==================== 站点展开 / 跳转 ====================

    private fun onStationClick(site: BusApi.StationResult) {
        if (expandedSiteId == site.siteId) {
            expandedSiteId = null
            expandedLines = emptyList()
            return
        }
        expandedSiteId = site.siteId
        expandedLines = emptyList()
        lifecycleScope.launch {
            val lines = try {
                BusApi.getLinesByStation(site.siteName, site.siteId)
            } catch (e: Exception) {
                AppLogger.log("Main", "getLinesByStation failed: ${e.message}")
                emptyList()
            }
            if (expandedSiteId == site.siteId) {
                expandedLines = lines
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

    // ==================== 关于 ====================

    private fun showAbout() {
        aboutText = buildString {
            append("溧阳公交 v2.0.0\n\n")
            append("实时公交查询应用，数据来自「溧阳e行」。\n\n")
            append("· 附近站点 / 线路搜索\n")
            append("· 实时车辆位置（WebSocket 推送）\n")
            append("· 最近一班车（距离 + 剩余站数）\n")
            append("· 双向发班时刻表\n\n")
            append("v2.0.0：全新 MUIX 风格界面")
        }
        aboutVisible = true
    }
}
