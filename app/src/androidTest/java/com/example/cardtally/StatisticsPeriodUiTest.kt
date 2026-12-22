package com.example.cardtally

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.adapter.LedgerCalendarAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerDateRange
import com.example.cardtally.util.LedgerPeriodHelper
import com.example.cardtally.util.WeekStartPreferences
import com.google.android.material.button.MaterialButtonToggleGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Calendar
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class StatisticsPeriodUiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var context: Context
    private var testYear = 0
    private var testMonth = 0

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = instrumentation.targetContext
        context.deleteDatabase("CardTally.db")
        val now = Calendar.getInstance()
        testYear = now.get(Calendar.YEAR)
        testMonth = now.get(Calendar.MONTH)
        DatabaseHelper(context).use { helper ->
            val assetId = helper.addAsset(Asset(name = "Stats fixture wallet", amount = 100.0))
            val category = helper.getLeafCategoriesByType(0).first()
            helper.addRecord(Record(date = isoDate(3), amount = 10.0, type = 0,
                category = category.name, categoryId = category.id,
                assetId = assetId, assetSource = "Stats fixture wallet"))
        }
    }

    @After
    fun tearDown() {
        if (::context.isInitialized) context.deleteDatabase("CardTally.db")
    }

    @Test
    fun customTabOpensPickerAndOnlyConfirmUpdatesOrKeepsPeriod() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openStatistics(scenario)
            var beforeRange = ""
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals(R.id.btn_period_week,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                beforeRange = root.findViewById<TextView>(R.id.text_range_value).text.toString()
                root.findViewById<View>(R.id.btn_period_all).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = currentStatisticsFragment(activity)
                val dialog = requireNotNull(fragment.activePeriodDialogForTest) {
                    "custom tab must open the existing period picker"
                }
                assertTrue(dialog.isShowing)
                val root = fragment.requireView()
                assertEquals("opening the picker must not apply a new period",
                    R.id.btn_period_week,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                val decor = requireNotNull(dialog.window).decorView
                assertEquals(activity.getString(R.string.ledger_period_all_range),
                    decor.findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                assertEquals(activity.getString(R.string.statistics_period_sheet_hint),
                    decor.findViewById<TextView>(R.id.text_period_sheet_hint).text.toString())
                assertEquals(activity.getString(R.string.statistics_period_reset_all),
                    decor.findViewById<TextView>(R.id.btn_period_clear).text.toString())
                assertTrue(decor.findViewById<View>(R.id.btn_period_apply).isEnabled)
                decor.findViewById<View>(R.id.btn_close_period_sheet).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = currentStatisticsFragment(activity)
                assertNull(fragment.activePeriodDialogForTest)
                val root = fragment.requireView()
                assertEquals("closing the picker must keep the applied period",
                    R.id.btn_period_week,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                assertEquals(beforeRange, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                root.findViewById<View>(R.id.btn_period_all).performClick()
            }
            instrumentation.waitForIdleSync()

            val singleDate = isoDate(10)
            selectCalendarDate(scenario, singleDate)
            scenario.onActivity { activity ->
                val decor = dialogDecor(activity)
                assertEquals(LedgerPeriodHelper.formatSingleDateLabel(singleDate),
                    decor.findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                assertTrue("single endpoint must disable confirmation",
                    !decor.findViewById<View>(R.id.btn_period_apply).isEnabled)
                decor.findViewById<View>(R.id.btn_period_clear).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val decor = dialogDecor(activity)
                assertEquals(activity.getString(R.string.ledger_period_all_range),
                    decor.findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                assertTrue(decor.findViewById<View>(R.id.btn_period_apply).isEnabled)
                decor.findViewById<View>(R.id.btn_period_apply).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = currentStatisticsFragment(activity)
                assertNull(fragment.activePeriodDialogForTest)
                val root = fragment.requireView()
                assertEquals(R.id.btn_period_all,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                assertEquals(activity.getString(R.string.ledger_period_all_range),
                    root.findViewById<TextView>(R.id.text_range_value).text.toString())
                // Reopening ALL shows an empty all-history draft, not internal record bounds.
                root.findViewById<View>(R.id.btn_period_all).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val decor = dialogDecor(activity)
                assertEquals(activity.getString(R.string.ledger_period_all_range),
                    decor.findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                assertTrue(decor.findViewById<View>(R.id.btn_period_apply).isEnabled)
                currentStatisticsFragment(activity).activePeriodDialogForTest?.dismiss()
            }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun existingCustomRangeReopensAndCancelOrResetDraftsNeverApply() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openStatistics(scenario)
            applyCustomRange(scenario, isoDate(10), isoDate(12))
            val appliedRange = LedgerDateRange(isoDate(10), isoDate(12))
            val appliedLabel = LedgerPeriodHelper.formatRangeLabel(appliedRange)
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals(R.id.btn_period_all,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                assertEquals(appliedLabel, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                root.findViewById<View>(R.id.btn_period_all).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(appliedLabel,
                    dialogDecor(activity).findViewById<TextView>(R.id.text_period_selection_value).text.toString())
            }

            selectCalendarDate(scenario, isoDate(15))
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals("draft must not leak into the applied range",
                    appliedLabel, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                currentStatisticsFragment(activity).activePeriodDialogForTest?.dismiss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals(R.id.btn_period_all,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                assertEquals(appliedLabel, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                root.findViewById<View>(R.id.btn_period_all).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals("cancel must discard the draft, not the applied custom range",
                    appliedLabel,
                    dialogDecor(activity).findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                dialogDecor(activity).findViewById<View>(R.id.btn_period_clear).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(activity.getString(R.string.ledger_period_all_range),
                    dialogDecor(activity).findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                currentStatisticsFragment(activity).activePeriodDialogForTest?.dismiss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals(appliedLabel, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                root.findViewById<View>(R.id.btn_period_all).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals("reset draft must not replace the applied range",
                    appliedLabel,
                    dialogDecor(activity).findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                currentStatisticsFragment(activity).activePeriodDialogForTest?.dismiss()
            }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun recreationKeepsAppliedCustomRangeAndDiscardsUnconfirmedDraft() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openStatistics(scenario)
            applyCustomRange(scenario, isoDate(10), isoDate(12))
            val appliedLabel = LedgerPeriodHelper.formatRangeLabel(LedgerDateRange(isoDate(10), isoDate(12)))
            scenario.onActivity { activity ->
                currentStatistics(activity).findViewById<View>(R.id.btn_period_all).performClick()
            }
            instrumentation.waitForIdleSync()
            selectCalendarDate(scenario, isoDate(15))
            scenario.onActivity { activity ->
                val decor = dialogDecor(activity)
                assertEquals("a new click after an applied range starts a single-endpoint draft",
                    LedgerPeriodHelper.formatSingleDateLabel(isoDate(15)),
                    decor.findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                assertTrue("the unconfirmed single endpoint cannot be applied",
                    !decor.findViewById<View>(R.id.btn_period_apply).isEnabled)
                assertEquals(appliedLabel,
                    currentStatistics(activity).findViewById<TextView>(R.id.text_range_value).text.toString())
            }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals("recreation must keep only the applied range",
                    appliedLabel, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                assertEquals(R.id.btn_period_all,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                val decor = dialogDecor(activity)
                assertEquals("the reopened picker restores the applied range, not the unconfirmed draft",
                    appliedLabel,
                    decor.findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                assertTrue("reopening the complete applied range allows confirmation",
                    decor.findViewById<View>(R.id.btn_period_apply).isEnabled)
                currentStatisticsFragment(activity).activePeriodDialogForTest?.dismiss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertNull(currentStatisticsFragment(activity).activePeriodDialogForTest)
                assertEquals(appliedLabel,
                    currentStatistics(activity).findViewById<TextView>(R.id.text_range_value).text.toString())
            }
        }
    }

    private fun openStatistics(scenario: ActivityScenario<MainActivity>) {
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val fm = activity.supportFragmentManager
            fm.beginTransaction().replace(R.id.fragment_container, LedgerFragment()).commitNow()
            // commitNow() is mutually exclusive with addToBackStack(); commit and drain
            // the pending transaction synchronously so navigation-stack semantics stay intact.
            fm.beginTransaction().replace(R.id.fragment_container, StatisticsFragment())
                .addToBackStack(null).commit()
            fm.executePendingTransactions()
        }
        instrumentation.waitForIdleSync()
    }

    private fun applyCustomRange(scenario: ActivityScenario<MainActivity>, start: String, end: String) {
        scenario.onActivity { activity ->
            currentStatistics(activity).findViewById<View>(R.id.btn_period_all).performClick()
        }
        instrumentation.waitForIdleSync()
        selectCalendarDate(scenario, start)
        selectCalendarDate(scenario, end)
        scenario.onActivity { activity ->
            val apply = dialogDecor(activity).findViewById<View>(R.id.btn_period_apply)
            assertTrue("complete range must be confirmable", apply.isEnabled)
            apply.performClick()
        }
        instrumentation.waitForIdleSync()
    }

    private fun selectCalendarDate(scenario: ActivityScenario<MainActivity>, isoDate: String) {
        var index = -1
        scenario.onActivity { activity ->
            val recycler = dialogDecor(activity)
                .findViewById<RecyclerView>(R.id.recycler_period_calendar)
            val parsed = Calendar.getInstance().apply {
                time = LedgerPeriodHelper.parseIsoDate(isoDate)
            }
            val cells = LedgerPeriodHelper.buildMonthCells(
                year = parsed.get(Calendar.YEAR),
                month = parsed.get(Calendar.MONTH),
                selectedRange = LedgerDateRange(null, null),
                weekStart = WeekStartPreferences.get(activity)
            )
            index = cells.indexOfFirst { it.isoDate == isoDate }
            assertTrue("calendar cell must exist for $isoDate", index >= 0)
            recycler.scrollToPosition(index)
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val recycler = dialogDecor(activity)
                .findViewById<RecyclerView>(R.id.recycler_period_calendar)
            val dayView = recycler.findViewHolderForAdapterPosition(index)?.itemView
                ?: recycler.layoutManager?.findViewByPosition(index)
                ?: (recycler.adapter as LedgerCalendarAdapter).let { adapter ->
                    val holder = adapter.onCreateViewHolder(recycler, adapter.getItemViewType(index))
                    adapter.onBindViewHolder(holder, index)
                    holder.itemView
                }
            dayView.findViewById<View>(R.id.day_container).performClick()
        }
        instrumentation.waitForIdleSync()
    }

    private fun dialogDecor(activity: MainActivity): View =
        requireNotNull(requireNotNull(currentStatisticsFragment(activity).activePeriodDialogForTest).window).decorView

    private fun isoDate(day: Int): String =
        String.format(Locale.US, "%04d-%02d-%02d", testYear, testMonth + 1, day)

    private fun currentStatisticsFragment(activity: MainActivity): StatisticsFragment =
        activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as StatisticsFragment

    private fun currentStatistics(activity: MainActivity): View =
        currentStatisticsFragment(activity).requireView()
}
