package com.gameturbo.launcher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val shizukuTrigger = mutableIntStateOf(0)
    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        shizukuTrigger.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        val prefs = LauncherPrefs(this)
        val monitor = DeviceMonitor(this)
        val detector = GameDetector(this, prefs)
        val booster = RamBooster(this, prefs, monitor)
        val controller = GameModeController(this)

        setContent {
            GameTurboTheme {
                LauncherScreen(
                    prefs = prefs,
                    monitor = monitor,
                    detector = detector,
                    booster = booster,
                    controller = controller,
                    shizukuRefreshKey = shizukuTrigger.intValue,
                    onRequestOverlay = {
                        if (!Settings.canDrawOverlays(this)) {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    },
                    onRequestWriteSettings = {
                        if (!Settings.System.canWrite(this)) {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }
}

@Composable
private fun GameTurboTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Color(0xFF38BDF8),
        secondary = Color(0xFF22C55E),
        tertiary = Color(0xFFF59E0B),
        background = Color(0xFF0B1120),
        surface = Color(0xFF111827),
        surfaceVariant = Color(0xFF1E293B),
        onBackground = Color(0xFFF8FAFC),
        onSurface = Color(0xFFF8FAFC)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherScreen(
    prefs: LauncherPrefs,
    monitor: DeviceMonitor,
    detector: GameDetector,
    booster: RamBooster,
    controller: GameModeController,
    shizukuRefreshKey: Int,
    onRequestOverlay: () -> Unit,
    onRequestWriteSettings: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var stats by remember { mutableStateOf(monitor.snapshot()) }
    var games by remember { mutableStateOf(detector.loadLibraryGames()) }
    var searchQuery by remember { mutableStateOf("") }
    var isBoosting by remember { mutableStateOf(false) }
    var brightnessPercent by remember { mutableIntStateOf(controller.currentBrightnessPercent()) }
    var mediaVolumePercent by remember { mutableIntStateOf(controller.currentMediaVolumePercent()) }
    var selectedMode by remember { mutableStateOf(GamingMode.BALANCED) }

    var showAddGameDialog by remember { mutableStateOf(false) }
    var showWhitelistDialog by remember { mutableStateOf(false) }
    var editingGame by remember { mutableStateOf<GameApp?>(null) }

    val shizukuReady = remember(shizukuRefreshKey) { ShizukuBridge.hasPermission() }
    val shizukuRunning = remember(shizukuRefreshKey) { ShizukuBridge.isShizukuRunning() }

    LaunchedEffect(Unit) {
        while (true) {
            stats = monitor.snapshot()
            delay(2500L)
        }
    }

    val filteredGames = remember(games, searchQuery) {
        if (searchQuery.isBlank()) games
        else games.filter { it.label.contains(searchQuery, ignoreCase = true) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.SportsEsports,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("GameTurbo Launcher", fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                actions = {
                    IconButton(onClick = { showWhitelistDialog = true }) {
                        Icon(Icons.Default.Shield, contentDescription = "Protected Apps")
                    }
                    IconButton(onClick = { showAddGameDialog = true }) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = "Add Any Game")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            PerformanceCard(
                stats = stats,
                isBoosting = isBoosting,
                shizukuReady = shizukuReady,
                shizukuRunning = shizukuRunning,
                onBoostClick = {
                    if (!isBoosting) {
                        isBoosting = true
                        scope.launch {
                            val res = booster.boost()
                            stats = monitor.snapshot()
                            isBoosting = false
                            snackbarHostState.showSnackbar(res.message)
                        }
                    }
                },
                onShizukuClick = {
                    if (shizukuRunning && !shizukuReady) {
                        ShizukuBridge.requestPermission()
                    } else if (!shizukuRunning) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                "Start Shizuku via Wireless Debugging to unlock Deep RAM Boost on Android 15."
                            )
                        }
                    }
                }
            )

            Spacer(Modifier.height(12.dp))

            GamingControlsCard(
                selectedMode = selectedMode,
                brightnessPercent = brightnessPercent,
                mediaVolumePercent = mediaVolumePercent,
                onModeSelected = { mode ->
                    selectedMode = mode
                    brightnessPercent = mode.brightnessPercent
                    mediaVolumePercent = mode.mediaVolumePercent
                    controller.setMediaVolumePercent(mode.mediaVolumePercent)
                    if (!controller.applyBrightnessLock(mode.brightnessPercent)) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                "Allow GameTurbo to modify system settings, then select the mode again."
                            )
                        }
                        onRequestWriteSettings()
                    }
                },
                onBrightnessChange = { brightnessPercent = it },
                onBrightnessCommit = {
                    if (!controller.applyBrightnessLock(brightnessPercent)) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                "Allow GameTurbo to modify system settings to set brightness."
                            )
                        }
                        onRequestWriteSettings()
                    }
                },
                onMediaVolumeChange = {
                    mediaVolumePercent = it
                    controller.setMediaVolumePercent(it)
                }
            )

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search games...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))

            if (filteredGames.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No games found yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { showAddGameDialog = true }) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add Any Installed Game")
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 180.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredGames, key = { it.packageName }) { game ->
                        GameCard(
                            game = game,
                            profile = prefs.getProfile(game.packageName),
                            onLaunch = {
                                scope.launch {
                                    val profile = prefs.getProfile(game.packageName)
                                    if (profile.autoBoostRam) {
                                        isBoosting = true
                                        val res = booster.boost(excludePackage = game.packageName)
                                        stats = monitor.snapshot()
                                        isBoosting = false
                                        snackbarHostState.showSnackbar(res.message)
                                    }
                                    if (!controller.applyProfileAndLaunch(game.packageName, profile)) {
                                        snackbarHostState.showSnackbar("Could not launch ${game.label}")
                                    }
                                }
                            },
                            onConfigure = { editingGame = game }
                        )
                    }
                }
            }
        }
    }

    if (showAddGameDialog) {
        AddGameDialog(
            allApps = remember { detector.getAllLaunchableApps() },
            currentPackages = games.map { it.packageName }.toSet(),
            onAdd = { pkg ->
                prefs.addCustomGame(pkg)
                games = detector.loadLibraryGames()
            },
            onDismiss = { showAddGameDialog = false }
        )
    }

    if (showWhitelistDialog) {
        WhitelistDialog(
            allApps = remember { detector.getAllLaunchableApps() },
            whitelist = prefs.getWhitelist(),
            onToggle = { pkg -> prefs.toggleWhitelist(pkg) },
            onDismiss = { showWhitelistDialog = false }
        )
    }

    editingGame?.let { game ->
        ProfileDialog(
            game = game,
            initialProfile = prefs.getProfile(game.packageName),
            hasDndPermission = controller.hasDndPermission(),
            onRequestDnd = { controller.requestDndPermission() },
            onRequestOverlay = onRequestOverlay,
            onRequestWriteSettings = onRequestWriteSettings,
            onSave = { updated ->
                prefs.saveProfile(game.packageName, updated)
                editingGame = null
            },
            onRemoveFromLauncher = {
                prefs.removeCustomGame(game.packageName)
                prefs.hidePackage(game.packageName)
                games = detector.loadLibraryGames()
                editingGame = null
            },
            onDismiss = { editingGame = null }
        )
    }
}

@Composable
private fun PerformanceCard(
    stats: DeviceStats,
    isBoosting: Boolean,
    shizukuReady: Boolean,
    shizukuRunning: Boolean,
    onBoostClick: () -> Unit,
    onShizukuClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.horizontalGradient(listOf(Color(0xFF0F172A), Color(0xFF1E293B))))
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "RAM: ${stats.usedRamMb} / ${stats.totalRamMb} MB (${stats.usedPercent}%)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        String.format(
                            Locale.US,
                            "Free: %d MB  •  Battery: %d%%  •  Battery temp: %.1f°C",
                            stats.availableRamMb,
                            stats.batteryPercent,
                            stats.batteryTempC
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )
                    Text(
                        "CPU temperature is not exposed to regular apps by Android.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8)
                    )
                }

                AssistChip(
                    onClick = onShizukuClick,
                    label = {
                        Text(
                            when {
                                shizukuReady -> "Deep Boost Ready"
                                shizukuRunning -> "Grant Shizuku"
                                else -> "Standard Mode"
                            }
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (shizukuReady) Icons.Default.Bolt else Icons.Default.Memory,
                            contentDescription = null,
                            tint = if (shizukuReady) Color(0xFF22C55E) else Color(0xFFF59E0B)
                        )
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            LinearProgressIndicator(
                progress = { (stats.usedPercent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = when {
                    stats.usedPercent >= 85 -> Color(0xFFEF4444)
                    stats.usedPercent >= 70 -> Color(0xFFF59E0B)
                    else -> Color(0xFF38BDF8)
                },
                trackColor = Color(0xFF334155)
            )

            Spacer(Modifier.height(12.dp))

            Button(
                onClick = onBoostClick,
                enabled = !isBoosting,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isBoosting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.Black
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Clearing Background RAM...")
                } else {
                    Icon(Icons.Default.CleaningServices, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (shizukuReady) "Deep Boost RAM Now" else "Boost RAM Now",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

private enum class GamingMode(
    val label: String,
    val brightnessPercent: Int,
    val mediaVolumePercent: Int
) {
    BATTERY("Battery saver", 35, 30),
    BALANCED("Balanced", 70, 55),
    MONSTER("Monster", 100, 85)
}

@Composable
private fun GamingControlsCard(
    selectedMode: GamingMode,
    brightnessPercent: Int,
    mediaVolumePercent: Int,
    onModeSelected: (GamingMode) -> Unit,
    onBrightnessChange: (Int) -> Unit,
    onBrightnessCommit: () -> Unit,
    onMediaVolumeChange: (Int) -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Gaming mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                GamingMode.values().forEach { mode ->
                    FilterChip(
                        selected = selectedMode == mode,
                        onClick = { onModeSelected(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }
            Text("Brightness: $brightnessPercent%", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = brightnessPercent.toFloat(),
                onValueChange = { onBrightnessChange(it.toInt()) },
                onValueChangeFinished = onBrightnessCommit,
                valueRange = 5f..100f
            )
            Text("Media volume: $mediaVolumePercent%", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = mediaVolumePercent.toFloat(),
                onValueChange = { onMediaVolumeChange(it.toInt()) },
                valueRange = 0f..100f
            )
            Text(
                "Modes adjust display brightness and media volume only. Android does not allow this app to overclock the CPU.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF94A3B8)
            )
        }
    }
}

@Composable
private fun GameCard(
    game: GameApp,
    profile: GameProfile,
    onLaunch: () -> Unit,
    onConfigure: () -> Unit
) {
    val iconBitmap = remember(game.packageName) {
        game.icon?.let { runCatching { it.toBitmap(128, 128).asImageBitmap() }.getOrNull() }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = game.label,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null)
                    }
                }

                Spacer(Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        game.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val tags = buildList {
                        if (profile.autoBoostRam) add("Boost")
                        if (profile.enableDnd) add("DND")
                        if (profile.showFloatingHud) add("HUD")
                    }.joinToString(" • ").ifEmpty { "Direct Launch" }
                    Text(tags, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                }

                IconButton(onClick = onConfigure, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Tune, contentDescription = "Configure")
                }
            }

            Spacer(Modifier.height(12.dp))

            Button(
                onClick = onLaunch,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(if (profile.autoBoostRam) "Boost & Play" else "Play")
            }
        }
    }
}

@Composable
private fun AddGameDialog(
    allApps: List<GameApp>,
    currentPackages: Set<String>,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val candidates = remember(allApps, currentPackages, query) {
        allApps.filter {
            it.packageName !in currentPackages &&
                (query.isBlank() || it.label.contains(query, ignoreCase = true))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Any App or Game") },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filter installed apps...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn {
                    items(candidates, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onAdd(app.packageName)
                                    onDismiss()
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                app.label,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(Icons.Default.Add, contentDescription = null)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun WhitelistDialog(
    allApps: List<GameApp>,
    whitelist: Set<String>,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var current by remember { mutableStateOf(whitelist) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Protected Apps (Never Stop)") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                items(allApps, key = { it.packageName }) { app ->
                    val checked = app.packageName in current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onToggle(app.packageName)
                                current = if (checked) current - app.packageName else current + app.packageName
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
private fun ProfileDialog(
    game: GameApp,
    initialProfile: GameProfile,
    hasDndPermission: Boolean,
    onRequestDnd: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestWriteSettings: () -> Unit,
    onSave: (GameProfile) -> Unit,
    onRemoveFromLauncher: () -> Unit,
    onDismiss: () -> Unit
) {
    var boost by remember { mutableStateOf(initialProfile.autoBoostRam) }
    var dnd by remember { mutableStateOf(initialProfile.enableDnd) }
    var hud by remember { mutableStateOf(initialProfile.showFloatingHud) }
    var lockBright by remember { mutableStateOf(initialProfile.lockBrightness) }
    var brightVal by remember { mutableFloatStateOf(initialProfile.brightnessPercent.toFloat()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${game.label} Profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfileSwitchRow("Auto-Boost RAM before launch", boost) { boost = it }
                ProfileSwitchRow("Enable Do Not Disturb", dnd) {
                    dnd = it
                    if (it && !hasDndPermission) onRequestDnd()
                }
                ProfileSwitchRow("Show Floating RAM/Temp HUD", hud) {
                    hud = it
                    if (it) onRequestOverlay()
                }
                ProfileSwitchRow("Lock Screen Brightness", lockBright) {
                    lockBright = it
                    if (it) onRequestWriteSettings()
                }
                if (lockBright) {
                    Text("Brightness: ${brightVal.toInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = brightVal,
                        onValueChange = { brightVal = it },
                        valueRange = 20f..100f
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(GameProfile(boost, dnd, hud, lockBright, brightVal.toInt()))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onRemoveFromLauncher) {
                    Text("Hide", color = Color(0xFFF87171))
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun ProfileSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
