package com.example.cardtally.database

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.model.Asset
import com.example.cardtally.model.RecurringRecord
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecurringAccountAvailabilityTest {
    private lateinit var context: Context
    private lateinit var database: DatabaseHelper
    private var previousLedgerId: Long? = null

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        previousLedgerId = LedgerSession.getCurrentId(context)
        context.deleteDatabase("CardTally.db")
        database = DatabaseHelper(context)
        LedgerSession.setCurrentId(context, database.getMasterLedgerId())
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase("CardTally.db")
        LedgerSession.setCurrentId(context, previousLedgerId ?: -1L)
    }

    @Test
    fun unavailableAccountPausesOnlyItsTaskAndKeepsDueDateForRepair() {
        val assetId = database.addAsset(Asset(name = "Recurring wallet", amount = 100.0))
        val category = database.getCategoryTreeByType(0).first {
            it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id }
        }
        val due = "2026-12-25"
        val blockedId = database.saveRecurringRecord(
            RecurringRecord(
                type = 0,
                name = "Account-bound task",
                amountMinor = 100,
                categoryId = category.id,
                categoryName = category.name,
                assetId = assetId,
                assetSource = "Recurring wallet",
                frequency = RecurringRecord.DAILY,
                startDate = due,
                nextDueDate = due
            )
        )
        val independentId = database.saveRecurringRecord(
            RecurringRecord(
                type = 0,
                name = "Unlinked task",
                amountMinor = 100,
                categoryId = category.id,
                categoryName = category.name,
                frequency = RecurringRecord.DAILY,
                startDate = due,
                nextDueDate = due
            )
        )

        database.updateAssetLedgerAvailability(assetId, allLedgers = false, ledgerIds = emptySet())

        val run = database.processDueRecurringRecordsForWorker(due)
        assertEquals(1, run.generated)
        assertTrue(blockedId in run.failedTemplateIds)
        assertEquals(due, database.getRecurringRecordById(blockedId)?.nextDueDate)
        assertEquals("2026-12-26", database.getRecurringRecordById(independentId)?.nextDueDate)
        assertEquals(1, database.getAllRecords().size)

        database.updateAssetLedgerAvailability(assetId, allLedgers = true, ledgerIds = emptySet())
        assertEquals(1, database.processDueRecurringRecordsForWorker(due).generated)
        assertEquals("2026-12-26", database.getRecurringRecordById(blockedId)?.nextDueDate)
        assertEquals(2, database.getAllRecords().size)
    }
}
