package com.me.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private TextView status;
    private TextView cpuUsageText;
    private TextView ramUsageText;
    private ProgressBar cpuUsageBar;
    private ProgressBar ramUsageBar;
    private LinearLayout list;
    private SharedPreferences prefs;
    private final CpuUsageMonitor cpuUsage = new CpuUsageMonitor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            showStatus();
            handler.postDelayed(this, 2500);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("games", MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        root.setBackgroundColor(0xff0b1120);

        TextView title = new TextView(this);
        title.setText("GAME LAUNCHER");
        title.setTextSize(24);
        title.setTextColor(0xfff8fafc);
        title.setPadding(0, 0, 0, 12);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(16);
        status.setTextColor(0xffdbeafe);
        status.setPadding(0, 8, 0, 12);
        root.addView(status);

        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.VERTICAL);
        metrics.setPadding(16, 12, 16, 12);
        GradientDrawable metricsBackground = new GradientDrawable();
        metricsBackground.setColor(0xff142239);
        metricsBackground.setCornerRadius(18);
        metrics.setBackground(metricsBackground);
        TextView metricsTitle = new TextView(this);
        metricsTitle.setText("LIVE DEVICE PERFORMANCE");
        metricsTitle.setTextSize(13);
        metricsTitle.setTextColor(0xff38bdf8);
        metrics.addView(metricsTitle);
        cpuUsageText = metricLabel();
        metrics.addView(cpuUsageText);
        cpuUsageBar = metricBar(0xff38bdf8);
        metrics.addView(cpuUsageBar);
        ramUsageText = metricLabel();
        metrics.addView(ramUsageText);
        ramUsageBar = metricBar(0xffa78bfa);
        metrics.addView(ramUsageBar);
        root.addView(metrics);

        root.addView(button("Clear background apps", v -> clearRam()));
        root.addView(button("Add / remove games", v -> pickGames()));
        root.addView(button("Enable in-game controls", v -> requestOverlay()));
        root.addView(button("Display settings", v ->
                startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS))));

        Switch boost = new Switch(this);
        boost.setText("Do Not Disturb while playing");
        boost.setTextColor(0xfff8fafc);
        boost.setPadding(0, 8, 0, 8);
        boost.setChecked(prefs.getBoolean("_boost", false));
        boost.setOnCheckedChangeListener((view, enabled) -> {
            prefs.edit().putBoolean("_boost", enabled).apply();
            if (enabled && !notifications().isNotificationPolicyAccessGranted()) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            }
        });
        root.addView(boost);

        TextView modesTitle = new TextView(this);
        modesTitle.setText("Default game mode");
        modesTitle.setTextColor(0xfff8fafc);
        modesTitle.setTextSize(17);
        modesTitle.setPadding(0, 12, 0, 4);
        root.addView(modesTitle);
        LinearLayout modes = new LinearLayout(this);
        modes.setGravity(Gravity.CENTER);
        modes.addView(modeButton("Battery", "battery"));
        modes.addView(modeButton("Balanced", "balanced"));
        modes.addView(modeButton("Monster", "monster"));
        root.addView(modes);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        int oldFilter = prefs.getInt("_oldFilter", 0);
        if (oldFilter != 0 && notifications().isNotificationPolicyAccessGranted()) {
            notifications().setInterruptionFilter(oldFilter);
            prefs.edit().remove("_oldFilter").apply();
        }
        handler.removeCallbacks(refresh);
        refresh.run();
        showGames();
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(refresh);
        super.onDestroy();
    }

    private Button button(String text, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(action);
        return button;
    }

    private Button modeButton(String label, String mode) {
        return button(label, view -> {
            int brightness = "battery".equals(mode) ? 35 : "monster".equals(mode) ? 100 : 70;
            int volume = "battery".equals(mode) ? 30 : "monster".equals(mode) ? 85 : 55;
            prefs.edit()
                    .putString("_mode", mode)
                    .putInt("_brightness", brightness)
                    .putInt("_volume", volume)
                    .apply();
            Toast.makeText(this, label + " mode selected for in-game controls.", Toast.LENGTH_SHORT).show();
        });
    }

    private NotificationManager notifications() {
        return (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    }

    private ActivityManager.MemoryInfo memoryInfo() {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(memory);
        return memory;
    }

    private String deviceHeat() {
        if (Build.VERSION.SDK_INT < 29) return "not available";
        PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
        int thermal = manager.getCurrentThermalStatus();
        if (thermal == PowerManager.THERMAL_STATUS_NONE) return "normal";
        if (thermal == PowerManager.THERMAL_STATUS_LIGHT) return "warm";
        if (thermal == PowerManager.THERMAL_STATUS_MODERATE) return "hot";
        return "very hot";
    }

    private void showStatus() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        ActivityManager.MemoryInfo memory = memoryInfo();
        long totalMb = memory.totalMem / 1048576;
        long availableMb = memory.availMem / 1048576;
        long usedMb = Math.max(0, totalMb - availableMb);
        int usedPercent = totalMb > 0 ? (int) (usedMb * 100 / totalMb) : 0;
        float cpuPercent = cpuUsage.samplePercent();
        if (Float.isNaN(cpuPercent)) {
            cpuUsageText.setText("Device CPU usage: sampling / unavailable");
            cpuUsageBar.setProgress(0);
        } else {
            cpuUsageText.setText(String.format(Locale.US,
                    "Device CPU usage: %.0f%% • %d logical cores",
                    cpuPercent, Runtime.getRuntime().availableProcessors()));
            cpuUsageBar.setProgress(Math.round(cpuPercent));
        }
        ramUsageText.setText(String.format(Locale.US,
                "Device RAM: %,d / %,d MB in use (%d%%) • %,d MB available",
                usedMb, totalMb, usedPercent, availableMb));
        ramUsageBar.setProgress(usedPercent);
        String text = "";
        if (battery != null) {
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int percent = level >= 0 && scale > 0 ? level * 100 / scale : 0;
            float temperature = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            text = "Battery: " + percent + "%  •  Battery temperature: " + temperature + " °C";
            if (temperature >= 40f) text += "\nBattery is hot. Let it cool before playing.";
        }
        if (!text.isEmpty()) text += "\n";
        text += "Device heat: " + deviceHeat() + "  •  CPU temperature: not exposed by Android";
        status.setText(text);
    }

    private TextView metricLabel() {
        TextView label = new TextView(this);
        label.setTextColor(0xffe2e8f0);
        label.setTextSize(13);
        label.setPadding(0, 10, 0, 2);
        return label;
    }

    private ProgressBar metricBar(int color) {
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(color));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xff334155));
        return bar;
    }

    private List<ResolveInfo> apps() {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = getPackageManager().queryIntentActivities(intent, 0);
        all.removeIf(info -> info.activityInfo.packageName.equals(getPackageName()));
        all.sort(Comparator.comparing(info -> name(info).toLowerCase()));
        return all;
    }

    private String name(ResolveInfo info) {
        return info.loadLabel(getPackageManager()).toString();
    }

    private boolean isGame(ResolveInfo info) {
        ApplicationInfo app = info.activityInfo.applicationInfo;
        boolean detected = app.category == ApplicationInfo.CATEGORY_GAME
                || (app.flags & ApplicationInfo.FLAG_IS_GAME) != 0;
        return prefs.getBoolean(info.activityInfo.packageName, detected);
    }

    private void showGames() {
        list.removeAllViews();
        for (ResolveInfo info : apps()) {
            if (!isGame(info)) continue;
            String packageName = info.activityInfo.packageName;
            list.addView(button(name(info), view -> launchGame(packageName)));
        }
    }

    private void launchGame(String packageName) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch == null) {
            Toast.makeText(this, "Could not open this game.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (prefs.getBoolean("_boost", false)) {
            NotificationManager manager = notifications();
            if (!manager.isNotificationPolicyAccessGranted()) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            } else {
                int oldFilter = manager.getCurrentInterruptionFilter();
                prefs.edit().putInt("_oldFilter", oldFilter == 0 ? NotificationManager.INTERRUPTION_FILTER_ALL : oldFilter).apply();
                manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS);
            }
        }
        if (Settings.canDrawOverlays(this)) {
            Intent overlay = new Intent(this, InGameControlsService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(overlay);
            else startService(overlay);
        }
        startActivity(launch);
    }

    private void requestOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName())));
            return;
        }
        Intent overlay = new Intent(this, InGameControlsService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(overlay);
        else startService(overlay);
    }

    private void clearRam() {
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int requested = 0;
        for (ResolveInfo info : apps()) {
            if (isGame(info)) continue;
            manager.killBackgroundProcesses(info.activityInfo.packageName);
            requested++;
        }
        showStatus();
        Toast.makeText(this,
                "Asked Android to stop " + requested + " background apps. Android manages memory and may keep apps running.",
                Toast.LENGTH_LONG).show();
    }

    private void pickGames() {
        List<ResolveInfo> all = apps();
        String[] labels = new String[all.size()];
        boolean[] checked = new boolean[all.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = name(all.get(i));
            checked[i] = isGame(all.get(i));
        }
        new AlertDialog.Builder(this)
                .setTitle("Choose your games")
                .setMultiChoiceItems(labels, checked, (dialog, index, enabled) ->
                        prefs.edit().putBoolean(all.get(index).activityInfo.packageName, enabled).apply())
                .setPositiveButton("Done", (dialog, which) -> showGames())
                .setOnCancelListener(dialog -> showGames())
                .show();
    }
}
