package com.example.cardtally

import android.content.Context
import android.os.SystemClock
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.adapter.AssetHistoryAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.AssetBalanceEvent
import com.example.cardtally.model.AssetHistoryEntry
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.testing.TestLifecycleDiagnostics
import com.example.cardtally.testing.TestLifecycleDiagnosticsRule
import com.example.cardtally.testing.WindowFocusWait
import com.example.cardtally.util.AssetHistoryRefresh
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class AssetRecordsRefreshTest {
    @get:Rule
    val diagnosticsRule = TestLifecycleDiagnosticsRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var context: Context
    private lateinit var databaseHelper: DatabaseHelper
    private var assetId = 0L
    private lateinit var categoryName: String
    private var categoryId = 0L

    @Before
    fun setUp() {
        mark("before:start")
        IsolatedTestGuard.requireIsolatedBuild()
        context = instrumentation.targetContext
        context.getSharedPreferences("asset_page_preferences", Context.MODE_PRIVATE)
            .edit().putBoolean("asset_amounts_visible", true).commit()
        mark("before:delete-db-start")
        context.deleteDatabase("CardTally.db")
        mark("before:delete-db-done")
        mark("before:open-db-start")
        databaseHelper = DatabaseHelper(context)
        mark("before:add-asset-start")
        assetId = databaseHelper.addAsset(Asset(name = "Flow fixture wallet", amount = 1_000.0))
        mark("before:add-asset-done")
        mark("before:categories-start")
        val category = databaseHelper.getLeafCategoriesByType(0).first()
        categoryName = category.name
        categoryId = category.id
        mark("before:done")
    }

    @After
    fun tearDown() {
        mark("after:start")
        if (::databaseHelper.isInitialized) {
            mark("after:close-db-start")
            databaseHelper.close()
            mark("after:close-db-done")
        }
        if (::context.isInitialized) {
            mark("after:delete-db-start")
            context.deleteDatabase("CardTally.db")
            mark("after:delete-db-done")
        }
        mark("after:done")
    }

    @Test
    fun multiPageRefreshRestoresLoadedRangeAndScrollAfterEditAndDelete() {
        mark("setup-records:start")
        val recordIds = addRecords(19)
        val pinnedAssetId = databaseHelper.addAsset(Asset(name = "Pinned overview fixture", amount = 80.0))
        databaseHelper.setAssetPinned(pinnedAssetId, true)
        repeat(12) { index ->
            databaseHelper.addAsset(Asset(name = "Overview fixture $index", amount = 100.0 + index))
        }
        val overviewAssetCount = databaseHelper.getAllAssets().size
        val filterLedgerName = "Asset filter fixture ledger"
        val filterLedgerId = databaseHelper.addLedger(filterLedgerName)
        databaseHelper.updateLedgerAssetAvailability(filterLedgerId, allAssets = false, assetIds = emptySet())
        var capturedAssetPageScrollY = 0
        var capturedDetailAssetId = 0L
        var capturedDeletedAssetId = 0L
        var capturedBalanceAssetId = 0L
        mark("setup-records:done")
        mark("launch:start")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            mark("launch:done")
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            mark("load-initial-pages:start")
            onActivity(scenario, "load-initial-pages") { activity ->
                val fragment = currentAssetFragment(activity)
                val adapter = currentAdapter(activity)
                assertEquals("initial load must use the injected page limit",
                    TEST_PAGE_LIMIT, adapter.rowEntryKeys().filterNotNull().size)
                assertEquals(1, fragment.loadedPageCountForTest)
                assertTrue(fragment.loadNextPageForTest())
                assertTrue(fragment.loadNextPageForTest())
                assertEquals(3, fragment.loadedPageCountForTest)
            }
            mark("load-initial-pages:done")
            waitIdle("idle-after-load-pages")
            mark("scroll-list:start")
            onActivity(scenario, "scroll-list") { activity ->
                assertEquals(3 * TEST_PAGE_LIMIT, currentAdapter(activity).rowEntryKeys().filterNotNull().size)
                val recycler = currentRecycler(activity)
                (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(10, -7)
            }
            mark("scroll-list:done")
            waitIdle("idle-after-scroll")

            var anchor: CapturedAnchor? = null
            var deletedId = 0L
            var editedId = 0L
            mark("capture-anchor-and-open-detail:start")
            onActivity(scenario, "capture-anchor-and-open-detail") { activity ->
                mark("capture-anchor:start")
                val captured = captureAnchor(activity)
                anchor = captured
                val loadedBillIds = currentAdapter(activity).rowEntryKeys().filterNotNull()
                    .filter { it.startsWith("bill:") }
                    .map { it.removePrefix("bill:").toLong() }
                deletedId = loadedBillIds.first { "bill:$it" != captured.key }
                editedId = loadedBillIds.last { it != deletedId && "bill:$it" != captured.key }
                mark("detail-commit:start")
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, RecordDetailFragment.newInstance(deletedId))
                    .addToBackStack(null)
                    .commit()
                mark("detail-commit:queued")
            }
            mark("capture-anchor-and-open-detail:done")
            waitIdle("idle-after-open-detail")
            mark("update-delete-and-pop:start")
            onActivity(scenario, "update-delete-and-pop") { activity ->
                mark("db-delete:start")
                databaseHelper.deleteRecord(deletedId)
                mark("db-delete:done")
                val edited = requireNotNull(databaseHelper.getRecordById(editedId))
                mark("db-update:start")
                assertEquals(1, databaseHelper.updateRecord(edited.copy(amount = 123.45)))
                mark("db-update:done")
                mark("pop-back-stack:start")
                activity.supportFragmentManager.popBackStack()
                mark("pop-back-stack:queued")
            }
            mark("update-delete-and-pop:done")
            waitIdle("idle-after-refresh")
            mark("assert-restored-range:start")
            onActivity(scenario, "assert-restored-range") { activity ->
                val captured = requireNotNull(anchor)
                val fragment = currentAssetFragment(activity)
                assertEquals("restore must reload the original page count", 3, fragment.loadedPageCountForTest)
                val recycler = currentRecycler(activity)
                val adapter = currentAdapter(activity)
                val keys = adapter.rowEntryKeys().filterNotNull()
                assertEquals(expectedKeysByPaging(3), keys)
                assertEquals("refresh must not duplicate rows", keys.size, keys.toSet().size)
                assertFalse(keys.contains("bill:$deletedId"))
                assertTrue(keys.contains("bill:$editedId"))
                assertTrue(keys.contains(captured.key))

                val editedRow = adapter.rowEntryKeys().indexOf("bill:$editedId")
                val holder = adapter.onCreateViewHolder(recycler, adapter.getItemViewType(editedRow))
                adapter.onBindViewHolder(holder, editedRow)
                assertEquals("-¥123.45",
                    holder.itemView.findViewById<TextView>(R.id.text_amount).text.toString())

                val manager = recycler.layoutManager as LinearLayoutManager
                val target = adapter.rowEntryKeys().indexOf(captured.key)
                assertTrue(manager.findViewByPosition(target) != null)
                assertTrue(manager.findFirstVisibleItemPosition() <= target)
                assertTrue(manager.findLastVisibleItemPosition() >= target)
            }
            mark("assert-restored-range:done")
            mark("open-asset-overview:start")
            onActivity(scenario, "open-asset-overview") { activity ->
                activity.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(
                    R.id.bottom_navigation
                ).selectedItemId = R.id.nav_asset
            }
            awaitAssetOverview(scenario, expectedAssetCount = overviewAssetCount)
            onActivity(scenario, "hide-asset-balances") { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    as AssetFragment
                val root = fragment.requireView()
                assertTrue(fragment.loadedAssetCountForTest > 0)
                root.findViewById<View>(R.id.btn_toggle_asset_visibility).performClick()
                assertEquals("***", root.findViewById<TextView>(R.id.text_total_amount).text.toString())
                val recycler = root.findViewById<RecyclerView>(R.id.recycler_assets)
                val adapter = recycler.adapter as com.example.cardtally.adapter.AssetAdapter
                val holder = adapter.onCreateViewHolder(recycler, adapter.getItemViewType(0))
                adapter.onBindViewHolder(holder, 0)
                assertEquals("***", holder.itemView.findViewById<TextView>(R.id.text_asset_amount).text.toString())
            }
            onActivity(scenario, "open-asset-ledger-filter") { activity ->
                activity.findViewById<View>(R.id.text_asset_ledger_filter).performClick()
            }
            clickLedgerFilterOption(filterLedgerName)
            awaitAssetOverview(scenario, expectedAssetCount = 0)
            onActivity(scenario, "assert-empty-filtered-assets") { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    as AssetFragment
                assertEquals(View.VISIBLE, fragment.requireView().findViewById<View>(R.id.text_empty).visibility)
                assertEquals("***", fragment.requireView().findViewById<TextView>(R.id.text_total_amount).text.toString())
            }
            onActivity(scenario, "open-all-ledger-filter") { activity ->
                activity.findViewById<View>(R.id.text_asset_ledger_filter).performClick()
            }
            clickLedgerFilterOption(context.getString(R.string.asset_filter_all_ledgers))
            awaitAssetOverview(scenario, expectedAssetCount = overviewAssetCount)
            onActivity(scenario, "assert-unfiltered-hidden-assets") { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    as AssetFragment
                assertEquals("***", fragment.requireView().findViewById<TextView>(R.id.text_total_amount).text.toString())
                assertEquals(View.VISIBLE, fragment.requireView().findViewById<View>(R.id.card_pinned_assets).visibility)
                val adapter = fragment.requireView().findViewById<RecyclerView>(R.id.recycler_assets)
                    .adapter as com.example.cardtally.adapter.AssetAdapter
                val detailAssetId = adapter.getItemId(5)
                val deletedAssetId = adapter.getItemId(6)
                val balanceAssetId = adapter.getItemId(adapter.itemCount - 1)
                val scroll = fragment.requireView().findViewById<com.example.cardtally.view.FabScrollView>(
                    R.id.asset_content_scroll
                )
                scroll.scrollTo(0, 320)
                val holder = adapter.onCreateViewHolder(
                    fragment.requireView().findViewById(R.id.recycler_assets),
                    adapter.getItemViewType(5)
                )
                adapter.onBindViewHolder(holder, 5)
                holder.itemView.findViewById<View>(R.id.card_content).performClick()
                assertTrue(detailAssetId > 0L)
                assertTrue(balanceAssetId > 0L)
                assertTrue(scroll.scrollY > 0)
                capturedAssetPageScrollY = scroll.scrollY
                capturedDetailAssetId = detailAssetId
                capturedDeletedAssetId = deletedAssetId
                capturedBalanceAssetId = balanceAssetId
            }
            waitIdle("idle-after-asset-detail-open")
            onActivity(scenario, "update-assets-and-return-from-detail") { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    is AssetRecordsFragment)
                assertTrue(databaseHelper.adjustAssetBalance(capturedBalanceAssetId, 4_321.23))
                databaseHelper.archiveAsset(capturedDetailAssetId)
                databaseHelper.archiveAsset(capturedDeletedAssetId)
                assertTrue(databaseHelper.deleteArchivedAsset(capturedDeletedAssetId))
                assertTrue(activity.supportFragmentManager.popBackStackImmediate())
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    as AssetFragment
                assertEquals("cached rows are present synchronously on the return transaction",
                    overviewAssetCount, fragment.loadedAssetCountForTest)
                assertFalse(fragment.assetDataFreshForTest)
                assertEquals("***", fragment.requireView().findViewById<TextView>(R.id.text_total_amount).text.toString())
                assertEquals(View.VISIBLE, fragment.requireView().findViewById<View>(R.id.card_pinned_assets).visibility)
                val cachedAdapter = fragment.requireView().findViewById<RecyclerView>(R.id.recycler_assets)
                    .adapter as com.example.cardtally.adapter.AssetAdapter
                val archivedPosition = (0 until cachedAdapter.itemCount).first {
                    cachedAdapter.getItemId(it) == capturedDetailAssetId
                }
                val archivedHolder = cachedAdapter.onCreateViewHolder(
                    fragment.requireView().findViewById(R.id.recycler_assets),
                    cachedAdapter.getItemViewType(archivedPosition)
                )
                cachedAdapter.onBindViewHolder(archivedHolder, archivedPosition)
                archivedHolder.itemView.findViewById<View>(R.id.card_content).performClick()
                assertTrue("stale cached rows must not navigate before refresh",
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is AssetFragment)
            }
            awaitAssetOverview(scenario, expectedAssetCount = overviewAssetCount - 2)
            waitIdle("idle-after-refreshed-asset-detail-return")
            onActivity(scenario, "assert-refreshed-asset-detail-return") { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    as AssetFragment
                assertEquals("***", fragment.requireView().findViewById<TextView>(R.id.text_total_amount).text.toString())
                assertEquals(capturedAssetPageScrollY,
                    fragment.requireView().findViewById<com.example.cardtally.view.FabScrollView>(
                        R.id.asset_content_scroll
                    ).scrollY)
                assertEquals(4_321.23, fragment.loadedAssetAmountForTest(capturedBalanceAssetId), 0.0)
                assertFalse(fragment.loadedAssetIdsForTest.contains(capturedDetailAssetId))
                assertFalse(fragment.loadedAssetIdsForTest.contains(capturedDeletedAssetId))
                val adapter = fragment.requireView().findViewById<RecyclerView>(R.id.recycler_assets)
                    .adapter as com.example.cardtally.adapter.AssetAdapter
                val updatedPosition = (0 until adapter.itemCount).first {
                    adapter.getItemId(it) == capturedBalanceAssetId
                }
                fragment.requireView().findViewById<View>(R.id.btn_toggle_asset_visibility).performClick()
                val updatedHolder = adapter.onCreateViewHolder(
                    fragment.requireView().findViewById(R.id.recycler_assets),
                    adapter.getItemViewType(updatedPosition)
                )
                adapter.onBindViewHolder(updatedHolder, updatedPosition)
                assertEquals("¥4321.23",
                    updatedHolder.itemView.findViewById<TextView>(R.id.text_asset_amount).text.toString())
            }
            mark("open-asset-overview:done")
            mark("scenario:closing")
        }
        mark("scenario:closed")
        mark("finished")
    }

    @Test
    fun deletedAnchorFallsBackToNearbyRowAndRefreshHasNoDuplicates() {
        mark("setup-records:start")
        val recordIds = addRecords(12)
        mark("setup-records:done")
        mark("launch:start")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            mark("launch:done")
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            mark("load-pages-and-scroll:start")
            onActivity(scenario, "load-pages-and-scroll") { activity ->
                val fragment = currentAssetFragment(activity)
                assertTrue(fragment.loadNextPageForTest())
                assertTrue(fragment.loadNextPageForTest())
                assertEquals(3, fragment.loadedPageCountForTest)
                scrollToBillRow(activity, minRow = 8)
            }
            mark("load-pages-and-scroll:done")
            waitIdle("idle-after-scroll")

            var anchor: CapturedAnchor? = null
            var deletedId = 0L
            mark("capture-anchor-and-open-detail:start")
            onActivity(scenario, "capture-anchor-and-open-detail") { activity ->
                mark("capture-anchor:start")
                val captured = captureAnchor(activity)
                anchor = captured
                assertTrue("fixture anchor must be a bill", captured.key.startsWith("bill:"))
                deletedId = captured.key.removePrefix("bill:").toLong()
                assertTrue(recordIds.contains(deletedId))
                mark("detail-commit:start")
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, RecordDetailFragment.newInstance(deletedId))
                    .addToBackStack(null)
                    .commit()
                mark("detail-commit:queued")
            }
            mark("capture-anchor-and-open-detail:done")
            waitIdle("idle-after-open-detail")
            mark("delete-and-pop:start")
            onActivity(scenario, "delete-and-pop") { activity ->
                mark("db-delete:start")
                databaseHelper.deleteRecord(deletedId)
                mark("db-delete:done")
                mark("pop-back-stack:start")
                activity.supportFragmentManager.popBackStack()
                mark("pop-back-stack:queued")
            }
            mark("delete-and-pop:done")
            waitIdle("idle-after-refresh")
            mark("assert-fallback-row:start")
            onActivity(scenario, "assert-fallback-row") { activity ->
                val captured = requireNotNull(anchor)
                val fragment = currentAssetFragment(activity)
                assertEquals(3, fragment.loadedPageCountForTest)
                val recycler = currentRecycler(activity)
                val adapter = currentAdapter(activity)
                val keys = adapter.rowEntryKeys().filterNotNull()
                assertEquals(expectedKeysByPaging(3), keys)
                assertEquals(keys.size, keys.toSet().size)
                assertFalse(keys.contains(captured.key))

                val manager = recycler.layoutManager as LinearLayoutManager
                val fallbackRow = captured.row.coerceIn(0, adapter.itemCount - 1)
                assertNotNull("fallback row must still be rendered",
                    manager.findViewByPosition(fallbackRow))
                assertTrue(manager.findFirstVisibleItemPosition() <= fallbackRow)
                assertTrue(manager.findLastVisibleItemPosition() >= fallbackRow)
            }
            mark("assert-fallback-row:done")
            mark("scenario:closing")
        }
        mark("scenario:closed")
        mark("finished")
    }

    @Test
    fun assetDetailOmitsAvailabilityScopeAndKeepsHistoryFilterInteractive() {
        mark("scope-filter:start")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val prefs = context.getSharedPreferences("asset_page_preferences", Context.MODE_PRIVATE)
            val key = "asset_amounts_visible"
            val previous = prefs.all[key] as? Boolean
            try {
                prefs.edit().putBoolean(key, false).apply()
                openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
                onActivity(scenario, "hidden-balance") { activity ->
                    val root = currentAssetFragment(activity).requireView()
                    val balance = root.findViewById<TextView>(R.id.text_asset_balance)
                    val actionCard = root.findViewById<View>(R.id.asset_record_actions_card)
                    assertEquals(
                        View.VISIBLE,
                        actionCard.visibility
                    )
                    assertEquals(
                        R.id.layout_asset_records_header,
                        (actionCard.parent as View).id
                    )
                    assertEquals("***", balance.text.toString())
                    assertFalse(balance.isClickable)
                    assertTrue((root as ViewGroup).descendants.filterIsInstance<TextView>().none {
                        it.text.toString() == "适用账本" || it.text.toString() == "Applicable ledgers"
                    })
                }
            } finally {
                if (previous == null) prefs.edit().remove(key).apply()
                else prefs.edit().putBoolean(key, previous).apply()
            }
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            onActivity(scenario, "scope-filter-assert") { activity ->
                val fragment = currentAssetFragment(activity)
                val root = fragment.requireView()
                assertEquals("Flow fixture wallet",
                    root.findViewById<TextView>(R.id.text_asset_info).text.toString())
                assertTrue(root.findViewById<TextView>(R.id.text_asset_total_inclusion).text.isNotBlank())
                assertFalse(root.findViewById<View>(R.id.text_asset_total_inclusion).isClickable)
                assertTrue((root as ViewGroup).descendants.filterIsInstance<TextView>().none {
                    it.text.toString() == "适用账本" || it.text.toString() == "Applicable ledgers"
                })
                assertEquals(previous == false,
                    root.findViewById<TextView>(R.id.text_asset_balance).text.toString() == "***")
                assertTrue(root.findViewById<TextView>(R.id.text_asset_history_ledger_filter).text.isNotBlank())
                assertFalse(root.findViewById<TextView>(R.id.text_asset_history_ledger_filter)
                    .text.contains("⌄"))
                assertTrue(root.findViewById<View>(R.id.button_asset_history_ledger_filter).performClick())
            }
            waitIdle("idle-after-filter-sheet")
            onActivity(scenario, "scope-filter-still-mounted") { activity ->
                assertTrue(currentAssetFragment(activity).isAdded)
            }
        }
        mark("scope-filter:done")
    }

    @Test
    fun historyFilterListsAllCurrentLedgersAndRecoversRemovedSelectionToAll() {
        val noHistoryLedgerId = databaseHelper.addLedger("Ledger without asset history")
        databaseHelper.updateLedgerAssetAvailability(noHistoryLedgerId, allAssets = false, assetIds = emptySet())
        assertFalse(databaseHelper.isAssetAvailable(noHistoryLedgerId, assetId))
        val unlinkedRecordId = addRecords(1).single()
        databaseHelper.writableDatabase.execSQL(
            "UPDATE records SET ledger_id = 0 WHERE id = ?",
            arrayOf(unlinkedRecordId)
        )
        val initialLedgerNames = databaseHelper.getLedgers().map { it.name }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            onActivity(scenario, "all-history-ledger-options") { activity ->
                val fragment = currentAssetFragment(activity)
                assertEquals(
                    listOf(activity.getString(R.string.asset_history_filter_all)) + initialLedgerNames,
                    fragment.historyFilterLedgerNamesForTest()
                )
                fragment.selectHistoryLedgerForTest(noHistoryLedgerId)
                assertEquals(
                    "Ledger without asset history",
                    fragment.requireView().findViewById<TextView>(R.id.text_asset_history_ledger_filter)
                        .text.toString()
                )
                assertEquals(
                    activity.getString(R.string.asset_history_filter_empty),
                    fragment.requireView().findViewById<TextView>(R.id.text_empty).text.toString()
                )
            }

            scenario.recreate()
            onActivity(scenario, "selected-empty-ledger-restored") { activity ->
                val fragment = currentAssetFragment(activity)
                assertEquals(
                    "Ledger without asset history",
                    fragment.requireView().findViewById<TextView>(R.id.text_asset_history_ledger_filter)
                        .text.toString()
                )
                assertEquals(
                    activity.getString(R.string.asset_history_filter_empty),
                    fragment.requireView().findViewById<TextView>(R.id.text_empty).text.toString()
                )
            }

            assertTrue(databaseHelper.deleteLedgers(setOf(noHistoryLedgerId)))
            scenario.recreate()
            onActivity(scenario, "removed-ledger-falls-back-to-all") { activity ->
                val fragment = currentAssetFragment(activity)
                assertEquals(
                    activity.getString(R.string.asset_history_filter_all),
                    fragment.requireView().findViewById<TextView>(R.id.text_asset_history_ledger_filter)
                        .text.toString()
                )
                assertEquals(
                    activity.getString(R.string.asset_records_empty),
                    fragment.requireView().findViewById<TextView>(R.id.text_empty).text.toString()
                )
                assertEquals(
                    View.GONE,
                    fragment.requireView().findViewById<View>(R.id.text_empty).visibility
                )
                assertTrue(currentAdapter(activity).rowEntryKeys().contains("bill:$unlinkedRecordId"))
                assertEquals(
                    listOf(activity.getString(R.string.asset_history_filter_all)) +
                        databaseHelper.getLedgers().map { it.name },
                    fragment.historyFilterLedgerNamesForTest()
                )
            }
        }
    }

    @Test
    fun archivedLedgerIsHiddenFromFilterButHistoryRemainsInAllOnArchivedAssetDetail() {
        val archivedLedgerId = databaseHelper.addLedger("Archived history ledger")
        val archivedRecordId = databaseHelper.addRecord(Record(
            date = "2026-08-20",
            amount = 20.0,
            type = 0,
            category = categoryName,
            categoryId = categoryId,
            assetId = assetId,
            assetSource = "Flow fixture wallet",
            ledgerId = archivedLedgerId
        ))
        databaseHelper.archiveAsset(assetId)
        assertTrue(databaseHelper.getArchivedAssets().any { it.id == assetId })
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            onActivity(scenario, "select-ledger-before-archive") { activity ->
                val fragment = currentAssetFragment(activity)
                val activeNames = databaseHelper.getLedgers().map { it.name }
                assertTrue(activeNames.contains("Archived history ledger"))
                fragment.selectHistoryLedgerForTest(archivedLedgerId)
                assertEquals(
                    "Archived history ledger",
                    fragment.requireView().findViewById<TextView>(R.id.text_asset_history_ledger_filter)
                        .text.toString()
                )
                assertTrue(databaseHelper.archiveLedger(archivedLedgerId))
            }
            scenario.recreate()
            onActivity(scenario, "archived-asset-history-filter") { activity ->
                val fragment = currentAssetFragment(activity)
                val root = fragment.requireView()
                assertTrue(databaseHelper.getArchivedAssets().any { it.id == assetId })
                assertTrue(root.findViewById<View>(R.id.text_asset_archived_status).visibility == View.VISIBLE)
                assertEquals(
                    View.GONE,
                    root.findViewById<View>(R.id.asset_record_actions_card).visibility
                )
                assertEquals(
                    R.id.layout_asset_records_header,
                    (root.findViewById<View>(R.id.asset_record_actions_card).parent as View).id
                )
                assertEquals(
                    activity.getString(R.string.asset_history_filter_all),
                    fragment.requireView().findViewById<TextView>(R.id.text_asset_history_ledger_filter)
                        .text.toString()
                )
                assertEquals(
                    listOf(activity.getString(R.string.asset_history_filter_all)) +
                        databaseHelper.getLedgers().map { it.name },
                    fragment.historyFilterLedgerNamesForTest()
                )
                assertFalse(fragment.historyFilterLedgerNamesForTest().contains("Archived history ledger"))
                assertTrue(currentAdapter(activity).rowEntryKeys().contains("bill:$archivedRecordId"))
            }
        }
    }

    @Test
    fun assetDetailKeepsInclusionBesideSingleLineMarqueeNameAcrossRebind() {
        val longName = "Everyday savings account with a deliberately long display name"
        val asset = databaseHelper.getAllAssets().first { it.id == assetId }
        assertTrue(databaseHelper.updateAsset(asset.copy(name = longName)) > 0)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            onActivity(scenario, "long-asset-title") { activity ->
                val root = currentAssetFragment(activity).requireView()
                val name = root.findViewById<TextView>(R.id.text_asset_info)
                val inclusion = root.findViewById<TextView>(R.id.text_asset_total_inclusion)
                assertEquals(longName, name.contentDescription.toString())
                assertEquals(TextUtils.TruncateAt.MARQUEE, name.ellipsize)
                assertEquals(1, name.maxLines)
                assertTrue(name.isSelected)
                assertFalse(name.isFocusable)
                assertFalse(name.isFocused)
                assertTrue(name.width > 0)
                assertTrue(inclusion.isShown)
                assertTrue(name.right < inclusion.left)
            }

            val shortName = "现金"
            val updatedAsset = databaseHelper.getAllAssets().first { it.id == assetId }
            assertTrue(databaseHelper.updateAsset(updatedAsset.copy(name = shortName)) > 0)
            scenario.recreate()
            onActivity(scenario, "short-asset-title-after-rebind") { activity ->
                val root = currentAssetFragment(activity).requireView()
                val name = root.findViewById<TextView>(R.id.text_asset_info)
                val inclusion = root.findViewById<TextView>(R.id.text_asset_total_inclusion)
                assertEquals(shortName, name.text.toString())
                assertEquals(shortName, name.contentDescription.toString())
                assertTrue(name.width > 0)
                assertTrue(inclusion.isShown)
                assertTrue(name.right < inclusion.left)
                val gapDp = (inclusion.left - name.right) /
                    activity.resources.displayMetrics.density
                assertTrue(gapDp in 7f..9f)
                assertTrue(inclusion.text.isNotBlank())
            }
        }
    }

    @Test
    fun deletingLastRecordResetsEmptyHistoryToTopWithoutCarriedOffset() {
        mark("setup-record:start")
        val recordId = addRecords(1).single()
        mark("setup-record:done")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            val initialEvent = databaseHelper.getAssetHistoryPage(
                assetId, "Flow fixture wallet", limit = TEST_PAGE_LIMIT
            ).entries.filterIsInstance<AssetHistoryEntry.Balance>().single().event
            assertEquals(AssetBalanceEvent.INITIAL, initialEvent.kind)
            assertEquals(0L, initialEvent.balanceBeforeMinor)
            assertEquals(100_000L, initialEvent.balanceAfterMinor)
            // Model a legacy-restored asset with no persisted balance history, isolating the
            // empty-state UI while retaining an explicit check of normal initialization.
            assertEquals(
                1,
                databaseHelper.writableDatabase.delete(
                    "asset_balance_events", "asset_id = ?", arrayOf(assetId.toString())
                )
            )
            onActivity(scenario, "open-detail") { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, RecordDetailFragment.newInstance(recordId))
                    .addToBackStack(null)
                    .commit()
            }
            waitIdle("idle-after-open-detail")
            onActivity(scenario, "delete-and-pop") { activity ->
                val result = databaseHelper.deleteRecord(recordId)
                assertTrue(
                    "the last fixture bill must be deleted successfully: $result",
                    result is DatabaseHelper.RecordDeletionResult.Undoable
                )
                assertEquals(null, databaseHelper.getRecordById(recordId))
                activity.supportFragmentManager.popBackStack()
            }
            waitIdle("idle-after-refresh")
            onActivity(scenario, "assert-empty-history-top") { activity ->
                val recycler = currentRecycler(activity)
                val adapter = currentAdapter(activity)
                assertTrue(adapter.rowEntryKeys().all { it == null })
                assertEquals(1, adapter.itemCount)
                val manager = recycler.layoutManager as LinearLayoutManager
                val header = manager.findViewByPosition(0)
                assertNotNull("empty-state header must be laid out", header)
                assertEquals(recycler.paddingTop, header!!.top)
            }
        }
    }

    @Test
    fun editedAnchorMovedOutOfRestoredRangeFallsBackAndRemainsReachableOnce() {
        mark("setup-records:start")
        addRecords(25)
        mark("setup-records:done")
        mark("launch:start")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            mark("launch:done")
            openAssetRecords(scenario, pageLimit = TEST_PAGE_LIMIT)
            mark("load-pages-and-scroll:start")
            onActivity(scenario, "load-pages-and-scroll") { activity ->
                val fragment = currentAssetFragment(activity)
                assertTrue(fragment.loadNextPageForTest())
                assertEquals(2, fragment.loadedPageCountForTest)
                scrollToBillRow(activity, minRow = 6)
            }
            mark("load-pages-and-scroll:done")
            waitIdle("idle-after-scroll")

            var anchor: CapturedAnchor? = null
            var movedId = 0L
            mark("capture-anchor-and-open-detail:start")
            onActivity(scenario, "capture-anchor-and-open-detail") { activity ->
                mark("capture-anchor:start")
                val captured = captureAnchor(activity)
                anchor = captured
                assertTrue(captured.key.startsWith("bill:"))
                movedId = captured.key.removePrefix("bill:").toLong()
                mark("detail-commit:start")
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, RecordDetailFragment.newInstance(movedId))
                    .addToBackStack(null)
                    .commit()
                mark("detail-commit:queued")
            }
            mark("capture-anchor-and-open-detail:done")
            waitIdle("idle-after-open-detail")
            mark("move-anchor-and-pop:start")
            onActivity(scenario, "move-anchor-and-pop") { activity ->
                mark("db-get-record:start")
                val record = requireNotNull(databaseHelper.getRecordById(movedId))
                mark("db-get-record:done")
                mark("db-update-anchor:start")
                assertEquals(1, databaseHelper.updateRecord(record.copy(date = "2020-01-01")))
                mark("db-update-anchor:done")
                mark("pop-back-stack:start")
                activity.supportFragmentManager.popBackStack()
                mark("pop-back-stack:queued")
            }
            mark("move-anchor-and-pop:done")
            waitIdle("idle-after-refresh")
            mark("assert-restored-pages-and-load-rest:start")
            onActivity(scenario, "assert-restored-pages-and-load-rest") { activity ->
                val captured = requireNotNull(anchor)
                val fragment = currentAssetFragment(activity)
                assertEquals(2, fragment.loadedPageCountForTest)
                val recycler = currentRecycler(activity)
                val adapter = currentAdapter(activity)
                val keys = adapter.rowEntryKeys().filterNotNull()
                assertEquals(2 * TEST_PAGE_LIMIT, keys.size)
                assertEquals(expectedKeysByPaging(2), keys)
                assertFalse("moved anchor is outside the restored page range", keys.contains(captured.key))
                assertEquals(keys.size, keys.toSet().size)
                val manager = recycler.layoutManager as LinearLayoutManager
                val fallbackRow = captured.row.coerceIn(0, adapter.itemCount - 1)
                assertNotNull(manager.findViewByPosition(fallbackRow))

                mark("pages-load-rest:start")
                var loadedExtraPages = 0
                while (fragment.loadNextPageForTest()) {
                    loadedExtraPages++
                    assertTrue("pagination must make strict progress", loadedExtraPages <= 20)
                }
                mark("pages-load-rest:done")
            }
            mark("assert-restored-pages-and-load-rest:done")
            waitIdle("idle-after-load-rest")
            mark("assert-all-pages:start")
            onActivity(scenario, "assert-all-pages") { activity ->
                val captured = requireNotNull(anchor)
                val adapter = currentAdapter(activity)
                val keys = adapter.rowEntryKeys().filterNotNull()
                assertEquals("all pages eventually contain the moved bill exactly once",
                    26, keys.size)
                assertEquals(keys.size, keys.toSet().size)
                assertEquals(1, keys.count { it == captured.key })
            }
            mark("assert-all-pages:done")
            mark("scenario:closing")
        }
        mark("scenario:closed")
        mark("finished")
    }

    private fun mark(stage: String) = TestLifecycleDiagnostics.stage(stage)

    private fun onActivity(
        scenario: ActivityScenario<MainActivity>,
        stage: String,
        block: (MainActivity) -> Unit
    ) {
        mark("$stage:posted")
        scenario.onActivity { activity ->
            mark("$stage:main-start")
            block(activity)
            mark("$stage:main-done")
        }
        mark("$stage:returned")
    }

    private fun addRecords(count: Int): List<Long> =
        (0 until count).map { index ->
            databaseHelper.addRecord(Record(
                date = String.format(Locale.US, "2026-08-%02d", index + 1),
                amount = 1.0 + index,
                type = 0,
                category = categoryName,
                categoryId = categoryId,
                assetId = assetId,
                assetSource = "Flow fixture wallet"
            ))
        }

    private fun waitIdle(stage: String) {
        mark("$stage:start")
        instrumentation.waitForIdleSync()
        mark("$stage:done")
    }

    private fun awaitAssetOverview(
        scenario: ActivityScenario<MainActivity>,
        expectedAssetCount: Int
    ) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        var ready = false
        while (!ready && SystemClock.uptimeMillis() < deadline) {
            onActivity(scenario, "wait-asset-overview") { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    as? AssetFragment
                ready = fragment != null && !fragment.assetLoadPendingForTest &&
                    fragment.assetDataFreshForTest &&
                    fragment.loadedAssetCountForTest == expectedAssetCount
            }
            if (!ready) SystemClock.sleep(20)
        }
        assertTrue("asset overview should finish its asynchronous load", ready)
    }

    private fun clickLedgerFilterOption(label: String) {
        val window = WindowFocusWait.waitForFocusedWindowWithText(
            label, "asset ledger filter option", timeoutMs = 5_000L
        )
        val root = window.root as? ViewGroup
            ?: throw AssertionError("asset ledger filter dialog root is not a ViewGroup")
        val option = root.descendants.firstOrNull {
            it.contentDescription?.toString() == label
        } ?: throw AssertionError("asset ledger filter dialog does not contain '$label'")
        instrumentation.runOnMainSync { option.performClick() }
    }

    private fun openAssetRecords(scenario: ActivityScenario<MainActivity>, pageLimit: Int) {
        waitIdle("idle-before-open-fragment")
        onActivity(scenario, "open-fragment") { activity ->
            val fm = activity.supportFragmentManager
            mark("fragment-ledger-commit-now:start")
            fm.beginTransaction().replace(R.id.fragment_container, LedgerFragment()).commitNow()
            mark("fragment-ledger-commit-now:done")
            val fragment = AssetRecordsFragment.newInstance(
                "Flow fixture wallet", 1_000.0, 0, assetId
            )
            fragment.setHistoryPageLimitForTest(pageLimit)
            mark("fragment-asset-commit:start")
            fm.beginTransaction().replace(R.id.fragment_container, fragment)
                .addToBackStack(null).commit()
            mark("fragment-asset-commit:queued")
        }
        waitIdle("idle-after-open-fragment")
    }

    private fun scrollToBillRow(activity: MainActivity, minRow: Int) {
        val recycler = currentRecycler(activity)
        val adapter = currentAdapter(activity)
        val row = (minRow until adapter.itemCount).firstOrNull {
            adapter.entryKeyAtRow(it)?.startsWith("bill:") == true
        } ?: error("No bill row at or after $minRow")
        (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(row, 0)
    }

    private data class CapturedAnchor(val key: String, val row: Int, val offset: Int)

    private fun captureAnchor(activity: MainActivity): CapturedAnchor {
        val recycler = currentRecycler(activity)
        val adapter = currentAdapter(activity)
        val manager = recycler.layoutManager as LinearLayoutManager
        val first = manager.findFirstVisibleItemPosition()
        var row = first.coerceAtLeast(0)
        while (row < adapter.itemCount && adapter.entryKeyAtRow(row) == null) row++
        val key = requireNotNull(adapter.entryKeyAtRow(row))
        val offset = manager.findViewByPosition(row)?.let { it.top - recycler.paddingTop } ?: 0
        return CapturedAnchor(key, row, offset)
    }

    private fun expectedKeysByPaging(maxPages: Int): List<String> {
        val keys = mutableListOf<String>()
        var cursor: DatabaseHelper.AssetHistoryCursor? = null
        for (pageIndex in 0 until maxPages) {
            val page = databaseHelper.getAssetHistoryPage(
                assetId, "Flow fixture wallet", cursor, limit = TEST_PAGE_LIMIT
            )
            keys += page.entries.map { AssetHistoryRefresh.entryKey(it) }
            cursor = page.nextCursor
            if (cursor == null) return keys
        }
        return keys
    }

    private fun currentAssetFragment(activity: MainActivity): AssetRecordsFragment =
        activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as AssetRecordsFragment

    private fun currentRecycler(activity: MainActivity): RecyclerView =
        currentAssetFragment(activity).requireView().findViewById(R.id.recycler_records)

    private fun currentAdapter(activity: MainActivity): AssetHistoryAdapter =
        currentRecycler(activity).adapter as AssetHistoryAdapter

    private companion object {
        const val TEST_PAGE_LIMIT = 4
    }
}
