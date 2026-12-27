package com.liyang.bus

import android.content.Context
import android.content.SharedPreferences
import com.liyang.bus.util.AppLogger
import org.json.JSONArray
import org.json.JSONObject

/**
 * 收藏 = 线路 + 方向（去程 0 / 回程 1，各存一条）。
 * 同一条线路两个方向可同时收藏；首页色块按各自收藏的方向定位算下一班/剩站/距离，
 * 避免"坐回程却按去程算"的反方向问题。
 *
 * 旧数据兼容：老收藏是线路级（defaultStream 仅作提示，可能为 -1），
 * 加载时 -1 视为"去程"(0) 保留收藏，不丢数据。
 */
data class FavLine(val lineId: String, val lineName: String, val defaultStream: Int = 0)

object FavoritesManager {

    private const val PREFS_NAME = "bus_favorites"
    private const val KEY_FAVORITES = "favorites"

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        AppLogger.log("Favorites", "FavoritesManager initialized, count=${getFavorites().size}")
    }

    /** 指定方向是否已收藏（详情页星标状态：按当前方向 tab 判断） */
    fun isFavorite(lineId: String, stream: Int): Boolean {
        return getFavorites().any { it.lineId == lineId && it.defaultStream == stream }
    }

    /** 任一方向是否已收藏（站点页/列表星标仅展示用，增删收藏走详情页） */
    fun isFavoriteAny(lineId: String): Boolean {
        return getFavorites().any { it.lineId == lineId }
    }

    /** 详情页按当前方向切换收藏。返回操作后是否已收藏 */
    fun toggleFavorite(lineId: String, lineName: String, stream: Int): Boolean {
        val favorites = getFavorites().toMutableList()
        val idx = favorites.indexOfFirst { it.lineId == lineId && it.defaultStream == stream }
        return if (idx >= 0) {
            favorites.removeAt(idx)
            saveFavorites(favorites)
            AppLogger.log("Favorites", "Removed: $lineId ($lineName) stream=$stream")
            false
        } else {
            favorites.add(FavLine(lineId, lineName, stream))
            saveFavorites(favorites)
            AppLogger.log("Favorites", "Added: $lineId ($lineName) stream=$stream")
            true
        }
    }

    fun getFavorites(): List<FavLine> {
        val str = prefs.getString(KEY_FAVORITES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(str)
            val list = mutableListOf<FavLine>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val ds = if (obj.has("defaultStream")) obj.getInt("defaultStream") else 0
                list.add(FavLine(
                    lineId = obj.getString("lineId"),
                    lineName = obj.getString("lineName"),
                    defaultStream = ds.coerceAtLeast(0)
                ))
            }
            // (线路,方向) 唯一：重复条目只留第一条
            list.distinctBy { "${it.lineId}:${it.defaultStream}" }
        } catch (e: Exception) {
            AppLogger.log("Favorites", "Parse error: ${e.message}")
            emptyList()
        }
    }

    private fun saveFavorites(favorites: List<FavLine>) {
        val arr = JSONArray()
        for (fav in favorites) {
            val obj = JSONObject()
            obj.put("lineId", fav.lineId)
            obj.put("lineName", fav.lineName)
            obj.put("defaultStream", fav.defaultStream)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_FAVORITES, arr.toString()).apply()
    }
}
