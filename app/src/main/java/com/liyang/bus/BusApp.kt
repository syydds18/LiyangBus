package com.liyang.bus

import android.app.Application
import com.liyang.bus.api.BusApi
import com.liyang.bus.util.AppLogger
import com.liyang.bus.util.NotificationHelper
import java.io.PrintWriter
import java.io.StringWriter

class BusApp : Application() {
    override fun onCreate() {
        super.onCreate()

        // Global crash handler
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            AppLogger.log("CRASH", sw.toString())
            defaultHandler?.uncaughtException(thread, throwable)
        }

        AppLogger.init(this)
        BusApi.init(this)
        FavoritesManager.init(this)
        NotificationHelper.init(this)
        // 保活自检：开关开着但进程被杀后重启 → 恢复保活服务
        KeepaliveService.sync(this)
        // 到站监听自检：有武装条目但进程被杀后重启 → 恢复监听服务
        com.liyang.bus.service.ArrivalMonitorService.sync(this)
    }
}
