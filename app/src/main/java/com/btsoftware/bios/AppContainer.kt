package com.btsoftware.bios

import android.content.Context
import android.util.Log
import com.btsoftware.bios.core.ai.AiGateway
import com.btsoftware.bios.core.ai.ModelDownloader
import com.btsoftware.bios.core.api.LocalApiServer
import com.btsoftware.bios.core.backup.BackupManager
import com.btsoftware.bios.core.commitment.CommitmentManager
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.event.RawSensorEvent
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The UI can render safely while the private database is opening or if it cannot open. */
sealed interface DatabaseState {
    object Loading : DatabaseState
    data class Ready(val database: AppDatabase) : DatabaseState
    data class Failed(val message: String) : DatabaseState
}

/**
 * One application-scoped owner for all local engines and platform adapters.
 *
 * Database construction is lazy, but every entry point that needs it must first
 * await [databaseState]. In particular, do not access [db] or [execution] from
 * a broadcast receiver merely because Android created the Application object.
 */
class AppContainer(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _databaseState = MutableStateFlow<DatabaseState>(DatabaseState.Loading)
    val databaseState: StateFlow<DatabaseState> = _databaseState
    private val initializationLock = Any()
    private var initializationStarted = false

    val keyManager = DatabaseKeyManager(context)
    // Access is restricted by awaitDatabase()/withDatabase() at runtime callers.
    val db: AppDatabase by lazy { AppDatabase.build(context, keyManager) }
    val sources = NotificationSourceRepository(context)
    val ruleStore = RuleStore(context, sources)
    val ingest: IngestController by lazy { IngestController(context, db) }
    val offline: OfflineEngine by lazy { OfflineEngine(context, db, ingest, ruleStore, sources) }
    val ledger: LedgerRepository by lazy { LedgerRepository(db) }
    val commitments: CommitmentManager by lazy { CommitmentManager(db) }
    val learning: LearningEngine by lazy { LearningEngine(db) }
    // Channel creation is deliberately not performed in a constructor/property initializer.
    val notifications = NotificationHelper(context)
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

    /** Start database initialization once, without blocking Application.onCreate. */
    fun start() = beginDatabaseInitialization()

    /** Retry after a failed open. A failed Kotlin lazy value may be retried safely. */
    fun retryDatabase() = beginDatabaseInitialization()

    private fun beginDatabaseInitialization() {
        synchronized(initializationLock) {
            if (initializationStarted) return
            initializationStarted = true
        }
        _databaseState.value = DatabaseState.Loading
        scope.launch(Dispatchers.IO) { initializeDatabase() }
    }

    private suspend fun initializeDatabase() {
        try {
            // AppDatabase.build opens the database; it must not run on the main thread.
            val database = db
            _databaseState.value = DatabaseState.Ready(database)
            try {
                notifications.ensureChannels()
            } catch (error: Throwable) {
                Log.w(TAG, "Notification channels could not be created", error)
            }
            try {
                execution.onRecovery()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                // Recovery is optional maintenance. A failure here must not undo a
                // successfully opened database or crash the process.
                Log.e(TAG, "Database recovery failed", error)
            }
        } catch (error: Throwable) {
            if (error is CancellationException || error is OutOfMemoryError) throw error
            val message = (error.message ?: error.javaClass.simpleName).take(500)
            synchronized(initializationLock) { initializationStarted = false }
            _databaseState.value = DatabaseState.Failed(message)
            Log.e(TAG, "Could not open the private database: $message", error)
        }
    }

    /** Wait for initialization before constructing database-dependent engines. */
    suspend fun awaitDatabase(): AppDatabase {
        val state = databaseState.first { it is DatabaseState.Ready || it is DatabaseState.Failed }
        return when (state) {
            is DatabaseState.Ready -> state.database
            is DatabaseState.Failed -> throw IllegalStateException(state.message)
            else -> throw IllegalStateException("Database is still loading")
        }
    }

    suspend fun <T> withDatabase(block: suspend (AppDatabase) -> T): T = block(awaitDatabase())

    suspend fun <T> withExecution(block: suspend ExecutionEngine.() -> T): T {
        awaitDatabase()
        return execution.block()
    }

    /** Fire-and-forget entry point for Android callbacks and notification sensors. */
    fun executeWhenReady(block: suspend ExecutionEngine.() -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                withExecution(block)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.w(TAG, "Background operation could not run", error)
            }
        }
    }

    /** Notification callbacks can arrive before the UI or database is ready. */
    fun submitEvent(event: RawSensorEvent) {
        executeWhenReady { submit(event) }
    }

    private companion object {
        const val TAG = "BtBiosContainer"
    }
}
