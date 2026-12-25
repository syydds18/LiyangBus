package com.liyang.bus.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.liyang.bus.FavoritesManager
import com.liyang.bus.api.BusApi
import com.liyang.bus.api.MapTileProxy
import com.liyang.bus.ui.component.MiuixPageScaffold
import com.liyang.bus.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * 全局路线图（v2.1.0 起独立全屏 Activity）：
 * - 原首页第 3 个 Pager tab 内的 WebView 在 Compose Pager + layerBackdrop 毛玻璃下
 *   存在 GL 表面失效问题（进 tab 空白、切 tab 回来空白、触摸才重绘 → 用户看到"黑白闪烁"）。
 * - 独立 Activity 后 WebView 拥有自己的窗口表面，系统管理其生命周期，
 *   渲染与拖动手势不再受 Pager/backdrop 干扰（地图类页面标准做法）。
 */
class GlobalMapActivity : AppCompatActivity() {

    private var webViewRef: WebView? = null
    private var pushed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

                MiuixPageScaffold(
                    title = "路线图",
                    onBack = { finish() },
                ) { padding, _ ->
                    GlobalMapContent(Modifier.fillMaxSize().padding(padding))
                }
            }
        }
    }

    // ==================== 地图 WebView ====================

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun GlobalMapContent(modifier: Modifier) {
        val webRef = remember { java.util.concurrent.atomic.AtomicReference<WebView?>(null) }
        val tileScope = rememberCoroutineScope()
        var ready by remember { mutableStateOf(false) }

        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                WebView(ctx).apply {
                    webViewRef = this
                    webRef.set(this)
                    // 页面底色与 HTML body 一致（#35383e），避免加载瞬间白/黑闪
                    setBackgroundColor(Color.parseColor("#35383e"))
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
                            ready = true
                        }

                        @JavascriptInterface
                        fun onLineClicked(lineCode: String, lineName: String) {
                            runOnUiThread { openLineDetail(lineCode, lineName) }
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
                            ready = true
                        }
                    }
                    loadDataWithBaseURL("file:///android_asset/leaflet/", globalMapHtml(), "text/html", "UTF-8", null)
                }
            },
            onRelease = {
                webRef.get()?.destroy()
                webRef.set(null)
                webViewRef = null
            },
        )

        // 数据：全量站点按 lineCode 分组 → 折线（等 WebView 就绪后推一次）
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
                    AppLogger.log("GlobalMap", "data load error: ${e.message}")
                    JSONObject().put("lines", JSONArray())
                }
            }
            var waited = 0
            while (!ready && waited < 40) {
                delay(250)
                waited++
            }
            if (ready) {
                AppLogger.log("GlobalMapJS", "push data: lines=${dataJson.optJSONArray("lines")?.length() ?: 0}")
                webRef.get()?.evaluateJavascript(
                    "window.__pushGlobalData && window.__pushGlobalData($dataJson)",
                    null
                )
                pushed = true
            }
        }
    }

    private fun openLineDetail(lineId: String, lineName: String) {
        val fav = FavoritesManager.getFavorites().find { it.lineId == lineId }
        val stream = (fav?.defaultStream ?: 0).coerceIn(0, 1)
        startActivity(
            Intent(this, LineDetailActivity::class.java).apply {
                putExtra("lineId", lineId)
                putExtra("lineName", lineName)
                putExtra("stream", stream.toString())
                putExtra("siteId", "")
            }
        )
    }

    override fun onResume() {
        super.onResume()
        webViewRef?.onResume()
    }

    override fun onPause() {
        webViewRef?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        webViewRef?.destroy()
        webViewRef = null
        super.onDestroy()
    }

    // ==================== 地图 HTML（原 GlobalMapTab，逻辑不变） ====================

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
        // 可见线（细）+ 透明命中层（粗 22px，手机上才好点中）
        var pl = L.polyline(pts, { color: color, weight: 3, opacity: 0.8, interactive: false });
        pl.addTo(layer);
        var hit = L.polyline(pts, { color: color, weight: 22, opacity: 0 });
        hit.addTo(layer);
        hit.on('click', function() { AndroidBridge.onLineClicked(l.lineCode, l.lineName); });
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
}
