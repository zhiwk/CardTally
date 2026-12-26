package com.example.cardtally.database

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.cardtally.ai.AgentLegacyGreeting
import com.example.cardtally.ai.AiChatArchivePolicy
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiChatSession
import com.example.cardtally.model.AiChatSessionPreview
import com.example.cardtally.model.AiAggregateCard
import com.example.cardtally.model.AiAggregateCategory
import com.example.cardtally.model.AiAggregatePeriod
import com.example.cardtally.model.AiAggregateRecord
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
        val messageLocalOnly: String = "local_only",
        val sessionArchivedAt: String = "archived_at",
        val sessionRestoredAt: String = "restored_at"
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

    private val legacyGreetingContentsSql: String by lazy {
        AgentLegacyGreeting.contents.joinToString(prefix = "(", postfix = ")") {
            "'" + it.replace("'", "''") + "'"
        }
    }

    private fun realMessagePredicate(alias: String): String {
        val prefix = "$alias."
        val firstMessageOfSession =
            "SELECT MIN(first_msg.${columns.messageId}) FROM ${columns.messagesTable} first_msg " +
                "WHERE first_msg.${columns.messageSessionId} = ${prefix}${columns.messageSessionId}"
        return "NOT (${prefix}${columns.messageRole} = '${AiChatRole.ASSISTANT.apiValue}' " +
            "AND COALESCE(${prefix}${columns.messageIsError}, 0) = 0 " +
            "AND COALESCE(${prefix}${columns.messageLocalOnly}, 0) = 0 " +
            "AND (${prefix}${columns.messageReasoning} IS NULL " +
                "OR TRIM(${prefix}${columns.messageReasoning}) = '') " +
            "AND ${prefix}${columns.messageContent} IN $legacyGreetingContentsSql " +
            "AND ${prefix}${columns.messageId} = ($firstMessageOfSession))"
    }

    fun getSessions(archived: Boolean = false): List<AiChatSession> = readableDatabase().rawQuery(
        "SELECT s.*, m.last_message_at FROM ${columns.sessionsTable} s " +
            "LEFT JOIN (" +
            "SELECT msg.${columns.messageSessionId} AS message_session_id, " +
            "MAX(msg.${columns.messageCreatedAt}) AS last_message_at " +
            "FROM ${columns.messagesTable} msg WHERE ${realMessagePredicate("msg")} " +
            "GROUP BY msg.${columns.messageSessionId}) m " +
            "ON m.message_session_id = s.${columns.sessionId} " +
            "WHERE ${if (archived) "COALESCE(s.${columns.sessionArchivedAt}, 0) > 0"
                else "COALESCE(s.${columns.sessionArchivedAt}, 0) = 0"} " +
            "ORDER BY CASE WHEN m.last_message_at IS NULL THEN 1 ELSE 0 END ASC, " +
            "COALESCE(m.last_message_at, s.${columns.sessionCreatedAt}) DESC, " +
            "s.${columns.sessionCreatedAt} DESC, s.${columns.sessionId} DESC",
        null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(cursor.toSession())
        }
    }

    /**
     * One read-only query for the cross-ledger drawer. Both the effective activity
     * time and preview come from the last real message, never a legacy greeting.
     */
    fun getSessionPreviews(archived: Boolean = false): List<AiChatSessionPreview> {
        val previewFields = listOf(
            columns.messageId,
            columns.messageSessionId,
            columns.messageRole,
            columns.messageContent,
            columns.messageReasoning,
            columns.messageIsError,
            columns.messageCreatedAt,
            columns.messageLocalOnly
        ).joinToString(", ") { "last_message.$it AS preview_$it" }
        val archiveWhere = if (archived) {
            "COALESCE(s.${columns.sessionArchivedAt}, 0) > 0"
        } else {
            "COALESCE(s.${columns.sessionArchivedAt}, 0) = 0"
        }
        val sql = "SELECT s.*, last_message.${columns.messageCreatedAt} AS last_message_at, " +
            "$previewFields FROM ${columns.sessionsTable} s " +
            "LEFT JOIN ${columns.messagesTable} last_message ON " +
            "last_message.${columns.messageId} = (" +
            "SELECT candidate.${columns.messageId} FROM ${columns.messagesTable} candidate " +
            "WHERE candidate.${columns.messageSessionId} = s.${columns.sessionId} " +
            "AND ${realMessagePredicate("candidate")} " +
            "ORDER BY candidate.${columns.messageCreatedAt} DESC, " +
            "candidate.${columns.messageId} DESC LIMIT 1) " +
            "WHERE $archiveWhere " +
            "ORDER BY CASE WHEN last_message.${columns.messageId} IS NULL THEN 1 ELSE 0 END ASC, " +
            "last_message.${columns.messageCreatedAt} DESC, " +
            "s.${columns.sessionCreatedAt} DESC, s.${columns.sessionId} DESC"
        return readableDatabase().rawQuery(sql, null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val session = cursor.toSession()
                    val messageIdColumn = cursor.getColumnIndex("preview_${columns.messageId}")
                    val message = if (messageIdColumn < 0 || cursor.isNull(messageIdColumn)) {
                        null
                    } else {
                        cursor.toMessage { "preview_$it" }
                    }
                    add(AiChatSessionPreview(session, message))
                }
            }
        }
    }

    fun getSessionById(id: Long): AiChatSession? = readableDatabase().rawQuery(
        "SELECT s.*, (SELECT MAX(m.${columns.messageCreatedAt}) FROM ${columns.messagesTable} m " +
            "WHERE m.${columns.messageSessionId} = s.${columns.sessionId} " +
            "AND ${realMessagePredicate("m")}) AS last_message_at " +
            "FROM ${columns.sessionsTable} s WHERE s.${columns.sessionId} = ?",
        arrayOf(id.toString())
    ).use { cursor -> if (cursor.moveToFirst()) cursor.toSession() else null }

    fun updateSessionTitle(id: Long, title: String): Int = writableDatabase().update(
        columns.sessionsTable,
        ContentValues().apply { put(columns.sessionTitle, title) },
        "${columns.sessionId} = ?",
        arrayOf(id.toString())
    )

    fun archiveSession(id: Long, ledgerId: Long, archivedAt: Long): Boolean {
        if (id <= 0L || archivedAt <= 0L) return false
        return writableDatabase().update(
            columns.sessionsTable,
            ContentValues().apply { put(columns.sessionArchivedAt, archivedAt) },
            "${columns.sessionId} = ? AND (ledger_id IS NULL OR ledger_id = ?) " +
                "AND COALESCE(${columns.sessionArchivedAt}, 0) = 0",
            arrayOf(id.toString(), ledgerId.toString())
        ) == 1
    }

    fun unarchiveSession(id: Long, ledgerId: Long, restoredAt: Long): Boolean {
        if (id <= 0L || restoredAt <= 0L) return false
        return writableDatabase().update(
            columns.sessionsTable,
            ContentValues().apply {
                put(columns.sessionArchivedAt, 0L)
                put(columns.sessionRestoredAt, restoredAt)
            },
            "${columns.sessionId} = ? AND (ledger_id IS NULL OR ledger_id = ?) " +
                "AND COALESCE(${columns.sessionArchivedAt}, 0) > 0",
            arrayOf(id.toString(), ledgerId.toString())
        ) == 1
    }

    /**
     * Archives quiet sessions across all ledgers in one statement. Only the archive
     * timestamp changes; messages, last-message time, records, images and audit stay intact.
     */
    fun archiveEligibleSessions(
        nowMillis: Long,
        retentionDays: Int,
        protectedSessionIds: Set<Long>
    ): Int {
        if (!AiChatArchivePolicy.isValidDays(retentionDays) || nowMillis <= 0L) return 0
        val cutoff = AiChatArchivePolicy.cutoffMillis(nowMillis, retentionDays)
        val protectedIds = protectedSessionIds.filter { it > 0L }.distinct().sorted()
        val protectedClause = if (protectedIds.isEmpty()) "" else
            " AND ${columns.sessionId} NOT IN (${protectedIds.joinToString(",") { "?" }})"
        val realNow = "(SELECT MAX(m2.${columns.messageCreatedAt}) FROM ${columns.messagesTable} m2 " +
            "WHERE m2.${columns.messageSessionId} = ${columns.sessionsTable}.${columns.sessionId} " +
            "AND ${realMessagePredicate("m2")})"
        val sql = "UPDATE ${columns.sessionsTable} SET ${columns.sessionArchivedAt} = ? " +
            "WHERE COALESCE(${columns.sessionArchivedAt}, 0) = 0" +
            protectedClause +
            " AND EXISTS (SELECT 1 FROM ${columns.messagesTable} m " +
            "WHERE m.${columns.messageSessionId} = ${columns.sessionsTable}.${columns.sessionId} " +
            "AND ${realMessagePredicate("m")})" +
            " AND MAX($realNow, COALESCE(${columns.sessionRestoredAt}, 0)) <= ?"
        val statement = writableDatabase().compileStatement(sql)
        return try {
            var index = 1
            statement.bindLong(index++, nowMillis)
            protectedIds.forEach { statement.bindLong(index++, it) }
            statement.bindLong(index, cutoff)
            statement.executeUpdateDelete()
        } finally {
            statement.close()
        }
    }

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
            syncSessionLastMessageTime(db, message.sessionId)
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
                if (message.createdAt > 0L) put(columns.messageCreatedAt, message.createdAt)
            },
            "${columns.messageId} = ? AND ${columns.messageSessionId} = ?",
            arrayOf(message.id.toString(), message.sessionId.toString())
        )
        if (updated > 0) {
            syncSessionLastMessageTime(db, message.sessionId)
        }
        return updated
    }

    private fun syncSessionLastMessageTime(db: SQLiteDatabase, sessionId: Long) {
        db.execSQL(
            "UPDATE ${columns.sessionsTable} SET ${columns.sessionUpdatedAt} = COALESCE(" +
                "(SELECT MAX(m.${columns.messageCreatedAt}) FROM ${columns.messagesTable} m " +
                "WHERE m.${columns.messageSessionId} = ? AND ${realMessagePredicate("m")}), 0) " +
                "WHERE ${columns.sessionId} = ?",
            arrayOf(sessionId.toString(), sessionId.toString())
        )
    }

    fun getMessages(sessionId: Long): List<AiChatMessage> = readableDatabase().rawQuery(
        "SELECT * FROM ${columns.messagesTable} WHERE ${columns.messageSessionId} = ? " +
            "ORDER BY ${columns.messageCreatedAt} ASC, ${columns.messageId} ASC",
        arrayOf(sessionId.toString())
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.toMessage()) }
    }

    fun deleteSession(sessionId: Long, allowedLedgerId: Long? = null): Boolean {
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val selection = if (allowedLedgerId == null) {
                "${columns.sessionId} = ?"
            } else {
                "${columns.sessionId} = ? AND (ledger_id IS NULL OR ledger_id = ?)"
            }
            val args = if (allowedLedgerId == null) arrayOf(sessionId.toString())
            else arrayOf(sessionId.toString(), allowedLedgerId.toString())
            val owned = db.rawQuery(
                "SELECT 1 FROM ${columns.sessionsTable} WHERE $selection LIMIT 1", args
            ).use { it.moveToFirst() }
            if (!owned) {
                db.setTransactionSuccessful()
                return false
            }
            db.delete(columns.messagesTable, "${columns.messageSessionId} = ?", arrayOf(sessionId.toString()))
            val deleted = db.delete(columns.sessionsTable, selection, args)
            db.setTransactionSuccessful()
            deleted > 0
        } finally {
            db.endTransaction()
        }
    }

    fun getLocalThumbnailTokens(): Set<String> = readableDatabase().rawQuery(
        "SELECT ${columns.messageReasoning} FROM ${columns.messagesTable} " +
            "WHERE ${columns.messageRole} = ? AND ${columns.messageReasoning} LIKE ?",
        arrayOf(AiChatRole.USER.apiValue, "$ANALYSIS_PREFIX%")
    ).use { cursor ->
        buildSet {
            while (cursor.moveToNext()) {
                localThumbnailTokenFromSupplement(cursor.getString(0))?.let(::add)
            }
        }
    }

    private fun Cursor.toSession(): AiChatSession {
        val lastMessageIndex = getColumnIndex("last_message_at")
        val lastMessageAt = if (lastMessageIndex >= 0 && !isNull(lastMessageIndex)) {
            getLong(lastMessageIndex)
        } else {
            0L
        }
        return AiChatSession(
            id = getLong(column(columns.sessionId)),
            title = getString(column(columns.sessionTitle)),
            createdAt = getLong(column(columns.sessionCreatedAt)),
            updatedAt = lastMessageAt,
            ledgerId = getColumnIndex("ledger_id").takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) },
            archivedAt = optionalLong(columns.sessionArchivedAt),
            restoredAt = optionalLong(columns.sessionRestoredAt)
        )
    }

    private fun Cursor.optionalLong(name: String): Long {
        val index = getColumnIndex(name)
        return if (index >= 0 && !isNull(index)) getLong(index) else 0L
    }

    private fun Cursor.toMessage(columnName: (String) -> String = { it }): AiChatMessage {
        val message = AiChatMessage(
            id = getLong(column(columnName(columns.messageId))),
            sessionId = getLong(column(columnName(columns.messageSessionId))),
            role = AiChatRole.values().firstOrNull { it.apiValue == getString(column(columnName(columns.messageRole))) }
                ?: AiChatRole.ASSISTANT,
            content = getString(column(columnName(columns.messageContent))),
            reasoning = getString(column(columnName(columns.messageReasoning))),
            isError = getInt(column(columnName(columns.messageIsError))) == 1,
            createdAt = getLong(column(columnName(columns.messageCreatedAt))),
            isLocalOnly = getInt(column(columnName(columns.messageLocalOnly))) == 1
        )
        val supplement = message.reasoning ?: return message
        if (!supplement.startsWith(ANALYSIS_PREFIX)) return message
        // A local supplement must never leak as raw metadata into the visible reasoning card,
        // even if a restored row no longer matches the expected local-only assistant shape.
        val fallback = message.copy(reasoning = null)
        if (message.role == AiChatRole.USER) {
            return try {
                val data = JSONObject(supplement.removePrefix(ANALYSIS_PREFIX))
                val thumbnail = data.optString("local_thumbnail", "")
                    .takeIf { isValidLocalThumbnailToken(it) }
                message.copy(reasoning = null, localThumbnail = thumbnail)
            } catch (_: Exception) {
                fallback
            }
        }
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
                explicitReplyRequest = explicitReplyRequest,
                localThumbnail = null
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
        val localThumbnail = message.localThumbnail?.takeIf {
            message.role == AiChatRole.USER && isValidLocalThumbnailToken(it)
        }
        if (analysis == null && cards.isEmpty() && prefix == null && localNotice == null &&
            clarification == null && !foldProcessCards && !explicitReplyRequest &&
            localThumbnail == null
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
            if (localThumbnail != null) put("local_thumbnail", localThumbnail)
            if (cards.isNotEmpty()) put("tool_cards", JSONArray().apply {
                cards.forEach { put(cardJson(it)) }
            })
        }.toString()
    }

    private fun localThumbnailTokenFromSupplement(raw: String?): String? {
        if (raw == null || !raw.startsWith(ANALYSIS_PREFIX)) return null
        return try {
            JSONObject(raw.removePrefix(ANALYSIS_PREFIX)).optString("local_thumbnail", "")
                .takeIf { isValidLocalThumbnailToken(it) }
        } catch (_: Exception) {
            null
        }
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
        put("category_hint", card.categoryHint ?: JSONObject.NULL)
        put("category_icon", card.categoryIcon ?: JSONObject.NULL)
        put("category_suggested", card.categorySuggested)
        put("category_suggestion_ids", JSONArray(card.categorySuggestionIds))
        put("category_suggestion_paths", JSONArray(card.categorySuggestionPaths))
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
        put("vision_candidate", card.isVisionCandidate)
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
            categoryHint = optStringOrNull(obj, "category_hint")?.take(64),
            categoryIcon = optStringOrNull(obj, "category_icon")?.take(128),
            categorySuggested = obj.optBoolean("category_suggested", false),
            categorySuggestionIds = obj.optJSONArray("category_suggestion_ids")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    val value = array.optLong(index, 0L)
                    value.takeIf { it > 0L }
                }.distinct().take(100)
            } ?: emptyList(),
            categorySuggestionPaths = obj.optJSONArray("category_suggestion_paths")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    array.optString(index).takeIf { it.isNotBlank() }?.take(512)
                }.distinct().take(100)
            } ?: emptyList(),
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
            question = optStringOrNull(obj, "question")?.take(240),
            isVisionCandidate = obj.optBoolean("vision_candidate", false)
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
        put("aggregate", card.aggregate?.let(::aggregateJson) ?: JSONObject.NULL)
        put("options", card.options?.let {
            JSONObject().put("ledger_name", it.ledgerName)
                .put("asset_count", it.assetCount).put("category_count", it.categoryCount)
        } ?: JSONObject.NULL)
    }

    private fun aggregateJson(card: AiAggregateCard): JSONObject = JSONObject().apply {
        put("operation", card.operation)
        put("measure", card.measure)
        put("ledger_name", card.ledgerName)
        put("start_date", card.startDate)
        put("end_date", card.endDate)
        put("requested_limit", card.requestedLimit)
        put("compare_start_date", card.compareStartDate ?: JSONObject.NULL)
        put("compare_end_date", card.compareEndDate ?: JSONObject.NULL)
        put("category_paths", JSONArray(card.categoryPaths))
        put("account_names", JSONArray(card.accountNames))
        put("keyword", card.keyword ?: JSONObject.NULL)
        put("min_amount", card.minAmount ?: JSONObject.NULL)
        put("max_amount", card.maxAmount ?: JSONObject.NULL)
        put("matched_count", card.matchedCount)
        put("scanned_count", card.scannedCount)
        put("complete", card.complete)
        put("total_yuan", card.totalYuan ?: JSONObject.NULL)
        put("average_yuan", card.averageYuan ?: JSONObject.NULL)
        put("denominator_count", card.denominatorCount ?: JSONObject.NULL)
        put("calendar_day_count", card.calendarDayCount ?: JSONObject.NULL)
        put("difference_yuan", card.differenceYuan ?: JSONObject.NULL)
        put("percent_change", card.percentChange ?: JSONObject.NULL)
        put("base_was_zero", card.baseWasZero)
        put("ties_truncated", card.tiesTruncated)
        put("ranked_records", JSONArray().apply {
            card.rankedRecords.forEach {
                put(JSONObject().put("snapshot", snapshotJson(it.snapshot)).put("value_yuan", it.valueYuan))
            }
        })
        put("ranked_categories", JSONArray().apply {
            card.rankedCategories.forEach {
                put(
                    JSONObject().put("category_id", it.categoryId)
                        .put("category_path", it.categoryPath)
                        .put("record_count", it.recordCount)
                        .put("total_yuan", it.totalYuan)
                )
            }
        })
        put("compared_periods", JSONArray().apply {
            card.comparedPeriods.forEach {
                put(
                    JSONObject().put("start_date", it.startDate).put("end_date", it.endDate)
                        .put("record_count", it.recordCount).put("total_yuan", it.totalYuan)
                )
            }
        })
    }

    private fun parseAggregate(obj: JSONObject): AiAggregateCard {
        val records = obj.optJSONArray("ranked_records")?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: throw JSONException("aggregate row")
                    add(
                        AiAggregateRecord(
                            snapshot = parseSnapshot(item.getJSONObject("snapshot")),
                            valueYuan = item.getString("value_yuan")
                        )
                    )
                }
            }
        } ?: emptyList()
        val categories = obj.optJSONArray("ranked_categories")?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: throw JSONException("aggregate category")
                    add(
                        AiAggregateCategory(
                            categoryId = optPositiveLong(item, "category_id")
                                ?: throw JSONException("aggregate category id"),
                            categoryPath = item.optString("category_path"),
                            recordCount = item.optInt("record_count"),
                            totalYuan = item.optString("total_yuan")
                        )
                    )
                }
            }
        } ?: emptyList()
        val periods = obj.optJSONArray("compared_periods")?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: throw JSONException("aggregate period")
                    add(
                        AiAggregatePeriod(
                            startDate = item.getString("start_date"),
                            endDate = item.getString("end_date"),
                            recordCount = item.optInt("record_count"),
                            totalYuan = item.optString("total_yuan")
                        )
                    )
                }
            }
        } ?: emptyList()
        return AiAggregateCard(
            operation = obj.getString("operation"),
            measure = obj.getString("measure"),
            ledgerName = obj.optString("ledger_name"),
            startDate = obj.getString("start_date"),
            endDate = obj.getString("end_date"),
            requestedLimit = obj.optInt("requested_limit", 1),
            compareStartDate = optStringOrNull(obj, "compare_start_date"),
            compareEndDate = optStringOrNull(obj, "compare_end_date"),
            categoryPaths = parseStringArray(obj.optJSONArray("category_paths")),
            accountNames = parseStringArray(obj.optJSONArray("account_names")),
            keyword = optStringOrNull(obj, "keyword"),
            minAmount = optStringOrNull(obj, "min_amount"),
            maxAmount = optStringOrNull(obj, "max_amount"),
            matchedCount = obj.optInt("matched_count"),
            scannedCount = obj.optInt("scanned_count"),
            complete = obj.optBoolean("complete"),
            totalYuan = optStringOrNull(obj, "total_yuan"),
            averageYuan = optStringOrNull(obj, "average_yuan"),
            denominatorCount = optIntOrNull(obj, "denominator_count"),
            calendarDayCount = optIntOrNull(obj, "calendar_day_count"),
            differenceYuan = optStringOrNull(obj, "difference_yuan"),
            percentChange = optStringOrNull(obj, "percent_change"),
            baseWasZero = obj.optBoolean("base_was_zero"),
            rankedRecords = records,
            rankedCategories = categories,
            comparedPeriods = periods,
            tiesTruncated = obj.optBoolean("ties_truncated")
        )
    }

    private fun parseStringArray(array: JSONArray?): List<String> = array?.let {
        buildList { for (index in 0 until it.length()) add(it.getString(index)) }
    } ?: emptyList()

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
        val aggregate = item.optJSONObject("aggregate")?.let(::parseAggregate)
        return AiToolCard(
            type = type,
            status = status,
            before = item.optJSONObject("before")?.let(::parseSnapshot),
            after = item.optJSONObject("after")?.let(::parseSnapshot),
            changedFields = changed,
            query = query,
            options = options,
            aggregate = aggregate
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

    companion object {
        const val ANALYSIS_PREFIX = "CardTally/chat-analysis/v1:"
        private val LOCAL_THUMBNAIL_PATTERN = Regex("[0-9a-f]{32}")

        fun isValidLocalThumbnailToken(token: String?): Boolean =
            token != null && LOCAL_THUMBNAIL_PATTERN.matches(token)

        /** Removes the local-only image token before chat rows leave the device in backups. */
        fun sanitizeSupplementForBackup(raw: String?): String? {
            if (raw == null || !raw.startsWith(ANALYSIS_PREFIX)) return raw
            return try {
                val data = JSONObject(raw.removePrefix(ANALYSIS_PREFIX))
                if (!data.has("local_thumbnail")) return raw
                data.remove("local_thumbnail")
                val remaining = data.keys().asSequence().toList()
                if (remaining.isEmpty() ||
                    (remaining.size == 1 && remaining.single() == "model_reasoning" &&
                        data.isNull("model_reasoning"))
                ) null else ANALYSIS_PREFIX + data.toString()
            } catch (_: Exception) {
                if (raw.contains("\"local_thumbnail\"")) null else raw
            }
        }

        fun sanitizeBackupChatMessageRow(row: JSONObject): JSONObject {
            val copy = JSONObject(row.toString())
            if (!copy.has("reasoning_content") || copy.isNull("reasoning_content")) return copy
            val cleaned = sanitizeSupplementForBackup(copy.optString("reasoning_content"))
            if (cleaned == null) copy.put("reasoning_content", JSONObject.NULL)
            else copy.put("reasoning_content", cleaned)
            return copy
        }
    }
}
