package com.liyang.bus.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.liyang.bus.R
import com.liyang.bus.api.BusApi
import com.liyang.bus.api.MapTileProxy
import com.liyang.bus.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Car
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import com.liyang.bus.ui.component.MiuixPageScaffold

/**
 * 路线图（v2.0.1 重构）：
 * - MiuixPageScaffold 壳：毛玻璃顶栏（返回 + 标题 + 切换方向）
 * - 地图体：Leaflet WebView（原逻辑保留）
 * - 底部：MUIX 站点列表浮层卡（序号+站名+实时车，点站点地图平移）
 */
class MapActivity : AppCompatActivity() {

    private var lineId: String = ""
    private var lineName: String = ""
    private var stream: String = "0"

    private val stations = mutableStateOf<List<BusApi.LineStation>>(emptyList())
    private val busPositions = mutableStateOf<List<BusApi.BusPosition>>(emptyList())
    private val updatedLabel = mutableStateOf("")

    private var lineInfo: BusApi.LineInfo? = null
    private var pageLoaded = false
    private var dataReady = false
    private var mapRendered = false
    private var refreshJob: Job? = null
    private var webViewRef: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        lineId = intent.getStringExtra("lineId") ?: ""
        lineName = intent.getStringExtra("lineName") ?: ""
        stream = intent.getStringExtra("stream") ?: "0"

        AppLogger.log("Map", "onCreate lineId=$lineId lineName=$lineName stream=$stream")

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

                MiuixPageScaffold(
                    title = "$lineName 路线图",
                    onBack = { finish() },
                    topActions = {
                        TextButton(
                            text = "切换方向",
                            onClick = {
                                stream = if (stream == "0") "1" else "0"
                                AppLogger.log("Map", "Direction switched to stream=$stream")
                                loadData()
                            },
                        )
                    },
                ) { padding, _ ->
                    Box(modifier = Modifier.fillMaxSize()) {
                        MapWebView()
                        StationListOverlay(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    start = 12.dp,
                                    end = 12.dp,
                                    bottom = padding.calculateBottomPadding() + 8.dp,
                                ),
                        )
                    }
                }
            }
        }

        loadData()
    }

    // ==================== 地图 WebView ====================

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun MapWebView() {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    webViewRef = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowContentAccess = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                            consoleMessage?.let { AppLogger.log("MapJS", "${it.messageLevel()}: ${it.message()}") }
                            return true
                        }
                    }
                    addJavascriptInterface(object {
                        @JavascriptInterface
                        fun onMapReady() {
                            pageLoaded = true
                            runOnUiThread {
                                if (dataReady) pushDataToMap()
                            }
                        }

                        /** 瓦片请求：JS 端 createTile 回调，OkHttp 拉取后回注 base64 */
                        @JavascriptInterface
                        fun requestTile(z: Int, x: Int, y: Int) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                val b64 = MapTileProxy.fetchBase64(z, x, y)
                                if (b64 != null) {
                                    val id = "$z-$x-$y"
                                    withContext(Dispatchers.Main) {
                                        webViewRef?.evaluateJavascript(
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
                            pageLoaded = true
                            if (dataReady) pushDataToMap()
                        }
                    }
                    loadDataWithBaseURL(
                        "file:///android_asset/leaflet/",
                        getMapHtml(),
                        "text/html",
                        "UTF-8",
                        null
                    )
                }
            },
            onRelease = { it.destroy() },
        )
    }

    // ==================== 数据 ====================

    private fun loadData() {
        refreshJob?.cancel()
        lifecycleScope.launch {
            try {
                val stList = withContext(Dispatchers.IO) { BusApi.getLineStations(lineId) }
                stations.value = stList

                val info = lineInfo ?: withContext(Dispatchers.IO) {
                    runCatching { BusApi.getLineInfo(lineId) }.getOrNull()
                }
                lineInfo = info

                val positions = withContext(Dispatchers.IO) {
                    runCatching { BusApi.getBusStatus(lineId) }.getOrDefault(emptyList())
                }
                busPositions.value = positions

                AppLogger.log("Map", "Got ${stList.size} stations, ${positions.size} buses")
                dataReady = true
                if (pageLoaded) {
                    pushDataToMap()
                } else {
                    webViewRef?.postDelayed({ if (pageLoaded && !mapRendered) pushDataToMap() }, 1000)
                    webViewRef?.postDelayed({ if (pageLoaded && !mapRendered) pushDataToMap() }, 3000)
                }
                startAutoRefresh()
            } catch (e: Exception) {
                AppLogger.log("Map", "loadData ERROR: ${e.message}")
            }
        }
    }

    private fun startAutoRefresh() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            while (isActive) {
                delay(15000)
                if (!isActive) break
                try {
                    val positions = withContext(Dispatchers.IO) { BusApi.getBusStatus(lineId) }
                    busPositions.value = positions
                    pushDataToMap()
                } catch (e: Exception) {
                    AppLogger.log("Map", "refresh ERROR: ${e.message}")
                }
            }
        }
    }

    private fun pushDataToMap() {
        val all = stations.value
        val filteredStations = all.filter { it.stream.toString() == stream }.sortedBy { it.orderNo }
        val stationList = if (filteredStations.isEmpty()) all.sortedBy { it.orderNo } else filteredStations
        if (stationList.isEmpty()) return

        val currentStreamName = getCurrentStreamName()
        val filteredBuses = busPositions.value.filter {
            it.stream == currentStreamName || it.stream == stream
        }

        val stationsArr = JSONArray()
        for (s in stationList) {
            stationsArr.put(JSONObject().apply {
                put("siteId", s.siteId)
                put("siteName", s.siteName)
                put("lat", s.lat)
                put("lon", s.lon)
                put("orderNo", s.orderNo)
            })
        }

        val busesArr = JSONArray()
        for (b in filteredBuses) {
            val station = stationList.find { it.siteId == b.siteId }
            if (station != null) {
                busesArr.put(JSONObject().apply {
                    put("carNo", b.carNo)
                    put("siteId", b.siteId)
                    put("lat", station.lat)
                    put("lon", station.lon)
                    put("status", b.status)
                })
            }
        }

        val dataJson = JSONObject().apply {
            put("stations", stationsArr)
            put("buses", busesArr)
            put("stream", stream)
        }
        val jsonStr = dataJson.toString()
        val base64 = android.util.Base64.encodeToString(
            jsonStr.toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP
        )

        runOnUiThread {
            webViewRef?.evaluateJavascript("updateMapFromBase64('$base64')", null)
            mapRendered = true
            val now = java.util.Calendar.getInstance()
            updatedLabel.value = String.format(
                "%02d:%02d:%02d",
                now.get(java.util.Calendar.HOUR_OF_DAY),
                now.get(java.util.Calendar.MINUTE),
                now.get(java.util.Calendar.SECOND),
            )
        }
    }

    private fun getCurrentStreamName(): String {
        val info = lineInfo ?: return ""
        return if (stream == "0") "${info.startSiteName}--${info.endSiteName}"
        else "${info.startSiteName1}--${info.endSiteName1}"
    }

    override fun onDestroy() {
        refreshJob?.cancel()
        super.onDestroy()
    }

    // ==================== 底部站点列表浮层 ====================

    @Composable
    private fun StationListOverlay(modifier: Modifier = Modifier) {
        val list = stations.value
            .filter { it.stream.toString() == stream }
            .ifEmpty { stations.value }
            .sortedBy { it.orderNo }
        if (list.isEmpty()) return

        val busAt = busPositions.value.associateBy { it.siteId }

        Card(modifier = modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = buildString {
                        append("站点（${list.size}）· 点站点地图定位")
                        if (updatedLabel.value.isNotEmpty()) append(" · 更新 $updatedLabel")
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
                // 最多显示前 12 站，更多在地图上看
                list.take(12).forEachIndexed { idx, s ->
                    val bus = busAt[s.siteId]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                webViewRef?.evaluateJavascript(
                                    "map.setView([$s.lat, ${s.lon}], 16)", null
                                )
                            }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${idx + 1}",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.width(20.dp),
                        )
                        Text(
                            text = s.siteName,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurface,
                            fontWeight = if (bus != null) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (bus != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Image(
                                painter = painterResource(R.drawable.ic_bus),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.primary),
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = bus.carNo,
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.size(4.dp))
        }
    }

    // ==================== 地图 HTML（原 Leaflet 逻辑，去掉底部 info-bar，交给 Compose 浮层） ====================

    private fun getMapHtml(): String {
        return """
<!DOCTYPE html>
<html>
<head>
    <meta charset="utf-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=2.0, user-scalable=yes" />
    <link rel="stylesheet" href="leaflet.css" />
    <script src="leaflet.js"></script>
    <style>
        * { margin: 0; padding: 0; box-sizing: border-box; }
        html, body { width: 100%; height: 100%; margin: 0; background: #f0f0f0; }
        #map { position: fixed; top: 0; left: 0; right: 0; bottom: 0; }
        @media (prefers-color-scheme: dark) {
            html, body { background: #1a1a1a; }
            .leaflet-tile-pane { filter: invert(1) hue-rotate(180deg) brightness(0.95) contrast(0.9) saturate(0.5); }
        }
        .bus-icon {
            background: #37474F; border-radius: 50%; width: 32px; height: 32px;
            display: flex; align-items: center; justify-content: center;
            font-size: 16px; color: white; border: 2px solid #fff;
            box-shadow: 0 2px 6px rgba(0,0,0,0.35);
        }
        .station-icon {
            background: #2196F3; border-radius: 50%; width: 14px; height: 14px;
            border: 2px solid #fff; box-shadow: 0 1px 3px rgba(0,0,0,0.3);
        }
        .endpoint-icon {
            background: #9C27B0; border-radius: 50%; width: 18px; height: 18px;
            border: 2px solid #fff; box-shadow: 0 1px 3px rgba(0,0,0,0.3);
        }
        .bus-label {
            background: rgba(20,20,20,0.88) !important; color: #fff !important;
            padding: 4px 10px !important; border-radius: 5px !important;
            font-size: 14px !important; font-weight: bold !important;
            border: 1px solid rgba(255,255,255,0.5) !important; box-shadow: 0 1px 4px rgba(0,0,0,0.3) !important;
        }
        .station-label {
            background: transparent !important; color: #333 !important;
            padding: 0 !important; border-radius: 0 !important;
            font-size: 13px !important; font-weight: 600 !important;
            border: none !important; box-shadow: none !important;
            text-shadow: 0 0 3px #fff, 0 0 5px #fff, 0 1px 2px #fff;
        }
        @media (prefers-color-scheme: dark) {
            .station-label { color: #f5f5f5 !important; text-shadow: 0 0 3px #000, 0 0 5px #000, 0 1px 2px #000; }
        }
        #loadingOverlay {
            position: absolute; top: 0; left: 0; right: 0; bottom: 0;
            z-index: 2000; background: rgba(255,255,255,0.85);
            display: flex; align-items: center; justify-content: center;
            font-size: 16px; color: #666;
        }
        #loadingOverlay.hidden { display: none; }
    </style>
</head>
<body>
    <div id="map"></div>
    <div id="loadingOverlay">地图加载中...</div>
    <script>
        var map = null, stationMarkers = [], busMarkers = [], stationLine = null, mapReady = false;
        try {
            map = L.map('map', { zoomControl: true, attributionControl: true })
                .setView([31.389, 119.499], 13);
            // 瓦片走 Kotlin OkHttp 代理（绕开 WebView 网络栈，防公司网 QUIC 失败整图黑）
            var ProxyLayer = L.TileLayer.extend({
                createTile: function(coords) {
                    var tile = L.DomUtil.create('img', 'leaflet-tile');
                    tile.width = 256; tile.height = 256;
                    var id = coords.z + '-' + coords.x + '-' + coords.y;
                    tile.setAttribute('data-tid', id);
                    tile.onload = function() {
                        L.DomUtil.addClass(tile, 'leaflet-tile-loaded');
                        map.invalidateSize();
                    };
                    try { AndroidBridge.requestTile(coords.z, coords.x, coords.y); } catch(e) {}
                    return tile;
                }
            });
            new ProxyLayer({ maxZoom: 18, minZoom: 9, attribution: '&copy; 高德地图', noWrap: true }).addTo(map);
            window.__setTile = function(id, dataUri) {
                var el = document.querySelector('.leaflet-tile[data-tid="' + id + '"]');
                if (el && !el.getAttribute('src')) el.setAttribute('src', dataUri);
            };
            mapReady = true;
            console.log('Map initialized OK');
            try { AndroidBridge.onMapReady(); } catch(e) {}
        } catch(e) {
            console.error('Map init failed:', e);
            document.getElementById('loadingOverlay').innerHTML = '地图加载失败: ' + e.message;
        }

        function updateMapFromBase64(b64) {
            try {
                var binaryStr = atob(b64);
                var bytes = new Uint8Array(binaryStr.length);
                for (var i = 0; i < binaryStr.length; i++) bytes[i] = binaryStr.charCodeAt(i);
                var jsonStr = new TextDecoder('utf-8').decode(bytes);
                renderMapData(JSON.parse(jsonStr));
            } catch(e) {
                console.error('updateMapFromBase64 error:', e);
                document.getElementById('loadingOverlay').innerHTML = '数据解析失败: ' + e.message;
            }
        }

        function renderMapData(data) {
            if (!mapReady) return;
            stationMarkers.forEach(function(m) { map.removeLayer(m); });
            busMarkers.forEach(function(m) { map.removeLayer(m); });
            if (stationLine) { map.removeLayer(stationLine); }
            stationMarkers = []; busMarkers = []; stationLine = null;
            document.getElementById('loadingOverlay').className = 'hidden';

            var stations = data.stations || [];
            var buses = data.buses || [];
            if (stations.length === 0) {
                document.getElementById('loadingOverlay').className = '';
                document.getElementById('loadingOverlay').innerHTML = '暂无站点数据';
                return;
            }

            var coords = stations.map(function(s) { return [s.lat, s.lon]; });
            stationLine = L.polyline(coords, {
                color: '#2196F3', weight: 4, opacity: 0.6, dashArray: '8, 6'
            }).addTo(map);

            stations.forEach(function(s, idx) {
                var isEndpoint = (idx === 0 || idx === stations.length - 1);
                var className = isEndpoint ? 'endpoint-icon' : 'station-icon';
                var size = isEndpoint ? [18, 18] : [14, 14];
                var marker = L.marker([s.lat, s.lon], {
                    icon: L.divIcon({
                        className: '', html: '<div class="' + className + '"></div>',
                        iconSize: size, iconAnchor: [size[0]/2, size[1]/2]
                    })
                }).addTo(map);
                marker.bindTooltip(s.siteName, {
                    permanent: true, direction: 'top', offset: [0, -10], className: 'station-label'
                });
                stationMarkers.push(marker);
            });

            var statusColors = ['#4CAF50', '#FF9800', '#F44336'];
            var statusLabels = ['舒适', '正常', '拥挤'];
            buses.forEach(function(b) {
                var color = statusColors[b.status] || '#FF6D00';
                var marker = L.marker([b.lat, b.lon], {
                    icon: L.divIcon({
                        className: '',
                        html: '<div class="bus-icon" style="background:' + color + '"><svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="#fff"><path d="M4 16c0 .89.39 1.67 1 2.22V20c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-1h8v1c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-1.78c.61-.55 1-1.33 1-2.22V6c0-3.5-3.58-4-8-4s-8 .5-8 4v10zm3.5 1c-.83 0-1.5-.67-1.5-1.5S6.67 14 7.5 14s1.5.67 1.5 1.5S8.33 17 7.5 17zm9 0c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zM18 11H6V6h12v5z"/></svg></div>',
                        iconSize: [32, 32], iconAnchor: [16, 16]
                    }), zIndexOffset: 1000
                }).addTo(map);
                var statusText = statusLabels[b.status] || '';
                marker.bindTooltip('<b>' + b.carNo + '</b>' + (statusText ? ' · ' + statusText : ''), {
                    permanent: true, direction: 'top', offset: [0, -20], className: 'bus-label'
                });
                busMarkers.push(marker);
            });

            if (coords.length > 0) map.fitBounds(L.latLngBounds(coords), { padding: [40, 40] });
        }
    </script>
</body>
</html>
""".trimIndent()
    }
}
