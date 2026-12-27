package com.liyang.bus.util

import android.content.Context
import android.location.Location
import android.location.LocationManager

/**
 * 一次性定位：GPS → 网络，取最后一个已知位置（不启动持续监听，省电量）。
 * 权限未授予 / 无缓存时返回 null，调用方自行决定兜底策略。
 */
object LocationHelper {

    fun lastKnown(context: Context): Location? = runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (lm.allProviders.contains(provider)) {
                lm.getLastKnownLocation(provider)?.let { return@runCatching it }
            }
        }
        null
    }.getOrNull()
}
