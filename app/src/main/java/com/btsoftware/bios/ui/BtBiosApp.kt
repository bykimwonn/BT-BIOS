package com.btsoftware.bios.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btsoftware.bios.BtBiosViewModel
import com.btsoftware.bios.DatabaseState
import com.btsoftware.bios.core.data.CommitmentEntity
import com.btsoftware.bios.core.data.DebugLogEntity
import com.btsoftware.bios.core.data.EventEntity
import com.btsoftware.bios.core.data.HealthHeartbeatEntity
import com.btsoftware.bios.core.data.HabitEntity
import com.btsoftware.bios.core.data.LedgerEntryEntity
import com.btsoftware.bios.core.network.NetworkManager
import com.btsoftware.bios.core.rules.Rule
import java.io.File

enum class Screen(val title: String, val shortTitle: String, val route: String) {
    OVERVIEW("Overview", "Overview", "overview"),
    SENSORS("Sensors & sources", "Sensors", "sensors"),
    RULES("Deterministic rules", "Rules", "rules"),
    LEDGER("Financial review", "Ledger", "ledger"),
    COMMITMENTS("Commitments", "Commitments", "commitments"),
    LEARNING("Private learning", "Learning", "learning"),
    AI("On-device AI", "AI engine", "ai"),
    OFFLINE("Offline engine", "Offline", "offline"),
    NETWORK("Network manager", "Network", "network"),
    HEALTH("Background health", "Health", "health"),
    EVENTS("Event console", "Events", "events"),
    SETTINGS("Settings & shortcuts", "Settings", "settings"),
    BACKUP("Backup & local API", "Backup/API", "backup"),
}

data class UiData(
    val vm: BtBiosViewModel,
    val events: List<EventEntity>,
    val ledger: List<LedgerEntryEntity>,
    val commitments: List<CommitmentEntity>,
    val habits: List<HabitEntity>,
    val logs: List<DebugLogEntity>,
    val health: HealthHeartbeatEntity?,
    val queueDepth: Int,
    val rules: List<Rule>,
    val network: NetworkManager.Snapshot?,
    val models: List<File>,
    val aiAvailable: Boolean,
    val busy: Boolean,
    val message: String,
    val onNavigate: (Screen) -> Unit,
    val onAddNetwork: (String, String) -> Unit,
)

@Composable
fun BtBiosApp(vm: BtBiosViewModel, onAddNetwork: (String, String) -> Unit) {
    val context = LocalContext.current
    val setupPrefs = context.getSharedPreferences("btbios_setup", android.content.Context.MODE_PRIVATE)
    var setupVisible by rememberSaveable {
        mutableStateOf(!setupPrefs.getBoolean("completed", false))
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> vm.onNotificationPermissionResult(granted) }
    val databaseState by vm.databaseState.collectAsState()
    val permissionStatus by vm.permissionStatus.collectAsState()
    val storageReady = databaseState is DatabaseState.Ready

    // Ask once, in context, after the first successful storage initialization.
    // A denial is remembered; the user can always open settings from this screen.
    LaunchedEffect(setupVisible, storageReady) {
        if (setupVisible && storageReady && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            !setupPrefs.getBoolean("notification_prompted", false)
        ) {
            setupPrefs.edit().putBoolean("notification_prompted", true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val events by vm.events.collectAsState()
    val ledger by vm.ledger.collectAsState()
    val commitments by vm.commitments.collectAsState()
    val habits by vm.habits.collectAsState()
    val logs by vm.logs.collectAsState()
    val health by vm.health.collectAsState()
    val queueDepth by vm.queueDepth.collectAsState()
    val rules by vm.rules.collectAsState()
    val network by vm.networkSnapshot.collectAsState()
    val models by vm.modelFiles.collectAsState()
    val aiAvailable by vm.aiAvailable.collectAsState()
    val busy by vm.busy.collectAsState()
    val message by vm.message.collectAsState()
    var route by rememberSaveable { mutableStateOf(Screen.OVERVIEW.route) }
    val screen = Screen.entries.firstOrNull { it.route == route } ?: Screen.OVERVIEW

    if (setupVisible || !storageReady) {
        SetupScreen(
            state = databaseState,
            notificationsGranted = permissionStatus.notificationsGranted,
            notificationsEnabled = permissionStatus.notificationsEnabled,
            listenerEnabled = permissionStatus.listenerEnabled,
            onRequestNotifications = {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    vm.launchSetting(vm.container.settings.appNotifications())
                }
            },
            onOpenNotificationAccess = {
                vm.launchSetting(vm.container.settings.notificationListener())
            },
            onOpenAppNotifications = {
                vm.launchSetting(vm.container.settings.appNotifications())
            },
            onOpenBattery = {
                vm.launchSetting(vm.container.settings.battery())
            },
            onRetryDatabase = { vm.container.retryDatabase() },
            onContinue = {
                setupPrefs.edit().putBoolean("completed", true).apply()
                setupVisible = false
                vm.refreshPermissions()
            },
        )
        return
    }

    val data = UiData(
        vm = vm,
        events = events,
        ledger = ledger,
        commitments = commitments,
        habits = habits,
        logs = logs,
        health = health,
        queueDepth = queueDepth,
        rules = rules,
        network = network,
        models = models,
        aiAvailable = aiAvailable,
        busy = busy,
        message = message,
        onNavigate = { route = it.route },
        onAddNetwork = onAddNetwork,
    )

    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        Text(
            "BT BIOS 3.0 · private local intelligence",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        ScreenNavigation(screen = screen, onNavigate = { route = it.route })
        HorizontalDivider()
        Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
            ScreenContent(data, screen)
        }
        Text(
            message,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ScreenNavigation(screen: Screen, onNavigate: (Screen) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Button(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().testTag("nav_row"),
        ) {
            Text("Go to: ${screen.shortTitle}  ▾", maxLines = 1)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            Screen.entries.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.title) },
                    onClick = {
                        expanded = false
                        onNavigate(item)
                    },
                    modifier = Modifier.testTag("nav_${item.route}"),
                )
            }
        }
    }
}
