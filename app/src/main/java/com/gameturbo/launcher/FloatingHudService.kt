package com.gameturbo.launcher

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class FloatingHudService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var windowManager: WindowManager
    private lateinit var monitor: DeviceMonitor
    private lateinit var booster: RamBooster
    private var hudView: View? = null
    private var statsText: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        monitor = DeviceMonitor(this)
        booster = RamBooster(this, LauncherPrefs(this), monitor)
        startForegroundNotification()
        attachOverlay()
        startTelemetryLoop()
    }

    override fun onDestroy() {
        scope.cancel()
        hudView?.let { runCatching { windowManager.removeView(it) } }
        hudView = null
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val channelId = "gameturbo_hud"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "GameTurbo Floating HUD",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("GameTurbo HUD Active")
            .setContentText("Monitoring RAM & temperature")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(42, notification)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlay() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 14, 24, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC111827"))
                cornerRadius = 48f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
        }

        val tvStats = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            text = "RAM -- | --°C"
        }
        statsText = tvStats

        val btnBoost = TextView(this).apply {
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 12f
            text = "  BOOST"
            setOnClickListener {
                text = "  ..."
                scope.launch {
                    val res = booster.boost()
                    text = "  +${res.freedMb}M"
                    delay(1800L)
                    text = "  BOOST"
                }
            }
        }

        val btnClose = TextView(this).apply {
            setTextColor(Color.parseColor("#F87171"))
            textSize = 12f
            text = "   ✕"
            setOnClickListener { stopSelf() }
        }

        container.addView(tvStats)
        container.addView(btnBoost)
        container.addView(btnClose)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 120
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        hudView = container
        windowManager.addView(container, params)
    }

    private fun startTelemetryLoop() {
        scope.launch {
            while (isActive) {
                val stats = withContext(Dispatchers.IO) { monitor.snapshot() }
                statsText?.text = String.format(
                    Locale.US,
                    "Free %dMB • %d%% • %.1f°C",
                    stats.availableRamMb,
                    stats.batteryPercent,
                    stats.batteryTempC
                )
                delay(2000L)
            }
        }
    }
}
