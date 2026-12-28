package com.example.cardtally.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
class DatabaseHelperTodayRecordsPagingTest {

    private lateinit var databaseHelper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        databaseHelper = DatabaseHelper(context)
    }

    @After
    fun tearDown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseHelper.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun getTodayRecordsPage_returnsTodayAndExcludesYesterday() {
        databaseHelper.addRecord(record(TODAY, "today-first"))
        databaseHelper.addRecord(record(YESTERDAY, "yesterday"))
        databaseHelper.addRecord(record(TODAY, "today-second"))

        val page = databaseHelper.getTodayRecordsPage(TODAY)

        assertEquals(listOf("today-first", "today-second"), page.records.map { it.category })
        assertTrue(page.records.all { it.date == TODAY })
        assertNull(page.nextCursor)
    }

    @Test
    fun getTodayRecordsPage_returnsEmptyWhenOnlyHistoricalRecordsExist() {
        databaseHelper.addRecord(record(YESTERDAY, "historical"))

        val page = databaseHelper.getTodayRecordsPage(TODAY)

        assertTrue(page.records.isEmpty())
        assertNull(page.nextCursor)
    }

    @Test
    fun getTodayRecordsPage_returnsEmptyWhenLedgerHasNoRecords() {
        val page = databaseHelper.getTodayRecordsPage(TODAY)

        assertTrue(page.records.isEmpty())
        assertNull(page.nextCursor)
    }

    @Test
    fun getTodayRecordsPage_reachesAllRowsAcrossBoundedPagesWithoutDuplicates() {
        val todayRecordIds = (0 until TOTAL_TODAY_RECORDS).map { index ->
            databaseHelper.addRecord(record(TODAY, "today-$index"))
        }
        databaseHelper.addRecord(record(YESTERDAY, "historical"))
        todayRecordIds.forEach { recordId -> databaseHelper.updateRecordSortOrder(recordId, 1) }

        val pages = mutableListOf<List<Record>>()
        var cursor: DatabaseHelper.RecordPageCursor? = null
        do {
            val page = databaseHelper.getTodayRecordsPage(TODAY, cursor)
            pages += page.records
            cursor = page.nextCursor
        } while (cursor != null)

        val records = pages.flatten()
        assertTrue(pages.all { it.size <= DatabaseHelper.MAX_RECORD_QUERY_LIMIT })
        assertEquals(TOTAL_TODAY_RECORDS, records.size)
        assertEquals(TOTAL_TODAY_RECORDS, records.map { it.id }.distinct().size)
        assertEquals((0 until TOTAL_TODAY_RECORDS).map { "today-$it" }, records.map { it.category })
    }

    @Test
    fun fullHistorySearchPagesKeepCompleteTotals() {
        (0 until TOTAL_TODAY_RECORDS).forEach { index ->
            databaseHelper.addRecord(record(TODAY, "match-$index"))
        }
        databaseHelper.addRecord(record(YESTERDAY, "match-old"))
        databaseHelper.addRecord(record(TODAY, "unrelated"))

        val totals = databaseHelper.getSearchTotals(null, null, "match", null)
        val ids = mutableListOf<Long>()
        var cursor: DatabaseHelper.RecordListCursor? = null
        do {
            val page = databaseHelper.getRecordsPage(keyword = "match", after = cursor)
            assertTrue(page.records.size <= DatabaseHelper.MAX_RECORD_QUERY_LIMIT)
            ids += page.records.map { it.id }
            cursor = page.nextCursor
        } while (cursor != null)

        assertEquals(TOTAL_TODAY_RECORDS + 1, ids.size)
        assertEquals(ids.size, ids.distinct().size)
        assertEquals((TOTAL_TODAY_RECORDS + 1) * 100L, totals.expenseMinor)
        assertEquals(0L, totals.incomeMinor)
    }

    @Test
    fun descendingDayPagesReachEveryRecordWithoutReordering() {
        val ids = (0 until TOTAL_TODAY_RECORDS).map { index ->
            databaseHelper.addRecord(record(TODAY, "day-$index"))
        }
        ids.forEachIndexed { index, id -> databaseHelper.updateRecordSortOrder(id, index) }
        var cursor: DatabaseHelper.RecordListCursor? = null
        val seen = mutableListOf<Long>()
        do {
            val page = databaseHelper.getRecordsPage(
                TODAY, TODAY, after = cursor, descendingWithinDate = true
            )
            seen += page.records.map { it.id }
            cursor = page.nextCursor
        } while (cursor != null)

        assertEquals(ids.reversed(), seen)
    }

    @Test
    fun amountSearchSortsWholeDaysAndExpenseIncomeTransfersStably() {
        val sourceId = databaseHelper.addAsset(Asset(name = "Sort source", amount = 10_000.0))
        val destinationId = databaseHelper.addAsset(Asset(name = "Sort destination", amount = 10_000.0))
        val expenseId = databaseHelper.addRecord(
            Record(date = "2026-08-12", amount = 4000.0, category = "expense", type = 0)
        )
        val incomeId = databaseHelper.addRecord(
            Record(date = "2026-08-12", amount = 4000.0, category = "income", type = 1)
        )
        val transferId = databaseHelper.addRecord(
            Record(
                date = "2026-08-12",
                amount = 4000.0,
                category = "transfer",
                type = 2,
                assetId = sourceId,
                destinationAssetId = destinationId
            )
        )
        val smallerAmountId = databaseHelper.addRecord(
            Record(date = "2026-08-12", amount = 520.0, category = "smaller", type = 0)
        )
        databaseHelper.updateRecordSortOrder(expenseId, 4)
        databaseHelper.updateRecordSortOrder(incomeId, 4)
        databaseHelper.updateRecordSortOrder(transferId, 4)
        databaseHelper.updateRecordSortOrder(smallerAmountId, 9)
        val newerDayId = databaseHelper.addRecord(
            Record(date = "2026-08-13", amount = 4000.0, category = "newer", type = 1)
        )

        val page = databaseHelper.getSearchAmountPage()

        assertEquals(
            listOf(newerDayId, transferId, incomeId, expenseId, smallerAmountId),
            page.records.map { it.id }
        )
        assertNull(page.nextCursor)
    }

    @Test
    fun amountSearchPagesWholeDateGroupsWithoutDuplicatesOrGaps() {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val calendar = Calendar.getInstance().apply { time = format.parse("2025-01-01")!! }
        val idsByDate = linkedMapOf<String, MutableList<Long>>()
        repeat(201) { index ->
            val date = format.format(calendar.time)
            calendar.add(Calendar.DAY_OF_MONTH, 1)
            val id = databaseHelper.addRecord(
                Record(date = date, amount = (index + 1) * 100.0, category = "base-$index", type = 0)
            )
            assertTrue("base record $index must be inserted", id > 0L)
            idsByDate[date] = mutableListOf(id)
        }
        val groupedDate = idsByDate.keys.elementAt(1)
        val largeExpenseId = databaseHelper.addRecord(
            Record(date = groupedDate, amount = 4000.0, category = "large expense", type = 0)
        )
        assertTrue("large expense must be inserted", largeExpenseId > 0L)
        idsByDate.getValue(groupedDate) += largeExpenseId
        val incomeId = databaseHelper.addRecord(
            Record(date = groupedDate, amount = 520.0, category = "income", type = 1)
        )
        assertTrue("income must be inserted", incomeId > 0L)
        idsByDate.getValue(groupedDate) += incomeId

        val firstPage = databaseHelper.getSearchAmountPage()
        val secondPage = databaseHelper.getSearchAmountPage(after = firstPage.nextCursor)
        val allRecords = firstPage.records + secondPage.records

        assertEquals(200, firstPage.records.map { it.date }.distinct().size)
        assertEquals(
            idsByDate.getValue(groupedDate).toSet(),
            firstPage.records.filter { it.date == groupedDate }.map { it.id }.toSet()
        )
        assertEquals(203, allRecords.size)
        assertEquals(203, allRecords.map { it.id }.distinct().size)
        assertNull(secondPage.nextCursor)
    }

    @Test
    fun getCurrentDate_usesDeterministicStoredIsoDateFormat() {
        val originalTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val today = try {
            databaseHelper.getCurrentDate(NOW_MILLIS)
        } finally {
            TimeZone.setDefault(originalTimeZone)
        }

        assertEquals(TODAY, today)
    }

    private fun record(date: String, category: String): Record {
        return Record(date = date, amount = 1.0, category = category, type = EXPENSE_TYPE)
    }

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
        private const val EXPENSE_TYPE = 0
        private const val TOTAL_TODAY_RECORDS = 205
        private const val TODAY = "2026-08-15"
        private const val YESTERDAY = "2026-08-14"
        private const val NOW_MILLIS = 1786752000000L
    }
}
