package com.gameturbo.launcher

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import kotlin.system.exitProcess

// --- Data Models ---

data class GameApp(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val isAutoDetectedGame: Boolean,
    val isPinned: Boolean = false
)

data class GameProfile(
    val autoBoostRam: Boolean = true,
    val enableDnd: Boolean = true,
    val showFloatingHud: Boolean = false,
    val lockBrightness: Boolean = false,
    val brightnessPercent: Int = 75
)

data class DeviceStats(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val usedRamMb: Long,
    val usedPercent: Int,
    val batteryPercent: Int,
    val batteryTempC: Float,
    val isCharging: Boolean
)

data class BoostResult(
    val usedShizuku: Boolean,
    val appsStopped: Int,
    val freedMb: Long,
    val freeBeforeMb: Long,
    val freeAfterMb: Long,
    val message: String
)

// --- Shizuku Privileged UserService (No Root Needed) ---

class ShellUserService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun runCommand(command: String): String {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
            val stdout = process.inputStream.bufferedReader().use { it.readText() }
            val stderr = process.errorStream.bufferedReader().use { it.readText() }
            process.waitFor()
            if (stdout.isNotBlank()) stdout else stderr
        } catch (e: Exception) {
            "ERROR: ${e.message}"
        }
    }
}

object ShizukuBridge {
    const val REQUEST_CODE = 1001

    @Volatile
    private var shellService: IShellService? = null

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean {
        if (!isShizukuRunning()) return false
        return runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermission() {
        if (isShizukuRunning() && !hasPermission()) {
            Shizuku.requestPermission(REQUEST_CODE)
        }
    }

    suspend fun runShell(context: Context, command: String): String? {
        if (!hasPermission()) return null
        val service = getOrBindService(context) ?: return null
        return runCatching { service.runCommand(command) }.getOrNull()
    }

    private suspend fun getOrBindService(context: Context): IShellService? {
        shellService?.let { existing ->
            if (existing.asBinder().isBinderAlive) return existing
        }

        val deferred = CompletableDeferred<IShellService?>()
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shell_booster")
            .debuggable(false)
            .version(1)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val svc = if (binder != null && binder.pingBinder()) {
                    IShellService.Stub.asInterface(binder)
                } else null
                shellService = svc
                if (!deferred.isCompleted) deferred.complete(svc)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                shellService = null
            }
        }

        return try {
            Shizuku.bindUserService(args, connection)
            withTimeoutOrNull(4000L) { deferred.await() }
        } catch (_: Exception) {
            null
        }
    }
}

// --- Preferences & Per-Game Profiles ---

class LauncherPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("gameturbo_prefs", Context.MODE_PRIVATE)

    fun getCustomGamePackages(): Set<String> =
        prefs.getStringSet(KEY_CUSTOM_GAMES, emptySet())?.toSet() ?: emptySet()

    fun addCustomGame(packageName: String) {
        val updated = getCustomGamePackages().toMutableSet().apply { add(packageName) }
        prefs.edit().putStringSet(KEY_CUSTOM_GAMES, updated).apply()
    }

    fun removeCustomGame(packageName: String) {
        val updated = getCustomGamePackages().toMutableSet().apply { remove(packageName) }
        prefs.edit().putStringSet(KEY_CUSTOM_GAMES, updated).apply()
    }

    fun getHiddenPackages(): Set<String> =
        prefs.getStringSet(KEY_HIDDEN_GAMES, emptySet())?.toSet() ?: emptySet()

    fun hidePackage(packageName: String) {
        val updated = getHiddenPackages().toMutableSet().apply { add(packageName) }
        prefs.edit().putStringSet(KEY_HIDDEN_GAMES, updated).apply()
    }

    fun getWhitelist(): Set<String> =
        prefs.getStringSet(KEY_WHITELIST, DEFAULT_WHITELIST)?.toSet() ?: DEFAULT_WHITELIST

    fun toggleWhitelist(packageName: String) {
        val updated = getWhitelist().toMutableSet()
        if (!updated.add(packageName)) updated.remove(packageName)
        prefs.edit().putStringSet(KEY_WHITELIST, updated).apply()
    }

    fun getProfile(packageName: String): GameProfile {
        val p = "profile_${packageName}_"
        return GameProfile(
            autoBoostRam = prefs.getBoolean("${p}boost", true),
            enableDnd = prefs.getBoolean("${p}dnd", true),
            showFloatingHud = prefs.getBoolean("${p}hud", false),
            lockBrightness = prefs.getBoolean("${p}bright_lock", false),
            brightnessPercent = prefs.getInt("${p}bright_val", 75)
        )
    }

    fun saveProfile(packageName: String, profile: GameProfile) {
        val p = "profile_${packageName}_"
        prefs.edit()
            .putBoolean("${p}boost", profile.autoBoostRam)
            .putBoolean("${p}dnd", profile.enableDnd)
            .putBoolean("${p}hud", profile.showFloatingHud)
            .putBoolean("${p}bright_lock", profile.lockBrightness)
            .putInt("${p}bright_val", profile.brightnessPercent)
            .apply()
    }

    companion object {
        private const val KEY_CUSTOM_GAMES = "custom_games"
        private const val KEY_HIDDEN_GAMES = "hidden_games"
        private const val KEY_WHITELIST = "boost_whitelist"
        private val DEFAULT_WHITELIST = setOf(
            "moe.shizuku.privileged.api",
            "com.android.systemui",
            "com.google.android.inputmethod.latin"
        )
    }
}

// --- Live RAM, Battery & Temperature Monitor ---

class DeviceMonitor(private val context: Context) {
    fun snapshot(): DeviceStats {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val availMb = memInfo.availMem / (1024L * 1024L)
        val usedMb = (totalMb - availMb).coerceAtLeast(0L)
        val usedPct = if (totalMb > 0) ((usedMb * 100) / totalMb).toInt() else 0

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val tempC = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        return DeviceStats(totalMb, availMb, usedMb, usedPct, batteryPct, tempC, charging)
    }
}

// --- Universal Game Detector ---

class GameDetector(private val context: Context, private val prefs: LauncherPrefs) {
    private val knownGameKeywords = listOf(
        "roblox", "freefire", "garena", "mechlegion", "plarium",
        "pubg", "imobile", "krafton", "tencent.ig", "codm", "activision",
        "supercell", "minecraft", "mojang", "mihoyo", "hoyoverse",
        "genshin", "brawlstars", "clashofclans", "clashroyale",
        "mobile.legends", "riotgames", "wildrift", "epicgames",
        "gameloft", "asphalt", "ea.gp", "ea.game", "konami", "efootball",
        "dreamgames", "kiloo.subwaysurf", "imangi.templerun", "innersloth",
        "stumbleguys", "shadowfight", "nekki", "criticalforce", "standoff"
    )

    fun loadLibraryGames(): List<GameApp> {
        val customSet = prefs.getCustomGamePackages()
        val hiddenSet = prefs.getHiddenPackages()
        return getAllLaunchableApps()
            .filter { app ->
                app.packageName != context.packageName &&
                    app.packageName !in hiddenSet &&
                    (app.isAutoDetectedGame || app.packageName in customSet)
            }
            .sortedWith(compareByDescending<GameApp> { it.isPinned }.thenBy { it.label.lowercase() })
    }

    fun getAllLaunchableApps(): List<GameApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        val seen = HashSet<String>()
        val result = mutableListOf<GameApp>()
        for (info in resolveInfos) {
            val pkg = info.activityInfo.packageName
            if (!seen.add(pkg) || pkg == context.packageName) continue
            val appInfo = info.activityInfo.applicationInfo
            val label = info.loadLabel(pm)?.toString() ?: pkg
            val icon = runCatching { info.loadIcon(pm) }.getOrNull()
            result.add(GameApp(pkg, label, icon, isClassifiedAsGame(appInfo, pkg)))
        }
        return result.sortedBy { it.label.lowercase() }
    }

    private fun isClassifiedAsGame(appInfo: ApplicationInfo, packageName: String): Boolean {
        if (appInfo.category == ApplicationInfo.CATEGORY_GAME) return true
        @Suppress("DEPRECATION")
        if ((appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0) return true
        val lower = packageName.lowercase()
        return knownGameKeywords.any { lower.contains(it) }
    }
}

// --- RAM Booster (Standard + Shizuku Deep Boost) ---

class RamBooster(
    private val context: Context,
    private val prefs: LauncherPrefs,
    private val monitor: DeviceMonitor
) {
    suspend fun boost(excludePackage: String? = null): BoostResult = withContext(Dispatchers.IO) {
        val before = monitor.snapshot().availableRamMb
        val whitelist = prefs.getWhitelist().toMutableSet().apply {
            add(context.packageName)
            add("moe.shizuku.privileged.api")
            if (excludePackage != null) add(excludePackage)
        }

        val targets = collectStoppableUserPackages(whitelist)
        var stoppedCount = 0
        val useShizuku = ShizukuBridge.hasPermission()

        if (useShizuku) {
            val commands = buildString {
                for (pkg in targets) append("am force-stop ").append(pkg).append(";\n")
                append("am kill-all;\n")
            }
            if (ShizukuBridge.runShell(context, commands) != null) {
                stoppedCount = targets.size
            }
        } else {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            for (pkg in targets) {
                runCatching {
                    am.killBackgroundProcesses(pkg)
                    stoppedCount++
                }
            }
        }

        System.gc()
        delay(450L)
        val after = monitor.snapshot().availableRamMb
        val freed = (after - before).coerceAtLeast(0L)

        val msg = if (useShizuku) {
            "Deep Boost stopped $stoppedCount background apps (+${freed} MB free)"
        } else {
            "Standard Boost cleared cache (+${freed} MB free). Enable Shizuku for full Android 15 RAM clearing."
        }
        BoostResult(useShizuku, stoppedCount, freed, before, after, msg)
    }

    private fun collectStoppableUserPackages(whitelist: Set<String>): List<String> {
        val pm = context.packageManager
        val installed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        return installed
            .filter { app ->
                val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val isStopped = (app.flags and ApplicationInfo.FLAG_STOPPED) != 0
                (!isSystem || isUpdatedSystem) &&
                    !isStopped &&
                    app.packageName !in whitelist &&
                    !app.packageName.startsWith("com.android.") &&
                    !app.packageName.startsWith("com.google.android.gms")
            }
            .map { it.packageName }
    }
}

// --- Pre-Launch Game Mode Controller ---

class GameModeController(private val context: Context) {
    fun currentBrightnessPercent(): Int {
        val value = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(179)
        return ((value * 100) / 255).coerceIn(5, 100)
    }

    fun currentMediaVolumePercent(): Int {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maximum <= 0) return 0
        return (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / maximum
    }

    fun setMediaVolumePercent(percent: Int) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val volume = (maximum * percent.coerceIn(0, 100)) / 100
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
    }

    fun hasDndPermission(): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.isNotificationPolicyAccessGranted
    }

    fun requestDndPermission() {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    fun setDoNotDisturb(enabled: Boolean): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) return false
        nm.setInterruptionFilter(
            if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return true
    }

    fun applyBrightnessLock(percent: Int): Boolean {
        if (!Settings.System.canWrite(context)) return false
        val value = (percent.coerceIn(10, 100) * 255) / 100
        return runCatching {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            true
        }.getOrDefault(false)
    }

    fun startFloatingHudIfPermitted() {
        if (!Settings.canDrawOverlays(context)) return
        val intent = Intent(context, FloatingHudService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun applyProfileAndLaunch(packageName: String, profile: GameProfile): Boolean {
        if (profile.enableDnd) setDoNotDisturb(true)
        if (profile.lockBrightness) applyBrightnessLock(profile.brightnessPercent)
        if (profile.showFloatingHud) startFloatingHudIfPermitted()

        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(launchIntent)
        return true
    }
}
