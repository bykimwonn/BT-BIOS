package com.btsoftware.bios.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.btsoftware.bios.core.security.DatabaseKeyManager
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.util.Arrays

/** Room + SQLCipher database. The passphrase exists only in memory until close. */
@Database(
    entities = [
        EventEntity::class,
        RawNotificationEntity::class,
        ProcessingQueueEntity::class,
        LedgerEntryEntity::class,
        TransactionAuditEntity::class,
        CommitmentEntity::class,
        ReminderHistoryEntity::class,
        HabitEntity::class,
        HabitObservationEntity::class,
        ContactDossierEntity::class,
        NudgeLogEntity::class,
        DebugLogEntity::class,
        ApiRequestLogEntity::class,
        AppRegistrationEntity::class,
        ApiPermissionEntity::class,
        ModelMetadataEntity::class,
        BackupMetadataEntity::class,
        HealthHeartbeatEntity::class,
        RuleOverrideEntity::class,
        MetaEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun eventDao(): EventDao
    abstract fun rawNotificationDao(): RawNotificationDao
    abstract fun processingQueueDao(): ProcessingQueueDao
    abstract fun ledgerDao(): LedgerDao
    abstract fun commitmentDao(): CommitmentDao
    abstract fun habitDao(): HabitDao
    abstract fun nudgeLogDao(): NudgeLogDao
    abstract fun debugLogDao(): DebugLogDao
    abstract fun apiRequestLogDao(): ApiRequestLogDao
    abstract fun appRegistrationDao(): AppRegistrationDao
    abstract fun modelMetadataDao(): ModelMetadataDao
    abstract fun backupMetadataDao(): BackupMetadataDao
    abstract fun healthHeartbeatDao(): HealthHeartbeatDao
    abstract fun metaDao(): MetaDao
    abstract fun ruleOverrideDao(): RuleOverrideDao

    companion object {
        const val NAME = "btbios.db"

        fun build(
            context: Context,
            keyManager: DatabaseKeyManager,
            databaseName: String = NAME,
        ): AppDatabase {
            // sqlcipher-android 4.x requires the bundled native core to be loaded
            // explicitly before SupportOpenHelperFactory is used.
            System.loadLibrary("sqlcipher")
            var openedDatabase: AppDatabase? = null
            try {
                require(databaseName.isNotBlank()) { "Database name cannot be blank" }
                val created = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    databaseName,
                )
                    .openHelperFactory(KeystoreOpenHelperFactory(keyManager))
                    .addCallback(PartialIndexCallback())
                    .build()
                openedDatabase = created
                // Force the factory to consume the passphrase before returning.
                // Opening is intentionally performed by the container on Dispatchers.IO.
                created.openHelper.writableDatabase
                return created
            } catch (error: Throwable) {
                // Close also wipes the helper's passphrase. Do not hide the original
                // initialization error if cleanup itself fails.
                runCatching { openedDatabase?.close() }
                throw error
            }
        }

        /** Partial unique indices and safety PRAGMAs that Room cannot express. */
        private class PartialIndexCallback : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.executeStatement(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_ledger_provider_reference " +
                        "ON ledger_entry(provider, reference) " +
                        "WHERE reference IS NOT NULL AND state != 'REVERSED'"
                )
                db.executeStatement(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_commitment_dedupe " +
                        "ON commitment(dedupe_hash) WHERE recurring = 0"
                )
                db.executeStatement("PRAGMA foreign_keys=ON")
                db.executeStatement("PRAGMA secure_delete=ON")
            }
        }
    }
}

/**
 * Creates a fresh SQLCipher helper for each Room open. The helper retains the
 * key only for its lifetime; close() wipes it so a later open can decrypt a
 * fresh copy from Android Keystore instead of reusing cleared bytes.
 */
private class KeystoreOpenHelperFactory(
    private val keyManager: DatabaseKeyManager,
) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val passphrase = keyManager.passphrase()
        return try {
            val delegate = SupportOpenHelperFactory(passphrase).create(configuration)
            PassphraseClearingOpenHelper(delegate, passphrase)
        } catch (error: Throwable) {
            Arrays.fill(passphrase, 0.toByte())
            throw error
        }
    }
}

private class PassphraseClearingOpenHelper(
    private val delegate: SupportSQLiteOpenHelper,
    private val passphrase: ByteArray,
) : SupportSQLiteOpenHelper by delegate {
    private var cleared = false

    override fun close() {
        try {
            delegate.close()
        } finally {
            clearPassphrase()
        }
    }

    private fun clearPassphrase() {
        if (!cleared) {
            Arrays.fill(passphrase, 0.toByte())
            cleared = true
        }
    }
}
