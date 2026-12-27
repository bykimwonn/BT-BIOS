package com.btsoftware.bios.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.btsoftware.bios.DatabaseState

/**
 * First-open and recovery screen. Permissions are never requested by this
 * composable itself; the activity result launcher is owned by the caller.
 */
@Composable
fun SetupScreen(
    state: DatabaseState,
    notificationsGranted: Boolean,
    notificationsEnabled: Boolean,
    listenerEnabled: Boolean,
    onRequestNotifications: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenAppNotifications: () -> Unit,
    onOpenBattery: () -> Unit,
    onRetryDatabase: () -> Unit,
    onContinue: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(20.dp).testTag("setup_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "Welcome to BT BIOS",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        item {
            Text(
                "Set up private, local intelligence. Choose only the permissions you want; advanced access is optional.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            when (state) {
                is DatabaseState.Loading -> {
                    Text("Preparing encrypted local storage…", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                is DatabaseState.Failed -> {
                    Text(
                        "Local storage could not be opened",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(onClick = onRetryDatabase, modifier = Modifier.testTag("setup_retry")) {
                        Text("Retry storage")
                    }
                    Text(
                        "Your existing encrypted data has not been reset or decrypted by Retry. If this continues, capture Android logcat output. Do not uninstall or reinstall without a verified backup.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                is DatabaseState.Ready -> {
                    Text("Local storage is ready", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        item {
            Text("Permissions and device access", style = MaterialTheme.typography.titleMedium)
        }
        item {
            SetupRow(
                title = "Notifications ${if (notificationsGranted && notificationsEnabled) "✓" else "—"}",
                detail = "Android 13+ asks for notification permission. Without it, reminders and review notices cannot be shown.",
                label = if (notificationsGranted && notificationsEnabled) "Open app notification settings" else "Allow notifications",
                onClick = onRequestNotifications,
            )
        }
        item {
            SetupRow(
                title = "Notification access ${if (listenerEnabled) "✓" else "—"}",
                detail = "Special app access is required to read notifications from other apps. It is optional and can be revoked at any time.",
                label = if (listenerEnabled) "Check notification access" else "Open notification access",
                onClick = onOpenNotificationAccess,
            )
        }
        item {
            SetupRow(
                title = "Background and battery",
                detail = "Xiaomi/HyperOS and Android may restrict background work. Open the relevant system screen; no root or hidden privilege is used.",
                label = "Open battery settings",
                onClick = onOpenBattery,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onContinue,
                    enabled = state is DatabaseState.Ready,
                    modifier = Modifier.testTag("setup_continue"),
                    colors = ButtonDefaults.buttonColors(),
                ) {
                    Text("Continue to BT BIOS")
                }
                if (state is DatabaseState.Ready) {
                    Button(onClick = onOpenAppNotifications) { Text("Notification settings") }
                }
            }
        }
        item {
            Text(
                "You can continue without optional access. The app will explain when a feature is unavailable instead of pretending it is active.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SetupRow(title: String, detail: String, label: String, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(detail, style = MaterialTheme.typography.bodySmall)
        Button(onClick = onClick) { Text(label) }
    }
}
