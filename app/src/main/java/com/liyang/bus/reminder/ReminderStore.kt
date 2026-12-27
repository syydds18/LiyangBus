package com.liyang.bus.reminder

import android.content.Context
import com.liyang.bus.util.AppLogger
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一条到站提醒 = 一路车 + 一个方向 + 一个目标站 + 模式 + 提前量。
 * [id] 全局唯一，同时作为该条目通知栏通知的 ID 基址（多路提醒互不顶掉）。
 */
data class ReminderEntry(
    val id: Long,
    val lineId: String,
    val lineName: String,
    val stream: String,          // "0" 去程 / "1" 回程
    val siteId: String,
    val siteName: String,
    val mode: Int,               // NotificationHelper.MODE_WAIT / MODE_RIDE
    val threshold: Int,          // 提前 N 站提醒
) {
    val directionLabel: String get() = if (stream == "1") "回程" else "去程"
}

/**
 * 多路到站提醒的持久化存储（reminder_prefs / entries_v2，JSON 数组）。
 * 同一 lineId+stream 只保留一条：重复设置 = 更新该条（目标站/模式/提前量），条目 id 不变。
 */
object ReminderStore {

    private const val PREFS = "reminder_prefs"
    private const val KEY_ENTRIES = "entries_v2"

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(ctx: Context): List<ReminderEntry> {
        val raw = prefs(ctx).getString(KEY_ENTRIES, "").orEmpty()
        if (raw.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i -> parse(arr.optJSONObject(i) ?: JSONObject()) }
                .filterNotNull()
        } catch (e: Exception) {
            AppLogger.log("Reminder", "entries 解析失败: ${e.message}")
            emptyList()
        }
    }

    fun byLine(ctx: Context, lineId: String, stream: String): ReminderEntry? =
        all(ctx).firstOrNull { it.lineId == lineId && it.stream == stream }

    /** 新增或更新（同 lineId+stream 覆盖，id 保持不变），返回写入后的列表 */
    fun upsert(ctx: Context, entry: ReminderEntry): List<ReminderEntry> {
        val list = all(ctx).filter { it.lineId != entry.lineId || it.stream != entry.stream }.toMutableList()
        list.add(entry)
        save(ctx, list)
        return list
    }

    fun remove(ctx: Context, id: Long): List<ReminderEntry> {
        val list = all(ctx).filter { it.id != id }
        save(ctx, list)
        return list
    }

    private fun save(ctx: Context, list: List<ReminderEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("lineId", e.lineId)
                put("lineName", e.lineName)
                put("stream", e.stream)
                put("siteId", e.siteId)
                put("siteName", e.siteName)
                put("mode", e.mode)
                put("threshold", e.threshold)
            })
        }
        prefs(ctx).edit().putString(KEY_ENTRIES, arr.toString()).apply()
        AppLogger.log("Reminder", "save: ${list.size} 条 = " + list.joinToString("、") { it.lineName + it.directionLabel })
    }

    private fun parse(o: JSONObject): ReminderEntry? = try {
        ReminderEntry(
            id = o.optLong("id"),
            lineId = o.optString("lineId"),
            lineName = o.optString("lineName"),
            stream = if (o.optString("stream") == "1") "1" else "0",
            siteId = o.optString("siteId"),
            siteName = o.optString("siteName"),
            mode = if (o.optInt("mode") == 1) 1 else 0,
            threshold = o.optInt("threshold", 1).coerceIn(1, 5),
        ).takeIf { it.lineId.isNotEmpty() && it.siteId.isNotEmpty() }
    } catch (e: Exception) {
        null
    }
}
