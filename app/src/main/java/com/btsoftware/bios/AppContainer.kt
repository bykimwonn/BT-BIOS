package com.btsoftware.bios

import android.content.Context
import com.btsoftware.bios.core.ai.AiGateway
import com.btsoftware.bios.core.ai.ModelDownloader
import com.btsoftware.bios.core.api.LocalApiServer
import com.btsoftware.bios.core.backup.BackupManager
import com.btsoftware.bios.core.commitment.CommitmentManager
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.execution.ExecutionEngine
import com.btsoftware.bios.core.ingest.IngestController
import com.btsoftware.bios.core.learning.LearningEngine
import com.btsoftware.bios.core.ledger.LedgerRepository
import com.btsoftware.bios.core.network.NetworkManager
import com.btsoftware.bios.core.offline.OfflineEngine
import com.btsoftware.bios.core.rules.NotificationSourceRepository
import com.btsoftware.bios.core.rules.RuleStore
import com.btsoftware.bios.core.security.ApiTokenManager
import com.btsoftware.bios.core.security.DatabaseKeyManager
import com.btsoftware.bios.core.security.WifiCredentialStore
import com.btsoftware.bios.core.settings.SettingsShortcuts
import com.btsoftware.bios.service.ExecutionScheduler
import com.btsoftware.bios.service.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** One application-scoped owner for all local engines and platform adapters. */
class AppContainer(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val keyManager = DatabaseKeyManager(context)
    val db: AppDatabase by lazy { AppDatabase.build(context, keyManager) }
    val sources = NotificationSourceRepository(context)
    val ruleStore = RuleStore(context, sources)
    val ingest: IngestController by lazy { IngestController(context, db) }
    val offline: OfflineEngine by lazy { OfflineEngine(context, db, ingest, ruleStore, sources) }
    val ledger: LedgerRepository by lazy { LedgerRepository(db) }
    val commitments: CommitmentManager by lazy { CommitmentManager(db) }
    val learning: LearningEngine by lazy { LearningEngine(db) }
    val notifications = NotificationHelper(context).apply { ensureChannels() }
    val scheduler: ExecutionScheduler by lazy { ExecutionScheduler(context, commitments) }
    val ai: AiGateway by lazy { AiGateway(context, db) }
    val execution: ExecutionEngine by lazy {
        ExecutionEngine(
            context = context,
            db = db,
            appScope = scope,
            ruleStore = ruleStore,
            sources = sources,
            offline = offline,
            ledger = ledger,
            commitments = commitments,
            learning = learning,
            notifications = notifications,
            scheduler = scheduler,
            ai = ai,
        )
    }
    val network = NetworkManager(context)
    val settings = SettingsShortcuts(context)
    val modelDownloader = ModelDownloader(context)
    val apiTokens = ApiTokenManager(context)
    val localApi: LocalApiServer by lazy { LocalApiServer(context, db, apiTokens, execution) }
    val backup: BackupManager by lazy { BackupManager(context, db) }
    val wifiCredentials = WifiCredentialStore(context)
}
