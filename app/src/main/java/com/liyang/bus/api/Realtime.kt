package com.liyang.bus.api

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * GPS 车辆位置（来自 WebSocket gps 帧的 busPosition，或 HTTP details 快照）
 */
data class GpsPos(
    val buscode: String,
    val lat: Double,
    val lng: Double,
    val stationOrder: Int,
    val surplusStationNum: Int,
    val surplusDistance: Double,
    val loadrate: Int,
    val personNum: Int,
    /** 完整车牌号（接口 vehicleId/vehicleCode 字段，如"苏D09512"）；空时回退用 buscode */
    val vehicleId: String = ""
)

/** 线路站点（来自 toLineDetails4Detail2New 的 lineStationBeans） */
data class RealtimeStation(
    val siteId: String, val name: String,
    val lat: Double, val lng: Double, val orderNo: Int
)

/**
 * 单条线路+方向的实时会话：HTTP details 拿 userNo 和初始快照，
 * WebSocket 订阅 "dir-lineId-stationSeq-dir" 推流。
 * 协议逆向自溧阳行小程序（app-service.js line 组件）：
 *  - wss://www.ly-xing.com/lygjcx/websocket/{userNo}
 *  - 订阅串: "0-9906-1-0" / "1-9906-1-1"（方向-线路-站点序号-方向）
 *  - 服务端消息: "success"(订阅成功) / "ping" / "pong" / gps帧JSON
 *  - 客户端每 40s 发文本 "ping"，55s 无帧则断开重连
 */
class RealtimeSession(
    val lineId: String,
    val upDown: String,
    private val scope: CoroutineScope,
    private val client: OkHttpClient,
    private val key: String
) {
    @Volatile var userNo: String = ""
    @Volatile var closed: Boolean = false
    @Volatile var positions: List<GpsPos> = emptyList()
    @Volatile var noArraive: JSONArray? = null
    @Volatile var nextBusTime: String = ""
    @Volatile var stationSeq: String = "1"
    @Volatile var stations: List<RealtimeStation> = emptyList()
    @Volatile var lastFrameMs: Long = System.currentTimeMillis()
    @Volatile var subChangedMs: Long = 0
    @Volatile var lastUseMs: Long = System.currentTimeMillis()
    val firstFrame = CompletableDeferred<Unit>()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var pingJob: Job? = null
    @Volatile private var dropCount: Int = 0
    @Volatile private var connecting: Boolean = false

    val subMsg: String
        get() = "${if (upDown == "1") 1 else 0}-$lineId-$stationSeq-${if (upDown == "1") 1 else 0}"

    /** 切换订阅的站点（小程序切站时 sendSocketMessage 新订阅串） */
    fun requestStation(seq: String) {
        if (seq.isBlank() || seq == stationSeq) return
        stationSeq = seq
        subChangedMs = System.currentTimeMillis()
        ws?.send(subMsg)
    }

    fun touch() { lastUseMs = System.currentTimeMillis() }

    /** details 响应 / gps 帧共用的快照解析 */
    @Synchronized
    fun applyBusPosition(bp: JSONObject) {
        val list = mutableListOf<GpsPos>()
        val it = bp.keys()
        while (it.hasNext()) {
            val code = it.next()
            val o = bp.optJSONObject(code) ?: continue
            list.add(
                GpsPos(
                    buscode = code,
                    lat = o.optDouble("lat", 0.0),
                    lng = o.optDouble("lng", 0.0),
                    stationOrder = o.optInt("stationOrder", 0),
                    surplusStationNum = o.optInt("surplusStationNum", 0),
                    surplusDistance = o.optDouble("surplusDistance", 0.0),
                    loadrate = o.optInt("loadrate", 0),
                    personNum = o.optInt("personNum", 0),
                    // vehicleCode 才是完整车牌（如"苏D08121D"），vehicleId 是短编号（"8121D"），优先取 vehicleCode
                    vehicleId = o.optString("vehicleCode").ifEmpty { o.optString("vehicleId") }
                )
            )
        }
        positions = list
    }

    @Synchronized
    fun applyStationBeans(arr: JSONArray) {
        val list = mutableListOf<RealtimeStation>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val order = o.optInt("orderNo", i + 1)
            list.add(
                RealtimeStation(
                    siteId = o.optString("orderNo").ifEmpty { order.toString() },
                    name = o.optString("name"),
                    lat = o.optDouble("lat", 0.0),
                    lng = o.optDouble("lng", 0.0),
                    orderNo = order
                )
            )
        }
        if (list.isNotEmpty()) stations = list
    }

    fun handleFrame(frame: JSONObject) {
        if (!frame.optBoolean("success", false)) return
        lastFrameMs = System.currentTimeMillis()
        frame.optJSONObject("busPosition")?.let { applyBusPosition(it) }
        // noArraive 是帧内二次编码的 JSON 字符串："{}" / "[]" 表示空
        val na = frame.optString("noArraive", "")
        noArraive = if (na.isNotBlank() && na != "{}" && na != "[]") {
            runCatching { JSONArray(na) }.getOrNull()
        } else null
        nextBusTime = frame.optString("nextBusTime", "")
        if (!firstFrame.isCompleted) firstFrame.complete(Unit)
    }

    fun startWebSocket() {
        if (closed || connecting) return
        if (userNo.isEmpty()) return
        connecting = true
        val url = "wss://www.ly-xing.com/lygjcx/websocket/$userNo"
        val req = Request.Builder().url(url).build()
        val socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(w: WebSocket, response: Response) {
                dropCount = 0
                w.send(subMsg)
                startPingLoop(w)
            }

            override fun onMessage(w: WebSocket, text: String) {
                when (text) {
                    "success" -> { /* 订阅已接受，gps 帧随后到达 */ }
                    "ping", "pong" -> { lastFrameMs = System.currentTimeMillis() }
                    else -> runCatching { handleFrame(JSONObject(text)) }
                }
            }

            override fun onClosed(w: WebSocket, code: Int, reason: String) { onDrop() }
            override fun onFailure(w: WebSocket, t: Throwable, response: Response?) { onDrop() }
        })
        ws = socket
        // 连接超时保护：15s 内没 onOpen 就当掉线
        scope.launch {
            delay(15_000)
            if (!closed && ws === socket && !firstFrame.isCompleted && positions.isEmpty()) {
                connecting = false
                runCatching { socket.close(1000, "timeout") }
            }
        }
    }

    private fun onDrop() {
        val w = ws
        ws = null
        pingJob?.cancel(); pingJob = null
        if (closed) return
        connecting = false
        scope.launch {
            dropCount++
            val backoff = minOf(15_000L, 2_000L * (1L shl minOf(dropCount, 3)))
            delay(backoff)
            if (closed) return@launch
            // 连续掉线 2 次：userNo 可能失效，重新 details 拿新的
            if (dropCount >= 2) {
                dropCount = 0
                runCatching { Realtime.refreshUserNo(this@RealtimeSession) }
            }
            if (!closed && userNo.isNotEmpty()) startWebSocket()
        }
    }

    private fun startPingLoop(w: WebSocket) {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive && !closed) {
                delay(40_000)
                if (System.currentTimeMillis() - lastFrameMs > 55_000) {
                    runCatching { w.close(1000, "stale") }
                    break
                }
                runCatching { w.send("ping") }
            }
        }
    }

    fun shutdown() {
        closed = true
        pingJob?.cancel(); pingJob = null
        runCatching { ws?.close(1000, "idle") }
        ws = null
    }

    fun hasData(): Boolean = positions.isNotEmpty() || firstFrame.isCompleted

    /** 平均站间距（米），用于把"站数"换算成距离 */
    fun avgSpacing(): Double {
        val s = stations.sortedBy { it.orderNo }
        if (s.size < 2) return 400.0
        val ds = (1 until s.size).map {
            BusApi.haversine(s[it - 1].lat, s[it - 1].lng, s[it].lat, s[it].lng)
        }.filter { it in 50.0..3000.0 }
        return if (ds.isEmpty()) 400.0 else ds.average()
    }

    /** 车牌：服务端只给纯短车号（如 8121D / 08121D / 8121）时统一补"苏D"前缀展示（用户多次反馈车牌缺苏D） */
    private fun normalizePlate(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || t.startsWith("苏")) return t
        return if (t.matches(Regex("\\d{4,7}[A-Za-z]?"))) "苏D$t" else t
    }

    fun toBusPositions(): List<BusApi.BusPosition> = positions.map { p ->
        val st = stations.firstOrNull { it.orderNo == p.stationOrder }
            ?: stations.filter { it.orderNo > 0 && it.orderNo <= p.stationOrder }
                .maxByOrNull { it.orderNo }
        BusApi.BusPosition(
            carNo = normalizePlate(p.vehicleId.ifEmpty { p.buscode }),
            siteId = st?.siteId ?: p.stationOrder.toString(),
            siteName = st?.name ?: "",
            stream = upDown,
            status = if (p.loadrate >= 75) 2 else if (p.loadrate >= 40) 1 else 0,
            onlines = p.personNum
        )
    }

    /**
     * 朝向目标站的所有来车，由近及远（首页第 1、第 2 班车共用，第二辆不再漏）。
     * 返回 (距离米, 剩余站数, 车辆当前站序 orderNo，0=未知)。
     * 1) 优先 noArraive（服务端按订阅站算好的"未到达车辆"，结构未证实，防御性解析）
     * 2) 兜底：按运行方向从 positions 里找目标站后方的来车
     */
    fun incoming(siteId: String, upDown: String): List<Triple<Int, Int, Int>> {
        val target = siteId.toIntOrNull() ?: return emptyList()

        noArraive?.let { arr ->
            val candidates = mutableListOf<Pair<Int, Double>>() // (surplusStations, surplusMeters)
            fun consume(o: JSONObject?) {
                if (o == null) return
                val surplus = firstInt(o, "surplusStationNum", "surplusStations", "remainStationNum")
                if (surplus <= 0) return
                val meters = firstDouble(o, "surplusDistance", "distance")
                candidates.add(surplus to meters)
            }
            if (arr.length() > 0) {
                for (j in 0 until arr.length()) {
                    val item = arr.opt(j)
                    if (item is JSONObject) consume(item)
                }
            }
            if (candidates.isNotEmpty()) {
                return candidates.sortedBy { it.first }.map { (gap, meters) ->
                    Triple(if (meters > 0) meters.toInt() else (gap * avgSpacing()).toInt(), gap, 0)
                }
            }
        }

        // 兜底：按运行方向从后方找
        return positions.mapNotNull { p ->
            val gap = when (upDown) {
                "0" -> if (p.stationOrder in 1 until target) target - p.stationOrder else null
                else -> if (p.stationOrder > target) p.stationOrder - target else null
            } ?: return@mapNotNull null
            gap to p
        }.sortedBy { it.first }.map { (gap, p) ->
            Triple(if (p.surplusDistance > 0) p.surplusDistance.toInt() else (gap * avgSpacing()).toInt(), gap, p.stationOrder)
        }
    }

    /** 距目标站最近的一班来车 */
    fun nearest(siteId: String, upDown: String): BusApi.NearestBus? =
        incoming(siteId, upDown).firstOrNull()?.let { (d, gap, _) -> BusApi.NearestBus(d, gap) }

    private fun firstInt(o: JSONObject, vararg ks: String): Int {
        for (k in ks) { val v = o.optInt(k, -1); if (v > 0) return v }
        return -1
    }

    private fun firstDouble(o: JSONObject, vararg ks: String): Double {
        for (k in ks) { val v = o.optDouble(k, -1.0); if (v > 0) return v }
        return -1.0
    }
}

/**
 * 实时会话管理器：每 (lineId, direction) 一个会话，空闲 10 分钟自动断开。
 */
object Realtime {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessions = ConcurrentHashMap<String, RealtimeSession>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()
    @Volatile private var reaperStarted = false

    /** 获取（必要时创建并预热）会话；最多等 8 秒让位置数据就绪 */
    suspend fun session(lineId: String, upDown: String): RealtimeSession {
        val key = "$lineId|$upDown"
        var s = sessions[key]
        if (s != null && s.closed) { sessions.remove(key); s = null }
        if (s == null) {
            val fresh = RealtimeSession(lineId, upDown, scope, client, key)
            val prev = sessions.putIfAbsent(key, fresh)
            if (prev == null) {
                ensureReaper()
                scope.launch { startSession(fresh) } // 后台 details + WS，不阻塞调用方
                s = fresh
            } else {
                s = prev
            }
        }
        s.touch()
        // 等位置数据（details 快照或首帧），最多 8s
        val deadline = System.currentTimeMillis() + 8_000
        while (!s.hasData() && System.currentTimeMillis() < deadline) {
            delay(200)
        }
        return s
    }

    /** details 调用：拿 userNo + 初始车辆快照 + 站点列表 */
    private suspend fun startSession(s: RealtimeSession) {
        try {
            refreshUserNo(s)
        } catch (e: Exception) {
            com.liyang.bus.util.AppLogger.log("Realtime", "details failed for ${s.lineId}/${s.upDown}: ${e.message}")
        }
        if (s.userNo.isNotEmpty()) s.startWebSocket()
    }

    /** 重新执行 details 拿新 userNo（userNo 会过期） */
    internal suspend fun refreshUserNo(s: RealtimeSession) {
        val stationName = BusApi.firstStopName(s.lineId, s.upDown)
        val json = BusApi.post("/lineBus/toLineDetails4Detail2New", mapOf(
            "lineId" to s.lineId,
            "userNo" to "anonymous",
            "lat" to BusApi.CITY_LAT,
            "lng" to BusApi.CITY_LNG,
            "stationName" to stationName,
            "upOrDownStr" to s.upDown
        ))
        val data = json  // 响应是扁平结构：userNo/lineStationBeans/busPosition 在顶层
        if (data != null) {
            val un = data.optString("userNo", "")
            if (un.isNotBlank()) s.userNo = un
            data.optJSONArray("lineStationBeans")?.let { s.applyStationBeans(it) }
            data.optJSONObject("busPosition")?.let { s.applyBusPosition(it) }
            s.nextBusTime = data.optString("nextBusTime", "")
            if (s.positions.isNotEmpty()) {
                if (!s.firstFrame.isCompleted) s.firstFrame.complete(Unit)
            }
        }
    }

    private fun ensureReaper() {
        if (reaperStarted) return
        reaperStarted = true
        scope.launch {
            while (isActive) {
                delay(120_000)
                val now = System.currentTimeMillis()
                for ((k, s) in sessions) {
                    if (now - s.lastUseMs > 600_000) {
                        s.shutdown()
                        sessions.remove(k)
                        com.liyang.bus.util.AppLogger.log("Realtime", "session $k idle-closed")
                    }
                }
            }
        }
    }
}
