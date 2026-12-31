package com.example.cardtally.util

import android.content.Context
import android.content.SharedPreferences
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.database.AssetAvailabilityRepository
import com.example.cardtally.database.RecurringProgress
import com.example.cardtally.model.AssetBalanceEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** JSON backup/merge support. Database amounts remain exact integer fen values. */
class DataTransferManager(private val context: Context) : AutoCloseable {
    data class ImportResult(
        val ledgers: Int,
        val categories: Int,
        val assets: Int,
        val records: Int,
        val recurring: Int,
        val sessions: Int,
        val skipped: Int
    )

    private val databaseHelper = DatabaseHelper(context)

    fun exportJson(): String {
        val root = JSONObject()
            .put("format", "cardtally-json")
            .put("version", JSON_VERSION)
            .put("sourceId", sourceId())
            .put("exportedAt", System.currentTimeMillis())
        root.put("tables", exportTables())
        root.put("preferences", readPreferences())
        return root.toString(2)
    }

    internal fun exportTables(includeRecurringProgress: Boolean = false): JSONObject {
        val db = databaseHelper.readableDatabase
        val tables = JSONObject()
        db.beginTransaction()
        try {
            TABLES.forEach { table ->
                val rows = readRows(db, table)
                tables.put(
                    table,
                    if (table == "ai_chat_messages") sanitizeChatMessageRows(rows) else rows
                )
            }
            if (includeRecurringProgress) {
                tables.put(RecurringProgress.TABLE, readRows(db, RecurringProgress.TABLE))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return tables
    }

    private fun sanitizeChatMessageRows(rows: JSONArray): JSONArray = JSONArray().apply {
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            put(com.example.cardtally.database.AiChatRepository.sanitizeBackupChatMessageRow(row))
        }
    }

    fun importJson(json: String): ImportResult = importLegacy(parseLegacyBackup(json))

    internal fun importLegacy(root: JSONObject): ImportResult {
        validateLegacyPreferences(root)
        validateLegacyLedgers(root)
        val tables = root.getJSONObject("tables")
        val ledgerRows = rows(tables, "ledgers")
        if (root.optInt("version", 1) >= JSON_VERSION) {
            require(ledgerRows.all { it.has("archived_at") }) { "Missing ledger archive state" }
            require(rows(tables, "recurring_records").all { it.has("archive_was_enabled") }) {
                "Missing recurring archive state"
            }
        }
        val sourceId = root.optString("sourceId").takeIf { it.isNotBlank() } ?: legacySourceId(root)
        val legacySourceLedgerIds = rows(tables, "ledgers").map { it.optLong("id", 0L) }.filter { it > 0L }.toSet()
        val db = databaseHelper.writableDatabase
        val ledgerMap = mutableMapOf<Long, Long>()
        val categoryMap = mutableMapOf<Long, Long>()
        val assetMap = mutableMapOf<Long, Long>()
        val sessionMap = mutableMapOf<Long, Long>()
        var skipped = 0
        var ledgerCount = 0
        var categoryCount = 0
        var assetCount = 0
        var recordCount = 0
        var recurringCount = 0
        var sessionCount = 0
        val newLedgerIds = mutableSetOf<Long>()
        val newAssetIds = mutableSetOf<Long>()

        db.beginTransaction()
        try {
            rows(tables, "ledgers").forEach { row ->
                val oldId = row.optLong("id", 0L)
                if (oldId <= 0L) return@forEach
                val name = row.optString("name").ifBlank { "导入账本" }
                val incomingArchived = row.has("archived_at") && !row.isNull("archived_at")
                val archivedPredicate = if (incomingArchived) "archived_at IS NOT NULL" else "archived_at IS NULL"
                val existing = db.rawQuery(
                    "SELECT id FROM ledgers WHERE name = ? AND subtitle = ? AND $archivedPredicate LIMIT 1",
                    arrayOf(name, row.optString("subtitle"))
                ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                val id = existing.takeIf { it > 0 } ?: db.insertOrThrow(
                    "ledgers", null, values(row, setOf("id"), columns(db, "ledgers"))
                )
                ledgerMap[oldId] = id
                if (existing == 0L) {
                    ledgerCount++
                    newLedgerIds += id
                }
            }

            rows(tables, "categories").forEach { row ->
                val oldId = row.optLong("id", 0L)
                if (oldId <= 0L) return@forEach
                val parent = row.optLong("parent_id", 0L).takeIf { it > 0 }?.let { categoryMap[it] }
                val name = row.optString("name").ifBlank { "其他" }
                val type = row.optInt("type", 0).coerceIn(0, 1)
                val existing = db.rawQuery(
                    "SELECT id FROM categories WHERE name = ? AND type = ? AND " +
                        "COALESCE(parent_id, 0) = ? LIMIT 1",
                    arrayOf(name, type.toString(), (parent ?: 0L).toString())
                ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                val content = values(row, setOf("id", "parent_id", "ledger_id"), columns(db, "categories"))
                content.put("name", name)
                content.put("type", type)
                if (parent == null) content.putNull("parent_id") else content.put("parent_id", parent)
                val id = existing.takeIf { it > 0 } ?: db.insertOrThrow("categories", null, content)
                categoryMap[oldId] = id
                if (existing == 0L) categoryCount++
            }

            rows(tables, "assets").forEach { row ->
                val oldId = row.optLong("id", 0L)
                if (oldId <= 0L) return@forEach
                val sourceOwnerId = row.optLong("ledger_id", 0L).takeIf { it > 0L }
                if (root.optInt("version", 1) >= 2) {
                    require(sourceOwnerId != null && ledgerMap[sourceOwnerId] != null) {
                        "Missing global asset ledger mapping"
                    }
                } else if (legacySourceLedgerIds.isNotEmpty()) {
                    val ownerId = sourceOwnerId ?: legacySourceLedgerIds.minOrNull()!!
                    require(ownerId in legacySourceLedgerIds && ledgerMap[ownerId] != null) {
                        "Missing legacy asset ledger mapping"
                    }
                }
                val mapped = db.rawQuery(
                    "SELECT local_row_id FROM backup_import_map WHERE source_id = ? AND table_name = 'assets' AND source_row_id = ?",
                    arrayOf(sourceId, oldId.toString())
                ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                if (mapped > 0L && db.rawQuery(
                        "SELECT 1 FROM assets WHERE id = ?",
                        arrayOf(mapped.toString())
                    ).use { it.moveToFirst() }
                ) {
                    assetMap[oldId] = mapped
                    return@forEach
                }
                val ledgerId = databaseHelper.getDefaultLedgerId()
                val name = row.optString("name").ifBlank { "导入资产" }
                val type = row.optInt("type", 0).coerceIn(0, 3)
                val content = values(row, setOf("id", "ledger_id"), columns(db, "assets"))
                content.put("ledger_id", ledgerId)
                content.put("name", name)
                content.put("type", type)
                val id = db.insertOrThrow("assets", null, content)
                assetMap[oldId] = id
                assetCount++
                newAssetIds += id
                db.execSQL(
                    "INSERT OR REPLACE INTO backup_import_map(source_id, table_name, source_row_id, local_row_id) VALUES (?, 'assets', ?, ?)",
                    arrayOf(sourceId, oldId.toString(), id)
                )
            }

            // Legacy JSON keeps its existing content-based merge convention. Never apply these deltas twice.
            rows(tables, "asset_balance_events").forEach { row ->
                val asset = assetMap[row.getLong("asset_id")] ?: error("Missing balance-event asset")
                val event = AssetBalanceEvent(assetId = asset, kind = row.getInt("kind"),
                    date = row.getString("date"), createdAt = row.getLong("created_at"),
                    balanceBeforeMinor = row.getLong("balance_before"), balanceAfterMinor = row.getLong("balance_after"))
                val duplicate = db.rawQuery(
                    "SELECT 1 FROM asset_balance_events WHERE asset_id = ? AND kind = ? AND date = ? " +
                        "AND created_at = ? AND balance_before = ? AND balance_after = ? LIMIT 1",
                    arrayOf(asset.toString(), event.kind.toString(), event.date, event.createdAt.toString(),
                        event.balanceBeforeMinor.toString(), event.balanceAfterMinor.toString())
                ).use { it.moveToFirst() }
                if (!duplicate) {
                    val content = values(row, setOf("id", "asset_id"), columns(db, "asset_balance_events"))
                    content.put("asset_id", asset)
                    db.insertOrThrow("asset_balance_events", null, content)
                }
            }

            val existingRecordKeys = mutableSetOf<String>()
            val existingRecords = readRows(db, "records")
            for (index in 0 until existingRecords.length()) {
                existingRecordKeys += recordKey(existingRecords.getJSONObject(index), emptyMap(), emptyMap(), emptyMap())
            }
            rows(tables, "records").forEach { row ->
                val type = row.optInt("type", 0).coerceIn(0, 2)
                val amount = row.optLong("amount", Long.MIN_VALUE)
                if (amount <= 0L) { skipped++; return@forEach }
                if (type == 2) {
                    val recordId = row.optLong("id", 0L)
                    val sourceAssetId = row.optLong("asset_id", 0L)
                    val destinationAssetId = row.optLong("destination_asset_id", 0L)
                    require(sourceAssetId > 0L && destinationAssetId > 0L) {
                        "Invalid transfer record id=$recordId: both asset references are required"
                    }
                    val mappedSourceAssetId = assetMap[sourceAssetId]
                    val mappedDestinationAssetId = assetMap[destinationAssetId]
                    require(mappedSourceAssetId != null && mappedDestinationAssetId != null) {
                        "Invalid transfer record id=$recordId: asset reference could not be mapped"
                    }
                    require(mappedSourceAssetId != mappedDestinationAssetId) {
                        "Invalid transfer record id=$recordId: transfer assets must differ"
                    }
                }
                val mapped = JSONObject(row.toString()).apply {
                    put("ledger_id", ledgerMap[optLong("ledger_id", 0L)] ?: databaseHelper.getDefaultLedgerId())
                    optLong("category_id", 0L).takeIf { it > 0 }?.let { put("category_id", categoryMap[it] ?: JSONObject.NULL) }
                    optLong("asset_id", 0L).takeIf { it > 0 }?.let { put("asset_id", assetMap[it] ?: JSONObject.NULL) }
                    optLong("destination_asset_id", 0L).takeIf { it > 0 }?.let { put("destination_asset_id", assetMap[it] ?: JSONObject.NULL) }
                    put("type", type)
                }
                val key = recordKey(mapped, emptyMap(), emptyMap(), emptyMap())
                if (!existingRecordKeys.add(key)) return@forEach
                val content = values(mapped, setOf("id"), columns(db, "records"))
                content.remove("category_id")
                mapped.optLong("category_id", 0L).takeIf { it > 0 }?.let { content.put("category_id", it) }
                content.remove("asset_id")
                mapped.optLong("asset_id", 0L).takeIf { it > 0 }?.let { content.put("asset_id", it) }
                content.remove("destination_asset_id")
                mapped.optLong("destination_asset_id", 0L).takeIf { it > 0 }?.let { content.put("destination_asset_id", it) }
                db.insertOrThrow("records", null, content)
                recordCount++
            }

            rows(tables, "recurring_records").forEach { row ->
                val oldId = row.optLong("id", 0L)
                val ledger = ledgerMap[row.optLong("ledger_id", 0L)] ?: databaseHelper.getDefaultLedgerId()
                val category = row.optLong("category_id", 0L).takeIf { it > 0 }?.let { categoryMap[it] }
                val asset = row.optLong("asset_id", 0L).takeIf { it > 0 }?.let { assetMap[it] }
                val duplicate = db.rawQuery(
                    "SELECT 1 FROM recurring_records WHERE ledger_id = ? AND name = ? AND amount = ? AND type = ? AND start_date = ? LIMIT 1",
                    arrayOf(ledger.toString(), row.optString("name"), row.optLong("amount").toString(), row.optInt("type").toString(), row.optString("start_date"))
                ).use { it.moveToFirst() }
                if (!duplicate && oldId > 0L) {
                    val content = values(row, setOf("id", "ledger_id", "category_id", "asset_id"), columns(db, "recurring_records"))
                    content.put("ledger_id", ledger)
                    if (category == null) content.putNull("category_id") else content.put("category_id", category)
                    if (asset == null) content.putNull("asset_id") else content.put("asset_id", asset)
                    db.insertOrThrow("recurring_records", null, content)
                    recurringCount++
                }
            }

            // Legacy asset-group links are not part of the current global-asset model.
            // Old JSON versions must not recreate those restrictions or stale relations.
            // Old JSON versions stored asset-group isolation. Only new-format backups restore
            // deliberate availability policies; older backups default to all ledgers.
            if (root.optInt("version", 1) >= GLOBAL_AVAILABILITY_DEFAULT_VERSION) {
                importAssetAvailability(tables, db, ledgerMap, assetMap, newLedgerIds, newAssetIds)
            }
            disableUnavailableRecurringTasks(db)

            rows(tables, "ai_chat_sessions").forEach { row ->
                val oldId = row.optLong("id", 0L)
                if (oldId <= 0L) return@forEach
                val ledger = if (row.has("ledger_id") && !row.isNull("ledger_id"))
                    requireNotNull(ledgerMap[row.getLong("ledger_id")]) else null
                val existing = db.rawQuery("SELECT id FROM ai_chat_sessions WHERE title = ? AND created_at = ? AND ledger_id IS ? LIMIT 1", arrayOf(row.optString("title"), row.optLong("created_at").toString(), ledger?.toString())).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                val content = values(row, setOf("id"), columns(db, "ai_chat_sessions"))
                if (ledger == null) content.putNull("ledger_id") else content.put("ledger_id", ledger)
                val id = existing.takeIf { it > 0 } ?: db.insertOrThrow("ai_chat_sessions", null, content)
                sessionMap[oldId] = id
                if (existing == 0L) sessionCount++
            }
            rows(tables, "ai_chat_messages").forEach { rawRow ->
                val row = com.example.cardtally.database.AiChatRepository
                    .sanitizeBackupChatMessageRow(rawRow)
                val session = sessionMap[row.optLong("session_id", 0L)] ?: return@forEach
                val duplicate = db.rawQuery("SELECT 1 FROM ai_chat_messages WHERE session_id = ? AND role = ? AND content = ? AND created_at = ? LIMIT 1", arrayOf(session.toString(), row.optString("role"), row.optString("content"), row.optLong("created_at").toString())).use { it.moveToFirst() }
                if (!duplicate) {
                    val content = values(row, setOf("id"), columns(db, "ai_chat_messages"))
                    content.put("session_id", session)
                    db.insertOrThrow("ai_chat_messages", null, content)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        writePreferences(root.optJSONObject("preferences"), ledgerMap, assetMap)
        AiAssistantSettingsHelper.clearLegacyTextDirectoryConsent(context)
        return ImportResult(ledgerCount, categoryCount, assetCount, recordCount, recurringCount, sessionCount, skipped)
    }

    override fun close() = databaseHelper.close()

    private fun importAssetAvailability(
        tables: JSONObject,
        db: android.database.sqlite.SQLiteDatabase,
        ledgerMap: Map<Long, Long>,
        assetMap: Map<Long, Long>,
        newLedgerIds: Set<Long>,
        newAssetIds: Set<Long>
    ) {
        val insertedLedgerPolicies = mutableSetOf<Long>()
        rows(tables, "ledger_asset_policy").forEach { row ->
            val ledger = ledgerMap[row.optLong("ledger_id", 0L)] ?: return@forEach
            if (ledger !in newLedgerIds) return@forEach
            val inserted = db.insertWithOnConflict(
                "ledger_asset_policy", null,
                android.content.ContentValues().apply {
                    put("ledger_id", ledger)
                    put("mode", row.optInt("mode", 1))
                },
                android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE
            ) != -1L
            if (inserted) insertedLedgerPolicies += ledger
        }
        rows(tables, "ledger_asset_allow").forEach { row ->
            val ledger = ledgerMap[row.optLong("ledger_id", 0L)] ?: return@forEach
            val asset = assetMap[row.optLong("asset_id", 0L)] ?: return@forEach
            if (ledger in insertedLedgerPolicies) db.execSQL(
                "INSERT OR IGNORE INTO ledger_asset_allow(ledger_id, asset_id) VALUES (?, ?)",
                arrayOf(ledger, asset)
            )
        }
        val insertedAssetPolicies = mutableSetOf<Long>()
        rows(tables, "asset_ledger_policy").forEach { row ->
            val asset = assetMap[row.optLong("asset_id", 0L)] ?: return@forEach
            if (asset !in newAssetIds) return@forEach
            val inserted = db.insertWithOnConflict(
                "asset_ledger_policy", null,
                android.content.ContentValues().apply {
                    put("asset_id", asset)
                    put("mode", row.optInt("mode", 1))
                },
                android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE
            ) != -1L
            if (inserted) insertedAssetPolicies += asset
        }
        rows(tables, "asset_ledger_allow").forEach { row ->
            val asset = assetMap[row.optLong("asset_id", 0L)] ?: return@forEach
            val ledger = ledgerMap[row.optLong("ledger_id", 0L)] ?: return@forEach
            if (asset in insertedAssetPolicies) db.execSQL(
                "INSERT OR IGNORE INTO asset_ledger_allow(asset_id, ledger_id) VALUES (?, ?)",
                arrayOf(asset, ledger)
            )
        }
        rows(tables, "ledger_asset_override").forEach { row ->
            val ledger = ledgerMap[row.optLong("ledger_id", 0L)] ?: return@forEach
            val asset = assetMap[row.optLong("asset_id", 0L)] ?: return@forEach
            db.execSQL(
                "INSERT OR IGNORE INTO ledger_asset_override(ledger_id, asset_id, allowed) VALUES (?, ?, ?)",
                arrayOf(ledger, asset, row.optInt("allowed", 0).coerceIn(0, 1))
            )
        }
    }

    private fun disableUnavailableRecurringTasks(db: android.database.sqlite.SQLiteDatabase) {
        val availability = AssetAvailabilityRepository({ db }, { db })
        val incompatible = db.rawQuery(
            "SELECT id, ledger_id, asset_id FROM recurring_records " +
                "WHERE enabled = 1 AND type != 2 AND asset_id IS NOT NULL",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    if (!availability.isAvailable(db, cursor.getLong(1), cursor.getLong(2))) add(id)
                }
            }
        }
        incompatible.forEach { id ->
            db.execSQL("UPDATE recurring_records SET enabled = 0 WHERE id = ?", arrayOf(id))
        }
    }

    private fun readRows(db: android.database.sqlite.SQLiteDatabase, table: String): JSONArray {
        val result = JSONArray()
        db.rawQuery("SELECT * FROM $table", null).use { cursor ->
            while (cursor.moveToNext()) {
                val row = JSONObject()
                for (index in 0 until cursor.columnCount) {
                    if (cursor.isNull(index)) row.put(cursor.getColumnName(index), JSONObject.NULL)
                    else when (cursor.getType(index)) {
                        1 -> row.put(cursor.getColumnName(index), cursor.getLong(index))
                        2 -> row.put(cursor.getColumnName(index), cursor.getDouble(index))
                        else -> row.put(cursor.getColumnName(index), cursor.getString(index))
                    }
                }
                result.put(row)
            }
        }
        return result
    }

    private fun rows(tables: JSONObject, name: String): List<JSONObject> {
        val array = tables.optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    private fun values(row: JSONObject, excluded: Set<String>, allowed: Set<String>? = null): android.content.ContentValues =
        android.content.ContentValues().also { result ->
            row.keys().forEach { key ->
                if (key !in excluded && (allowed == null || key in allowed) && !row.isNull(key)) {
                    when (val value = row.get(key)) {
                        is Number -> result.put(key, value.toString())
                        is Boolean -> result.put(key, if (value) 1 else 0)
                        else -> result.put(key, value.toString())
                    }
                }
            }
        }

    private fun columns(db: android.database.sqlite.SQLiteDatabase, table: String): Set<String> =
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
        }

    private fun recordKey(row: JSONObject, ignoredA: Map<Long, Long>, ignoredB: Map<Long, Long>, ignoredC: Map<Long, Long>): String = listOf(
        row.optLong("ledger_id"), row.optString("date"), row.optLong("amount"), row.optInt("type"),
        row.optString("description"), row.optLong("category_id"), row.optLong("asset_id"),
        row.optLong("destination_asset_id"), row.optLong("fee"), row.optString("photo_uris")
    ).joinToString("|")

    private fun readPreferences(): JSONObject {
        val result = JSONObject()
        val directory = File(context.applicationInfo.dataDir, "shared_prefs")
        directory.listFiles()?.filter { it.extension == "xml" }?.forEach { file ->
            val name = file.nameWithoutExtension
            if (name !in EXCLUDED_PREFERENCES) {
                val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                result.put(name, JSONObject().apply { prefs.all.forEach { (key, value) -> put(key, value) } })
            }
        }
        return result
    }

    private fun writePreferences(
        all: JSONObject?,
        ledgerMap: Map<Long, Long>,
        assetMap: Map<Long, Long>
    ) {
        all ?: return
        all.keys().forEach { name ->
            if (name in EXCLUDED_PREFERENCES) return@forEach
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            val values = all.optJSONObject(name) ?: return@forEach
            values.keys().forEach preference@ { key ->
                if (isNonRestorablePreferenceKey(name, key)) return@preference
                val value = values.get(key)
                val targetKey = if (name == "default_record_asset_prefs") {
                    if (key.startsWith("ledger_")) {
                        val sourceLedgerId = key.removePrefix("ledger_").substringBefore("_default_").toLongOrNull()
                            ?: return@preference
                        val localLedgerId = ledgerMap[sourceLedgerId] ?: return@preference
                        "ledger_${localLedgerId}_default_${key.substringAfter("_default_")}"
                    } else if (key.endsWith("_asset_id")) {
                        val activeLedgerId = LedgerSession.getCurrentId(context) ?: databaseHelper.getDefaultLedgerId()
                        "ledger_${activeLedgerId}_$key"
                    } else key
                } else key
                val restoredValue = if (name == "default_record_asset_prefs" &&
                    key.endsWith("_asset_id") && value is Number && value.toLong() > 0L
                ) assetMap[value.toLong()] ?: 0L else value
                when (value) {
                    is Boolean -> editor.putBoolean(targetKey, value)
                    is Number -> {
                        val type = expectedPreferenceType(name, key)
                        if (type == "int" || (type == null && prefs.all[key] is Int)) {
                            editor.putInt(targetKey, (restoredValue as Number).toInt())
                        } else {
                            editor.putLong(targetKey, (restoredValue as Number).toLong())
                        }
                    }
                    is JSONArray -> editor.putStringSet(
                        targetKey, (0 until value.length()).map { value.getString(it) }.toSet()
                    )
                    JSONObject.NULL -> editor.remove(targetKey)
                    else -> editor.putString(targetKey, value.toString())
                }
            }
            editor.apply()
        }
    }

    private fun sourceId(): String {
        val preferences = context.getSharedPreferences("backup_internal", Context.MODE_PRIVATE)
        preferences.getString("source_id", null)?.takeIf { it.isNotBlank() }?.let { return it }
        val created = UUID.randomUUID().toString()
        check(preferences.edit().putString("source_id", created).commit())
        return created
    }

    private fun legacySourceId(root: JSONObject): String {
        val tables = root.optJSONObject("tables") ?: JSONObject()
        val identities = listOf("ledgers", "assets", "records", "recurring_records", "ai_chat_sessions")
            .joinToString("|") { table ->
                val ids = rows(tables, table).map { it.optLong("id", 0L) }.sorted()
                "$table:${ids.joinToString(",")}"
            }
        val stableInput = "legacy-json:${root.optLong("exportedAt", 0L)}:$identities"
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(stableInput.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        // Format recognition only. Never construct a database helper or apply preferences here.
        internal fun parseLegacyBackup(json: String): JSONObject {
            // JSONObject alone tolerates non-JSON syntax and ignores trailing data.
            android.util.JsonReader(json.removePrefix("\uFEFF").reader()).use {
                it.skipValue()
                require(it.peek() == android.util.JsonToken.END_DOCUMENT)
            }
            val root = JSONObject(json)
            require(root.opt("format") == "cardtally-json" && root.optInt("version", -1) in 1..JSON_VERSION)
            val tables = root.getJSONObject("tables")
            require(TABLES.any { tables.has(it) })
            tables.keys().forEach { name ->
                val rows = tables.getJSONArray(name)
                for (index in 0 until rows.length()) rows.getJSONObject(index)
            }
            validateLegacyPreferences(root)
            validateLegacyLedgers(root)
            return root
        }

        /** Every exported JSON version, including v1, carried the ledgers table. */
        private fun validateLegacyLedgers(root: JSONObject) {
            val tables = root.getJSONObject("tables")
            val ledgerArray = tables.optJSONArray("ledgers")
            val ledgerRows = if (ledgerArray == null) emptyList() else
                (0 until ledgerArray.length()).map { ledgerArray.getJSONObject(it) }
            require(ledgerRows.isNotEmpty()) { "Backup has no ledger" }
            require(ledgerRows.any { !it.has("archived_at") || it.isNull("archived_at") }) {
                "Backup has no active ledger"
            }
        }

        private fun validateLegacyPreferences(root: JSONObject) {
            if (!root.has("preferences")) return
            val preferences = root.getJSONObject("preferences")
            preferences.keys().forEach { name ->
                require(name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name)
                val values = preferences.getJSONObject(name)
                values.keys().forEach { key ->
                    require(!isNonRestorablePreferenceKey(name, key)) {
                        "Authorization state is not restorable"
                    }
                    val value = values.get(key)
                    // Legacy null means remove. Untyped integer literals can represent either Int or Long.
                    require(value === JSONObject.NULL || when (expectedPreferenceType(name, key)) {
                        "boolean" -> value is Boolean
                        "string" -> value is String
                        "int" -> value is Int || (value is Long && value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
                        "long" -> value is Int || value is Long
                        else -> value is String || value is Boolean || value is Number ||
                            (value is JSONArray && (0 until value.length()).all { value.get(it) is String })
                    }) { "Invalid legacy preference value" }
                }
            }
        }

        private const val GLOBAL_AVAILABILITY_DEFAULT_VERSION = 4
        private const val JSON_VERSION = 5
        private val EXCLUDED_PREFERENCES = setOf("beta_reset_control", "backup_internal",
            com.example.cardtally.diagnostics.AppDiagnostics.PREFERENCE_FILE)
        private val TABLES = listOf(
            "ledgers", "ledger_shared_assets", "ledger_shared_ledgers", "categories", "assets",
            "records", "record_deletion_undo", "recurring_records", "ai_chat_sessions", "ai_chat_messages", "asset_balance_events",
            "ledger_asset_policy", "ledger_asset_allow", "asset_ledger_policy", "asset_ledger_allow",
            "ledger_asset_override"
        )
    }
}
