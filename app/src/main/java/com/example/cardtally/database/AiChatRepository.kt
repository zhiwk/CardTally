package com.example.cardtally.database

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiChatSession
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
        if (message.sessionId > 0L) {
            db.update(
                columns.sessionsTable,
                ContentValues().apply { put(columns.sessionUpdatedAt, createdAt) },
                "${columns.sessionId} = ?",
                arrayOf(message.sessionId.toString())
            )
        }
        return id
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
        if (!message.isLocalOnly || message.role != AiChatRole.ASSISTANT ||
            !supplement.startsWith(ANALYSIS_PREFIX)) return message
        val fallback = message.copy(reasoning = null)
        return try {
            val data = JSONObject(supplement.removePrefix(ANALYSIS_PREFIX))
            val length = data.getInt("receipt_length")
            val scope = data.getString("scope")
            if (length !in 1 until (message.content.length - 2) ||
                !message.content.startsWith("\n\n", length) || scope.isBlank()) return fallback
            val partialScope = if (data.has("partial_scope") && !data.isNull("partial_scope")) {
                data.optString("partial_scope").takeIf { it.isNotBlank() }
            } else null
            message.copy(
                reasoning = data.opt("model_reasoning") as? String,
                analysis = AiChatAnalysis(length, scope, data.getBoolean("partial"), partialScope)
            )
        } catch (_: JSONException) {
            fallback // The readable transcript survives missing or invalid presentation metadata.
        }
    }

    // The existing optional local supplement column travels with chat in existing backup formats.
    // Only native analysis is tagged; ordinary model reasoning and the transcript stay readable as before.
    private fun encodeSupplement(message: AiChatMessage): String? {
        val analysis = message.analysis ?: return message.reasoning
        return ANALYSIS_PREFIX + JSONObject()
            .put("receipt_length", analysis.receiptLength)
            .put("scope", analysis.scope)
            .put("partial", analysis.partial)
            .put("partial_scope", analysis.partialScope ?: JSONObject.NULL)
            .put("model_reasoning", message.reasoning ?: JSONObject.NULL)
            .toString()
    }

    private fun Cursor.column(name: String) = getColumnIndexOrThrow(name)

    private companion object {
        const val ANALYSIS_PREFIX = "CardTally/chat-analysis/v1:"
    }
}
