package com.example.cardtally

import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.adapter.AssetHistoryAdapter
import com.example.cardtally.adapter.DateGroupAdapter
import com.example.cardtally.model.AssetBalanceEvent
import com.example.cardtally.model.AssetHistoryEntry
import com.example.cardtally.model.Record
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssetHistoryAdapterTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun balanceRowsShowSignedDeltasAndAreReadOnlyIncludingAfterRebinding() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_CardTally_Light)
            val parent = FrameLayout(context)
            val adapter = AssetHistoryAdapter(listener { fail("A balance event must not open a bill") })
            val initial = balance(AssetBalanceEvent.INITIAL, 0, 50_000)
            val adjustment = balance(AssetBalanceEvent.ADJUSTMENT, 50_000, 60_000)
            adapter.submit(listOf(adjustment, initial), emptyMap(), emptyMap(), emptyMap())
            val row = adapter.onCreateViewHolder(parent, adapter.getItemViewType(1))
            adapter.onBindViewHolder(row, 1)
            assertEquals(context.getString(R.string.asset_balance_adjustment), row.itemView.findViewById<TextView>(R.id.text_category).text)
            assertEquals("+¥100.00", row.itemView.findViewById<TextView>(R.id.text_amount).text)
            assertEquals(context.getString(R.string.asset_balance_change, "500.00", "600.00"),
                row.itemView.findViewById<TextView>(R.id.text_description).text)
            assertFalse(row.itemView.findViewById<View>(R.id.card_content).isClickable)
            assertEquals(View.GONE, row.itemView.findViewById<View>(R.id.layout_actions).visibility)
            adapter.onBindViewHolder(row, 2)
            assertEquals(context.getString(R.string.asset_balance_initial), row.itemView.findViewById<TextView>(R.id.text_category).text)
            assertEquals("+¥500.00", row.itemView.findViewById<TextView>(R.id.text_amount).text)
            adapter.submit(listOf(adjustment, initial), emptyMap(), emptyMap(), emptyMap(), balancesVisible = false)
            for (position in 1..2) {
                adapter.onBindViewHolder(row, position)
                assertEquals("***", row.itemView.findViewById<TextView>(R.id.text_amount).text)
                val description = row.itemView.findViewById<TextView>(R.id.text_description)
                assertTrue(description.text.isEmpty())
                assertEquals(View.GONE, description.visibility)
                val title = row.itemView.findViewById<TextView>(R.id.text_category).text
                assertEquals(context.getString(R.string.asset_balance_event_hidden, title, "2026-11-01"),
                    row.itemView.findViewById<View>(R.id.card_content).contentDescription)
            }
            adapter.submit(listOf(balance(AssetBalanceEvent.ADJUSTMENT, 60_000, 40_000)), emptyMap(), emptyMap(), emptyMap())
            adapter.onBindViewHolder(row, 1)
            assertEquals("-¥200.00", row.itemView.findViewById<TextView>(R.id.text_amount).text)
            assertEquals(View.VISIBLE, row.itemView.findViewById<View>(R.id.text_description).visibility)
            assertTrue(row.itemView.findViewById<View>(R.id.card_content).contentDescription.contains("-¥200.00"))
        }
    }

    @Test fun mixedHistoryKeepsBillNavigationAndExcludesBalanceEventsFromDailyTotals() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_CardTally_Light)
            val parent = FrameLayout(context)
            var opened = 0L
            val adapter = AssetHistoryAdapter(listener { opened = it.id })
            adapter.submit(listOf(balance(AssetBalanceEvent.ADJUSTMENT, 50_000, 60_000),
                AssetHistoryEntry.Bill(Record(id = 42, date = "2026-11-01", category = "餐饮", type = 0, amount = 20.0,
                    ledgerName = "Fixture ledger"))), emptyMap(), emptyMap(), emptyMap(), balancesVisible = false)
            val header = adapter.onCreateViewHolder(parent, adapter.getItemViewType(0))
            adapter.onBindViewHolder(header, 0)
            assertEquals(context.getString(R.string.ledger_day_income_expense, 20.0, 0.0),
                header.itemView.findViewById<TextView>(R.id.text_date_total).text)
            val bill = adapter.onCreateViewHolder(parent, adapter.getItemViewType(2))
            adapter.onBindViewHolder(bill, 2)
            assertEquals("Fixture ledger", bill.itemView.findViewById<TextView>(R.id.text_ledger).text)
            assertTrue(bill.itemView.findViewById<TextView>(R.id.text_amount).text.contains("20"))
            bill.itemView.findViewById<View>(R.id.card_content).performClick()
            assertEquals(42L, opened)
        }
    }

    @Test fun transferRowsShowActualAssetChangeWithFeeCompositionAndNeutralUnknownFallback() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_CardTally_Light)
            val parent = FrameLayout(context)
            val adapter = AssetHistoryAdapter(listener { })
            val record = Record(id = 71, date = "2026-11-01", type = 2, amount = 20.0, fee = 2.0,
                assetId = 11, destinationAssetId = 22,
                assetSource = "旧转出", destinationAssetSource = "旧转入",
                ledgerName = "Fixture ledger")
            val names = mapOf(11L to "转出账户", 22L to "转入账户")
            val bill = AssetHistoryEntry.Bill(record)
            val row = adapter.onCreateViewHolder(parent, 1)
            val neutral = ContextCompat.getColor(context, R.color.onSurface_light)

            adapter.submit(listOf(bill), emptyMap(), emptyMap(), names, currentAssetId = 11L)
            adapter.onBindViewHolder(row, 1)
            assertEquals("转出账户 → 转入账户",
                row.itemView.findViewById<TextView>(R.id.text_category).text.toString())
            assertEquals("-¥22.00", row.itemView.findViewById<TextView>(R.id.text_amount).text.toString())
            assertEquals(neutral, row.itemView.findViewById<TextView>(R.id.text_amount).currentTextColor)
            assertEquals(
                context.getString(R.string.asset_flow_transfer_out_breakdown, "¥20.00", "¥2.00"),
                row.itemView.findViewById<TextView>(R.id.text_fee).text.toString()
            )
            assertEquals(View.VISIBLE, row.itemView.findViewById<View>(R.id.text_fee).visibility)
            assertEquals("Fixture ledger", row.itemView.findViewById<TextView>(R.id.text_ledger).text.toString())

            adapter.submit(listOf(bill), emptyMap(), emptyMap(), names, currentAssetId = 22L)
            adapter.onBindViewHolder(row, 1)
            assertEquals("+¥20.00", row.itemView.findViewById<TextView>(R.id.text_amount).text.toString())
            assertEquals(neutral, row.itemView.findViewById<TextView>(R.id.text_amount).currentTextColor)
            assertEquals(
                context.getString(R.string.asset_flow_transfer_in_fee_note, "¥2.00"),
                row.itemView.findViewById<TextView>(R.id.text_fee).text.toString()
            )
            assertEquals("Fixture ledger", row.itemView.findViewById<TextView>(R.id.text_ledger).text.toString())

            adapter.submit(listOf(bill), emptyMap(), emptyMap(), names, currentAssetId = 99L)
            adapter.onBindViewHolder(row, 1)
            assertEquals("¥20.00", row.itemView.findViewById<TextView>(R.id.text_amount).text.toString())
            assertEquals(
                context.getString(R.string.record_fee_included, "¥2.00"),
                row.itemView.findViewById<TextView>(R.id.text_fee).text.toString()
            )
            assertEquals("Fixture ledger", row.itemView.findViewById<TextView>(R.id.text_ledger).text.toString())

            adapter.submit(listOf(bill), emptyMap(), emptyMap(), names, currentAssetId = null)
            adapter.onBindViewHolder(row, 1)
            assertEquals("¥20.00", row.itemView.findViewById<TextView>(R.id.text_amount).text.toString())
        }
    }

    @Test fun expenseAndIncomeRowsKeepSignedChangeAndLedgerPathForCurrentAsset() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_CardTally_Light)
            val parent = FrameLayout(context)
            val adapter = AssetHistoryAdapter(listener { })
            val expense = AssetHistoryEntry.Bill(Record(id = 81, date = "2026-11-01", type = 0,
                amount = 12.3, assetId = 11, assetSource = "Wallet", ledgerName = "Ledger A"))
            val income = AssetHistoryEntry.Bill(Record(id = 82, date = "2026-11-01", type = 1,
                amount = 8.0, assetId = 11, assetSource = "Wallet", ledgerName = "Ledger B"))
            adapter.submit(listOf(expense, income), emptyMap(), emptyMap(),
                mapOf(11L to "Wallet"), currentAssetId = 11L)
            val row = adapter.onCreateViewHolder(parent, 1)
            adapter.onBindViewHolder(row, 1)
            assertEquals("-¥12.30", row.itemView.findViewById<TextView>(R.id.text_amount).text.toString())
            assertEquals("Ledger A", row.itemView.findViewById<TextView>(R.id.text_ledger).text.toString())

            adapter.onBindViewHolder(row, 2)
            assertEquals("+¥8.00", row.itemView.findViewById<TextView>(R.id.text_amount).text.toString())
            assertEquals("Ledger B", row.itemView.findViewById<TextView>(R.id.text_ledger).text.toString())
        }
    }

    @Test fun optionalHeaderOffsetsEntryPositionsAndKeepsKeysAligned() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_CardTally_Light)
            val parent = FrameLayout(context)
            var headerBound = 0
            val adapter = AssetHistoryAdapter(
                listener { },
                object : AssetHistoryAdapter.HeaderProvider {
                    override fun onCreateHeaderViewHolder(parent: android.view.ViewGroup): androidx.recyclerview.widget.RecyclerView.ViewHolder =
                        object : androidx.recyclerview.widget.RecyclerView.ViewHolder(View(context)) {}
                    override fun onBindHeaderViewHolder(holder: androidx.recyclerview.widget.RecyclerView.ViewHolder) {
                        headerBound++
                    }
                }
            )
            adapter.submit(listOf(AssetHistoryEntry.Bill(Record(id = 42, date = "2026-11-01",
                category = "餐饮", type = 0, amount = 20.0, ledgerName = "Fixture ledger"))),
                emptyMap(), emptyMap(), emptyMap())
            assertEquals(3, adapter.itemCount)
            assertNull(adapter.entryKeyAtRow(0))
            assertNull(adapter.entryKeyAtRow(1))
            assertEquals("bill:42", adapter.entryKeyAtRow(2))
            assertEquals(listOf(null, null, "bill:42"), adapter.rowEntryKeys())
            assertEquals(3, adapter.getItemViewType(0))
            val header = adapter.onCreateViewHolder(parent, adapter.getItemViewType(0))
            adapter.onBindViewHolder(header, 0)
            assertEquals(1, headerBound)
        }
    }

    @Test fun missingHistoryRowFailsConsistentlyForViewTypeAndBind() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_CardTally_Light)
            val adapter = AssetHistoryAdapter(listener { })
            adapter.submit(emptyList(), emptyMap(), emptyMap(), emptyMap())
            val typeError = runCatching { adapter.getItemViewType(0) }.exceptionOrNull()
            val bindError = runCatching {
                adapter.onBindViewHolder(
                    object : androidx.recyclerview.widget.RecyclerView.ViewHolder(View(context)) {}, 0
                )
            }.exceptionOrNull()
            assertNotNull(typeError)
            assertNotNull(bindError)
            assertEquals(typeError?.message, bindError?.message)
        }
    }

    private fun balance(kind: Int, before: Long, after: Long) = AssetHistoryEntry.Balance(AssetBalanceEvent(
        assetId = 1, kind = kind, date = "2026-11-01", createdAt = 1,
        balanceBeforeMinor = before, balanceAfterMinor = after))

    private fun listener(open: (Record) -> Unit) = object : DateGroupAdapter.OnRecordActionListener {
        override fun onOpenDetails(record: Record) = open(record)
        override fun onEdit(record: Record) = Unit
        override fun onDelete(record: Record) = Unit
        override fun onMultiSelectChanged(selectedCount: Int) = Unit
        override fun onDeleteSelected(records: List<Record>) = Unit
        override fun onEnterMultiSelectMode(record: Record) = Unit
        override fun onToggleMultiSelect(record: Record) = Unit
    }
}
