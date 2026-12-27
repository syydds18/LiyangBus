package com.liyang.bus.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import com.liyang.bus.R
import com.liyang.bus.util.NotificationHelper

class FloatingWindowService : Service() {

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var vibrator: Vibrator? = null

    companion object {
        private const val EXTRA_LINE_NAME = "line_name"
        private const val EXTRA_MESSAGE = "message"
        private const val EXTRA_STATION_INFO = "station_info"

        fun showFloatingWindow(
            context: Context,
            lineName: String,
            message: String,
            stationInfo: String
        ) {
            val intent = Intent(context, FloatingWindowService::class.java).apply {
                putExtra(EXTRA_LINE_NAME, lineName)
                putExtra(EXTRA_MESSAGE, message)
                putExtra(EXTRA_STATION_INFO, stationInfo)
            }
            context.startService(intent)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val lineName = intent?.getStringExtra(EXTRA_LINE_NAME) ?: "公交"
        val message = intent?.getStringExtra(EXTRA_MESSAGE) ?: "即将到站"
        val stationInfo = intent?.getStringExtra(EXTRA_STATION_INFO) ?: ""

        showFloatingWindow(lineName, message, stationInfo)
        vibrate()

        return START_NOT_STICKY
    }

    private fun showFloatingWindow(lineName: String, message: String, stationInfo: String) {
        if (floatingView != null) {
            removeFloatingWindow()
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }

        floatingView = LayoutInflater.from(this).inflate(R.layout.layout_floating_alert, null)

        // Update content
        floatingView?.apply {
            findViewById<TextView>(R.id.tvLineName).text = lineName
            findViewById<TextView>(R.id.tvMessage).text = message
            findViewById<TextView>(R.id.tvStationInfo).text = stationInfo

            findViewById<ImageButton>(R.id.btnClose).setOnClickListener {
                removeFloatingWindow()
                stopSelf()
            }

            findViewById<Button>(R.id.btnDismiss).setOnClickListener {
                removeFloatingWindow()
                stopSelf()
            }

            applyWindowTheme()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 100
        }

        try {
            windowManager?.addView(floatingView, params)
        } catch (e: Exception) {
            e.printStackTrace()
            stopSelf()
        }
    }

    private fun applyWindowTheme() {
        val v = floatingView ?: return
        // 悬浮窗是独立 WindowManager 窗口，不一定继承 App 的 -night 资源，
        // 这里按系统夜间模式显式套色（浅色=白底橙字，深色=深底浅橙字）
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val p = if (night) {
            WindowPalette(0xFF2A2A2A.toInt(), 0xFF404040.toInt(), 0xFFFF8533.toInt(),
                0xFFE8E8E8.toInt(), 0xFFFF8533.toInt(), 0xFF999999.toInt(),
                0xFFAAAAAA.toInt(), 0xFFFF8533.toInt(), 0xFF1A1A1A.toInt())
        } else {
            WindowPalette(0xFFFFFFFF.toInt(), 0xFFE0E0E0.toInt(), 0xFFFF6900.toInt(),
                0xFF1A1A1A.toInt(), 0xFFFF6900.toInt(), 0xFF999999.toInt(),
                0xFF666666.toInt(), 0xFFFF6B00.toInt(), 0xFFFFFFFF.toInt())
        }
        val density = resources.displayMetrics.density
        (v as? android.view.ViewGroup)?.getChildAt(0)?.background = GradientDrawable().apply {
            cornerRadius = 16f * density
            setColor(p.panelBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), p.border)
        }
        v.findViewById<TextView>(R.id.tvTitle)?.setTextColor(p.title)
        v.findViewById<TextView>(R.id.tvLineName)?.setTextColor(p.line)
        v.findViewById<TextView>(R.id.tvMessage)?.setTextColor(p.message)
        v.findViewById<TextView>(R.id.tvStationInfo)?.setTextColor(p.station)
        v.findViewById<ImageButton>(R.id.btnClose)?.imageTintList =
            android.content.res.ColorStateList.valueOf(p.close)
        v.findViewById<Button>(R.id.btnDismiss)?.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(p.btnBg)
            setTextColor(p.btnText)
        }
    }

    /** 悬浮窗两套色板（light/dark） */
    private data class WindowPalette(
        val panelBg: Int, val border: Int, val title: Int, val line: Int,
        val message: Int, val station: Int, val close: Int, val btnBg: Int, val btnText: Int,
    )

    private fun vibrate() {
        // 震动模式跟随设置页「长震动」开关：长震动=1.2s 单次；否则短震动三连
        val pattern = NotificationHelper.vibratePattern(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(pattern, -1)
        }
    }

    private fun removeFloatingWindow() {
        try {
            floatingView?.let {
                windowManager?.removeView(it)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        floatingView = null
    }

    override fun onDestroy() {
        removeFloatingWindow()
        super.onDestroy()
    }
}
