package com.liyang.bus.api

import android.util.LruCache
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 瓦片代理：高德瓦片不走 WebView 网络栈（Cronet/QUIC 在公司网/个别网络下会整体失败，
 * 导致地图全黑），改由 OkHttp 直连拉取、内存缓存，再以 base64 data URI 注入 Leaflet。
 *
 * 用法：JS 端自定义 TileLayer 的 createTile 回调 AndroidBridge.requestTile(z,x,y,id)，
 * Kotlin 端 [fetchBase64] 异步拉取后 evaluateJavascript("window.__setTile(id, dataUri)")。
 */
object MapTileProxy {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    /** 200 张 ≈ 5MB（15KB/张），覆盖整屏 + 周边 */
    private val cache = LruCache<String, String>(200)

    private val inflight = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun subdomain(x: Int, y: Int, z: Int): String = "webrd0${1 + Math.abs(x * 31 + y * 17 + z) % 4}"

    fun tileUrl(z: Int, x: Int, y: Int): String =
        "https://${subdomain(x, y, z)}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=$x&y=$y&z=$z"

    /** 同步拉取（在 IO 线程调用）→ base64；失败返回 null。去重：同一瓦片并发只拉一次。 */
    fun fetchBase64(z: Int, x: Int, y: Int): String? {
        val url = tileUrl(z, x, y)
        cache.get(url)?.let { return it }
        if (!inflight.add(url)) {
            // 另一个协程正在拉：短暂等待其结果
            var tries = 0
            while (inflight.contains(url) && tries++ < 60) Thread.sleep(50)
            cache.get(url)?.let { return it }
            return null
        }
        try {
            val bytes = client.newCall(Request.Builder().url(url).build())
                .execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.bytes() else null
                } ?: return null
            val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            cache.put(url, b64)
            return b64
        } catch (_: Exception) {
            return null
        } finally {
            inflight.remove(url)
        }
    }

    fun clear() = cache.evictAll()
}
