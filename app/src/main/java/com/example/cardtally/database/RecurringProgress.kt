package com.example.cardtally.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/**
 * No row means legacy history is unknown. An empty row identifies a new template
 * that has never run. An explicit start decision is not evidence of a payment.
 */
internal data class RecurringProgress(
    val lastCompleted: String? = null,
    val effectiveFrom: String? = null
) {
    fun write(db: SQLiteDatabase, templateId: Long) {
        val values = ContentValues().apply {
            put("template_id", templateId)
            put("last_completed", lastCompleted)
            put("effective_from", effectiveFrom)
        }
        check(db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE) == templateId)
    }

    companion object {
        const val TABLE = "recurring_progress"
        const val CREATE_TABLE_SQL = "CREATE TABLE IF NOT EXISTS $TABLE (" +
            "template_id INTEGER PRIMARY KEY REFERENCES recurring_records(id) ON DELETE CASCADE, " +
            "last_completed TEXT, effective_from TEXT)"

        fun read(db: SQLiteDatabase, templateId: Long): RecurringProgress? =
            db.rawQuery(
                "SELECT last_completed, effective_from FROM $TABLE WHERE template_id = ?",
                arrayOf(templateId.toString())
            ).use { cursor ->
                if (cursor.moveToFirst()) RecurringProgress(cursor.getString(0), cursor.getString(1)) else null
            }
    }
}
