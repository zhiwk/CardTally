package com.example.cardtally.database

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseHelperLedgerArchiveTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        helper = DatabaseHelper(context)
    }

    @After
    fun tearDown() {
        helper.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun archiveRestore_preservesHistoryAndAiOwnershipAndRejectsStaleWrites() {
        val firstId = helper.getMasterLedgerId()
        val ledgerId = helper.addLedger("Archive candidate")
        val scoped = DatabaseHelper(context, ledgerId)
        try {
            assertTrue(scoped.addRecord(Record(date = "2026-12-01", amount = 12.0, category = "Food", type = 0)) > 0L)
            val sessionId = scoped.addAiChatSession("Preserved owner")
            val enabledTaskId = insertRecurringTask(ledgerId, "Enabled before archive", enabled = true)
            val disabledTaskId = insertRecurringTask(ledgerId, "Disabled before archive", enabled = false)
            LedgerSession.setCurrentId(context, ledgerId)

            assertTrue(helper.archiveLedger(ledgerId))
            assertEquals(listOf(firstId), helper.getLedgers().map { it.id })
            assertEquals(ledgerId, helper.getArchivedLedgers().single().id)
            assertNotNull(helper.getArchivedLedgers().single().archivedAt)
            assertEquals(1, helper.getLedgerRecordCount(ledgerId))
            assertEquals(ledgerId, helper.getAiChatSessionById(sessionId)?.ledgerId)
            assertEquals(firstId, helper.getCurrentLedger()?.id)
            assertEquals(0, recurringInt(enabledTaskId, "enabled"))
            assertEquals(1, recurringInt(enabledTaskId, "archive_was_enabled"))
            assertEquals(0, recurringInt(disabledTaskId, "enabled"))
            assertEquals(0, recurringInt(disabledTaskId, "archive_was_enabled"))
            assertTrue(
                "a stale scoped helper cannot add to an archived ledger",
                scoped.addRecord(Record(date = "2026-12-02", amount = 3.0, category = "Food", type = 0)) <= 0L
            )

            assertTrue(helper.restoreLedger(ledgerId))
            assertNull(helper.getLedgers().first { it.id == ledgerId }.archivedAt)
            assertEquals(1, helper.getLedgerRecordCount(ledgerId))
            assertEquals(ledgerId, helper.getAiChatSessionById(sessionId)?.ledgerId)
            assertEquals(1, recurringInt(enabledTaskId, "enabled"))
            assertEquals(0, recurringInt(disabledTaskId, "enabled"))
            assertEquals(-1, recurringIntOrNull(disabledTaskId, "archive_was_enabled"))
        } finally {
            scoped.close()
        }
    }

    @Test
    fun lastActiveLedger_cannotBeArchivedOrDeleted() {
        val firstId = helper.getMasterLedgerId()
        assertFalse(helper.archiveLedger(firstId))
        assertFalse(helper.deleteLedgers(setOf(firstId)))
        assertEquals(listOf(firstId), helper.getLedgers().map { it.id })
    }

    @Test
    fun firstLedger_canBeDeletedWhenAnotherActiveLedgerRemains() {
        val firstId = helper.getDefaultLedgerId()
        val secondId = helper.addLedger("Replacement active ledger")

        assertEquals(DatabaseHelper.LedgerMergeFailure.NONE, helper.validateLedgerMerge(firstId, secondId))
        assertTrue(helper.deleteLedgers(setOf(firstId)))
        assertEquals(listOf(secondId), helper.getLedgers().map { it.id })
        assertEquals(secondId, helper.getDefaultLedgerId())
    }

    private fun insertRecurringTask(ledgerId: Long, name: String, enabled: Boolean): Long {
        val values = android.content.ContentValues().apply {
            put("ledger_id", ledgerId)
            put("type", 0)
            put("name", name)
            put("amount", 100L)
            put("category_name", "Food")
            put("frequency", "monthly")
            put("start_date", "2026-01-01")
            put("enabled", if (enabled) 1 else 0)
            put("next_due_date", "2026-12-01")
        }
        return helper.writableDatabase.insertOrThrow("recurring_records", null, values)
    }

    private fun recurringInt(id: Long, column: String): Int =
        recurringIntOrNull(id, column).takeIf { it >= 0 } ?: error("Missing recurring value $column")

    private fun recurringIntOrNull(id: Long, column: String): Int =
        helper.readableDatabase.rawQuery(
            "SELECT $column FROM recurring_records WHERE id = ?",
            arrayOf(id.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) -1 else cursor.getInt(0)
        }

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
    }
}
