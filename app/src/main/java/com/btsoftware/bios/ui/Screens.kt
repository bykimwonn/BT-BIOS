package com.btsoftware.bios.ui

import android.Manifest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.btsoftware.bios.core.data.LedgerEntryEntity
import com.btsoftware.bios.core.network.NetworkOperationResult
import java.util.Locale

@Composable
fun ScreenContent(data: UiData, screen: Screen) {
    Box(modifier = Modifier.fillMaxSize().testTag("screen_${screen.route}")) {
        when (screen) {
        Screen.OVERVIEW -> OverviewScreen(data)
        Screen.SENSORS -> SensorsScreen(data)
        Screen.RULES -> RulesScreen(data)
        Screen.LEDGER -> LedgerScreen(data)
        Screen.COMMITMENTS -> CommitmentsScreen(data)
        Screen.LEARNING -> LearningScreen(data)
        Screen.AI -> AiScreen(data)
        Screen.OFFLINE -> OfflineScreen(data)
        Screen.NETWORK -> NetworkScreen(data)
        Screen.HEALTH -> HealthScreen(data)
        Screen.EVENTS -> EventsScreen(data)
        Screen.SETTINGS -> SettingsScreen(data)
        Screen.BACKUP -> BackupScreen(data)
        }
    }
}

@Composable
private fun OverviewScreen(data: UiData) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Overview", "Rules first. AI second. No cloud or paid AI is required.") }
        item {
            InfoCard(
                "Local status",
                "Queued=${data.queueDepth}; AI=${if (data.aiAvailable) "loaded" else "NoOp"}; " +
                    "network=${data.network?.recommendation?.reason ?: "not refreshed"}",
            )
        }
        item {
            InfoCard(
                "Honest platform boundary",
                "Notification delivery, exact alarms, HyperOS autostart, and Wi-Fi switching are controlled by Android/OEM. " +
                    "This app reports degradation; it does not promise guaranteed background execution.",
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionButton("Open sensors", { data.onNavigate(Screen.SENSORS) })
                ActionButton("Review ledger", { data.onNavigate(Screen.LEDGER) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionButton("Manage commitments", { data.onNavigate(Screen.COMMITMENTS) })
                ActionButton("Network manager", { data.onNavigate(Screen.NETWORK) })
            }
        }
        item { Text("Recent activity", style = MaterialTheme.typography.titleMedium) }
        items(data.events.take(8), key = { it.eventId }) { event ->
            InfoCard(event.sourceType, "${event.sourcePackage ?: "local"} · ${event.outcome} · ${event.eventTimeUtcMillis}")
        }
    }
}

@Composable
private fun SensorsScreen(data: UiData) {
    val sources by data.vm.notificationSources.collectAsState()
    var verificationSource by rememberSaveable { mutableStateOf("ecocash") }
    var verificationPackage by rememberSaveable { mutableStateOf("") }
    var verificationEvidence by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Sensors & sources", "Package names remain disabled until verified through ADB/evidence.") }
        item {
            Row {
                ActionButton("Notification access", { data.vm.launchSetting(data.vm.container.settings.notificationListener()) })
                ActionButton("Usage access", { data.vm.launchSetting(data.vm.container.settings.usageAccess()) })
            }
            Row {
                ActionButton("App notifications", { data.vm.launchSetting(data.vm.container.settings.appNotifications()) })
                ActionButton("Recover listener", { data.vm.recoverListener() })
            }
        }
        items(sources, key = { it.id }) { source ->
            InfoCard(
                source.label,
                "verified=${source.verified}; enabled=${source.enabled}; packages=${source.packageCandidates.joinToString()}\n" +
                    "Verification: ${source.verificationMethod ?: "not supplied"}",
            )
            if (source.verified && !source.enabled) {
                ActionButton("Enable verified source", { data.vm.enableNotificationSource(source.id) })
            }
        }
        item {
            SectionTitle("Record an ADB source verification", "Run adb shell dumpsys notification on the phone, then paste an excerpt containing the exact package. No command is run by BT BIOS.")
            LabeledField("Source id", verificationSource, { verificationSource = it })
            LabeledField("Exact package", verificationPackage, { verificationPackage = it })
            LabeledField("ADB evidence excerpt", verificationEvidence, { verificationEvidence = it })
            ActionButton(
                "Record attestation (leave source disabled)",
                { data.vm.recordSourceVerification(verificationSource, verificationPackage, verificationEvidence) },
                enabled = verificationSource.isNotBlank() && verificationPackage.isNotBlank() && verificationEvidence.isNotBlank(),
            )
            SecondaryActionButton("Reset sources to unverified defaults", { data.vm.resetNotificationSources() })
            InfoCard("Verification limit", "This records your ADB attestation; it does not independently prove package identity. Keep financial rules disabled until you have verified the package on the device.")
        }
        item {
            InfoCard(
                "Known HyperOS failure modes",
                "The listener can be silently unbound, and battery/autostart settings can stop recovery. Use the shortcuts above, " +
                    "then test after reboot, force-stop, and an app update. Force-stop cannot be undone by this app.",
            )
        }
    }
}

@Composable
private fun RulesScreen(data: UiData) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Deterministic rules", "Hot reload is atomic; unresolved source references disable affected rules.")
            ActionButton("Reload rules", { data.vm.refreshRules() })
        }
        items(data.rules, key = { it.ruleId }) { rule ->
            InfoCard(
                "${rule.ruleId} · ${if (rule.enabled) "enabled" else "disabled"}",
                "priority=${rule.priority}; version=${rule.version}; sources=${rule.sourceRefs + rule.sourcePackages}\n" +
                    "actions=${rule.actions.joinToString { it.type }}; ${rule.description}",
            )
        }
        item {
            InfoCard("Safety invariant", "No rule action can execute an arbitrary shell command. Dynamic shizuku_exec actions are rejected.")
        }
    }
}

@Composable
private fun LedgerScreen(data: UiData) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Financial review", "Minor units only. Detected/parsed/user-confirmed/unverified states are never conflated.")
            InfoCard("No automatic balance", "A notification is evidence, not proof of money movement. Confirm only after reviewing the source.")
        }
        items(data.ledger, key = { it.entryId }) { entry ->
            InfoCard(
                "${entry.provider ?: "unknown"} · ${entry.state}/${entry.status}",
                "${formatMoney(entry)} · ref=${entry.reference ?: "none"}\n${entry.reviewReason ?: "No review reason"}",
            )
            if (entry.state != "USER_CONFIRMED" && entry.state != "REJECTED") {
                Row {
                    ActionButton("Confirm", { data.vm.confirmLedger(entry.entryId) }, enabled = entry.state == "PARSED")
                    SecondaryActionButton("Reject", { data.vm.rejectLedger(entry.entryId) })
                }
            }
        }
    }
}

@Composable
private fun CommitmentsScreen(data: UiData) {
    var who by rememberSaveable { mutableStateOf("") }
    var what by rememberSaveable { mutableStateOf("") }
    var dueMinutes by rememberSaveable { mutableStateOf("60") }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Commitments", "Pending → Confirmed → Done/Skipped; overdue items become Expired after a grace period.")
            LabeledField("Who", who, { who = it })
            LabeledField("What", what, { what = it })
            LabeledField("Due in minutes", dueMinutes, { dueMinutes = it })
            ActionButton(
                "Create Pending commitment",
                { data.vm.createCommitment(who, what, dueMinutes.toLongOrNull() ?: 60) },
                enabled = who.isNotBlank() && what.isNotBlank(),
            )
        }
        items(data.commitments, key = { it.commitmentId }) { item ->
            InfoCard(
                "${item.state} · ${item.what}",
                "who=${item.who}; due=${item.dueAtUtcMillis} ${item.dueAtZone}; source=${item.sourceAttribution}",
            )
            Row {
                if (item.state == "PENDING") ActionButton("Confirm", { data.vm.confirmCommitment(item.commitmentId) })
                ActionButton("Done", { data.vm.completeCommitment(item.commitmentId) })
                SecondaryActionButton("Skip", { data.vm.skipCommitment(item.commitmentId) })
                SecondaryActionButton("Snooze 30m", { data.vm.snoozeCommitment(item.commitmentId) })
            }
        }
    }
}

@Composable
private fun LearningScreen(data: UiData) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Private learning", "Wilson lower bound z=1.96; 30-day/8-week windows; feedback never changes base confidence.")
            ActionButton("Refresh observations", { data.vm.refreshLearning() })
        }
        items(data.habits, key = { it.habitId }) { habit ->
            InfoCard(
                "${habit.category} · ${habit.state} · ${(habit.displayConfidence * 100).toInt()}% displayed",
                habit.explanation.orEmpty() + "\nbase=${habit.baseConfidence}; feedback=${habit.feedbackAdjustment}",
            )
            Row {
                ActionButton("Done +0.08", { data.vm.learningFeedback(habit.habitId, "DONE") })
                SecondaryActionButton("Later +0.08", { data.vm.learningFeedback(habit.habitId, "LATER") })
                SecondaryActionButton("Swipe away −0.05", { data.vm.learningFeedback(habit.habitId, "SWIPE_AWAY") })
            }
            Row {
                SecondaryActionButton("False positive", { data.vm.learningFeedback(habit.habitId, "FALSE_POSITIVE") })
                SecondaryActionButton("Stop tracking", { data.vm.stopTracking(habit.habitId) })
                if (habit.state == "BLOCKED" || habit.state == "SUPPRESSED") {
                    ActionButton("Re-enable", { data.vm.reenableTracking(habit.habitId) })
                }
            }
        }
        item {
            InfoCard("Cold start", "Promotion requires distinct observation windows and minimum observation time. One unusual day cannot promote a habit.")
        }
    }
}

@Composable
private fun AiScreen(data: UiData) {
    var url by rememberSaveable { mutableStateOf("") }
    var sha by rememberSaveable { mutableStateOf("") }
    var modelId by rememberSaveable { mutableStateOf("functiongemma-270m") }
    var prompt by rememberSaveable { mutableStateOf("Return a JSON commitment draft for review only.") }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("On-device AI", "FunctionGemma/LiteRT-LM is optional. CPU is the safe default; output is always unverified.")
            InfoCard(
                "Download/connect procedure",
                "1) Choose a licensed .litertlm file on Hugging Face and copy its /resolve/ URL. 2) Copy the repository SHA-256. " +
                    "3) Paste both below and Download. 4) The app verifies size/hash into private storage. 5) Load, then run an offline test. " +
                    "If verification fails, the file is deleted and NoOp remains active. Never import a partial file.",
            )
            LabeledField("Model /resolve/ URL", url, { url = it })
            LabeledField("Expected SHA-256", sha, { sha = it })
            LabeledField("Model id", modelId, { modelId = it })
            ActionButton("Download & verify", { data.vm.downloadModel(url, sha, modelId) }, enabled = !data.busy)
            if (data.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        items(data.models, key = { it.absolutePath }) { file ->
            InfoCard("Installed model", file.absolutePath)
            ActionButton("Load CPU model", { data.vm.loadModel(file.absolutePath, false) }, enabled = !data.busy)
            SecondaryActionButton("Try requested GPU", { data.vm.loadModel(file.absolutePath, true) }, enabled = !data.busy)
        }
        item {
            Row {
                ActionButton("Unload AI", { data.vm.unloadModel() })
                Text("AI available=${data.aiAvailable}", style = MaterialTheme.typography.bodySmall)
            }
            LabeledField("Bounded review prompt", prompt, { prompt = it })
            ActionButton("Ask local model", { data.vm.askAi(prompt) }, enabled = data.aiAvailable && !data.busy)
            InfoCard("Validation gate", "AI cannot confirm a transaction or commitment. JSON/schema validation and user review are mandatory.")
        }
    }
}

@Composable
private fun OfflineScreen(data: UiData) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Offline engine", "Durable ingest, deterministic rules, ledger review, commitments, and learning do not require Internet.")
            InfoCard("Queue depth", "${data.queueDepth} pending/processing item(s). AI is skipped when unavailable; work remains replayable.")
            ActionButton("Run offline self-test", {
                data.vm.submitManual("BT BIOS offline self-test", "Local deterministic test; no network or AI required")
            })
            ActionButton("Refresh network/offline status", { data.vm.refreshNetwork() })
        }
        items(data.events.take(10), key = { it.eventId }) { event ->
            InfoCard(event.eventId, "${event.sourceType} · ${event.outcome} · ${event.rejectionReason ?: "accepted"}")
        }
    }
}

@Composable
private fun NetworkScreen(data: UiData) {
    var ssid by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var netId by rememberSaveable { mutableStateOf("") }
    val snapshot = data.network
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Network manager", "Scores validated networks and can bind app sockets. Android/OEM controls actual Wi-Fi switching.")
            InfoCard(
                "Current / recommendation",
                "current=${snapshot?.current?.ssid ?: "unknown"}; best=${snapshot?.recommendation?.best?.ssid ?: "unknown"}\n" +
                    "${snapshot?.recommendation?.reason ?: "Tap Refresh"}",
            )
            Row {
                ActionButton("Refresh", { data.vm.refreshNetwork() })
                ActionButton("Bind best", { data.vm.bindBestNetwork() })
                SecondaryActionButton("Unbind", { data.vm.unbindNetwork() })
            }
            ActionButton("Open Wi-Fi settings", { data.vm.launchSetting(data.vm.container.settings.wifi()) })
        }
        item {
            InfoCard(
                "Password policy — important",
                "Android 10+ does not allow a normal app to silently connect or read saved passwords. BT BIOS does not guess or trial a series of passwords. " +
                    "Use Android's saved-network reconnect, a one-time user-approved add, or the settings shortcut. " +
                    "A privileged saved-network reconnect by id is optional and unverified on HyperOS.",
            )
            LabeledField("SSID", ssid, { ssid = it })
            LabeledField("New WPA2 password (one explicit use)", password, { password = it }, password = true)
            ActionButton("Suggest to Android", { data.vm.suggestNetwork(ssid, password.ifBlank { null }) })
            ActionButton("Add with system approval", { data.onAddNetwork(ssid, password) }, enabled = ssid.isNotBlank() && password.length >= 8)
            LabeledField("Saved network id (optional)", netId, { netId = it })
            ActionButton("Reconnect saved id via Shizuku", { data.vm.reconnectSaved(netId.toIntOrNull() ?: -1) }, enabled = netId.toIntOrNull() != null)
        }
        item {
            Text("Visible candidates", style = MaterialTheme.typography.titleMedium)
        }
        items(snapshot?.candidates.orEmpty(), key = { it.id }) { candidate ->
            InfoCard(
                candidate.ssid ?: candidate.transport,
                "transport=${candidate.transport}; validated=${candidate.validated}; metered=${candidate.metered}; rssi=${candidate.signalRssi}",
            )
        }
    }
}

@Composable
private fun HealthScreen(data: UiData) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Background health", "WorkManager watchdog is approximate and can be deferred by Doze or Xiaomi power settings.")
            InfoCard(
                "Latest heartbeat",
                data.health?.let { "state=${it.serviceState}; listener=${it.listenerState}; queue=${it.queueDepth}; time=${it.createdAtUtcMillis}" }
                    ?: "No heartbeat yet",
            )
            Row {
                ActionButton("Start visible service", { data.vm.startForegroundService() })
                SecondaryActionButton("Stop service", { data.vm.stopForegroundService() })
            }
            ActionButton("Recover notification listener", { data.vm.recoverListener() })
            ActionButton("HyperOS autostart shortcut", { data.vm.launchSetting(data.vm.container.settings.hyperOsAutostart()) })
            ActionButton("Battery settings", { data.vm.launchSetting(data.vm.container.settings.battery()) })
            ActionButton("Exact alarm settings", { data.vm.launchSetting(data.vm.container.settings.exactAlarms()) })
        }
        items(data.logs, key = { it.logId }) { log ->
            InfoCard("${log.level} · ${log.subsystem}", log.message)
        }
    }
}

@Composable
private fun EventsScreen(data: UiData) {
    var title by rememberSaveable { mutableStateOf("Manual test") }
    var body by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Event console", "Manual events use the same durable ingest and deterministic execution path as sensors.")
            LabeledField("Title", title, { title = it })
            LabeledField("Body", body, { body = it })
            LabeledField("Source package (optional)", source, { source = it })
            ActionButton("Submit event", { data.vm.submitManual(title, body, source.ifBlank { null }) }, enabled = body.isNotBlank())
        }
        items(data.events, key = { it.eventId }) { event ->
            InfoCard(
                "${event.sourceType} · ${event.outcome}",
                "id=${event.eventId}; package=${event.sourcePackage}; key=${event.idempotencyKey}; reason=${event.rejectionReason ?: "none"}",
            )
        }
    }
}

@Composable
private fun SettingsScreen(data: UiData) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Settings & direct shortcuts", "Every required system setting has an in-app button or exact deep link with fallback.")
            ActionButton("Notification access", { data.vm.launchSetting(data.vm.container.settings.notificationListener()) })
            ActionButton("Usage access", { data.vm.launchSetting(data.vm.container.settings.usageAccess()) })
            ActionButton("App notifications", { data.vm.launchSetting(data.vm.container.settings.appNotifications()) })
            ActionButton("Battery optimization", { data.vm.launchSetting(data.vm.container.settings.battery()) })
            ActionButton("Exact alarms", { data.vm.launchSetting(data.vm.container.settings.exactAlarms()) })
            ActionButton("Wi-Fi", { data.vm.launchSetting(data.vm.container.settings.wifi()) })
            ActionButton("HyperOS autostart", { data.vm.launchSetting(data.vm.container.settings.hyperOsAutostart()) })
            ActionButton("BT BIOS app details", { data.vm.launchSetting(data.vm.container.settings.appDetails()) })
            PermissionButton(Manifest.permission.POST_NOTIFICATIONS, "Grant notification permission")
            PermissionButton(Manifest.permission.ACCESS_FINE_LOCATION, "Grant precise location for Wi-Fi features")
            PermissionButton(Manifest.permission.READ_PHONE_STATE, "Grant optional call-state permission")
        }
        item {
            InfoCard("Local API", "Loopback 127.0.0.1:7777 only; bearer token required; no shell/exec endpoint. Rotate the token and copy it once.")
            ActionButton("Rotate local API token", { data.vm.rotateApiToken() })
            ActionButton("Start local API", { data.vm.startLocalApi() })
            SecondaryActionButton("Stop local API", { data.vm.stopLocalApi() })
            InfoCard("Retention defaults", "Events 60 days; raw notifications 30 days; debug 7 days; queue terminal 7 days; commitments archive 90 days.")
        }
    }
}

@Composable
private fun BackupScreen(data: UiData) {
    var path by rememberSaveable { mutableStateOf("") }
    var secret by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Encrypted backup & restore", "The recovery secret is never stored. Losing it makes encrypted backups unrestorable.")
            LabeledField("Backup file path", path, { path = it })
            LabeledField("Recovery secret", secret, { secret = it }, password = true)
            ActionButton("Create encrypted backup", { data.vm.createBackup(path, secret) }, enabled = secret.length >= 12)
            ActionButton("Restore encrypted backup", { data.vm.restoreBackup(path, secret) }, enabled = path.isNotBlank() && secret.length >= 12)
            InfoCard("Privacy", "Backups contain private financial/commitment data and are encrypted with AES-GCM using a PBKDF2-derived key.")
        }
    }
}

private fun formatMoney(entry: LedgerEntryEntity): String {
    val amount = entry.amountMinor ?: return "amount not verified; raw=${entry.rawAmount ?: "missing"}"
    val currency = entry.currencyCode ?: return "currency not verified; amount=${entry.rawAmount ?: amount}"
    val exponent = entry.currencyExponent.coerceIn(0, 9)
    val divisor = longArrayOf(
        1L, 10L, 100L, 1_000L, 10_000L, 100_000L, 1_000_000L,
        10_000_000L, 100_000_000L, 1_000_000_000L,
    )[exponent]
    val whole = amount / divisor
    val fraction = kotlin.math.abs(amount % divisor)
    return if (exponent == 0) "$whole $currency" else
        String.format(Locale.US, "%d.%0${exponent}d %s", whole, fraction, currency)
}
