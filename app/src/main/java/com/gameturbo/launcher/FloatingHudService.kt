package com.gameturbo.launcher

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.media.AudioManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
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
    private var controlsPanel: LinearLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var brightnessLabel: TextView? = null
    private var volumeLabel: TextView? = null
    private var refreshLabel: TextView? = null
    private var dndButton: TextView? = null
    private var brightnessSlider: SeekBar? = null
    private var volumeSlider: SeekBar? = null
    private var refreshRates = floatArrayOf()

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
            orientation = LinearLayout.VERTICAL
            setPadding(12, 10, 12, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE111827"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvStats = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            text = "Free --MB • Battery --% • --°C"
            setPadding(4, 8, 8, 8)
        }
        statsText = tvStats
        val btnSettings = overlayButton("CONTROLS") {
            controlsPanel?.let { panel ->
                panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                overlayParams?.let { windowManager.updateViewLayout(container, it) }
            }
        }
        val btnBoost = overlayButton("BOOST") { button ->
            scope.launch {
                button.text = "…"
                val res = booster.boost()
                button.text = "+${res.freedMb} MB"
                Toast.makeText(this@FloatingHudService, res.message, Toast.LENGTH_SHORT).show()
                delay(1800L)
                button.text = "BOOST"
            }
        }
        val btnClose = overlayButton("✕") { stopSelf() }
        header.addView(tvStats, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(btnSettings)
        header.addView(btnBoost)
        header.addView(btnClose)
        container.addView(header)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(4, 10, 4, 2)
        }
        controlsPanel = panel
        addSlider(panel, "Brightness", 5, 100, currentBrightnessPercent()) { percent ->
            brightnessLabel?.text = "Brightness: $percent%"
            overlayParams?.let { params ->
                params.screenBrightness = percent / 100f
                windowManager.updateViewLayout(container, params)
            }
        }.also { brightnessLabel = it.first; brightnessSlider = it.second }

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / maxVolume
        addSlider(panel, "Media volume", 0, 100, currentVolume) { percent ->
            volumeLabel?.text = "Media volume: $percent%"
            val volume = maxVolume * percent / 100
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
        }.also { volumeLabel = it.first; volumeSlider = it.second }

        refreshRates = windowManager.defaultDisplay.supportedModes
            .map { it.refreshRate }
            .distinctBy { it.toInt() }
            .sorted()
            .toFloatArray()
        val initialRateIndex = refreshRates.indices.minByOrNull {
            kotlin.math.abs(refreshRates[it] - windowManager.defaultDisplay.refreshRate)
        } ?: 0
        addSlider(panel, "Display refresh rate", 0, (refreshRates.size - 1).coerceAtLeast(0), initialRateIndex) { index ->
            val rate = refreshRates.getOrNull(index) ?: return@addSlider
            refreshLabel?.text = "Preferred refresh rate: ${rate.toInt()} Hz"
            overlayParams?.let { params ->
                params.preferredRefreshRate = rate
                windowManager.updateViewLayout(container, params)
            }
        }.also { refreshLabel = it.first }
        panel.addView(TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 11f
            text = "Android or the game may override the preferred refresh rate."
            setPadding(4, 4, 4, 8)
        })

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        modeRow.addView(overlayButton("BATTERY") { applyMode(container, battery = true) })
        modeRow.addView(overlayButton("BALANCED") { applyMode(container, battery = false) })
        modeRow.addView(overlayButton("MONSTER") { applyMode(container, monster = true) })
        panel.addView(modeRow)
        dndButton = overlayButton("DO NOT DISTURB") { toggleDnd() }
        panel.addView(dndButton)
        container.addView(panel)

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
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        overlayParams = params

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f

        tvStats.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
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
        refreshDndButton()
    }

    private fun overlayButton(label: String, onClick: (TextView) -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11f
            setPadding(8, 10, 8, 10)
            setOnClickListener { onClick(this) }
        }

    private fun addSlider(
        parent: LinearLayout,
        label: String,
        min: Int,
        max: Int,
        initial: Int,
        onChange: (Int) -> Unit
    ): Pair<TextView, SeekBar> {
        val value = initial.coerceIn(min, max)
        val text = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            this.text = if (label == "Display refresh rate") {
                "Preferred refresh rate: ${refreshRates.getOrNull(value)?.toInt() ?: 0} Hz"
            } else "$label: $value%"
            setPadding(4, 4, 4, 0)
        }
        val slider = SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(0)
            progress = value - min
            isEnabled = max > min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress + min)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        parent.addView(text)
        parent.addView(slider)
        return text to slider
    }

    private fun currentBrightnessPercent(): Int {
        val systemValue = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(179)
        return (systemValue * 100 / 255).coerceIn(5, 100)
    }

    private fun applyMode(container: LinearLayout, battery: Boolean = false, monster: Boolean = false) {
        val brightness = when {
            battery -> 35
            monster -> 100
            else -> 70
        }
        val volume = when {
            battery -> 30
            monster -> 85
            else -> 55
        }
        overlayParams?.let { params ->
            params.screenBrightness = brightness / 100f
            windowManager.updateViewLayout(container, params)
        }
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, max * volume / 100, 0)
        brightnessLabel?.text = "Brightness: $brightness%"
        brightnessSlider?.progress = brightness - 5
        volumeLabel?.text = "Media volume: $volume%"
        volumeSlider?.progress = volume
    }

    private fun toggleDnd() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        if (!notificationManager.isNotificationPolicyAccessGranted) {
            Toast.makeText(this, "Grant Do Not Disturb access in settings first.", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val enabled = notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_PRIORITY
        notificationManager.setInterruptionFilter(
            if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        refreshDndButton()
    }

    private fun refreshDndButton() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        dndButton?.text = if (
            notificationManager.isNotificationPolicyAccessGranted &&
            notificationManager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
        ) "DND: ON (tap to turn off)" else "DO NOT DISTURB"
    }

    private fun startTelemetryLoop() {
        scope.launch {
            while (isActive) {
                val stats = withContext(Dispatchers.IO) { monitor.snapshot() }
                statsText?.text = String.format(
                    Locale.US,
                    "Free %dMB • Battery %d%% • %.1f°C • CPU temp unavailable",
                    stats.availableRamMb,
                    stats.batteryPercent,
                    stats.batteryTempC
                )
                delay(2000L)
            }
        }
    }
}
