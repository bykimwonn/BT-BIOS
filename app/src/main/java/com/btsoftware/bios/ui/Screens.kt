package com.btsoftware.bios.ui

import android.Manifest
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.btsoftware.bios.core.data.LedgerEntryEntity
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
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle(
                "Sensors & sources",
                "Start with the essentials. Financial sources stay off until you verify the exact package.",
            )
        }
        item {
            Row {
                ActionButton("Notification access (optional)", { data.vm.launchSetting(data.vm.container.settings.notificationListener()) })
                ActionButton("Usage access (optional)", { data.vm.launchSetting(data.vm.container.settings.usageAccess()) })
            }
            Row {
                ActionButton("Notification permission", { data.vm.launchSetting(data.vm.container.settings.appNotifications()) })
                ActionButton("Fix notification listener", { data.vm.recoverListener() })
            }
        }
        items(sources, key = { it.id }) { source ->
            val status = when {
                source.enabled -> "On — verified source"
                source.verified -> "Verified — currently off"
                else -> "Off — not verified on this device"
            }
            InfoCard(
                source.label,
                if (showAdvanced) {
                    "verified=${source.verified}; enabled=${source.enabled}; packages=${source.packageCandidates.joinToString()}\n" +
                        "Expected check: ${source.verificationMethod ?: "not configured"}\n" +
                        "Evidence: ${source.evidence ?: "none recorded"}"
                } else {
                    "$status\nNo messages are read until you verify the exact package and turn this on."
                },
            )
            if (source.verified && !source.enabled) {
                ActionButton(
                    if (showAdvanced) "Enable verified source" else "Turn on",
                    { data.vm.enableNotificationSource(source.id) },
                )
            }
        }
        item {
            ActionButton(
                if (showAdvanced) "Hide advanced source settings" else "Advanced: verify a source",
                { showAdvanced = !showAdvanced },
            )
            if (showAdvanced) {
                ActionButton("Refresh source list", { data.vm.refreshNotificationSources() })
                SectionTitle(
                    "Record an ADB source verification",
                    "Run adb shell dumpsys notification on the phone, then paste an excerpt containing the exact package. BT BIOS does not run the command.",
                )
                LabeledField("Source id", verificationSource, { verificationSource = it })
                LabeledField("Exact package", verificationPackage, { verificationPackage = it })
                LabeledField("ADB evidence excerpt", verificationEvidence, { verificationEvidence = it })
                ActionButton(
                    "Record attestation (leave source disabled)",
                    { data.vm.recordSourceVerification(verificationSource, verificationPackage, verificationEvidence) },
                    enabled = verificationSource.isNotBlank() && verificationPackage.isNotBlank() && verificationEvidence.isNotBlank(),
                )
                SecondaryActionButton("Reset sources to unverified defaults", { data.vm.resetNotificationSources() })
                InfoCard(
                    "Verification limit",
                    "This records your ADB attestation; it does not independently prove package identity. Keep financial rules disabled until you have verified the package on the device.",
                )
                InfoCard(
                    "Known HyperOS failure modes",
                    "The listener can be silently unbound, and battery/autostart settings can stop recovery. Use the shortcuts above, " +
                        "then test after reboot, force-stop, and an app update. Force-stop cannot be undone by this app.",
                )
            }
        }
    }
}

@Composable
private fun RulesScreen(data: UiData) {
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle(
                "Deterministic rules",
                "Rules run locally. A source that is not verified stays disabled; reload after changing a rule.",
            )
            ActionButton("Reload rules", { data.vm.refreshRules() })
        }
        items(data.rules, key = { it.ruleId }) { rule ->
            InfoCard(
                rule.ruleId,
                if (showAdvanced) {
                    "enabled=${rule.enabled}; priority=${rule.priority}; version=${rule.version}; " +
                        "sources=${rule.sourceRefs + rule.sourcePackages}\n" +
                        "actions=${rule.actions.joinToString { it.type }}; ${rule.description}"
                } else {
                    (if (rule.enabled) "Enabled for local review." else "Disabled or waiting for source verification.") +
                        " ${rule.description}"
                },
            )
        }
        item {
            ActionButton(
                if (showAdvanced) "Hide rule details" else "Advanced rule details",
                { showAdvanced = !showAdvanced },
            )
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
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var licenceReviewed by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val recommendedUrl =
        "https://huggingface.co/litert-community/functiongemma-mobile-actions_q8_ekv1024.litertlm/" +
            "resolve/main/mobile-actions_q8_ekv1024.litertlm"
    val recommendedSha = "92109695f911d1872fa8ae07c1e3ff0ed70f2c3d1690d410ec6db8587c2ab409"
    val manualModelValid = url.isNotBlank() && Regex("^[0-9a-fA-F]{64}$").matches(sha.trim())
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("On-device AI", "Optional. Start with CPU; AI output is always a suggestion for review.")
            InfoCard(
                "Guided CPU candidate",
                "LiteRT Community FunctionGemma Mobile Actions, Q8, 284,426,240 bytes. " +
                    "The publisher reports a Gemma licence and a SHA-256 for this exact file. " +
                    "It is designed for mobile-action calls, not as a guaranteed BT BIOS financial extractor. " +
                    "Compatibility with this phone and the app's LiteRT-LM runtime has not been verified.",
            )
            SecondaryActionButton(
                "Review model page and licence",
                { uriHandler.openUri("https://huggingface.co/litert-community/functiongemma-mobile-actions_q8_ekv1024.litertlm") },
            )
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = licenceReviewed, onCheckedChange = { licenceReviewed = it })
                Text(
                    "I reviewed the model page and licence",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            ActionButton(
                "Download recommended CPU model & verify",
                {
                    data.vm.downloadModel(
                        recommendedUrl,
                        recommendedSha,
                        "functiongemma-mobile-actions-cpu",
                    )
                },
                enabled = licenceReviewed && !data.busy,
            )
            if (data.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                "Nothing downloads until you review and tap the button. The app still requires HTTPS and checks the downloaded bytes against SHA-256.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            Text("Installed models", style = MaterialTheme.typography.titleMedium)
            if (data.models.isEmpty()) {
                Text(
                    "No model is installed. Offline rules and review remain available without AI.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                data.models.forEach { file ->
                    InfoCard(
                        file.parentFile?.name ?: file.name,
                        "${file.length() / 1_000_000} MB · checksum verified when downloaded",
                    )
                    ActionButton(
                        "Load on CPU",
                        { data.vm.loadModel(file.absolutePath, false) },
                        enabled = !data.busy,
                    )
                }
            }
            Row {
                ActionButton("Use offline engine", { data.vm.unloadModel() }, enabled = !data.busy)
                Text(
                    if (data.aiAvailable) "AI loaded on ${data.vm.container.ai.backend}" else "AI not loaded; offline rules are active",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        item {
            SectionTitle("Test local AI", "Test only; never let AI confirm a transaction or commitment.")
            LabeledField("Review prompt", prompt, { prompt = it })
            ActionButton(
                "Ask local AI",
                { data.vm.askAi(prompt) },
                enabled = data.aiAvailable && !data.busy,
            )
            InfoCard(
                "Review required",
                "AI output is not automatically trusted. JSON/schema validation and your review are mandatory; deterministic rules remain the fallback.",
            )
        }
        item {
            ActionButton(
                if (showAdvanced) "Hide advanced model setup" else "Advanced: manual model setup",
                { showAdvanced = !showAdvanced },
            )
            if (showAdvanced) {
                SectionTitle("Manual model setup", "For another verified .litertlm bundle; GPU is optional and may fall back to CPU.")
                LabeledField("Model /resolve/ URL (HTTPS)", url, { url = it })
                LabeledField("Expected SHA-256", sha, { sha = it })
                LabeledField("Model id", modelId, { modelId = it })
                ActionButton(
                    "Download & verify manual model",
                    { data.vm.downloadModel(url.trim(), sha.trim(), modelId.trim()) },
                    enabled = manualModelValid && !data.busy,
                )
                Text(
                    "Enter a complete HTTPS /resolve/ URL and the 64-character SHA-256 from the model publisher. Review provenance and licence first.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (data.models.isNotEmpty()) {
                    Text("Optional GPU test", style = MaterialTheme.typography.titleSmall)
                    data.models.forEach { file ->
                        SecondaryActionButton(
                            "Try GPU for ${file.parentFile?.name ?: file.name}",
                            { data.vm.loadModel(file.absolutePath, true) },
                            enabled = !data.busy,
                        )
                    }
                }
            }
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
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    val snapshot = data.network
    val currentName = snapshot?.current?.let { it.ssid ?: it.transport } ?: "not reported"
    val bestName = snapshot?.recommendation?.best?.let { it.ssid ?: it.transport } ?: "none reported"
    val status = when {
        snapshot == null -> "Not refreshed yet. Tap Refresh to ask Android for current network details."
        snapshot.current == null -> "No current network was reported. Android may restrict network details; this does not prove that Wi-Fi is off."
        else -> "Current network: $currentName\nBest visible validated network: $bestName\nAndroid decides whether to switch."
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle("Network", "Use Android's Wi-Fi settings for routine connections. BT BIOS cannot override Android's password policy.")
            InfoCard("Connection status", status)
            Row {
                ActionButton("Refresh", { data.vm.refreshNetwork() })
                ActionButton("Open Wi-Fi settings", { data.vm.launchSetting(data.vm.container.settings.wifi()) })
            }
        }
        item {
            ActionButton(
                if (showAdvanced) "Hide advanced network controls" else "Advanced network controls",
                { showAdvanced = !showAdvanced },
            )
            if (showAdvanced) {
                InfoCard(
                    "Advanced network controls",
                    "Binding affects only this app's sockets; it does not switch system Wi-Fi. Saved-network reconnect via Shizuku is optional and unverified on HyperOS.",
                )
                Row {
                    ActionButton("Bind best network", { data.vm.bindBestNetwork() })
                    SecondaryActionButton("Unbind app sockets", { data.vm.unbindNetwork() })
                }
                InfoCard(
                    "Password policy — important",
                    "Android 10+ does not allow a normal app to silently connect or read saved passwords. BT BIOS does not guess or trial passwords. " +
                        "Use Android's saved-network reconnect, a one-time user-approved add, or the settings shortcut.",
                )
                LabeledField("SSID", ssid, { ssid = it })
                LabeledField("New WPA2 password (one explicit use)", password, { password = it }, password = true)
                ActionButton(
                    "Suggest to Android",
                    { data.vm.suggestNetwork(ssid, password.ifBlank { null }) },
                    enabled = ssid.isNotBlank(),
                )
                ActionButton(
                    "Add with system approval",
                    { data.onAddNetwork(ssid, password) },
                    enabled = ssid.isNotBlank() && password.length >= 8,
                )
                LabeledField("Saved network id (optional)", netId, { netId = it })
                ActionButton(
                    "Reconnect saved id via Shizuku",
                    { data.vm.reconnectSaved(netId.toIntOrNull() ?: -1) },
                    enabled = netId.toIntOrNull() != null,
                )
                if (snapshot?.candidates?.isNotEmpty() == true) {
                    Text("Visible candidates (technical details)", style = MaterialTheme.typography.titleSmall)
                    snapshot.candidates.forEach { candidate ->
                        InfoCard(
                            candidate.ssid ?: candidate.transport,
                            "transport=${candidate.transport}; validated=${candidate.validated}; metered=${candidate.metered}; rssi=${candidate.signalRssi}",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthScreen(data: UiData) {
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    val heartbeat = data.health
    val listenerExplanation = when (heartbeat?.listenerState) {
        "BOUND" -> "The notification listener is bound."
        "DISCONNECTED" -> "The notification listener is disconnected; recovery may be needed."
        "RECOVERY_REQUESTED" -> "Listener recovery has been requested."
        else -> "Listener state is not confirmed yet. This is not proof that access is off; check notification access or recover it."
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle(
                "Background health",
                "Android and HyperOS can defer background work. The watchdog is approximate, not a guarantee.",
            )
            InfoCard(
                "Current status",
                (heartbeat?.serviceState ?: "Service state not reported") + "\n" + listenerExplanation +
                    "\nPending queue: ${heartbeat?.queueDepth ?: data.queueDepth}",
            )
            Row {
                ActionButton("Start visible service", { data.vm.startForegroundService() })
                ActionButton("Battery settings", { data.vm.launchSetting(data.vm.container.settings.battery()) })
            }
            Row {
                ActionButton("Recover notification listener", { data.vm.recoverListener() })
                ActionButton("Reload rules", { data.vm.refreshRules() })
            }
        }
        item {
            ActionButton(
                if (showAdvanced) "Hide advanced health tools" else "Advanced health tools and diagnostics",
                { showAdvanced = !showAdvanced },
            )
            if (showAdvanced) {
                SecondaryActionButton("Stop visible service", { data.vm.stopForegroundService() })
                ActionButton("HyperOS autostart", { data.vm.launchSetting(data.vm.container.settings.hyperOsAutostart()) })
                ActionButton("Exact alarm settings", { data.vm.launchSetting(data.vm.container.settings.exactAlarms()) })
                InfoCard(
                    "Diagnostic log",
                    "Earlier errors remain here for diagnosis; they are not cleared automatically. Reload rules after a fix and test on the device.",
                )
                data.logs.forEach { log ->
                    InfoCard("${log.level} · ${log.subsystem}", log.message)
                }
            }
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
    val permissions by data.vm.permissionStatus.collectAsState()
    val apiRunning by data.vm.apiRunning.collectAsState()
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle(
                "Settings",
                "Start with the permissions that affect reminders and notifications. Everything else is optional.",
            )
        }
        item {
            val notificationStatus = when {
                permissions.notificationsGranted && permissions.notificationsEnabled -> "Allowed"
                permissions.notificationsGranted -> "Permission granted, but Android notifications are off"
                else -> "Not fully allowed"
            }
            InfoCard(
                "Notifications · $notificationStatus",
                "Allows reminders and review alerts. You can continue without them; optional access is never required.",
            )
            if (Build.VERSION.SDK_INT >= 33 && !permissions.notificationsGranted) {
                PermissionButton(
                    Manifest.permission.POST_NOTIFICATIONS,
                    "Allow notifications",
                    onResult = { data.vm.onNotificationPermissionResult(it) },
                )
            } else {
                ActionButton(
                    "Open notification settings",
                    { data.vm.launchSetting(data.vm.container.settings.appNotifications()) },
                )
            }
        }
        item {
            InfoCard(
                "Notification access · ${if (permissions.listenerEnabled) "Allowed" else "Not allowed"}",
                "Lets BT BIOS read notifications from other apps. This is optional; each message source still needs its own verification.",
            )
            ActionButton(
                if (permissions.listenerEnabled) "Check notification access" else "Open notification access",
                { data.vm.launchSetting(data.vm.container.settings.notificationListener()) },
            )
        }
        item {
            InfoCard(
                "Background and battery",
                "Android and HyperOS can pause background work. Open battery settings if reminders stop; no root or hidden privilege is used.",
            )
            ActionButton(
                "Open battery settings",
                { data.vm.launchSetting(data.vm.container.settings.battery()) },
            )
        }
        item {
            ActionButton(
                if (showAdvanced) "Hide advanced settings" else "Advanced settings",
                { showAdvanced = !showAdvanced },
                modifier = Modifier.testTag("settings_advanced"),
            )
        }
        if (showAdvanced) {
            item {
                SectionTitle("Advanced", "Optional controls for power users. They are not needed for basic use.")
                ActionButton("Usage access (optional)", { data.vm.launchSetting(data.vm.container.settings.usageAccess()) })
                ActionButton("Exact alarms (optional)", { data.vm.launchSetting(data.vm.container.settings.exactAlarms()) })
                ActionButton("Wi-Fi settings", { data.vm.launchSetting(data.vm.container.settings.wifi()) })
                ActionButton("HyperOS autostart", { data.vm.launchSetting(data.vm.container.settings.hyperOsAutostart()) })
                ActionButton("BT BIOS app details", { data.vm.launchSetting(data.vm.container.settings.appDetails()) })
            }
            item {
                InfoCard(
                    "Optional permissions",
                    "Precise location is only for Wi-Fi features. Call-state access is only for call-related features. You can deny either.",
                )
                PermissionButton(Manifest.permission.ACCESS_FINE_LOCATION, "Allow precise location (optional)")
                PermissionButton(Manifest.permission.READ_PHONE_STATE, "Allow call state (optional)")
            }
            item {
                InfoCard(
                    "Local API · ${if (apiRunning) "running" else "stopped"}",
                    "Loopback only (127.0.0.1:7777), with a bearer token and no shell/exec endpoint. Start or rotate copies the token to your clipboard once instead of leaving it in screen text. Rotate any token exposed in a screenshot.",
                )
                ActionButton("Start local API", { data.vm.startLocalApi() }, enabled = !apiRunning)
                SecondaryActionButton("Stop local API", { data.vm.stopLocalApi() }, enabled = apiRunning)
                ActionButton("Rotate local API token", { data.vm.rotateApiToken() })
            }
            item {
                InfoCard(
                    "Retention defaults",
                    "Events 60 days; raw notifications 30 days; debug 7 days; queue terminal 7 days; commitments archive 90 days.",
                )
            }
        }
    }
}

@Composable
private fun BackupScreen(data: UiData) {
    var path by rememberSaveable { mutableStateOf("") }
    var secret by rememberSaveable { mutableStateOf("") }
    val secretReady = secret.length >= 12
    val pathReady = path.isNotBlank()
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            SectionTitle(
                "Encrypted backup & restore",
                "The recovery secret is never stored. Losing it makes encrypted backups unrestorable.",
            )
            LabeledField("Backup file path (optional for a new backup)", path, { path = it })
            LabeledField("Recovery secret (at least 12 characters)", secret, { secret = it }, password = true)
            InfoCard(
                "What is needed",
                when {
                    !secretReady -> "Enter a recovery secret with at least 12 characters to enable backup or restore."
                    !pathReady -> "For restore, enter the existing backup file path. For a new backup, you can leave the path blank to use private app storage."
                    else -> "Ready. Create a new backup, or restore the file at the entered path after checking its contents."
                },
            )
            ActionButton(
                "Create encrypted backup",
                { data.vm.createBackup(path, secret) },
                enabled = secretReady && !data.busy,
            )
            ActionButton(
                "Restore encrypted backup",
                { data.vm.restoreBackup(path, secret) },
                enabled = pathReady && secretReady && !data.busy,
            )
            InfoCard(
                "Privacy",
                "Backups contain private financial/commitment data and are encrypted with AES-GCM using a PBKDF2-derived key. Restore replaces app data only after validation.",
            )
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
