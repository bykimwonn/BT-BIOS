package com.btsoftware.bios.core.backup

import android.content.Context
import android.database.Cursor
import android.util.Base64
import androidx.sqlite.db.SupportSQLiteDatabase
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.BackupMetadataEntity
import com.btsoftware.bios.core.data.executeStatement
import com.btsoftware.bios.core.security.RecoverySecret
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable encrypted backup: typed JSON table export, AES-GCM with a key
 * derived from the user's recovery secret. It never copies a live DB file.
 */
class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
) {
    suspend fun createBackup(requestedPath: String?, recoverySecret: String): File {
        require(recoverySecret.length >= 12) { "Recovery secret must contain at least 12 characters" }
        val destination = resolveDestination(requestedPath)
        val sqlite = db.openHelper.writableDatabase
        val plain = exportTables(sqlite).toString().toByteArray(Charsets.UTF_8)
        val salt = RecoverySecret.newSalt()
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val key = SecretKeySpec(RecoverySecret.deriveKey(recoverySecret, salt), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain)
        destination.parentFile.mkdirs()
        val partial = File(destination.parentFile, destination.name + ".part")
        partial.outputStream().buffered().use { output ->
            output.write(MAGIC)
            output.write(salt)
            output.write(iv)
            output.write(encrypted)
        }
        if (destination.exists() && !destination.delete()) error("Cannot replace backup")
        require(partial.renameTo(destination)) { "Cannot finalize backup" }
        plain.fill(0)
        encrypted.fill(0)
        val metadata = BackupMetadataEntity(
            backupId = java.util.UUID.randomUUID().toString(),
            createdAtUtcMillis = System.currentTimeMillis(),
            appVersion = "3.0.0",
            schemaVersion = 1,
            dbVersion = 1,
            archiveSha256 = sha256(destination),
            entryCount = countRows(sqlite),
            containsFinancial = true,
            destinationUri = destination.absolutePath,
            verifiedAtUtcMillis = System.currentTimeMillis(),
        )
        db.backupMetadataDao().upsert(metadata)
        return destination
    }

    suspend fun restoreBackup(requestedPath: String, recoverySecret: String) {
        require(recoverySecret.length >= 12) { "Recovery secret must contain at least 12 characters" }
        val source = resolveExisting(requestedPath)
        require(source.length() <= MAX_BACKUP_BYTES) { "Backup is too large" }
        val packed = source.readBytes()
        require(packed.size > MAGIC.size + 16 + 12 + 16) { "Invalid backup" }
        require(packed.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "Not a BT BIOS backup" }
        val salt = packed.copyOfRange(MAGIC.size, MAGIC.size + 16)
        val iv = packed.copyOfRange(MAGIC.size + 16, MAGIC.size + 28)
        val ciphertext = packed.copyOfRange(MAGIC.size + 28, packed.size)
        val key = SecretKeySpec(RecoverySecret.deriveKey(recoverySecret, salt), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(ciphertext)
        val root = JSONObject(String(plain, Charsets.UTF_8))
        plain.fill(0)
        ciphertext.fill(0)
        require(root.optString("format") == FORMAT) { "Unsupported backup format" }
        require(root.optInt("version") == 1) { "Unsupported backup version" }
        val tables = root.getJSONObject("tables")
        val sqlite = db.openHelper.writableDatabase
        validateBackupTables(sqlite, tables)
        require(!sqlite.inTransaction()) { "Restore cannot run inside another transaction" }
        val foreignKeysEnabled = sqlite.query("PRAGMA foreign_keys").use { cursor ->
            require(cursor.moveToFirst()) { "Could not read foreign-key setting" }
            cursor.getInt(0) != 0
        }
        var transactionStarted = false
        var failure: Throwable? = null
        try {
            // SQLite ignores foreign-key PRAGMAs while a transaction is active.
            if (foreignKeysEnabled) sqlite.executeStatement("PRAGMA foreign_keys=OFF")
            sqlite.beginTransaction()
            transactionStarted = true
            val names = tables.keys().asSequence().toList()
            names.forEach { table -> sqlite.execSQL("DELETE FROM ${quote(table)}") }
            names.forEach { table ->
                val rows = tables.getJSONArray(table)
                for (index in 0 until rows.length()) insertRow(sqlite, table, rows.getJSONObject(index))
            }
            sqlite.query("PRAGMA foreign_key_check").use { cursor ->
                require(!cursor.moveToFirst()) { "Backup contains foreign-key violations" }
            }
            sqlite.setTransactionSuccessful()
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            val cleanupErrors = mutableListOf<Throwable>()
            if (transactionStarted) {
                try {
                    sqlite.endTransaction()
                } catch (error: Throwable) {
                    cleanupErrors.add(error)
                }
            }
            if (foreignKeysEnabled) {
                try {
                    sqlite.executeStatement("PRAGMA foreign_keys=ON")
                } catch (error: Throwable) {
                    cleanupErrors.add(error)
                }
            }
            if (cleanupErrors.isNotEmpty()) {
                val original = failure
                if (original != null) {
                    cleanupErrors.forEach(original::addSuppressed)
                } else {
                    val first = cleanupErrors.first()
                    cleanupErrors.drop(1).forEach(first::addSuppressed)
                    throw first
                }
            }
        }
    }

    private fun exportTables(sqlite: SupportSQLiteDatabase): JSONObject {
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", 1)
            .put("created_at_utc_millis", System.currentTimeMillis())
            .put("app_version", "3.0.0")
        val tables = JSONObject()
        tableNames(sqlite).forEach { table ->
            val rows = JSONArray()
            sqlite.query("SELECT * FROM ${quote(table)}").use { cursor ->
                while (cursor.moveToNext()) rows.put(readRow(cursor))
            }
            tables.put(table, rows)
        }
        return root.put("tables", tables)
    }

    private fun readRow(cursor: Cursor): JSONObject {
        val row = JSONObject()
        for (index in 0 until cursor.columnCount) {
            val value = when (cursor.getType(index)) {
                Cursor.FIELD_TYPE_NULL -> JSONObject().put("t", "null")
                Cursor.FIELD_TYPE_INTEGER -> JSONObject().put("t", "i").put("v", cursor.getLong(index))
                Cursor.FIELD_TYPE_FLOAT -> JSONObject().put("t", "r").put("v", cursor.getDouble(index))
                Cursor.FIELD_TYPE_BLOB -> JSONObject().put("t", "b")
                    .put("v", Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP))
                else -> JSONObject().put("t", "s").put("v", cursor.getString(index))
            }
            row.put(cursor.getColumnName(index), value)
        }
        return row
    }

    private fun insertRow(sqlite: SupportSQLiteDatabase, table: String, row: JSONObject) {
        val columns = row.keys().asSequence().toList()
        require(columns.isNotEmpty()) { "Backup row has no columns" }
        val placeholders = columns.joinToString(",") { "?" }
        val args = arrayOfNulls<Any>(columns.size)
        columns.forEachIndexed { index, column ->
            val typed = row.getJSONObject(column)
            args[index] = when (typed.optString("t")) {
                "null" -> null
                "i" -> typed.getLong("v")
                "r" -> typed.getDouble("v")
                "b" -> Base64.decode(typed.getString("v"), Base64.NO_WRAP)
                "s" -> typed.getString("v")
                else -> error("Unknown typed value")
            }
        }
        sqlite.execSQL(
            "INSERT OR REPLACE INTO ${quote(table)} (${columns.joinToString(",") { quote(it) }}) VALUES ($placeholders)",
            args,
        )
    }

    private fun validateBackupTables(sqlite: SupportSQLiteDatabase, tables: JSONObject) {
        val currentTables = tableNames(sqlite).toSet()
        val names = tables.keys().asSequence().toList()
        require(names.isNotEmpty()) { "Backup contains no tables" }
        names.forEach { table ->
            require(IDENTIFIER.matches(table) && table in currentTables) { "Unknown table in backup: $table" }
            val columns = mutableSetOf<String>()
            sqlite.query("PRAGMA table_info(${quote(table)})").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) columns.add(cursor.getString(nameIndex))
            }
            val rows = tables.getJSONArray(table)
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                row.keys().asSequence().forEach { column ->
                    require(IDENTIFIER.matches(column) && column in columns) {
                        "Unknown column $table.$column in backup"
                    }
                }
            }
        }
    }

    private fun tableNames(sqlite: SupportSQLiteDatabase): List<String> {
        val result = mutableListOf<String>()
        sqlite.query(
            "SELECT name FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'android_%' AND name NOT LIKE 'room_%' AND name != 'sqlite_sequence'"
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.getString(0))
        }
        return result.sorted()
    }

    private fun countRows(sqlite: SupportSQLiteDatabase): Int = tableNames(sqlite).sumOf { table ->
        sqlite.query("SELECT COUNT(*) FROM ${quote(table)}").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
    }

    private fun resolveDestination(requestedPath: String?): File {
        if (requestedPath.isNullOrBlank()) {
            return File(context.filesDir, "backups/backup-${System.currentTimeMillis()}.btb").canonicalFile
        }
        return resolveAllowed(File(requestedPath))
    }

    private fun resolveExisting(path: String): File {
        val file = resolveAllowed(File(path))
        require(file.isFile) { "Backup file does not exist" }
        return file
    }

    private fun resolveAllowed(file: File): File {
        val canonical = file.canonicalFile
        val roots = listOfNotNull(
            context.filesDir.canonicalFile,
            context.getExternalFilesDir(null)?.canonicalFile,
        )
        require(roots.any { root -> canonical.path.startsWith(root.path + File.separator) }) {
            "Choose a file inside BT BIOS private app storage"
        }
        return canonical
    }

    private fun quote(identifier: String): String {
        require(IDENTIFIER.matches(identifier)) { "Invalid SQL identifier" }
        return "\"$identifier\""
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val FORMAT = "btbios-backup"
        private const val MAX_BACKUP_BYTES = 1_000_000_000L
        private val MAGIC = byteArrayOf(0x42, 0x54, 0x42, 0x31) // BTB1
        private val IDENTIFIER = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    }
}
