package com.liyang.bus.api

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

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

    /** App 启动时注入（BusApp.onCreate），供索引落盘缓存定位 filesDir */
    @Volatile private var appFilesDir: File? = null
    fun init(context: android.content.Context) {
        appFilesDir = context.applicationContext.filesDir
    }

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

    /** 调试：全量站点表按站名客户端过滤（站点模拟选择器用，最多 30 条） */
    internal suspend fun searchStations(query: String): List<StationRow> {
        if (query.isBlank()) return emptyList()
        val all = allStations()
        val q = query.trim()
        return all.filter { it.name.contains(q) }.take(30)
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

    /** 当天全部班次时刻表（getLinePlanAll：服务端不按当前时间过滤，需调用方自行筛"晚于现在"的） */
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

    // ========== v2.1 新增 ==========

    /** 站点页数据：该站所有途经线路 + 每条线实时车辆（toLineSearch） */
    data class StationLine(
        val lineId: String, val lineName: String,
        val lineStart: String, val lineEnd: String,
        val firstTime: String, val lastTime: String,
        val nextBusText: String,   // "距X站" / "N辆车运行" / ""
        val isFav: Boolean
    )

    data class StationGroup(
        val stationName: String,
        val distanceM: Int?,
        val lines: List<StationLine>
    )

    /**
     * 站名 → 该站全部线路 + 实时。
     * 数据源：本地换乘索引（toRoute × toLineDetails4Detail2New，7 天缓存）。
     * 原 toLineSearch 的 key 参数已被服务端弃用（返回固定 5 个站），
     * searchStationAll 空 key 也只剩 109 站子集，均不可用。
     */
    suspend fun getStationGroups(stationName: String): List<StationGroup> {
        if (stationName.isBlank()) return emptyList()
        val seqs = loadTransferIndex()
        val rows = lineRows()
        val rowById = rows.associateBy { it.lineId }
        // 收集途经该站的所有线路（同一线路去重，保留首个命中方向）
        val seen = LinkedHashSet<String>()
        val hits = mutableListOf<Triple<String, String, Int>>() // lineId, dir, 站序(0-based)
        for (s in seqs) {
            val i = s.stations.indexOf(stationName)
            if (i >= 0 && seen.add(s.lineId)) hits.add(Triple(s.lineId, s.dir, i))
        }
        if (hits.isEmpty()) return emptyList()
        val lines = withContext(Dispatchers.IO) {
            hits.map { (lineId, dir, idx) ->
                async {
                    val seq = seqs.first { it.lineId == lineId && it.dir == dir }
                    val row = rowById[lineId]
                    val text = try {
                        val nb = getNearestBus(lineId, (idx + 1).toString(), dir)
                        when {
                            nb == null || nb.stationsAway <= 0 -> ""
                            else -> "距${nb.stationsAway}站"
                        }
                    } catch (_: Exception) {
                        ""
                    }
                    StationLine(
                        lineId = lineId,
                        lineName = row?.lineName ?: (lineId + "路"),
                        lineStart = seq.stations.first(),
                        lineEnd = seq.stations.last(),
                        firstTime = row?.firstTime ?: "",
                        lastTime = row?.lastTime ?: "",
                        nextBusText = text,
                        isFav = try {
                            com.liyang.bus.FavoritesManager.isFavoriteAny(lineId)
                        } catch (_: Exception) {
                            false
                        }
                    )
                }
            }.awaitAll()
        }
        return listOf(StationGroup(stationName = stationName, distanceM = null, lines = lines))
    }

    /** busMessage: {车号:{surplusStationNum..}} → 最近一辆"距N站"，无车则"N辆车运行" */
    private fun parseBusMessage(bm: JSONObject?): String {
        if (bm == null || bm.length() == 0) return ""
        var minStops = Int.MAX_VALUE
        var vehicles = 0
        bm.keys().asSequence().forEach { k ->
            val o = bm.optJSONObject(k) ?: return@forEach
            vehicles++
            val s = o.optInt("surplusStationNum", -1)
            if (s >= 0) minStops = minOf(minStops, s)
        }
        return when {
            minStops < Int.MAX_VALUE -> "下一班 距${minStops}站"
            vehicles > 0 -> "${vehicles}辆车运行中"
            else -> ""
        }
    }

    /**
     * 全天时刻表（toLineDetails4Detail2New 的 linePipePlansToday / Back）。
     * 与 getBusTimeList（剩余班次）不同：这是当天全部班次，夜里也有数据。
     * upDown "0" 去程 / "1" 回程。
     */
    suspend fun getFullTimetable(lineId: String, upDown: String): List<BusTimeEntry> {
        val json = post("/lineBus/toLineDetails4Detail2New", mapOf(
            "lineId" to lineId,
            "userNo" to "anonymous",
            "lat" to CITY_LAT,
            "lng" to CITY_LNG,
            "stationName" to "",
            "upOrDownStr" to upDown
        ))
        val arr = if (upDown == "1") json.optJSONArray("linePipePlansTodayBack")
            else json.optJSONArray("linePipePlansToday")
            ?: json.optJSONArray("linePipePlansToday")
            ?: return emptyList()
        val list = mutableListOf<BusTimeEntry>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optString("planArriveTime", "")
            if (t.isBlank()) continue
            // 服务端会把每个班次重复返回两次（前后两大块，id 相同），按 id 去重只留第一块
            val key = o.optString("id", "").ifBlank { "t:$t" }
            if (seen.add(key)) list.add(BusTimeEntry(siteId = "", siteName = "", busTime = t))
        }
        return list
    }

    /** 公告（溧阳行服务大厅同一接口）：title + HTML 内容 + 日期 */
    data class Notice(
        val id: String, val title: String, val createTime: String,
        val content: String, val imagePath: String, val readCount: Int
    )

    /** 通知列表（noticeType=4 线路调整通知，服务端固定返回最新 5 条），按时间倒序 */
    suspend fun getNoticeList(pageNum: Int = 1, pageSize: Int = 5): List<Notice> {
        val json = post("/notice/getNoticeListPage", mapOf(
            "pageNum" to pageNum.toString(),
            "pageSize" to pageSize.toString(),
            "noticeType" to "4"
        ))
        val data = json.optJSONObject("data") ?: return emptyList()
        val arr = data.optJSONArray("records") ?: data.optJSONArray("list") ?: return emptyList()
        val list = mutableListOf<Notice>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optInt("isPublish", 0) != 1) continue
            list.add(
                Notice(
                    id = o.optString("id", ""),
                    title = o.optString("title", "").ifEmpty {
                        o.optString("noticeContent", "").substringAfterLast("</p>").trim()
                            .takeIf { it.isNotBlank() } ?: "公告"
                    },
                    createTime = o.optString("createTime", ""),
                    content = o.optString("noticeContent", ""),
                    imagePath = o.optString("imagePath", ""),
                    readCount = o.optInt("readCount", 0)
                )
            )
        }
        return list
    }

    /** 站点名候选（客户端联想：全量站点表 + 本地换乘索引站名，prefix 包含匹配） */
    suspend fun stationNameCandidates(prefix: String): List<String> {
        val names = LinkedHashSet<String>()
        try {
            allStations().map { it.name }.filter { it.isNotEmpty() }.forEach { names.add(it) }
        } catch (_: Exception) {
        }
        // searchStationAll 空 key 现只返回子集；换乘索引已在内存时补全（不触发构建，联想不能等 350 个请求）
        transferIndex?.let { idx ->
            if (System.currentTimeMillis() - transferIndexAt < TRANSFER_INDEX_TTL_MS) {
                idx.flatMap { it.stations }.filter { it.isNotEmpty() }.forEach { names.add(it) }
            }
        }
        val all = names.toList()
        return if (prefix.isBlank()) {
            all.sorted().take(8)
        } else {
            all.filter { it.contains(prefix) }.sorted().take(8)
        }
    }

    // ========== 换乘路线规划（客户端计算，#6） ==========
    // 溧阳行 searchTransit 已 404 下线，改用本地全量线路索引自行计算：
    // toRoute 拿全部线路 → toLineDetails4Detail2New 逐线拿双向站点序 → 缓存 7 天。

    data class TransferLeg(
        val lineId: String, val lineName: String,
        val fromStation: String, val toStation: String,
        val stops: Int
    )

    data class TransferRoute(
        val legs: List<TransferLeg>,
        val totalStops: Int,
        val transferStation: String?,   // null = 直达
        val estMinutes: Int = 0,        // 预估耗时（站数×3 + 5/10/15，同旧版口径）
        val transferStations: List<String> = emptyList()
    )

    private data class LineDirSeq(
        val lineId: String, val lineName: String, val dir: String,
        val stations: List<String>   // 按 orderNo 升序的站名
    )

    private const val TRANSFER_INDEX_TTL_MS = 7L * 24 * 3600 * 1000

    @Volatile private var transferIndex: List<LineDirSeq>? = null
    @Volatile private var transferIndexAt: Long = 0

    /** 读取（或重建）换乘索引。默认落盘 7 天（filesDir/transfer_index.json）。 */
    private suspend fun loadTransferIndex(cacheFile: File? = appFilesDir?.let { File(it, "transfer_index.json") }): List<LineDirSeq> {
        transferIndex?.let {
            if (System.currentTimeMillis() - transferIndexAt < TRANSFER_INDEX_TTL_MS) return it
        }
        // 1) 磁盘缓存
        if (cacheFile != null && cacheFile.exists()) {
            try {
                val json = org.json.JSONObject(cacheFile.readText())
                val builtAt = json.optLong("builtAt", 0)
                if (System.currentTimeMillis() - builtAt < TRANSFER_INDEX_TTL_MS) {
                    val arr = json.optJSONArray("seqs")
                    val list = mutableListOf<LineDirSeq>()
                    for (i in 0 until (arr?.length() ?: 0)) {
                        val o = arr.optJSONObject(i) ?: continue
                        val st = o.optJSONArray("stations") ?: continue
                        val names = (0 until st.length()).map { st.optString(it, "") }.filter { it.isNotEmpty() }
                        list.add(LineDirSeq(
                            lineId = o.optString("lineId"),
                            lineName = o.optString("lineName"),
                            dir = o.optString("dir"),
                            stations = names
                        ))
                    }
                    if (list.isNotEmpty()) {
                        transferIndex = list
                        transferIndexAt = System.currentTimeMillis()
                        return list
                    }
                }
            } catch (_: Exception) {
            }
        }
        // 2) 重建：全部线路 × 双向站点序（并发 10）
        val rows = lineRows()
        val list = withContext(Dispatchers.IO) {
            val out = java.util.Collections.synchronizedList(mutableListOf<LineDirSeq>())
            rows.chunked(10).forEach { chunk ->
                chunk.map { row ->
                    async {
                        for (dir in listOf("0", "1")) {
                            try {
                                val stationName = if (dir == "1") row.firstLs.ifEmpty { row.first } else row.first
                                val json = post("/lineBus/toLineDetails4Detail2New", mapOf(
                                    "lineId" to row.lineId,
                                    "userNo" to "anonymous",
                                    "lat" to CITY_LAT,
                                    "lng" to CITY_LNG,
                                    "stationName" to stationName,
                                    "upOrDownStr" to dir
                                ))
                                val arr = json.optJSONArray("lineStationBeans") ?: continue
                                val names = (0 until arr.length())
                                    .mapNotNull { i ->
                                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                                        (o.optInt("orderNo", i + 1) to o.optString("name", "")).takeIf { it.second.isNotEmpty() }
                                    }
                                    .sortedBy { it.first }
                                    .map { it.second }
                                if (names.size >= 2) {
                                    out.add(LineDirSeq(row.lineId, row.lineName, dir, names))
                                }
                            } catch (_: Exception) {
                                // 单方向失败跳过
                            }
                        }
                    }
                }.awaitAll()
            }
            out
        }
        transferIndex = list
        transferIndexAt = System.currentTimeMillis()
        // 3) 落盘
        if (cacheFile != null) {
            try {
                val obj = org.json.JSONObject()
                obj.put("builtAt", System.currentTimeMillis())
                val a = org.json.JSONArray()
                list.forEach { s ->
                    val o = org.json.JSONObject()
                    o.put("lineId", s.lineId)
                    o.put("lineName", s.lineName)
                    o.put("dir", s.dir)
                    val st = org.json.JSONArray()
                    s.stations.forEach { st.put(it) }
                    o.put("stations", st)
                    a.put(o)
                }
                obj.put("seqs", a)
                cacheFile.writeText(obj.toString())
            } catch (_: Exception) {
            }
        }
        return list
    }

    /**
     * 换乘规划：
     * 直达 = 同线路同方向同时包含起终点（起点序 < 终点序）；
     * 一次换乘 = 线路 A 含起点、线路 B 含终点，且 A 上起点之后的站 ∩ B 上终点之前的站 非空。
     */
    suspend fun planTransfer(from: String, to: String, cacheFile: File? = null): List<TransferRoute> {
        if (from.isBlank() || to.isBlank() || from == to) return emptyList()
        val seqs = loadTransferIndex(cacheFile)
        if (seqs.isEmpty()) return emptyList()

        val routes = mutableListOf<TransferRoute>()

        // 每个 seq 中起点/终点的序号
        data class Hit(val seq: LineDirSeq, val idx: Int)
        val fromHits = mutableListOf<Hit>()
        val toHits = mutableListOf<Hit>()
        for (s in seqs) {
            val fi = s.stations.indexOf(from)
            if (fi >= 0) fromHits.add(Hit(s, fi))
            val ti = s.stations.indexOf(to)
            if (ti >= 0) toHits.add(Hit(s, ti))
        }

        // 直达
        for (fh in fromHits) {
            val th = toHits.firstOrNull { it.seq === fh.seq && it.idx > fh.idx } ?: continue
            val stops = th.idx - fh.idx
            routes.add(TransferRoute(
                legs = listOf(TransferLeg(
                    lineId = fh.seq.lineId, lineName = fh.seq.lineName,
                    fromStation = from, toStation = to, stops = stops
                )),
                totalStops = stops,
                transferStation = null,
                estMinutes = stops * 3 + 5
            ))
        }

        // 一次换乘：A（含起点）× B（含终点），A≠B，换乘站 T：T 在 A 的起点之后、B 的终点之前
        for (fh in fromHits) {
            val listA = fh.seq.stations
            val aAfter = listA.subList(fh.idx + 1, listA.size)
            if (aAfter.isEmpty()) continue
            val aSet = aAfter.toHashSet()
            for (th in toHits) {
                if (th.seq === fh.seq) continue
                // B 上终点之前各站 → name → idx（取首次出现）
                val bBefore = HashMap<String, Int>()
                for (i in 0 until th.idx) {
                    bBefore.putIfAbsent(th.seq.stations[i], i)
                }
                var bestT: String? = null
                var bestAi = 0
                var bestBi = 0
                var bestCost = Int.MAX_VALUE
                for (i in fh.idx + 1 until listA.size) {
                    val t = listA[i]
                    val bi = bBefore[t] ?: continue
                    val cost = (i - fh.idx) + (th.idx - bi)
                    if (cost < bestCost) {
                        bestCost = cost
                        bestT = t
                        bestAi = i
                        bestBi = bi
                    }
                }
                if (bestT != null) {
                    routes.add(TransferRoute(
                        legs = listOf(
                            TransferLeg(
                                lineId = fh.seq.lineId, lineName = fh.seq.lineName,
                                fromStation = from, toStation = bestT, stops = bestAi - fh.idx
                            ),
                            TransferLeg(
                                lineId = th.seq.lineId, lineName = th.seq.lineName,
                                fromStation = bestT, toStation = to, stops = th.idx - bestBi
                            )
                        ),
                        totalStops = bestCost,
                        transferStation = bestT,
                        estMinutes = bestCost * 3 + 10
                    ))
                }
            }
        }

        // 两次换乘兜底（同旧版 1.9.1：仅当直达/一次换乘无结果时计算）
        // A(含起点) → T1 换 M → T2 换 B(含终点)，全程同方向
        if (routes.isEmpty() && fromHits.isNotEmpty() && toHits.isNotEmpty()) {
            // 站名 → 该站所在的 (seq, 序号) 列表
            val stationMap = HashMap<String, MutableList<Pair<LineDirSeq, Int>>>()
            for (s in seqs) {
                for ((i, n) in s.stations.withIndex()) {
                    stationMap.getOrPut(n) { mutableListOf() }.add(s to i)
                }
            }
            // 每条终点线路：终点之前 站名 → 序号
            val toBeforeMaps = toHits.map { th ->
                val m2 = HashMap<String, Int>()
                for (i in 0 until th.idx) m2.putIfAbsent(th.seq.stations[i], i)
                th to m2
            }
            val seen = HashSet<String>()
            for (fh in fromHits) {
                val listA = fh.seq.stations
                for (i1 in fh.idx + 1 until listA.size) {
                    val t1 = listA[i1]
                    val midSeqs = stationMap[t1]?.filter { it.first !== fh.seq } ?: continue
                    for ((m, mi) in midSeqs) {
                        val listM = m.stations
                        for (i2 in mi + 1 until listM.size) {
                            val t2 = listM[i2]
                            if (t2 == from || t2 == to) continue
                            for ((th, bBefore) in toBeforeMaps) {
                                if (th.seq === m || th.seq === fh.seq) continue
                                val bi = bBefore[t2] ?: continue
                                val cost = (i1 - fh.idx) + (i2 - mi) + (th.idx - bi)
                                val key = "${fh.seq.lineId}|$t1|${m.lineId}|$t2|${th.seq.lineId}"
                                if (!seen.add(key)) continue
                                routes.add(TransferRoute(
                                    legs = listOf(
                                        TransferLeg(
                                            lineId = fh.seq.lineId, lineName = fh.seq.lineName,
                                            fromStation = from, toStation = t1, stops = i1 - fh.idx
                                        ),
                                        TransferLeg(
                                            lineId = m.lineId, lineName = m.lineName,
                                            fromStation = t1, toStation = t2, stops = i2 - mi
                                        ),
                                        TransferLeg(
                                            lineId = th.seq.lineId, lineName = th.seq.lineName,
                                            fromStation = t2, toStation = to, stops = th.idx - bi
                                        )
                                    ),
                                    totalStops = cost,
                                    transferStation = t1,
                                    estMinutes = cost * 3 + 15,
                                    transferStations = listOf(t1, t2)
                                ))
                            }
                        }
                    }
                }
            }
        }
        return routes.sortedBy { it.totalStops }.take(20)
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
