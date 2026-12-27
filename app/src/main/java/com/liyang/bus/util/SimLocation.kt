package com.liyang.bus.util

import android.content.Context

/**
 * 调试用模拟定位（仅调试模式下由设置页开启）。
 * 开启后 LocationHelper.lastKnown 直接返回模拟坐标，
 * 首页「附近站点」与监听服务「车上提醒」绑定都会用模拟位置。
 * label 记录模拟来源：站点名 或「自定义坐标」。
 */
object SimLocation {

    private const val PREFS_NAME = "debug_location"
    private const val KEY_ENABLED = "sim_enabled"
    private const val KEY_LAT = "sim_lat"
    private const val KEY_LON = "sim_lon"
    private const val KEY_LABEL = "sim_label"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 模拟坐标（lat, lon），未设置时 null */
    fun get(context: Context): Pair<Double, Double>? {
        if (!isEnabled(context)) return null
        val p = prefs(context)
        if (!p.contains(KEY_LAT) || !p.contains(KEY_LON)) return null
        return p.getFloat(KEY_LAT, 0f).toDouble() to p.getFloat(KEY_LON, 0f).toDouble()
    }

    /** 设置模拟坐标（lat, lon 用 Float 存，精度足够定位场景） */
    fun set(context: Context, lat: Double, lon: Double, label: String) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, true)
            .putFloat(KEY_LAT, lat.toFloat())
            .putFloat(KEY_LON, lon.toFloat())
            .putString(KEY_LABEL, label)
            .apply()
    }

    fun label(context: Context): String =
        prefs(context).getString(KEY_LABEL, "") ?: ""

    fun coordsText(context: Context): String {
        val (lat, lon) = get(context) ?: return ""
        return String.format("%.4f, %.4f", lat, lon)
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
