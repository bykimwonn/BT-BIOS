package com.btsoftware.bios.core.data

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Executes a statement through the cursor API and drains its result.
 *
 * Android's SQLite/SQLCipher `execSQL` rejects statements that return rows.
 * Some PRAGMA setters return the new value, and some DDL statements can also
 * be prepared with a result column. A cursor works for both cases; stepping it
 * is necessary so the statement actually runs even when it has no rows.
 */
internal fun SupportSQLiteDatabase.executeStatement(sql: String) {
    query(sql).use { cursor ->
        while (cursor.moveToNext()) {
            // Deliberately discard values. The statement, not its result, is
            // the operation required here (notably PRAGMA secure_delete=ON).
        }
    }
}
