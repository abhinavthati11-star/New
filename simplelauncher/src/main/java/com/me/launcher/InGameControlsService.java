package com.me.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.Display;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class InGameControlsService extends Service {
    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private LinearLayout overlay;
    private LinearLayout controls;
    private TextView status;
    private TextView brightnessValue;
    private TextView volumeValue;
    private TextView refreshValue;
    private TextView cpuUsageText;
    private TextView ramUsageText;
    private ProgressBar cpuUsageBar;
    private ProgressBar ramUsageBar;
    private SeekBar brightnessSlider;
    private SeekBar volumeSlider;
    private SeekBar refreshSlider;
    private float[] refreshRates = new float[0];
    private int brightness = 70;
    private int volume = 50;
    private final Handler metricsHandler = new Handler(Looper.getMainLooper());
    private final CpuUsageMonitor cpuUsage = new CpuUsageMonitor();
    private final Runnable metricsRefresh = new Runnable() {
        @Override public void run() {
            updateMetrics();
            metricsHandler.postDelayed(this, 2000);
        }
    };

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public void onCreate() {
        super.onCreate();
        startForegroundNotification();
        createOverlay();
        metricsRefresh.run();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        metricsHandler.removeCallbacks(metricsRefresh);
        if (overlay != null && windowManager != null) {
            try {
                windowManager.removeView(overlay);
            } catch (IllegalArgumentException ignored) {
            }
        }
        overlay = null;
        super.onDestroy();
    }

    private void startForegroundNotification() {
        String channelId = "game_launcher_controls";
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(new NotificationChannel(
                    channelId, "In-game controls", NotificationManager.IMPORTANCE_LOW));
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);
        startForeground(7, builder
                .setContentTitle("Game Launcher controls are active")
                .setContentText("Tap CONTROLS to adjust brightness, sound, and refresh rate.")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build());
    }

    private void createOverlay() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setPadding(12, 8, 12, 8);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xee101827);
        background.setCornerRadius(18);
        background.setStroke(2, 0xff38bdf8);
        overlay.setBackground(background);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        status = new TextView(this);
        status.setText("GAME CONTROLS");
        status.setTextColor(Color.WHITE);
        status.setTextSize(13);
        status.setPadding(6, 8, 8, 8);
        header.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        Button toggle = button("CONTROLS", v -> {
            controls.setVisibility(controls.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            windowManager.updateViewLayout(overlay, windowParams);
        });
        header.addView(toggle);
        header.addView(button("BOOST", v -> {
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(memory);
            Toast.makeText(this, "Android reports " + memory.availMem / 1048576 + " MB available.", Toast.LENGTH_SHORT).show();
        }));
        header.addView(button("✕", v -> stopSelf()));
        overlay.addView(header);

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setVisibility(View.GONE);
        controls.setPadding(4, 8, 4, 2);

        TextView performanceTitle = new TextView(this);
        performanceTitle.setText("LIVE DEVICE CPU & RAM");
        performanceTitle.setTextColor(0xff38bdf8);
        performanceTitle.setTextSize(12);
        controls.addView(performanceTitle);
        cpuUsageText = metricLabel();
        controls.addView(cpuUsageText);
        cpuUsageBar = metricBar(0xff38bdf8);
        controls.addView(cpuUsageBar);
        ramUsageText = metricLabel();
        controls.addView(ramUsageText);
        ramUsageBar = metricBar(0xffa78bfa);
        controls.addView(ramUsageBar);

        String selectedMode = getPreferences().getString("_mode", "balanced");
        int defaultBrightness = "battery".equals(selectedMode) ? 35 : "monster".equals(selectedMode) ? 100 : 70;
        int defaultVolume = "battery".equals(selectedMode) ? 30 : "monster".equals(selectedMode) ? 85 : 55;
        brightness = getPreferences().getInt("_brightness", defaultBrightness);
        volume = getPreferences().getInt("_volume", defaultVolume);
        brightnessSlider = addSlider(controls, "Brightness", 5, 100, brightness, value -> {
            brightness = value;
            brightnessValue.setText("Brightness: " + value + "%");
            windowParams.screenBrightness = value / 100f;
            windowManager.updateViewLayout(overlay, windowParams);
            getPreferences().edit().putInt("_brightness", value).apply();
        });
        volumeSlider = addSlider(controls, "Media volume", 0, 100, volume, value -> {
            volume = value;
            volumeValue.setText("Media volume: " + value + "%");
            setVolume(value);
            getPreferences().edit().putInt("_volume", value).apply();
        });

        refreshRates = getRefreshRates();
        int currentRate = currentRefreshRateIndex();
        refreshSlider = addSlider(controls, "Preferred display refresh rate", 0,
                Math.max(0, refreshRates.length - 1), currentRate, index -> {
                    if (index >= refreshRates.length) return;
                    float rate = refreshRates[index];
                    refreshValue.setText("Preferred rate: " + Math.round(rate) + " Hz");
                    windowParams.preferredRefreshRate = rate;
                    windowManager.updateViewLayout(overlay, windowParams);
                });
        TextView hint = new TextView(this);
        hint.setText("CPU and RAM are device-wide, not game-only. Android or the game can override refresh rate.");
        hint.setTextColor(0xffb6c4d8);
        hint.setTextSize(11);
        controls.addView(hint);

        LinearLayout modes = new LinearLayout(this);
        modes.addView(button("BATTERY", v -> applyMode("battery")));
        modes.addView(button("BALANCED", v -> applyMode("balanced")));
        modes.addView(button("MONSTER", v -> applyMode("monster")));
        controls.addView(modes);
        controls.addView(button("Do Not Disturb", v -> toggleDnd()));
        overlay.addView(controls);

        windowParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        windowParams.gravity = Gravity.TOP | Gravity.START;
        windowParams.x = 24;
        windowParams.y = 120;
        windowParams.screenBrightness = brightness / 100f;
        attachDrag(status);
        windowManager.addView(overlay, windowParams);
        setVolume(volume);
    }

    private interface ValueChanged {
        void onChanged(int value);
    }

    private SeekBar addSlider(LinearLayout parent, String label, int min, int max,
                              int initial, ValueChanged listener) {
        TextView value = new TextView(this);
        value.setTextColor(Color.WHITE);
        value.setTextSize(12);
        value.setPadding(4, 4, 4, 0);
        if (label.equals("Preferred display refresh rate")) {
            value.setText("Preferred rate: " + Math.round(refreshRates.length == 0 ? 0 : refreshRates[Math.min(initial, refreshRates.length - 1)]) + " Hz");
            refreshValue = value;
        } else {
            value.setText(label + ": " + initial + "%");
            if (label.equals("Brightness")) brightnessValue = value;
            else volumeValue = value;
        }
        SeekBar slider = new SeekBar(this);
        slider.setMax(Math.max(0, max - min));
        slider.setProgress(Math.max(0, Math.min(initial - min, max - min)));
        slider.setEnabled(max > min);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) listener.onChanged(progress + min);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        parent.addView(value);
        parent.addView(slider);
        return slider;
    }

    private float[] getRefreshRates() {
        List<Float> rates = new ArrayList<>();
        for (Display.Mode mode : windowManager.getDefaultDisplay().getSupportedModes()) {
            float rate = mode.getRefreshRate();
            boolean alreadyPresent = false;
            for (float existing : rates) {
                if (Math.round(existing) == Math.round(rate)) {
                    alreadyPresent = true;
                    break;
                }
            }
            if (!alreadyPresent) rates.add(rate);
        }
        rates.sort(Float::compareTo);
        float[] result = new float[rates.size()];
        for (int i = 0; i < rates.size(); i++) result[i] = rates.get(i);
        return result;
    }

    private int currentRefreshRateIndex() {
        if (refreshRates.length == 0) return 0;
        float current = windowManager.getDefaultDisplay().getRefreshRate();
        int best = 0;
        for (int i = 1; i < refreshRates.length; i++) {
            if (Math.abs(refreshRates[i] - current) < Math.abs(refreshRates[best] - current)) best = i;
        }
        return best;
    }

    private Button button(String title, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextSize(10);
        button.setOnClickListener(click);
        return button;
    }

    private SharedPreferences getPreferences() {
        return getSharedPreferences("games", MODE_PRIVATE);
    }

    private int currentVolume() {
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max;
    }

    private void setVolume(int percent) {
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, max * percent / 100, 0);
    }

    private void applyMode(String mode) {
        int newBrightness;
        int newVolume;
        if ("battery".equals(mode)) {
            newBrightness = 35;
            newVolume = 30;
        } else if ("monster".equals(mode)) {
            newBrightness = 100;
            newVolume = 85;
        } else {
            newBrightness = 70;
            newVolume = 55;
        }
        getPreferences().edit()
                .putString("_mode", mode)
                .putInt("_brightness", newBrightness)
                .putInt("_volume", newVolume)
                .apply();
        brightness = newBrightness;
        volume = newVolume;
        brightnessValue.setText("Brightness: " + brightness + "%");
        volumeValue.setText("Media volume: " + volume + "%");
        brightnessSlider.setProgress(brightness - 5);
        volumeSlider.setProgress(volume);
        windowParams.screenBrightness = brightness / 100f;
        windowManager.updateViewLayout(overlay, windowParams);
        setVolume(volume);
    }

    private void toggleDnd() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!manager.isNotificationPolicyAccessGranted()) {
            Toast.makeText(this, "Allow Do Not Disturb access in Android settings.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }

        private void updateMetrics() {
            if (status == null) return;
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(memory);
            long totalMb = memory.totalMem / 1048576;
            long availableMb = memory.availMem / 1048576;
            long usedMb = Math.max(0, totalMb - availableMb);
            int usedPercent = totalMb > 0 ? (int) (usedMb * 100 / totalMb) : 0;
            float cpuPercent = cpuUsage.samplePercent();
            if (Float.isNaN(cpuPercent)) {
                status.setText(String.format(Locale.US, "CPU -- • RAM %d%%\n%,d / %,d MB used",
                        usedPercent, usedMb, totalMb));
                cpuUsageText.setText("Device CPU usage: sampling / unavailable");
                cpuUsageBar.setProgress(0);
            } else {
                status.setText(String.format(Locale.US, "CPU %.0f%% • RAM %d%%\n%,d / %,d MB used",
                        cpuPercent, usedPercent, usedMb, totalMb));
                cpuUsageText.setText(String.format(Locale.US,
                        "Device CPU usage: %.0f%% • %d logical cores",
                        cpuPercent, Runtime.getRuntime().availableProcessors()));
                cpuUsageBar.setProgress(Math.round(cpuPercent));
            }
            ramUsageText.setText(String.format(Locale.US,
                    "Device RAM: %,d / %,d MB in use (%d%%) • %,d MB available",
                    usedMb, totalMb, usedPercent, availableMb));
            ramUsageBar.setProgress(usedPercent);
        }

        private TextView metricLabel() {
            TextView text = new TextView(this);
            text.setTextColor(0xffe2e8f0);
            text.setTextSize(11);
            text.setPadding(0, 6, 0, 0);
            return text;
        }

        private ProgressBar metricBar(int color) {
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgressTintList(ColorStateList.valueOf(color));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xff334155));
            return bar;
        }
        boolean on = manager.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_PRIORITY;
        manager.setInterruptionFilter(on
                ? NotificationManager.INTERRUPTION_FILTER_PRIORITY
                : NotificationManager.INTERRUPTION_FILTER_ALL);
        Toast.makeText(this, on ? "Do Not Disturb enabled." : "Do Not Disturb disabled.", Toast.LENGTH_SHORT).show();
    }

    private void attachDrag(View handle) {
        int[] start = new int[2];
        float[] touch = new float[2];
        handle.setOnTouchListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                start[0] = windowParams.x;
                start[1] = windowParams.y;
                touch[0] = event.getRawX();
                touch[1] = event.getRawY();
                return true;
            }
            if (event.getAction() == MotionEvent.ACTION_MOVE) {
                windowParams.x = start[0] + (int) (event.getRawX() - touch[0]);
                windowParams.y = start[1] + (int) (event.getRawY() - touch[1]);
                windowManager.updateViewLayout(overlay, windowParams);
                return true;
            }
            return event.getAction() == MotionEvent.ACTION_UP;
        });
    }
}
