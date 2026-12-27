package com.btsoftware.bios.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.unit.sp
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
        LazyRow(
            modifier = Modifier.fillMaxWidth().height(58.dp).padding(top = 4.dp).testTag("nav_row")
        ) {
            items(Screen.entries, key = { it.route }) { item ->
                Button(
                    onClick = { route = item.route },
                    modifier = Modifier.padding(end = 4.dp).testTag("nav_${item.route}"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (item == screen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (item == screen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Text(item.shortTitle, maxLines = 1, fontSize = 11.sp)
                }
            }
        }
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
