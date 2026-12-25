package com.liyang.bus.ui

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.liyang.bus.FavLine
import com.liyang.bus.FavoritesManager
import com.liyang.bus.api.BusApi
import com.liyang.bus.api.MapTileProxy
import com.liyang.bus.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.Car
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.icon.symbol.MapAlbum
import top.yukonga.miuix.kmp.icon.symbol.Notifications
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Starred
import top.yukonga.miuix.kmp.icon.symbol.SwapSmallWindows
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.liyang.bus.ui.component.BlurredBar
import com.liyang.bus.ui.component.rememberBlurBackdrop

/** 数据源状态（绿=正常，橙=异常） */
data class MainDataStatus(
    val ok: Boolean = false,
    val title: String = "连接中…",
    val hint: String = "正在连接数据源",
)

/** 色块大块：下一班车（收藏首条线路） */
data class MainNextBus(
    val hasFavorite: Boolean = false,
    val lineName: String = "",
    val status: String = "",
    val ok: Boolean = true,
    /** 右上小色块：第二辆车（"在XX站 · 3.2km" / "暂无后车"） */
    val secondBus: String = "",
    /** 右下小色块标签：去程下一班 / 回程下一班 */
    val nextDepTitle: String = "",
    /** 右下小色块：该方向下一班次发车时间 */
    val nextDep: String = "",
)

data class MainUiState(
    val data: MainDataStatus = MainDataStatus(),
    val locationLabel: String = "定位中…",
    val locationOk: Boolean = false,
    val nearbyCount: Int = -1,
    val nearby: List<BusApi.StationResult> = emptyList(),
    val favorites: List<FavLine> = emptyList(),
    val nextBus: MainNextBus = MainNextBus(),
    val lineCount: Int = -1,
)

private val StatusGreen = Color(0xFF4CAF50)
private val StatusOrange = Color(0xFFFF9800)
private val StatusGreenBg = Color(0xFFDFFAE4)
private val StatusOrangeBg = Color(0xFFFFE5E3)
private val TextPrimaryColor = Color(0xFF2F3A32)

// ==================== 底部三 Tab ====================

private data class TabItem(val label: String, val icon: ImageVector)

private val tabItems = listOf(
    TabItem("首页", MiuixIcons.Symbol.HomeScreen.toImageVector()),
    TabItem("收藏", MiuixIcons.Symbol.Starred.toImageVector()),
    TabItem("路线图", MiuixIcons.Symbol.MapAlbum.toImageVector()),
)

private val glassTabItems = tabItems.map { GlassNavigationItem(icon = it.icon, label = it.label) }
private val GlassTabWidth = 80.dp

private val tabTitles = listOf("溧阳公交", "收藏", "路线图")

// ==================== 主界面 ====================

/**
 * 主界面：三 Tab HorizontalPager（首页/收藏/路线图）+ 液态玻璃底部胶囊 Tab。
 */
@Composable
fun MainScreen(
    state: MainUiState,
    currentPage: Int,
    onPageSelect: (Int) -> Unit,
    expandedSiteId: String?,
    expandedLines: List<BusApi.LineResult>,
    stationLinesLoading: Boolean,
    onStationClick: (BusApi.StationResult) -> Unit,
    onStationLineClick: (lineId: String, lineName: String, siteId: String) -> Unit,
    onFavoriteClick: (FavLine) -> Unit,
    onFavoritesChange: (List<FavLine>) -> Unit,
    onNearbyClick: () -> Unit,
    onSearchClick: () -> Unit,
    onTransferClick: () -> Unit,
    noticeUnread: Boolean,
    onBellClick: () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = currentPage, pageCount = { 3 })
    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = MiuixScrollBehavior(topAppBarState)
    val backdrop = rememberBlurBackdrop(enableBlur = true)
    val scope = rememberCoroutineScope()

    // 外层 Box：铃铛必须画在 Scaffold 之上（Scaffold topBar 会盖住 content 内的 overlay）
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
        topBar = {
            BlurredBar(backdrop, blurActive = true) {
                TopAppBar(
                    title = tabTitles[pagerState.currentPage],
                    largeTitle = tabTitles[pagerState.currentPage],
                    color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        bottomBar = {
            BottomTabSlot(backdrop, pagerState, onPageSelect)
        },
        contentWindowInsets = WindowInsets.navigationBars,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 2,
            ) { page ->
                when (page) {
                    0 -> HomeTab(
                        state = state,
                        padding = padding,
                        scrollBehavior = scrollBehavior,
                        expandedSiteId = expandedSiteId,
                        expandedLines = expandedLines,
                        stationLinesLoading = stationLinesLoading,
                        onStationClick = onStationClick,
                        onStationLineClick = onStationLineClick,
                        onFavoriteClick = onFavoriteClick,
                        onNearbyClick = onNearbyClick,
                        onSearchClick = onSearchClick,
                        onTransferClick = onTransferClick,
                        onMapTab = { scope.launch { pagerState.animateScrollToPage(2) } },
                    )
                    1 -> FavoritesTab(
                        state = state,
                        padding = padding,
                        scrollBehavior = scrollBehavior,
                        onFavoriteClick = onFavoriteClick,
                        onFavoritesChange = onFavoritesChange,
                    )
                    2 -> GlobalMapTab(onLineClick = onStationLineClick)
                }
            }
        }
    }
    // 顶栏右上角：公告铃铛（有未读时红点）——外层 Box 内、Scaffold 之上
    BellOverlay(noticeUnread = noticeUnread, onClick = onBellClick)
}
}

/** 顶栏右上角铃铛：叠在 Scaffold 之上（同 MiuixPageScaffold 的 topActions 做法） */
@Composable
private fun BellOverlay(noticeUnread: Boolean, onClick: () -> Unit) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = Modifier
                .padding(top = statusBarTop + 2.dp)
                .padding(end = 6.dp),
        ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Notifications,
                    contentDescription = "通知",
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
                if (noticeUnread) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 0.dp, end = 0.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFE53935)),
                    )
                }
            }
        }
        }
    }
}

/** 液态玻璃底部胶囊 Tab（领导 app BottomBarSlot 同款） */
@Composable
private fun BottomTabSlot(
    backdrop: Backdrop?,
    pagerState: PagerState,
    onPageSelect: (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selectedIndex by remember { mutableIntStateOf(pagerState.currentPage) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { selectedIndex = it }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassNavigationBar(
            items = glassTabItems,
            selectedIndex = selectedIndex,
            onSelect = { index ->
                selectedIndex = index
                onPageSelect(index)
                scope.launch { pagerState.animateScrollToPage(index) }
            },
            backdrop = backdrop,
            modifier = Modifier.widthIn(max = GlassTabWidth * glassTabItems.size),
        )
    }
}

// ==================== Tab 0：首页 ====================

@Composable
private fun HomeTab(
    state: MainUiState,
    padding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    expandedSiteId: String?,
    expandedLines: List<BusApi.LineResult>,
    stationLinesLoading: Boolean,
    onStationClick: (BusApi.StationResult) -> Unit,
    onStationLineClick: (lineId: String, lineName: String, siteId: String) -> Unit,
    onFavoriteClick: (FavLine) -> Unit,
    onNearbyClick: () -> Unit,
    onSearchClick: () -> Unit,
    onTransferClick: () -> Unit,
    onMapTab: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 88.dp,
        ),
    ) {
        // ① 状态色块：大块=下一班车（收藏首条线路）
        item(key = "status") {
            StatusCardSection(
                state = state,
                onNextBusClick = { state.favorites.firstOrNull()?.let(onFavoriteClick) },
            )
        }

        // ② 功能入口（MUIX 列表行；搜索从这里进入二级页）
        item(key = "entries") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                ArrowPreference(
                    title = "搜索线路 / 站点",
                    onClick = onSearchClick,
                    startAction = { EntryIcon(MiuixIcons.Symbol.Search) },
                )
                ArrowPreference(
                    title = "换乘路线规划",
                    onClick = onTransferClick,
                    startAction = { EntryIcon(MiuixIcons.Symbol.SwapSmallWindows) },
                )
                ArrowPreference(
                    title = "线路地图",
                    onClick = onMapTab,
                    startAction = { EntryIcon(MiuixIcons.Symbol.MapAlbum) },
                )
            }
        }

        // ③ 收藏线路（首页固定展示，首条带实时下一班状态）
        if (state.favorites.isNotEmpty()) {
            item(key = "fav-title") { SectionTitle("收藏线路") }
            state.favorites.take(5).forEachIndexed { index, fav ->
                item(key = "fav-${fav.lineId}") {
                    FavoriteLineRow(
                        fav = fav,
                        nextBusStatus = if (index == 0) state.nextBus.status else null,
                        onClick = { onFavoriteClick(fav) },
                    )
                }
            }
        }

        // ④ 附近站点
        item(key = "nearby-title") { SectionTitle("附近站点") }
        if (state.nearby.isEmpty() && state.nearbyCount < 0) {
            item(key = "nearby-loading") { LoadingRow() }
        } else if (state.nearby.isEmpty()) {
            item(key = "nearby-empty") { EmptyRow("附近暂无公交站点") }
        } else {
            val bySite = LinkedHashMap<String, MutableList<BusApi.StationResult>>()
            for (s in state.nearby) bySite.getOrPut(s.siteId) { mutableListOf() }.add(s)
            bySite.forEach { (siteId, items) ->
                item(key = "station-$siteId") {
                    StationCard(
                        site = items.first(),
                        lines = if (siteId == expandedSiteId) expandedLines else emptyList(),
                        loading = siteId == expandedSiteId && stationLinesLoading,
                        expanded = siteId == expandedSiteId,
                        onToggle = { onStationClick(items.first()) },
                        onLineClick = { lineId, lineName -> onStationLineClick(lineId, lineName, siteId) },
                    )
                }
            }
        }
    }
}

// ==================== Tab 1：收藏 ====================

@Composable
private fun FavoritesTab(
    state: MainUiState,
    padding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onFavoriteClick: (FavLine) -> Unit,
    onFavoritesChange: (List<FavLine>) -> Unit,
) {
    if (state.favorites.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Starred,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "还没有收藏线路",
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "在线路详情页点右上角星标即可添加",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 88.dp,
        ),
    ) {
        item(key = "fav-list") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                state.favorites.forEach { fav ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .combinedClickable(
                                onClick = { onFavoriteClick(fav) },
                                onLongClick = {
                                    FavoritesManager.toggleFavorite(fav.lineId, fav.lineName)
                                    onFavoritesChange(FavoritesManager.getFavorites())
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol(
                            symbol = MiuixIcons.Symbol.Starred,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.size(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = fav.lineName,
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "方向：${streamLabel(fav.defaultStream)} · 长按移除",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun streamLabel(stream: Int): String = when (stream) {
    0 -> "去程"
    1 -> "回程"
    else -> "默认"
}

// ==================== Tab 2：路线图（全局 Leaflet 地图） ====================

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GlobalMapTab(onLineClick: (lineId: String, lineName: String, siteId: String) -> Unit) {
    val context = LocalContext.current
    val webRef = remember { java.util.concurrent.atomic.AtomicReference<WebView?>(null) }
    val tileScope = rememberCoroutineScope()
    var webReady by remember { mutableStateOf(false) }
    var pushed by remember { mutableStateOf(false) }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                webRef.set(this)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowContentAccess = true
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                        consoleMessage?.let { AppLogger.log("GlobalMapJS", "${it.messageLevel()}: ${it.message()}") }
                        return true
                    }
                }
                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun onMapReady() {
                        webReady = true
                    }

                    @JavascriptInterface
                    fun onLineClicked(lineCode: String, lineName: String) {
                        onLineClick(lineCode, lineName, "")
                    }

                    /** 瓦片请求：OkHttp 拉取后回注 base64（绕开 WebView 网络栈） */
                    @JavascriptInterface
                    fun requestTile(z: Int, x: Int, y: Int) {
                        tileScope.launch(Dispatchers.IO) {
                            val b64 = MapTileProxy.fetchBase64(z, x, y)
                            if (b64 != null) {
                                val id = "$z-$x-$y"
                                val web = webRef.get() ?: return@launch
                                web.post {
                                    web.evaluateJavascript(
                                        "window.__setTile && window.__setTile('$id', 'data:image/png;base64,$b64')",
                                        null
                                    )
                                }
                            }
                        }
                    }
                }, "AndroidBridge")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        webReady = true
                    }
                }
                loadDataWithBaseURL("file:///android_asset/leaflet/", globalMapHtml(), "text/html", "UTF-8", null)
            }
        },
        onRelease = { webRef.get()?.destroy() },
    )

    // 数据：全量站点按 lineCode 分组 → 折线（内存缓存，1h 有效）
    LaunchedEffect(Unit) {
        if (pushed) return@LaunchedEffect
        val dataJson = withContext(Dispatchers.IO) {
            try {
                val nameMap = BusApi.lineNameMap()
                val all = BusApi.allStations()
                val lines = all
                    .groupBy { it.lineCode }
                    .mapNotNull { (code, sts) ->
                        val pts = sts.sortedBy { it.orderNo.toIntOrNull() ?: 0 }.map { it.lat to it.lng }
                        if (pts.size >= 2) {
                            JSONObject()
                                .put("lineCode", code)
                                .put("lineName", nameMap[code] ?: (code + "路"))
                                .put("points", JSONArray(pts.map { JSONArray().put(it.first).put(it.second) }))
                        } else null
                    }
                JSONObject().put("lines", JSONArray(lines))
            } catch (e: Exception) {
                JSONObject().put("lines", JSONArray())
            }
        }
        var waited = 0
        while (!webReady && waited < 40) {
            delay(250)
            waited++
        }
        if (webReady) {
            AppLogger.log("GlobalMapJS", "push data: lines=${dataJson.optJSONArray("lines")?.length() ?: 0}")
            webRef.get()?.evaluateJavascript(
                "window.__pushGlobalData && window.__pushGlobalData($dataJson)",
                null
            )
            pushed = true
        }
    }
}

private fun globalMapHtml(): String = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0"/>
<link rel="stylesheet" href="leaflet.css"/>
<script src="leaflet.js"></script>
<style>
    html,body { height:100%; margin:0; padding:0; background:#35383e; }
    #map { position:fixed; top:0; left:0; right:0; bottom:0; background:#35383e; }
    .leaflet-container { background:#35383e; font-family:sans-serif; }
    .zoom-ctl { position:fixed; right:14px; bottom:30px; z-index:1100; display:flex; flex-direction:column; }
    .zoom-ctl button { width:46px; height:46px; margin-top:8px; border-radius:13px;
        border:1px solid rgba(255,255,255,0.22); background:rgba(38,40,46,0.92);
        color:#fff; font-size:26px; line-height:1; }
    .zoom-ctl button:active { background:rgba(70,74,84,0.95); }
    .zoom-ctl button:first-child { margin-top:0; }
    .line-label { background:transparent; border:none; box-shadow:none;
        color:#eee; font-size:13px; font-weight:600; white-space:nowrap; text-shadow:0 0 3px #000,0 0 3px #000; }
    .you-label { background:rgba(20,20,20,0.9); color:#fff; border-radius:8px;
        padding:2px 8px; font-size:13px; font-weight:bold; border:1px solid rgba(255,255,255,0.5); }
    .leaflet-tile-pane { filter: invert(1) hue-rotate(180deg) brightness(0.95) contrast(0.9) saturate(0.5); }
</style>
</head>
<body>
<div id="map"></div>
<div class="zoom-ctl">
    <button id="zoomIn" type="button">+</button>
    <button id="zoomOut" type="button">−</button>
</div>
<script>
console.log('PAGE_START');
</script>
<script>
console.log('LEAFLET_TYPE=' + (typeof L));
var map = L.map('map', { zoomControl: false }).setView([31.548, 119.477], 12);
document.getElementById('zoomIn').addEventListener('click', function() { map.zoomIn(); });
document.getElementById('zoomOut').addEventListener('click', function() { map.zoomOut(); });
// 瓦片走 Kotlin OkHttp 代理（绕开 WebView 网络栈，防公司网 QUIC 失败整图黑）
var ProxyLayer = L.TileLayer.extend({
    createTile: function(coords) {
        var tile = L.DomUtil.create('img', 'leaflet-tile');
        tile.width = 256; tile.height = 256;
        var id = coords.z + '-' + coords.x + '-' + coords.y;
        tile.setAttribute('data-tid', id);
        tile.onload = function() { L.DomUtil.addClass(tile, 'leaflet-tile-loaded'); };
        try { AndroidBridge.requestTile(coords.z, coords.x, coords.y); } catch(e) {}
        return tile;
    }
});
new ProxyLayer({ maxZoom: 18, minZoom: 9, subdomains: '1234', noWrap: true }).addTo(map);
window.__setTile = function(id, dataUri) {
    var el = document.querySelector('.leaflet-tile[data-tid="' + id + '"]');
    if (el && !el.getAttribute('src')) el.setAttribute('src', dataUri);
};
var layer = L.layerGroup().addTo(map);
var allBounds = null;
var LINE_COLORS = ['#E8E8E8','#90CAF9','#A5D6A7','#FFCC80','#CE93D8','#F48FB1','#80DEEA','#FFF176'];
window.__pushGlobalData = function(data) {
    var lines = data.lines || [];
    console.log('PUSH_CALLED lines=' + lines.length);
    lines.forEach(function(l, li) {
        var pts = l.points.map(function(p) { return [p[0], p[1]]; });
        var color = LINE_COLORS[li % LINE_COLORS.length];
        var pl = L.polyline(pts, { color: color, weight: 3, opacity: 0.8 });
        pl.addTo(layer);
        pl.on('click', function() { AndroidBridge.onLineClicked(l.lineCode, l.lineName); });
        var mid = pts[Math.floor(pts.length / 2)];
        L.marker(mid, {
            icon: L.divIcon({ className: '', html: '<div class="line-label">' + l.lineName + '</div>', iconSize: [60, 16], iconAnchor: [30, 8] }),
            interactive: false
        }).addTo(layer);
        var bd = pl.getBounds().pad(0.05);
        allBounds = allBounds ? allBounds.extend(bd) : bd;
    });
    if (allBounds) { map.fitBounds(allBounds, { maxZoom: 13 }); console.log('FIT_BOUNDS OK'); }
    else { console.log('NO_BOUNDS'); }
    setTimeout(function() {
        console.log('PATHS=' + document.querySelectorAll('.leaflet-overlay-pane path').length +
            ' MAPSIZE=' + map.getSize().x + 'x' + map.getSize().y +
            ' ZOOM=' + map.getZoom() +
            ' TILES=' + document.querySelectorAll('.leaflet-tile-loaded').length);
    }, 1500);
    if (navigator.geolocation) {
        navigator.geolocation.getCurrentPosition(function(pos) {
            L.marker([pos.coords.latitude, pos.coords.longitude], {
                icon: L.divIcon({ className: '', html: '<div class="you-label">我在这</div>', iconSize: [56, 20], iconAnchor: [28, 10] }),
                interactive: false
            }).addTo(map);
        }, null, { timeout: 5000 });
    }
};
</script>
</body>
</html>
""".trimIndent()

// ==================== 状态色块区（1 大 + 2 小，领导 app 同款 masonry） ====================

@Composable
private fun StatusCardSection(
    state: MainUiState,
    onNextBusClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 大方块：下一班车（收藏首条线路）
        NextBusCard(
            bus = state.nextBus,
            modifier = Modifier
                .weight(1f)
                .aspectRatio(1f),
            onClick = onNextBusClick,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .aspectRatio(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatCard(
                title = "第二辆",
                status = if (state.nextBus.secondBus.isEmpty()) "—" else state.nextBus.secondBus,
                modifier = Modifier.weight(1f),
            )
            StatCard(
                title = if (state.nextBus.hasFavorite && state.nextBus.nextDepTitle.isNotEmpty()) state.nextBus.nextDepTitle else "下一班",
                status = if (state.nextBus.nextDep.isEmpty()) "—" else state.nextBus.nextDep,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 大状态卡：下一班车（底色 + 右下大图标 + Tilt 按压） */
@Composable
private fun NextBusCard(
    bus: MainNextBus,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = when {
        !bus.hasFavorite -> MiuixTheme.colorScheme.onSurfaceVariantSummary
        bus.ok -> StatusGreen
        else -> StatusOrange
    }
    val bg = when {
        !bus.hasFavorite -> MiuixTheme.colorScheme.surfaceVariant
        bus.ok -> StatusGreenBg
        else -> StatusOrangeBg
    }
    Card(
        modifier = modifier,
        colors = CardDefaults.defaultColors(color = bg),
        pressFeedbackType = PressFeedbackType.Tilt,
        onClick = onClick,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 24.dp, top = 24.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Car,
                    contentDescription = null,
                    modifier = Modifier.size(120.dp),
                    tint = accent.copy(alpha = 0.30f),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            ) {
                Text(
                    text = "下一班车",
                    style = MiuixTheme.textStyles.footnote1,
                    color = TextPrimaryColor.copy(alpha = 0.55f),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (bus.hasFavorite) bus.lineName else "暂无收藏",
                    style = MiuixTheme.textStyles.title3,
                    color = TextPrimaryColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = bus.status,
                    style = MiuixTheme.textStyles.body2,
                    color = accent,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** 小状态卡 */
@Composable
private fun StatCard(
    title: String,
    status: String,
    modifier: Modifier = Modifier,
    alert: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    // 无按压反馈：该卡片点不进去，不给任何反馈（用户明确要求）
    Card(
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = status,
                style = MiuixTheme.textStyles.title3,
                color = if (alert) StatusOrange else MiuixTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

// ==================== 列表行 ====================

@Composable
private fun EntryIcon(symbol: VariableSymbol) {
    Symbol(
        symbol = symbol,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint = MiuixTheme.colorScheme.onSurface,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun LoadingRow() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        InfiniteProgressIndicator()
    }
}

@Composable
private fun EmptyRow(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
    )
}

/** 收藏线路行（首页）：首条线路带实时下一班状态 */
@Composable
private fun FavoriteLineRow(
    fav: FavLine,
    nextBusStatus: String?,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(
                symbol = MiuixIcons.Symbol.Car,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = fav.lineName,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                if (nextBusStatus != null) {
                    Text(
                        text = nextBusStatus,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 附近站点卡：站名 + 距离，展开后显示途经线路 chips */
@Composable
private fun StationCard(
    site: BusApi.StationResult,
    lines: List<BusApi.LineResult>,
    loading: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onLineClick: (lineId: String, lineName: String) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = onToggle,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Location,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = site.siteName,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "${site.distance ?: 0}m 外",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            if (expanded) {
                Spacer(modifier = Modifier.height(8.dp))
                if (loading) {
                    // 线路加载中：小转圈，避免"暂无线路信息"闪现后跳变
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        InfiniteProgressIndicator()
                    }
                } else if (lines.isEmpty()) {
                    Text(
                        text = "暂无线路信息",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        lines.forEach { line ->
                            // 线路胶囊：您是哪位领导"常用查询"同款（小 Card，surfaceContainerHighest 底）
                            Card(
                                onClick = { onLineClick(line.lineId, line.lineName) },
                                cornerRadius = 18.dp,
                                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                                colors = CardDefaults.defaultColors(
                                    color = MiuixTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MiuixTheme.colorScheme.onSurface,
                                ),
                            ) {
                                Text(
                                    text = line.lineName,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==================== （关于应用已按需求移除） ====================
