package com.btsoftware.bios.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.btsoftware.bios.core.security.DatabaseKeyManager
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.util.Arrays

/** Room + SQLCipher database. The passphrase exists only in memory until open. */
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

        fun build(context: Context, keyManager: DatabaseKeyManager): AppDatabase {
            // sqlcipher-android 4.x requires the bundled native core to be loaded
            // explicitly before SupportOpenHelperFactory is used.
            System.loadLibrary("sqlcipher")
            val passphrase = keyManager.passphrase()
            try {
                val factory = SupportOpenHelperFactory(passphrase)
                val database = Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, NAME)
                    .openHelperFactory(factory)
                    .addCallback(PartialIndexCallback())
                    .build()
                // Force the factory to consume the passphrase before clearing it.
                // Opening is intentionally performed by the container on Dispatchers.IO.
                database.openHelper.writableDatabase
                return database
            } finally {
                // Do not leave a plaintext key in memory when opening fails too.
                Arrays.fill(passphrase, 0.toByte())
            }
        }

        /** Partial unique indices and safety PRAGMAs that Room cannot express. */
        private class PartialIndexCallback : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_ledger_provider_reference " +
                        "ON ledger_entry(provider, reference) " +
                        "WHERE reference IS NOT NULL AND state != 'REVERSED'"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_commitment_dedupe " +
                        "ON commitment(dedupe_hash) WHERE recurring = 0"
                )
                db.execSQL("PRAGMA foreign_keys=ON")
                db.execSQL("PRAGMA secure_delete=ON")
            }
        }
    }
}
