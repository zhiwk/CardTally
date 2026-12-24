package com.example.cardtally.database

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiChatSession
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiOptionsCard
import com.example.cardtally.model.AiQueryCard
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Local persistence boundary for AI chat sessions and messages. */
internal class AiChatRepository(
    private val readableDatabase: () -> SQLiteDatabase,
    private val writableDatabase: () -> SQLiteDatabase,
    private val columns: Columns
) {
    data class Columns(
        val sessionsTable: String,
        val sessionId: String,
        val sessionTitle: String,
        val sessionCreatedAt: String,
        val sessionUpdatedAt: String,
        val messagesTable: String,
        val messageId: String,
        val messageSessionId: String,
        val messageRole: String,
        val messageContent: String,
        val messageReasoning: String,
        val messageIsError: String,
        val messageCreatedAt: String,
        val messageLocalOnly: String = "local_only"
    )

    fun addSession(title: String, createdAt: Long, updatedAt: Long, ledgerId: Long): Long {
        val values = ContentValues().apply {
            put(columns.sessionTitle, title)
            put(columns.sessionCreatedAt, createdAt)
            put(columns.sessionUpdatedAt, updatedAt)
            put("ledger_id", ledgerId)
        }
        return writableDatabase().insert(columns.sessionsTable, null, values)
    }

    fun getSessions(): List<AiChatSession> = readableDatabase().rawQuery(
        "SELECT * FROM ${columns.sessionsTable} ORDER BY ${columns.sessionUpdatedAt} DESC, ${columns.sessionId} DESC",
        null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(cursor.toSession())
        }
    }

    fun getSessionById(id: Long): AiChatSession? = readableDatabase().rawQuery(
        "SELECT * FROM ${columns.sessionsTable} WHERE ${columns.sessionId} = ?",
        arrayOf(id.toString())
    ).use { cursor -> if (cursor.moveToFirst()) cursor.toSession() else null }

    fun updateSessionTitle(id: Long, title: String, updatedAt: Long): Int = writableDatabase().update(
        columns.sessionsTable,
        ContentValues().apply {
            put(columns.sessionTitle, title)
            put(columns.sessionUpdatedAt, updatedAt)
        },
        "${columns.sessionId} = ?",
        arrayOf(id.toString())
    )

    fun touchSession(id: Long, updatedAt: Long): Int = writableDatabase().update(
        columns.sessionsTable,
        ContentValues().apply { put(columns.sessionUpdatedAt, updatedAt) },
        "${columns.sessionId} = ?",
        arrayOf(id.toString())
    )

    fun addMessage(message: AiChatMessage): Long {
        val createdAt = message.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        val db = writableDatabase()
        val id = db.insert(
            columns.messagesTable,
            null,
            ContentValues().apply {
                put(columns.messageSessionId, message.sessionId)
                put(columns.messageRole, message.role.apiValue)
                put(columns.messageContent, message.content)
                put(columns.messageReasoning, encodeSupplement(message))
                put(columns.messageIsError, if (message.isError) 1 else 0)
                put(columns.messageLocalOnly, if (message.isLocalOnly) 1 else 0)
                put(columns.messageCreatedAt, createdAt)
            }
        )
        if (id > 0L && message.sessionId > 0L) {
            db.update(
                columns.sessionsTable,
                ContentValues().apply { put(columns.sessionUpdatedAt, createdAt) },
                "${columns.sessionId} = ?",
                arrayOf(message.sessionId.toString())
            )
        }
        return id
    }

    /** Updates an already-persisted assistant message in place; never inserts a duplicate. */
    fun updateMessage(message: AiChatMessage): Int = updateMessage(writableDatabase(), message)

    /** Same-connection variant for callbacks already inside the engine's SQLite transaction. */
    fun updateMessage(db: SQLiteDatabase, message: AiChatMessage): Int {
        if (message.id <= 0L || message.sessionId <= 0L) return 0
        val updated = db.update(
            columns.messagesTable,
            ContentValues().apply {
                put(columns.messageRole, message.role.apiValue)
                put(columns.messageContent, message.content)
                put(columns.messageReasoning, encodeSupplement(message))
                put(columns.messageIsError, if (message.isError) 1 else 0)
                put(columns.messageLocalOnly, if (message.isLocalOnly) 1 else 0)
            },
            "${columns.messageId} = ? AND ${columns.messageSessionId} = ?",
            arrayOf(message.id.toString(), message.sessionId.toString())
        )
        if (updated > 0) {
            db.update(
                columns.sessionsTable,
                ContentValues().apply { put(columns.sessionUpdatedAt, System.currentTimeMillis()) },
                "${columns.sessionId} = ?",
                arrayOf(message.sessionId.toString())
            )
        }
        return updated
    }

    fun getMessages(sessionId: Long): List<AiChatMessage> = readableDatabase().rawQuery(
        "SELECT * FROM ${columns.messagesTable} WHERE ${columns.messageSessionId} = ? " +
            "ORDER BY ${columns.messageCreatedAt} ASC, ${columns.messageId} ASC",
        arrayOf(sessionId.toString())
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.toMessage()) }
    }

    private fun Cursor.toSession() = AiChatSession(
        id = getLong(column(columns.sessionId)),
        title = getString(column(columns.sessionTitle)),
        createdAt = getLong(column(columns.sessionCreatedAt)),
        updatedAt = getLong(column(columns.sessionUpdatedAt)),
        ledgerId = getColumnIndex("ledger_id").takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) }
    )

    private fun Cursor.toMessage(): AiChatMessage {
        val message = AiChatMessage(
            id = getLong(column(columns.messageId)),
            sessionId = getLong(column(columns.messageSessionId)),
            role = AiChatRole.values().firstOrNull { it.apiValue == getString(column(columns.messageRole)) }
                ?: AiChatRole.ASSISTANT,
            content = getString(column(columns.messageContent)),
            reasoning = getString(column(columns.messageReasoning)),
            isError = getInt(column(columns.messageIsError)) == 1,
            createdAt = getLong(column(columns.messageCreatedAt)),
            isLocalOnly = getInt(column(columns.messageLocalOnly)) == 1
        )
        val supplement = message.reasoning ?: return message
        if (!supplement.startsWith(ANALYSIS_PREFIX)) return message
        // A local supplement must never leak as raw metadata into the visible reasoning card,
        // even if a restored row no longer matches the expected local-only assistant shape.
        val fallback = message.copy(reasoning = null)
        if (!message.isLocalOnly || message.role != AiChatRole.ASSISTANT) return fallback
        return try {
            val data = JSONObject(supplement.removePrefix(ANALYSIS_PREFIX))
            var analysis: AiChatAnalysis? = null
            if (data.has("scope") && data.has("receipt_length")) {
                val length = data.getInt("receipt_length")
                val scope = data.getString("scope")
                if (length !in 1 until (message.content.length - 2) ||
                    !message.content.startsWith("\n\n", length) || scope.isBlank()) return fallback
                val partialScope = if (data.has("partial_scope") && !data.isNull("partial_scope")) {
                    data.optString("partial_scope").takeIf { it.isNotBlank() }
                } else null
                analysis = AiChatAnalysis(length, scope, data.getBoolean("partial"), partialScope)
            }
            val prefix = optIntOrNull(data, "transcript_prefix_length")
            if (prefix != null) {
                if (prefix !in 0..message.content.length) return fallback
                if (prefix < message.content.length &&
                    !(message.content.length >= prefix + 2 && message.content.startsWith("\n\n", prefix))) {
                    return fallback
                }
            }
            val cards = data.optJSONArray("tool_cards")?.let(::parseCards) ?: emptyList()
            val localNotice = AiLocalNotice.fromWire(data.optString("local_notice"))
            val clarification = parseClarification(data.optJSONObject("clarification"))
            val foldProcessCards = data.optBoolean("fold_process_cards", false)
            val explicitReplyRequest = data.optBoolean("explicit_reply_request", false)
            if (analysis == null && prefix == null && cards.isEmpty() &&
                localNotice == null && clarification == null && !foldProcessCards &&
                !explicitReplyRequest
            ) return fallback
            message.copy(
                reasoning = if (data.has("model_reasoning") && !data.isNull("model_reasoning")) {
                    data.getString("model_reasoning")
                } else null,
                analysis = analysis,
                toolCards = cards,
                transcriptPrefixLength = prefix,
                localNotice = localNotice,
                clarification = clarification,
                foldProcessCards = foldProcessCards,
                explicitReplyRequest = explicitReplyRequest
            )
        } catch (_: Exception) {
            fallback // The readable transcript survives missing or invalid presentation metadata.
        }
    }

    // The existing optional local supplement column travels with chat in existing backup formats.
    // Only native presentation is tagged; ordinary model reasoning and the transcript stay readable as before.
    private fun encodeSupplement(message: AiChatMessage): String? {
        val analysis = message.analysis
        val cards = message.toolCards
        val prefix = message.transcriptPrefixLength
        val localNotice = message.localNotice
        val clarification = message.clarification
        val foldProcessCards = message.foldProcessCards
        val explicitReplyRequest = message.explicitReplyRequest
        if (analysis == null && cards.isEmpty() && prefix == null && localNotice == null &&
            clarification == null && !foldProcessCards && !explicitReplyRequest
        ) return message.reasoning
        return ANALYSIS_PREFIX + JSONObject().apply {
            put("model_reasoning", message.reasoning ?: JSONObject.NULL)
            if (analysis != null) {
                put("receipt_length", analysis.receiptLength)
                put("scope", analysis.scope)
                put("partial", analysis.partial)
                put("partial_scope", analysis.partialScope ?: JSONObject.NULL)
            }
            if (prefix != null) put("transcript_prefix_length", prefix)
            if (localNotice != null) put("local_notice", localNotice.wire)
            if (clarification != null) put("clarification", clarificationJson(clarification))
            if (foldProcessCards) put("fold_process_cards", true)
            if (explicitReplyRequest) put("explicit_reply_request", true)
            if (cards.isNotEmpty()) put("tool_cards", JSONArray().apply {
                cards.forEach { put(cardJson(it)) }
            })
        }.toString()
    }

    private fun clarificationJson(card: AiClarificationCard): JSONObject = JSONObject().apply {
        put("id", card.id)
        put("ledger_id", card.ledgerId)
        put("session_id", card.sessionId)
        put("created_at_ms", card.createdAtMillis)
        put("type", card.type ?: JSONObject.NULL)
        put("date", card.date ?: JSONObject.NULL)
        put("category_id", card.categoryId ?: JSONObject.NULL)
        put("category_path", card.categoryPath ?: JSONObject.NULL)
        put("category_icon", card.categoryIcon ?: JSONObject.NULL)
        put("description", card.description ?: JSONObject.NULL)
        put("amount", card.amount ?: JSONObject.NULL)
        put("amount_hint", card.amountHint ?: JSONObject.NULL)
        put("asset_id", card.assetId ?: JSONObject.NULL)
        put("asset_name", card.assetName ?: JSONObject.NULL)
        put("asset_resolved", card.assetResolved)
        put("destination_asset_id", card.destinationAssetId ?: JSONObject.NULL)
        put("destination_asset_name", card.destinationAssetName ?: JSONObject.NULL)
        put("fee", card.fee)
        put("payment_hint", card.paymentHint ?: JSONObject.NULL)
        put("question", card.question ?: JSONObject.NULL)
    }

    private fun parseClarification(obj: JSONObject?): AiClarificationCard? {
        if (obj == null) return null
        val id = obj.optString("id").trim().takeIf { it.isNotEmpty() && it.length <= 128 } ?: return null
        val ledgerId = optPositiveLong(obj, "ledger_id") ?: return null
        val sessionId = optPositiveLong(obj, "session_id") ?: return null
        val createdAt = optPositiveLong(obj, "created_at_ms") ?: return null
        val type = optIntOrNull(obj, "type")?.takeIf { it in 0..2 }
        val date = optStringOrNull(obj, "date")?.takeIf {
            it.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
        }
        val amount = optStringOrNull(obj, "amount")?.let(::validStoredMoney)
        val amountHint = optStringOrNull(obj, "amount_hint")?.let(::validStoredMoney)
        val rawFee = if (obj.has("fee")) {
            val value = obj.opt("fee")
            if (value !is String) return null
            validStoredMoneyAllowZero(value) ?: return null
        } else null
        val fee = rawFee ?: "0.00"
        return AiClarificationCard(
            id = id,
            ledgerId = ledgerId,
            sessionId = sessionId,
            createdAtMillis = createdAt,
            type = type,
            date = date,
            categoryId = optPositiveLong(obj, "category_id"),
            categoryPath = optStringOrNull(obj, "category_path")?.take(512),
            categoryIcon = optStringOrNull(obj, "category_icon")?.take(128),
            description = optStringOrNull(obj, "description")?.take(2000),
            amount = amount,
            amountHint = amountHint,
            assetId = optPositiveLong(obj, "asset_id"),
            assetName = optStringOrNull(obj, "asset_name")?.take(256),
            assetResolved = obj.optBoolean("asset_resolved", false),
            destinationAssetId = optPositiveLong(obj, "destination_asset_id"),
            destinationAssetName = optStringOrNull(obj, "destination_asset_name")?.take(256),
            fee = fee,
            paymentHint = optStringOrNull(obj, "payment_hint")?.take(24),
            question = optStringOrNull(obj, "question")?.take(240)
        )
    }

    private fun validStoredMoney(value: String): String? =
        value.takeIf {
            it.matches(Regex("\\d+(?:\\.\\d{2})?")) &&
                (it.toBigDecimalOrNull()?.signum() ?: 0) > 0
        }

    private fun validStoredMoneyAllowZero(value: String): String? =
        value.takeIf {
            it.matches(Regex("\\d+(?:\\.\\d{2})?")) &&
                (it.toBigDecimalOrNull()?.signum() ?: -1) >= 0
        }

    private fun optPositiveLong(obj: JSONObject, key: String): Long? {
        val value = optLongOrNull(obj, key) ?: return null
        return value.takeIf { it > 0L }
    }

    private fun cardJson(card: AiToolCard): JSONObject = JSONObject().apply {
        put("type", card.type.wire)
        put("status", card.status.wire)
        put("changed_fields", JSONArray(card.changedFields))
        put("before", card.before?.let(::snapshotJson) ?: JSONObject.NULL)
        put("after", card.after?.let(::snapshotJson) ?: JSONObject.NULL)
        put("query", card.query?.let(::queryJson) ?: JSONObject.NULL)
        put("options", card.options?.let {
            JSONObject().put("ledger_name", it.ledgerName)
                .put("asset_count", it.assetCount).put("category_count", it.categoryCount)
        } ?: JSONObject.NULL)
    }

    private fun queryJson(query: AiQueryCard): JSONObject = JSONObject().apply {
        put("ledger_name", query.ledgerName)
        put("start_date", query.startDate ?: JSONObject.NULL)
        put("end_date", query.endDate ?: JSONObject.NULL)
        put("keyword", query.keyword ?: JSONObject.NULL)
        put("category_id", query.categoryId ?: JSONObject.NULL)
        put("category_path", query.categoryPath ?: JSONObject.NULL)
        put("returned_count", query.returnedCount)
        put("has_more", query.hasMore)
        put("explicit_details", query.explicitDetails)
        put("rows", JSONArray().apply { query.rows.forEach { put(snapshotJson(it)) } })
    }

    private fun snapshotJson(snapshot: AiRecordSnapshot): JSONObject = JSONObject().apply {
        put("record_id", snapshot.recordId)
        put("ledger_id", snapshot.ledgerId)
        put("ledger_name", snapshot.ledgerName)
        put("type", snapshot.type)
        put("amount", snapshot.amount)
        put("fee", snapshot.fee)
        put("date", snapshot.date)
        put("category_id", snapshot.categoryId ?: JSONObject.NULL)
        put("category_path", snapshot.categoryPath)
        put("category_name", snapshot.categoryName)
        put("category_icon", snapshot.categoryIcon ?: JSONObject.NULL)
        put("asset_id", snapshot.assetId ?: JSONObject.NULL)
        put("asset_name", snapshot.assetName ?: JSONObject.NULL)
        put("destination_asset_id", snapshot.destinationAssetId ?: JSONObject.NULL)
        put("destination_asset_name", snapshot.destinationAssetName ?: JSONObject.NULL)
        put("description", snapshot.description ?: JSONObject.NULL)
        put("anchor", snapshot.anchor)
    }

    private fun parseCards(array: JSONArray): List<AiToolCard> = buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw JSONException("card")
            add(parseCard(item))
        }
    }

    private fun parseCard(item: JSONObject): AiToolCard {
        val type = AiToolCardType.fromWire(item.optString("type")) ?: throw JSONException("type")
        val status = AiToolStatus.fromWire(item.optString("status")) ?: AiToolStatus.SUCCESS
        val changed = item.optJSONArray("changed_fields")?.let { array ->
            buildList { for (i in 0 until array.length()) add(array.getString(i)) }
        } ?: emptyList()
        val query = item.optJSONObject("query")?.let { q ->
            val rows = q.optJSONArray("rows")?.let { array ->
                buildList {
                    for (i in 0 until array.length()) {
                        add(parseSnapshot(array.optJSONObject(i) ?: throw JSONException("row")))
                    }
                }
            } ?: emptyList()
            AiQueryCard(
                ledgerName = q.optString("ledger_name"),
                startDate = optStringOrNull(q, "start_date"),
                endDate = optStringOrNull(q, "end_date"),
                keyword = optStringOrNull(q, "keyword"),
                categoryId = optLongOrNull(q, "category_id"),
                categoryPath = optStringOrNull(q, "category_path"),
                returnedCount = q.optInt("returned_count"),
                hasMore = q.optBoolean("has_more"),
                explicitDetails = q.optBoolean("explicit_details", true),
                rows = rows
            )
        }
        val options = item.optJSONObject("options")?.let {
            AiOptionsCard(it.optString("ledger_name"), it.optInt("asset_count"), it.optInt("category_count"))
        }
        return AiToolCard(
            type = type,
            status = status,
            before = item.optJSONObject("before")?.let(::parseSnapshot),
            after = item.optJSONObject("after")?.let(::parseSnapshot),
            changedFields = changed,
            query = query,
            options = options
        )
    }

    private fun parseSnapshot(item: JSONObject): AiRecordSnapshot = AiRecordSnapshot(
        recordId = item.optLong("record_id"),
        ledgerId = item.optLong("ledger_id"),
        ledgerName = item.optString("ledger_name"),
        type = item.optInt("type"),
        amount = item.optString("amount", "0.00"),
        fee = item.optString("fee", "0.00"),
        date = item.optString("date"),
        categoryId = optLongOrNull(item, "category_id"),
        categoryPath = item.optString("category_path"),
        categoryName = item.optString("category_name"),
        categoryIcon = optStringOrNull(item, "category_icon"),
        assetId = optLongOrNull(item, "asset_id"),
        assetName = optStringOrNull(item, "asset_name"),
        destinationAssetId = optLongOrNull(item, "destination_asset_id"),
        destinationAssetName = optStringOrNull(item, "destination_asset_name"),
        description = optStringOrNull(item, "description"),
        anchor = item.optString("anchor")
    )

    private fun optStringOrNull(obj: JSONObject, key: String): String? =
        if (!obj.has(key) || obj.isNull(key)) null else obj.getString(key)

    private fun optLongOrNull(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.get(key)
        if (value !is Number) throw JSONException(key)
        return value.toLong()
    }

    private fun optIntOrNull(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.get(key)
        if (value !is Number) throw JSONException(key)
        return value.toInt()
    }

    private fun Cursor.column(name: String) = getColumnIndexOrThrow(name)

    private companion object {
        const val ANALYSIS_PREFIX = "CardTally/chat-analysis/v1:"
    }
}
