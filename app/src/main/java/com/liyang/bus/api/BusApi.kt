package com.liyang.bus.api

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/**
 * 溧阳公交数据 API —— 新版后端 https://www.ly-xing.com/lygjcx
 * （溧阳行小程序同源接口，逆向自 app-service.js，2026-12-25 验证）
 *
 * 旧后端 www.ly-xing.com/taxi/json 代理（nanda）已下线（502），不可再用。
 * 公开方法签名与旧版一致，UI 无需改动：
 *   search / getNearby / getLinesByStation / getLineInfo /
 *   getLineStations / getBusStatus / getNearestBus / getBusTimeList
 *
 * 实时位置来自 Realtime（WebSocket 推流 + details HTTP 快照）。
 */
object BusApi {
    private const val BASE = "https://www.ly-xing.com/lygjcx"
    const val CITY_LAT = "31.5630"   // 溧阳市中心（details 接口的坐标提示参数）
    const val CITY_LNG = "119.4780"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    // ========== 线路/站点全量缓存 ==========

    internal data class LineRow(
        val lineId: String, val lineName: String,
        val first: String, val firstLs: String,
        val last: String, val lastLs: String,
        val firstTime: String, val firstTimeLs: String,
        val lastTime: String, val lastTimeLs: String
    )

    internal data class StationRow(
        val id: String, val name: String,
        val lat: Double, val lng: Double,
        val lineCode: String, val orderNo: String, val direction: String
    )

    @Volatile private var linesCache: List<LineRow>? = null
    @Volatile private var linesCacheAt: Long = 0
    @Volatile private var stationsCache: List<StationRow>? = null
    @Volatile private var stationsCacheAt: Long = 0
    private const val CACHE_TTL_MS = 3_600_000L // 1h

    /** toRoute：全部线路（~175 条），含起讫站和首末班时间 */
    internal suspend fun lineRows(): List<LineRow> {
        linesCache?.let {
            if (System.currentTimeMillis() - linesCacheAt < CACHE_TTL_MS) return it
        }
        // 不加锁：并发最多导致一次重复请求，结果相同
        val json = post("/route/toRoute", emptyMap())
        val arr = json.optJSONArray("routeList") ?: json.optJSONArray("data")
        val list = mutableListOf<LineRow>()
        arr?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val code = o.optString("lineCode", "")
                if (code.isEmpty()) continue
                list.add(
                    LineRow(
                        lineId = code,
                        lineName = o.optString("lineName", ""),
                        first = o.optString("firstFieldName", ""),
                        firstLs = o.optString("firstFieldNameLs", ""),
                        last = o.optString("lastFieldName", ""),
                        lastLs = o.optString("lastFieldNameLs", ""),
                        firstTime = o.optString("firstTime", ""),
                        firstTimeLs = o.optString("firstTimeLS", ""),
                        lastTime = o.optString("lastTime", ""),
                        lastTimeLs = o.optString("lastTimeLs", "")
                    )
                )
            }
        }
        if (list.isNotEmpty()) {
            linesCache = list
            linesCacheAt = System.currentTimeMillis()
        }
        return list
    }

    internal fun lineNameMap(): Map<String, String> =
        linesCache?.associate { it.lineId to it.lineName } ?: emptyMap()

    /** searchStationAll 空 key：全部站点（~2260 个，含经纬度和所属线路） */
    internal suspend fun allStations(): List<StationRow> {
        stationsCache?.let {
            if (System.currentTimeMillis() - stationsCacheAt < CACHE_TTL_MS) return it
        }
        // 不加锁：并发最多导致一次重复请求，结果相同
        val json = post("/lineSearch/searchStationAll", mapOf("key" to ""))
        val arr = json.optJSONObject("data")?.optJSONArray("lineStationBeans")
        val list = mutableListOf<StationRow>()
        arr?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                list.add(
                    StationRow(
                        id = o.optString("id", ""),
                        name = o.optString("name", ""),
                        lat = o.optDouble("lat", 0.0),
                        lng = o.optDouble("lng", 0.0),
                        lineCode = o.optString("lineCode", ""),
                        orderNo = o.optString("orderNo", ""),
                        direction = o.optString("direction", "0")
                    )
                )
            }
        }
        if (list.isNotEmpty()) {
            stationsCache = list
            stationsCacheAt = System.currentTimeMillis()
        }
        return list
    }

    /** details 需要的 stationName：方向 0 用首站，方向 1 用反方向首站 */
    internal suspend fun firstStopName(lineId: String, upDown: String): String {
        val row = lineRows().firstOrNull { it.lineId == lineId } ?: return ""
        return if (upDown == "1") row.firstLs.ifEmpty { row.first } else row.first
    }

    // ========== HTTP 基础 ==========

    /** POST form-urlencoded，返回解析后的 JSONObject（新版接口无双重编码，保留容错） */
    internal suspend fun post(path: String, params: Map<String, String>): JSONObject {
        val body = params.entries.joinToString("&") {
            "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}"
        }
        val request = Request.Builder()
            .url(BASE + path)
            .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        return suspendCoroutine { cont ->
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { cont.resumeWithException(e) }
                override fun onResponse(call: Call, resp: Response) {
                    val text = resp.body?.string() ?: "{}"
                    try {
                        cont.resume(parseJsonResponse(text))
                    } catch (e: Exception) {
                        cont.resumeWithException(Exception("API parse error: ${text.take(120)}"))
                    }
                }
            })
        }
    }

    // ========== 公开 API（签名与旧版一致） ==========

    /** 搜索线路/站点。keyword 数字按线路、文字按站名，服务端模糊匹配两者 */
    suspend fun search(keyword: String): List<StationResult> {
        if (keyword.isBlank()) return emptyList()
        val json = post("/lineSearch/searchLineOrStation", mapOf("key" to keyword))
        val data = json.optJSONObject("data") ?: return emptyList()
        val lineBeans = data.optJSONArray("lineBeans")
        val stBeans = data.optJSONArray("lineStationBeans")
        if (stBeans == null) return emptyList()

        // lineCode → lineName（优先用命中的线路，其次全局表）
        val global = lineNameMap()
        val nameByCode = HashMap<String, String>()
        lineBeans?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val code = o.optString("lineCode", "")
                val name = o.optString("lineName", "")
                if (code.isNotEmpty() && name.isNotEmpty()) nameByCode[code] = name
            }
        }

        val list = mutableListOf<StationResult>()
        for (i in 0 until stBeans.length()) {
            val o = stBeans.optJSONObject(i) ?: continue
            val code = o.optString("lineCode", "")
            val name = o.optString("name", "")
            if (name.isEmpty()) continue
            val orderNo = o.optString("orderNo", "")
            list.add(
                StationResult(
                    siteId = o.optString("id", ""),
                    siteName = name,
                    lineId = code,
                    lineName = nameByCode[code] ?: global[code] ?: "",
                    lat = o.optDouble("lat", 0.0),
                    lon = o.optDouble("lng", 0.0),
                    distance = null,
                    siteType = if (orderNo == "1") "2" else "0" // 首站（枢纽）
                )
            )
        }
        // 只命中线路（无站点）时：展开前 5 条命中线路的站点列表
        if (list.isEmpty() && lineBeans != null) {
            val codes = LinkedHashSet<String>()
            for (i in 0 until lineBeans.length()) {
                val code = lineBeans.optJSONObject(i)?.optString("lineCode", "") ?: ""
                if (code.isNotEmpty()) codes.add(code)
                if (codes.size >= 5) break
            }
            for (code in codes) {
                try {
                    val lineName = nameByCode[code] ?: global[code] ?: ""
                    for (s in getLineStations(code)) {
                        if (s.stream != 0) continue // 去重：只保留去程方向的站
                        list.add(
                            StationResult(
                                siteId = s.siteId,
                                siteName = s.siteName,
                                lineId = code,
                                lineName = lineName,
                                lat = s.lat,
                                lon = s.lon,
                                distance = null,
                                siteType = if (s.orderNo == 1) "2" else "0"
                            )
                        )
                    }
                } catch (_: Exception) {
                    // 单条线路展开失败不阻塞其他
                }
            }
        }
        return list
    }

    /** 附近站点：拉全量站点表（~2260）客户端算距离，返回 2.5km 内最近 15 个 */
    suspend fun getNearby(lat: Double, lon: Double): List<StationResult> {
        val all = allStations()
        if (all.isEmpty()) throw Exception("站点数据加载失败")
        val scored = all
            .filter { it.lat > 0 && it.lng > 0 }
            .map { it to haversine(lat, lon, it.lat, it.lng) }
            .filter { it.second <= 2500.0 }
            .sortedBy { it.second }
            .take(15)
        // 同名站点（不同方向/线路）合并，保留最近的
        val seen = LinkedHashSet<String>()
        return scored.filter { seen.add(it.first.name) }.map { (s, d) ->
            StationResult(
                siteId = s.name, // 聚合键：同一物理站合并成一张卡片
                siteName = s.name,
                lineId = "",
                lineName = "",
                lat = s.lat,
                lon = s.lng,
                distance = d.toInt()
            )
        }
    }

    /** 途经某站点的线路 */
    suspend fun getLinesByStation(siteName: String, siteId: String): List<LineResult> {
        if (siteName.isBlank()) return emptyList()
        val json = post("/lineSearch/searchStationAll", mapOf("key" to siteName))
        val arr = json.optJSONObject("data")?.optJSONArray("lineStationBeans")
            ?: return emptyList()
        val global = lineRows().associate { it.lineId to it.lineName }
        val exact = LinkedHashSet<String>()
        val any = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = o.optString("lineCode", "")
            if (code.isEmpty()) continue
            any.add(code)
            if (o.optString("name") == siteName) exact.add(code)
        }
        val codes = if (exact.isNotEmpty()) exact else any
        return codes.mapNotNull { code ->
            val name = global[code] ?: return@mapNotNull null
            LineResult(lineId = code, lineName = name, siteId = siteId, distance = null)
        }
    }

    /** 线路信息（起讫站 + 双向首末班） */
    suspend fun getLineInfo(lineId: String): LineInfo {
        if (lineId.isEmpty()) throw Exception("线路ID无效")
        val rows = lineRows()
        val row = rows.firstOrNull { it.lineId == lineId }
            ?: rows.firstOrNull { it.lineName == lineId }
            ?: throw Exception("线路不存在: $lineId")
        return LineInfo(
            lineId = row.lineId,
            lineName = row.lineName,
            startSiteName = row.first,
            endSiteName = row.last,
            startSiteName1 = row.firstLs,
            endSiteName1 = row.lastLs,
            firstTime1 = row.firstTime,
            lastTime1 = row.lastTime,
            firstTime2 = row.firstTimeLs,
            lastTime2 = row.lastTimeLs,
            price = "",
            vehicleAmount = 0,
            typeId = "",
            interval = "",
            mileage = ""
        )
    }

    /** 线路站点（双向都返回，stream=0 去程 / 1 回程） */
    suspend fun getLineStations(lineId: String): List<LineStation> {
        val rows = lineRows()
        val row = rows.firstOrNull { it.lineId == lineId }
            ?: rows.firstOrNull { it.lineName == lineId }
            ?: throw Exception("线路不存在: $lineId")
        val out = mutableListOf<LineStation>()
        for (dir in listOf("0", "1")) {
            val stationName = if (dir == "1") row.firstLs.ifEmpty { row.first } else row.first
            try {
                val json = post("/lineBus/toLineDetails4Detail2New", mapOf(
                    "lineId" to row.lineId,
                    "userNo" to "anonymous",
                    "lat" to CITY_LAT,
                    "lng" to CITY_LNG,
                    "stationName" to stationName,
                    "upOrDownStr" to dir
                ))
                // 扁平响应：lineStationBeans 在顶层
                val arr = json.optJSONArray("lineStationBeans") ?: continue
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val order = o.optInt("orderNo", i + 1)
                    out.add(
                        LineStation(
                            siteId = o.optString("orderNo").ifEmpty { order.toString() },
                            siteName = o.optString("name"),
                            stream = dir.toInt(),
                            orderNo = order,
                            lat = o.optDouble("lat", 0.0),
                            lon = o.optDouble("lng", 0.0)
                        )
                    )
                }
            } catch (e: Exception) {
                // 单方向失败不阻塞另一方向
            }
        }
        if (out.isEmpty()) throw Exception("线路站点加载失败: $lineId")
        return out
    }

    /**
     * 线路车辆实时位置。stream 指定方向（默认 "0" 去程），
     * 数据来自 Realtime 的 WebSocket 推流缓存（含 details 快照兜底）。
     */
    suspend fun getBusStatus(lineId: String, stream: String = "0"): List<BusPosition> {
        val s = Realtime.session(lineId, stream)
        return s.toBusPositions()
    }

    /**
     * 距目标站最近的进站车。siteId = 站点序号（getLineStations 的 siteId），
     * stream = 方向。优先用服务端 noArraive，回退按位置推算。
     */
    suspend fun getNearestBus(lineId: String, siteId: String, stream: String): NearestBus? {
        val s = Realtime.session(lineId, stream)
        s.requestStation(siteId)
        // 等切换订阅后的新帧到达（最多 1.5s）
        if (s.subChangedMs > 0) {
            val deadline = System.currentTimeMillis() + 1500
            while (s.lastFrameMs < s.subChangedMs && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(200)
            }
        }
        return s.nearest(siteId, stream)
    }

    /** 剩余班次时刻表（getLinePlanAll：当天还没发走的班次） */
    suspend fun getBusTimeList(lineId: String, stream: String): List<BusTimeEntry> {
        val json = post("/lineBus/getLinePlanAll", mapOf(
            "lineId" to lineId,
            "upOrDown" to if (stream == "1") "1" else "0"
        ))
        val data = json  // 扁平响应：lineAllPipeBeans / lineAllPipeBeansBack 在顶层
        val arr = (if (stream == "1") data.optJSONArray("lineAllPipeBeansBack")
            else data.optJSONArray("lineAllPipeBeans"))
            ?: data.optJSONArray("lineAllPipeBeans")
            ?: return emptyList()
        val list = mutableListOf<BusTimeEntry>()
        for (i in 0 until arr.length()) {
            val t = arr.optString(i, "")
            if (t.isNotBlank()) list.add(BusTimeEntry(siteId = "", siteName = "", busTime = t))
        }
        return list
    }

    // ========== 工具 ==========

    /** Haversine 距离（米） */
    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    private fun parseJsonResponse(text: String): JSONObject {
        try { return JSONObject(text) } catch (_: Exception) {}
        // 容错：旧版双重编码（新版接口已不需要）
        val trimmed = text.trim()
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            val inner = trimmed.substring(1, trimmed.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\/", "/")
            return JSONObject(inner)
        }
        throw Exception("Unknown response format")
    }

    // ========== 数据类（与旧版一致，UI 依赖） ==========

    data class StationResult(
        val siteId: String, val siteName: String,
        val lineId: String, val lineName: String,
        val lat: Double, val lon: Double,
        val distance: Int? = null,
        val siteType: String = "",
        val boardId: String = "",
        val address: String = ""
    )

    data class LineResult(
        val lineId: String, val lineName: String,
        val siteId: String, val distance: Int? = null
    )

    data class LineInfo(
        val lineId: String, val lineName: String,
        val startSiteName: String, val endSiteName: String,
        val startSiteName1: String, val endSiteName1: String,
        val firstTime1: String, val lastTime1: String,
        val firstTime2: String, val lastTime2: String,
        val price: String, val vehicleAmount: Int,
        val typeId: String = "", val interval: String = "",
        val mileage: String = ""
    )

    data class LineStation(
        val siteId: String, val siteName: String,
        val stream: Int, val orderNo: Int,
        val lat: Double, val lon: Double
    )

    data class BusPosition(
        val carNo: String, val siteId: String, val siteName: String,
        val stream: String, val status: Int, val onlines: Int
    )

    data class NearestBus(val distance: Int, val stationsAway: Int)

    data class BusTimeEntry(
        val siteId: String, val siteName: String, val busTime: String,
        val carNo: String = ""
    )
}
