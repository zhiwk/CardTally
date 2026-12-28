package com.example.cardtally.state

import android.os.Bundle

data class AgentScreenState(
    val activeSessionId: Long,
    val composerText: String,
    val isSessionDrawerOpen: Boolean,
    val messageScrollPosition: Int,
    val messageScrollOffset: Int,
    val sessionScrollPosition: Int,
    val sessionScrollOffset: Int,
    val pageLedgerId: Long = 0L,
    val showingArchivedSessions: Boolean = false,
    val readOnlyBackingLedgerId: Long = 0L,
    val isTransientSession: Boolean = false
) {
    fun writeTo(bundle: Bundle) {
        bundle.putLong(KEY_ACTIVE_SESSION_ID, activeSessionId)
        bundle.putString(KEY_COMPOSER_TEXT, composerText)
        bundle.putBoolean(KEY_DRAWER_OPEN, isSessionDrawerOpen)
        bundle.putInt(KEY_MESSAGE_SCROLL_POSITION, messageScrollPosition)
        bundle.putInt(KEY_MESSAGE_SCROLL_OFFSET, messageScrollOffset)
        bundle.putInt(KEY_SESSION_SCROLL_POSITION, sessionScrollPosition)
        bundle.putInt(KEY_SESSION_SCROLL_OFFSET, sessionScrollOffset)
        bundle.putLong(KEY_PAGE_LEDGER_ID, pageLedgerId)
        bundle.putBoolean(KEY_SHOWING_ARCHIVED_SESSIONS, showingArchivedSessions)
        bundle.putLong(KEY_READ_ONLY_BACKING_LEDGER_ID, readOnlyBackingLedgerId)
        bundle.putBoolean(KEY_TRANSIENT_SESSION, isTransientSession)
    }

    companion object {
        private const val KEY_ACTIVE_SESSION_ID = "state_active_session_id"
        private const val KEY_COMPOSER_TEXT = "state_composer_text"
        private const val KEY_DRAWER_OPEN = "state_is_session_drawer_open"
        private const val KEY_MESSAGE_SCROLL_POSITION = "state_message_scroll_position"
        private const val KEY_MESSAGE_SCROLL_OFFSET = "state_message_scroll_offset"
        private const val KEY_SESSION_SCROLL_POSITION = "state_session_scroll_position"
        private const val KEY_SESSION_SCROLL_OFFSET = "state_session_scroll_offset"
        private const val KEY_PAGE_LEDGER_ID = "state_page_ledger_id"
        private const val KEY_SHOWING_ARCHIVED_SESSIONS = "state_showing_archived_sessions"
        private const val KEY_READ_ONLY_BACKING_LEDGER_ID = "state_read_only_backing_ledger_id"
        private const val KEY_TRANSIENT_SESSION = "state_transient_session"

        fun readFrom(bundle: Bundle?): AgentScreenState {
            if (bundle == null) return AgentScreenState(0L, "", false, 0, 0, 0, 0, 0L, false, 0L, false)
            return AgentScreenState(
                bundle.getLong(KEY_ACTIVE_SESSION_ID),
                bundle.getString(KEY_COMPOSER_TEXT, ""),
                bundle.getBoolean(KEY_DRAWER_OPEN),
                bundle.getInt(KEY_MESSAGE_SCROLL_POSITION).coerceAtLeast(0),
                bundle.getInt(KEY_MESSAGE_SCROLL_OFFSET),
                bundle.getInt(KEY_SESSION_SCROLL_POSITION).coerceAtLeast(0),
                bundle.getInt(KEY_SESSION_SCROLL_OFFSET),
                bundle.getLong(KEY_PAGE_LEDGER_ID).coerceAtLeast(0L),
                bundle.getBoolean(KEY_SHOWING_ARCHIVED_SESSIONS),
                bundle.getLong(KEY_READ_ONLY_BACKING_LEDGER_ID).coerceAtLeast(0L),
                bundle.getBoolean(KEY_TRANSIENT_SESSION)
            )
        }
    }
}
