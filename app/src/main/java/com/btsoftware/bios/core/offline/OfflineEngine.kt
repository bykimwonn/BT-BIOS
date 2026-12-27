package com.btsoftware.bios.core.offline

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.ingest.IngestController
import com.btsoftware.bios.core.rules.EvaluationContext
import com.btsoftware.bios.core.rules.NotificationSourceRepository
import com.btsoftware.bios.core.rules.RuleDecision
import com.btsoftware.bios.core.rules.RuleEvaluator
import com.btsoftware.bios.core.rules.RuleStore

/** Local-first acceptance and deterministic evaluation; no network is required. */
class OfflineEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val ingest: IngestController,
    private val ruleStore: RuleStore,
    private val sources: NotificationSourceRepository,
) {
    data class Acceptance(
        val ingest: IngestController.Result,
        val decision: RuleDecision?,
    )

    data class Status(
        val hasInternet: Boolean,
        val validated: Boolean,
        val deterministicProcessingAvailable: Boolean = true,
        val queuedItems: Int,
    )

    suspend fun accept(event: RawSensorEvent): Acceptance {
        val result = ingest.submit(event)
        if (result !is IngestController.Result.Accepted) return Acceptance(result, null)
        return Acceptance(result, evaluate(event))
    }

    fun evaluate(event: RawSensorEvent): RuleDecision {
        if (ruleStore.current().isEmpty()) ruleStore.reload()
        val config = sources.load()
        val permissions = ruleStore.current().mapNotNull { it.requiredPermission }.toSet()
        val granted = permissions.filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }.toSet()
        return RuleEvaluator.evaluate(
            event,
            ruleStore.current(),
            EvaluationContext(
                nowUtcMillis = event.eventTimeUtcMillis,
                androidApi = Build.VERSION.SDK_INT,
                grantedPermissions = granted,
                resolvedSources = sources.resolvedSources(config),
            ),
        )
    }

    suspend fun status(): Status {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork
        val capabilities = network?.let { connectivity.getNetworkCapabilities(it) }
        val queued = db.processingQueueDao().recoverableCount()
        return Status(
            hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            queuedItems = queued,
        )
    }

    suspend fun reconcileLimit(): Int = db.processingQueueDao().recoverable(100).size

    fun permissionGranted(permission: String = Manifest.permission.POST_NOTIFICATIONS): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
