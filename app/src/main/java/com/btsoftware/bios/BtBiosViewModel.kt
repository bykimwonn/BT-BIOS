package com.btsoftware.bios

import android.app.Application
import android.content.Intent
import android.net.wifi.WifiNetworkSuggestion
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.btsoftware.bios.core.ai.ModelDownloader
import com.btsoftware.bios.core.data.CommitmentEntity
import com.btsoftware.bios.core.data.DebugLogEntity
import com.btsoftware.bios.core.data.EventEntity
import com.btsoftware.bios.core.data.HealthHeartbeatEntity
import com.btsoftware.bios.core.data.HabitEntity
import com.btsoftware.bios.core.data.LedgerEntryEntity
import com.btsoftware.bios.core.network.NetworkManager
import com.btsoftware.bios.core.rules.Rule
import com.btsoftware.bios.core.rules.NotificationSource
import com.btsoftware.bios.core.sensors.SensorEventFactory
import com.btsoftware.bios.core.settings.SettingsShortcuts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class BtBiosViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as BtBiosApplication
    val container: AppContainer get() = app.container

    val events: StateFlow<List<EventEntity>> by lazy {
        container.db.eventDao().recent(200).stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    }
    val ledger: StateFlow<List<LedgerEntryEntity>> by lazy {
        container.ledger.recent(200).stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    }
    val commitments: StateFlow<List<CommitmentEntity>> by lazy {
        container.commitments.open().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    }
    val habits: StateFlow<List<HabitEntity>> by lazy {
        container.learning.habits().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    }
    val logs: StateFlow<List<DebugLogEntity>> by lazy {
        container.db.debugLogDao().recent(100).stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    }
    val health: StateFlow<HealthHeartbeatEntity?> by lazy {
        container.db.healthHeartbeatDao().recent(1).map { it.firstOrNull() }
            .stateIn(viewModelScope, SharingStarted.Lazily, null)
    }
    val queueDepth: StateFlow<Int> by lazy {
        container.db.processingQueueDao().pendingCount().stateIn(viewModelScope, SharingStarted.Lazily, 0)
    }

    val rules = MutableStateFlow<List<Rule>>(emptyList())
    val notificationSources = MutableStateFlow<List<NotificationSource>>(emptyList())
    val networkSnapshot = MutableStateFlow<NetworkManager.Snapshot?>(null)
    val message = MutableStateFlow("Local-first BT BIOS 3.0")
    val busy = MutableStateFlow(false)
    val aiAvailable = MutableStateFlow(false)
    val modelFiles = MutableStateFlow<List<File>>(emptyList())
    val apiRunning = MutableStateFlow(false)

    init {
        refreshNotificationSources()
        refreshRules()
        refreshNetwork()
        refreshModels()
    }

    fun refreshNotificationSources() = viewModelScope.launch(Dispatchers.IO) {
        notificationSources.value = container.sources.load().sources
    }

    fun recordSourceVerification(sourceId: String, packageName: String, evidence: String) =
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val config = container.sources.recordAdbVerification(sourceId, packageName, evidence).getOrThrow()
                notificationSources.value = config.sources
                container.ruleStore.reload(container.db.ruleOverrideDao().all())
                "ADB attestation recorded for $packageName; source remains disabled until explicitly enabled. This is not independent verification."
            }.fold(
                { message.value = it },
                { message.value = "Could not record verification: ${it.message}" },
            )
        }

    fun enableNotificationSource(sourceId: String) = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val config = container.sources.enableSource(sourceId).getOrThrow()
            notificationSources.value = config.sources
            container.ruleStore.reload(container.db.ruleOverrideDao().all())
            "Source explicitly enabled; only its verified package candidates can now match."
        }.fold(
            { message.value = it },
            { message.value = "Could not enable source: ${it.message}" },
        )
    }

    fun resetNotificationSources() = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val config = container.sources.resetToDefaults().getOrThrow()
            notificationSources.value = config.sources
            container.ruleStore.reload(container.db.ruleOverrideDao().all())
            message.value = "Notification sources reset to unverified defaults"
        }.onFailure { message.value = "Could not reset sources: ${it.message}" }
    }

    fun refreshRules() = viewModelScope.launch(Dispatchers.IO) {
        val result = container.ruleStore.reload(container.db.ruleOverrideDao().all())
        rules.value = result.getOrElse { emptyList() }
        message.value = result.fold(
            { "Rules loaded: ${it.size}; unresolved sources remain disabled" },
            { "Rule reload failed; previous rules retained: ${it.message}" },
        )
    }

    fun refreshNetwork() = viewModelScope.launch(Dispatchers.IO) {
        runCatching { networkSnapshot.value = container.network.snapshot() }
            .onFailure { message.value = "Network read failed: ${it.message}" }
    }

    fun refreshModels() {
        modelFiles.value = container.modelDownloader.installedModels()
    }

    fun submitManual(title: String, body: String, sourcePackage: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val event = SensorEventFactory.manual(sourcePackage, null, title, body)
            when (val result = container.execution.submitAndWait(event)) {
                is com.btsoftware.bios.core.ingest.IngestController.Result.Accepted ->
                    message.value = "Event durably ingested; processing status is visible in Events/Health"
                is com.btsoftware.bios.core.ingest.IngestController.Result.Duplicate ->
                    message.value = "Duplicate suppressed; the original event was retained"
                is com.btsoftware.bios.core.ingest.IngestController.Result.Rejected ->
                    message.value = "Event rejected: ${result.reason}"
            }
        }
    }

    fun createCommitment(who: String, what: String, dueInMinutes: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.execution.createCommitment(
                    who,
                    what,
                    System.currentTimeMillis() + dueInMinutes.coerceAtLeast(1) * 60_000L,
                )
                message.value = "Commitment created as Pending; confirm it to arm reminders"
            }.onFailure { message.value = it.message ?: "Could not create commitment" }
        }
    }

    fun confirmCommitment(id: String) = viewModelScope.launch(Dispatchers.IO) {
        container.execution.confirmCommitment(id)
        message.value = "Commitment confirmed and re-armed"
    }

    fun completeCommitment(id: String) = viewModelScope.launch(Dispatchers.IO) {
        container.execution.completeCommitment(id)
    }

    fun skipCommitment(id: String) = viewModelScope.launch(Dispatchers.IO) {
        container.execution.skipCommitment(id)
    }

    fun snoozeCommitment(id: String) = viewModelScope.launch(Dispatchers.IO) {
        container.execution.snoozeCommitment(id, System.currentTimeMillis() + 30 * 60_000L)
    }

    fun confirmLedger(id: String) = viewModelScope.launch(Dispatchers.IO) {
        val ok = container.ledger.confirm(id)
        message.value = if (ok) "Entry user-confirmed; pending notices remain pending" else "Entry cannot be confirmed safely"
    }

    fun rejectLedger(id: String) = viewModelScope.launch(Dispatchers.IO) {
        container.ledger.reject(id, "User rejected review item")
    }

    fun learningFeedback(habitId: String, action: String) = viewModelScope.launch(Dispatchers.IO) {
        container.learning.recordFeedback(habitId, action)
        message.value = "Learning feedback saved; base confidence unchanged"
    }

    fun stopTracking(habitId: String) = viewModelScope.launch(Dispatchers.IO) {
        container.learning.stopTracking(habitId)
    }

    fun reenableTracking(habitId: String) = viewModelScope.launch(Dispatchers.IO) {
        container.learning.reenableTracking(habitId)
    }

    fun refreshLearning() = viewModelScope.launch(Dispatchers.IO) {
        container.learning.refreshAll()
        message.value = "Learning windows and Wilson scores refreshed"
    }

    fun downloadModel(url: String, expectedSha: String, modelId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            busy.value = true
            val result = container.modelDownloader.download(ModelDownloader.Request(url, expectedSha, modelId)) { bytes, total ->
                // Progress is deliberately not posted on every chunk to the UI.
            }
            busy.value = false
            refreshModels()
            message.value = result.fold(
                { "Model downloaded and SHA-256 verified: ${it.absolutePath}" },
                { "Model download rejected: ${it.message}" },
            )
        }
    }

    fun loadModel(path: String, useGpu: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            busy.value = true
            val result = container.ai.loadModel(path, useGpu)
            busy.value = false
            aiAvailable.value = result.isSuccess && container.ai.available
            message.value = result.fold(
                { "LiteRT-LM loaded on ${container.ai.backend}; output remains unverified" },
                { "Model load failed; NoOp fallback remains: ${it.message}" },
            )
        }
    }

    fun unloadModel() = viewModelScope.launch(Dispatchers.IO) {
        container.ai.unloadModel()
        aiAvailable.value = false
        message.value = "AI unloaded; deterministic/offline engine remains active"
    }

    fun askAi(prompt: String) = viewModelScope.launch(Dispatchers.IO) {
        busy.value = true
        val result = container.ai.ask(prompt)
        busy.value = false
        message.value = result.fold(
            { "Bounded AI output: ${it.take(500)} (review only; never auto-confirmed)" },
            { "AI unavailable/failed: ${it.message}; deterministic fallback remains active" },
        )
    }

    fun bindBestNetwork() = viewModelScope.launch(Dispatchers.IO) {
        val bound = container.network.bindBest()
        message.value = if (bound) "App sockets bound to the best validated network; system Wi-Fi was not forcibly switched" else "No validated network available to bind"
        refreshNetwork()
    }

    fun unbindNetwork() {
        container.network.unbind()
        message.value = "Process network binding cleared"
    }

    fun suggestNetwork(ssid: String, passphrase: String?) = viewModelScope.launch(Dispatchers.IO) {
        val status = runCatching { container.network.suggestNetwork(ssid, passphrase) }.getOrElse {
            message.value = it.message ?: "Suggestion failed"
            return@launch
        }
        message.value = if (status == NetworkManager.WIFI_SUGGESTION_SUCCESS) {
            "Suggestion registered; Android decides whether/when to connect"
        } else "Suggestion rejected by Android (status $status); check Wi-Fi control permission"
    }

    fun reconnectSaved(netId: Int) = viewModelScope.launch(Dispatchers.IO) {
        val result = container.network.reconnectSaved(netId)
        message.value = when (result) {
            is com.btsoftware.bios.core.network.NetworkOperationResult.Success -> result.message
            is com.btsoftware.bios.core.network.NetworkOperationResult.Unsupported -> result.message
            is com.btsoftware.bios.core.network.NetworkOperationResult.Failed -> result.message
        }
    }

    fun launchSetting(result: SettingsShortcuts.LaunchResult) {
        message.value = when (result) {
            is SettingsShortcuts.LaunchResult.Launched -> "Opened ${result.screen}"
            is SettingsShortcuts.LaunchResult.Unavailable -> "${result.screen} unavailable; ${result.fallback}"
        }
    }

    fun recoverListener() {
        com.btsoftware.bios.core.sensors.NotificationMonitorService.recoverActive()
        message.value = "Listener recovery requested if the service is bound; otherwise grant notification access first"
    }

    fun startForegroundService() {
        val intent = android.content.Intent(getApplication(), com.btsoftware.bios.service.BiosForegroundService::class.java)
        androidx.core.content.ContextCompat.startForegroundService(getApplication(), intent)
        message.value = "Foreground service start requested; Android may still restrict background work"
    }

    fun stopForegroundService() {
        getApplication<BtBiosApplication>().stopService(
            android.content.Intent(getApplication(), com.btsoftware.bios.service.BiosForegroundService::class.java)
        )
    }

    fun rotateApiToken() {
        val token = container.apiTokens.rotateToken()
        // Return the token once to the user; never put it in logs or a flow.
        message.value = "API token rotated. Copy it now: $token"
    }

    fun createBackup(path: String, secret: String) = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val file = container.backup.createBackup(path.ifBlank { null }, secret)
            message.value = "Encrypted backup created and verified: ${file.absolutePath}"
        }.onFailure { message.value = "Backup failed: ${it.message}" }
    }

    fun restoreBackup(path: String, secret: String) = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            container.backup.restoreBackup(path, secret)
            message.value = "Encrypted backup restored; re-open the app to refresh all screens"
        }.onFailure { message.value = "Restore failed (wrong secret, incompatible schema, or unavailable Keystore key): ${it.message}" }
    }

    fun startLocalApi() = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val token = container.apiTokens.ensureToken()
            container.localApi.start()
            apiRunning.value = true
            message.value = "Loopback API started on 127.0.0.1:7777. Bearer token (copy once): $token"
        }.onFailure { message.value = "Could not start local API: ${it.message}" }
    }

    fun stopLocalApi() = viewModelScope.launch(Dispatchers.IO) {
        container.localApi.stop()
        apiRunning.value = false
        message.value = "Loopback API stopped"
    }

    fun onAddNetworkResult(resultCode: Int, data: Intent?) {
        message.value = when (resultCode) {
            android.app.Activity.RESULT_OK -> "Android accepted the network; check per-network results in Wi-Fi settings"
            else -> "Network add request cancelled; no credentials were retried"
        }
    }

    fun buildAddNetworkIntent(ssid: String, passphrase: String): Intent? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        val suggestion = WifiNetworkSuggestion.Builder().setSsid(ssid).setWpa2Passphrase(passphrase).build()
        return Intent(android.provider.Settings.ACTION_WIFI_ADD_NETWORKS)
            .putParcelableArrayListExtra(android.provider.Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion))
    }
}
