package com.example.cardtally

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.adapter.LedgerCalendarAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerDateRange
import com.example.cardtally.util.LedgerPeriodHelper
import com.example.cardtally.util.LanguageHelper
import com.example.cardtally.util.WeekStartPreferences
import com.google.android.material.button.MaterialButtonToggleGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.hamcrest.Matcher
import java.util.Calendar
import java.util.Locale
import java.text.SimpleDateFormat
import kotlin.math.abs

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
    fun periodRangesKeepCrossYearWeeksAndLeapMonthBoundaries() {
        val date = LedgerPeriodHelper.parseIsoDate("2026-12-31").time
        assertEquals(
            LedgerDateRange("2026-12-28", "2027-01-03"),
            LedgerPeriodHelper.resolveRange(
                com.example.cardtally.util.LedgerPeriodPreset.WEEK,
                date,
                weekStart = Calendar.MONDAY
            )
        )
        assertEquals(
            LedgerDateRange("2026-12-27", "2027-01-02"),
            LedgerPeriodHelper.resolveRange(
                com.example.cardtally.util.LedgerPeriodPreset.WEEK,
                date,
                weekStart = Calendar.SUNDAY
            )
        )
        assertEquals(
            LedgerDateRange("2024-02-01", "2024-02-29"),
            LedgerPeriodHelper.resolveRange(
                com.example.cardtally.util.LedgerPeriodPreset.MONTH,
                LedgerPeriodHelper.parseIsoDate("2024-02-15").time
            )
        )
    }

    @Test
    fun weekAndCustomRangeLabelsUseTheEffectiveLocalePatternForBothEndpoints() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openStatistics(scenario)
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                val range = LedgerPeriodHelper.resolveRange(
                    com.example.cardtally.util.LedgerPeriodPreset.WEEK,
                    System.currentTimeMillis(),
                    weekStart = WeekStartPreferences.get(activity)
                )
                val expectedWeek = localizedRange(activity, range)
                assertEquals(expectedWeek,
                    root.findViewById<TextView>(R.id.text_range_value).text.toString())
            }

            applyCustomRange(scenario, isoDate(7), isoDate(27))
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                val expected = localizedRange(
                    activity, LedgerDateRange(isoDate(7), isoDate(27))
                )
                assertEquals(expected, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                root.findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val range = LedgerDateRange(isoDate(7), isoDate(27))
                val preview = dialogDecor(activity).findViewById<TextView>(R.id.text_period_selection_value)
                assertEquals(localizedRange(activity, range), preview.text.toString())
                assertEquals(preview.text.toString(), preview.contentDescription.toString())
            }
        }
    }

    @Test
    fun customTabAppliesAllImmediatelyAndOnlyCenterOpensPicker() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openStatistics(scenario)
            var beforeRange = ""
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals(R.id.btn_period_week,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                root.findViewById<View>(R.id.btn_period_all).performClick()
                beforeRange = activity.getString(R.string.statistics_all_time)
                assertNull(currentStatisticsFragment(activity).activePeriodDialogForTest)
                assertEquals(beforeRange, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                assertTrue(!root.findViewById<View>(R.id.btn_range_previous).isEnabled)
                assertTrue(!root.findViewById<View>(R.id.btn_range_next).isEnabled)
                root.findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = currentStatisticsFragment(activity)
                val dialog = requireNotNull(fragment.activePeriodDialogForTest) {
                    "center must open the period picker"
                }
                assertTrue(dialog.isShowing)
                val root = fragment.requireView()
                assertEquals("opening the picker must not apply a new period",
                    R.id.btn_period_all,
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
                    R.id.btn_period_all,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                assertEquals(beforeRange, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                root.findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()

            val singleDate = isoDate(10)
            selectCalendarDate(scenario, singleDate)
            scenario.onActivity { activity ->
                val decor = dialogDecor(activity)
                assertEquals(localizedDate(activity, singleDate),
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
                assertEquals(activity.getString(R.string.statistics_all_time),
                    root.findViewById<TextView>(R.id.text_range_value).text.toString())
                // Reopening ALL shows an empty all-history draft, not internal record bounds.
                root.findViewById<View>(R.id.layout_range_selector).performClick()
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
            val appliedLabel = localizedRange(context, appliedRange)
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                assertEquals(R.id.btn_period_all,
                    root.findViewById<MaterialButtonToggleGroup>(R.id.toggle_period_preset).checkedButtonId)
                assertEquals(appliedLabel, root.findViewById<TextView>(R.id.text_range_value).text.toString())
                root.findViewById<View>(R.id.layout_range_selector).performClick()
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
                root.findViewById<View>(R.id.layout_range_selector).performClick()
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
                root.findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals("reset draft must not replace the applied range",
                    appliedLabel,
                    dialogDecor(activity).findViewById<TextView>(R.id.text_period_selection_value).text.toString())
                currentStatisticsFragment(activity).activePeriodDialogForTest?.dismiss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                root.findViewById<View>(R.id.btn_period_all).performClick()
                assertNull(currentStatisticsFragment(activity).activePeriodDialogForTest)
                assertEquals(activity.getString(R.string.statistics_all_time),
                    root.findViewById<TextView>(R.id.text_range_value).text.toString())
            }
        }
    }

    @Test
    fun recreationKeepsAppliedCustomRangeAndDiscardsUnconfirmedDraft() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openStatistics(scenario)
            applyCustomRange(scenario, isoDate(10), isoDate(12))
            val appliedLabel = localizedRange(context, LedgerDateRange(isoDate(10), isoDate(12)))
            scenario.onActivity { activity ->
                currentStatistics(activity).findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()
            selectCalendarDate(scenario, isoDate(15))
            scenario.onActivity { activity ->
                val decor = dialogDecor(activity)
                assertEquals("a new click after an applied range starts a single-endpoint draft",
                    localizedDate(activity, isoDate(15)),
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

    @Test
    fun yearMonthWheelsReceiveWindowGesturesWrapMonthAndKeepCancelDraft() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openStatistics(scenario)
            scenario.onActivity { activity ->
                val root = currentStatistics(activity)
                root.findViewById<View>(R.id.btn_period_month).performClick()
                repeat(11 - testMonth) {
                    root.findViewById<View>(R.id.btn_range_next).performClick()
                }
                root.findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()
            waitForPeriodDialogFocus(scenario)

            var appliedDecemberLabel = ""
            scenario.onActivity { activity ->
                val year = selectedWheelValue(activity, R.id.picker_year)
                assertEquals(testYear, year)
                assertEquals(12, selectedWheelValue(activity, R.id.picker_month))
                assertWheelCentered(activity, R.id.picker_year, testYear)
                assertWheelCentered(activity, R.id.picker_month, 12)
                appliedDecemberLabel =
                    currentStatistics(activity).findViewById<TextView>(R.id.text_range_value).text.toString()
            }

            tapWheelValue(scenario, R.id.picker_month, 11)
            assertEquals(11, selectedWheelValue(scenario, R.id.picker_month))
            assertEquals(testYear, selectedWheelValue(scenario, R.id.picker_year))
            assertWheelCentered(scenario, R.id.picker_month, 11)
            tapWheelValue(scenario, R.id.picker_month, 12)
            assertEquals(12, selectedWheelValue(scenario, R.id.picker_month))
            assertWheelCentered(scenario, R.id.picker_month, 12)
            tapWheelValue(scenario, R.id.picker_month, 1)
            assertEquals("December must wrap directly to January", 1,
                selectedWheelValue(scenario, R.id.picker_month))
            assertWheelCentered(scenario, R.id.picker_month, 1)

            tapWheelValue(scenario, R.id.picker_year, testYear - 1)
            assertEquals(testYear - 1, selectedWheelValue(scenario, R.id.picker_year))
            assertEquals("year selection must not alter the month", 1,
                selectedWheelValue(scenario, R.id.picker_month))
            scenario.onActivity { activity ->
                dialogDecor(activity).findViewById<View>(R.id.btn_period_clear).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals("cancel must discard both wheel drafts", appliedDecemberLabel,
                    currentStatistics(activity).findViewById<TextView>(R.id.text_range_value).text.toString())
            }

            scenario.onActivity { activity ->
                currentStatistics(activity).findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()
            waitForPeriodDialogFocus(scenario)
            assertEquals(12, selectedWheelValue(scenario, R.id.picker_month))
            assertWheelCentered(scenario, R.id.picker_month, 12)
            tapWheelValue(scenario, R.id.picker_month, 1)
            scenario.onActivity { activity ->
                assertEquals(1, selectedWheelValue(activity, R.id.picker_month))
                dialogDecor(activity).findViewById<View>(R.id.btn_period_apply).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(
                    expectedMonthLabel(activity, testYear, Calendar.JANUARY),
                    currentStatistics(activity).findViewById<TextView>(R.id.text_range_value).text.toString()
                )
            }

            var appliedYearLabel = ""
            scenario.onActivity { activity ->
                currentStatistics(activity).findViewById<View>(R.id.btn_period_year).performClick()
                appliedYearLabel =
                    currentStatistics(activity).findViewById<TextView>(R.id.text_range_value).text.toString()
                currentStatistics(activity).findViewById<View>(R.id.layout_range_selector).performClick()
            }
            instrumentation.waitForIdleSync()
            waitForPeriodDialogFocus(scenario)
            scenario.onActivity { activity ->
                val decor = dialogDecor(activity)
                assertEquals(View.GONE, decor.findViewById<View>(R.id.picker_month).visibility)
                assertEquals(testYear, selectedWheelValue(activity, R.id.picker_year))
                assertWheelCentered(activity, R.id.picker_year, testYear)
            }
            tapWheelValue(scenario, R.id.picker_year, testYear - 1)
            assertEquals(testYear - 1, selectedWheelValue(scenario, R.id.picker_year))
            scenario.onActivity { activity ->
                dialogDecor(activity).findViewById<View>(R.id.btn_period_clear).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(appliedYearLabel,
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
            currentStatistics(activity).findViewById<View>(R.id.layout_range_selector).performClick()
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

    private fun selectedWheelValue(activity: MainActivity, wheelId: Int): Int {
        val wheel = dialogDecor(activity).findViewById<RecyclerView>(wheelId)
        return selectedWheelValue(wheel)
    }

    private fun selectedWheelValue(wheel: RecyclerView): Int {
        val selected = (0 until wheel.childCount)
            .mapNotNull { wheel.getChildAt(it) as? TextView }
            .firstOrNull { it.isSelected }
        assertTrue("wheel must have a centered selected item", selected != null)
        return Regex("\\d+").find(requireNotNull(selected).contentDescription.toString())!!
            .value.toInt()
    }

    private fun assertWheelCentered(activity: MainActivity, wheelId: Int, expectedValue: Int) {
        assertWheelCentered(dialogDecor(activity).findViewById(wheelId), expectedValue)
    }

    private fun assertWheelCentered(scenario: ActivityScenario<MainActivity>, wheelId: Int, expectedValue: Int) {
        scenario.onActivity { activity -> assertWheelCentered(activity, wheelId, expectedValue) }
    }

    private fun assertWheelCentered(wheel: RecyclerView, expectedValue: Int) {
        val selected = (0 until wheel.childCount)
            .mapNotNull { wheel.getChildAt(it) as? TextView }
            .firstOrNull { it.isSelected }
        assertTrue("wheel must have a visible selected row", selected != null)
        val row = requireNotNull(selected)
        val actualValue = Regex("\\d+").find(row.contentDescription.toString())!!.value.toInt()
        assertEquals(expectedValue, actualValue)
        assertTrue(
            "selected value $expectedValue must be centered before commit",
            abs((row.top + row.bottom) / 2 - wheel.height / 2) <= 1
        )
    }

    private fun wheelValueRow(wheel: RecyclerView, targetValue: Int): TextView? =
        (0 until wheel.childCount)
            .mapNotNull { wheel.getChildAt(it) as? TextView }
            .filter {
                Regex("\\d+").find(it.contentDescription.toString())?.value?.toIntOrNull() == targetValue
            }
            .minByOrNull { abs((it.top + it.bottom) / 2 - wheel.height / 2) }

    private fun waitForWheelIdle(
        uiController: UiController,
        wheel: RecyclerView,
        expectedValue: Int,
        requireIdle: Boolean = true
    ) {
        var attempts = 0
        while (attempts < 100) {
            uiController.loopMainThreadUntilIdle()
            val row = wheelValueRow(wheel, expectedValue)
            if ((!requireIdle || wheel.scrollState == RecyclerView.SCROLL_STATE_IDLE) &&
                row != null && row.isSelected && abs((row.top + row.bottom) / 2 - wheel.height / 2) <= 1
            ) {
                return
            }
            uiController.loopMainThreadForAtLeast(16L)
            attempts++
        }
        assertWheelCentered(wheel, expectedValue)
    }

    private fun tapWheelValue(scenario: ActivityScenario<MainActivity>, wheelId: Int, value: Int) {
        waitForPeriodDialogFocus(scenario)
        val deadline = SystemClock.uptimeMillis() + 5000L
        var clicked = false
        var reason = "wheel row was not queried"
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val wheel = dialogDecor(activity).findViewById<RecyclerView>(wheelId)
                val accessibilityPattern = if (wheelId == R.id.picker_year) {
                    R.string.statistics_year_accessibility
                } else {
                    R.string.statistics_month_accessibility
                }
                val description = activity.getString(accessibilityPattern, value)
                val visible = Rect()
                val wheelVisible = wheel.getGlobalVisibleRect(visible)
                val rows = (0 until wheel.childCount)
                    .mapNotNull { wheel.getChildAt(it) as? TextView }
                val childStates = rows.map { child ->
                    val childRect = Rect()
                    val childVisible = child.getGlobalVisibleRect(childRect)
                    "desc=${child.contentDescription}, attached=${child.isAttachedToWindow}, " +
                        "shown=${child.isShown}, enabled=${child.isEnabled}, visible=$childVisible, " +
                        "rect=$childRect, selected=${child.isSelected}"
                }
                val row = rows
                    .filter { child ->
                        if (!(child.isAttachedToWindow && child.isShown && child.isEnabled &&
                                child.contentDescription == description)
                        ) {
                            return@filter false
                        }
                        val childRect = Rect()
                        child.getGlobalVisibleRect(childRect) &&
                            childRect.height() > 0 &&
                            childRect.centerY() in visible.top until visible.bottom
                    }
                    .minByOrNull { abs((it.top + it.bottom) / 2 - wheel.height / 2) }
                reason = "wheelVisible=$wheelVisible, bounds=$visible, " +
                    "size=${wheel.width}x${wheel.height}, childCount=${wheel.childCount}, " +
                    "rows=[${childStates.joinToString("; ")}]"
                if (wheelVisible && row != null) {
                    assertTrue("bound wheel row $value must own a click listener", row.hasOnClickListeners())
                    assertTrue("bound wheel row $value must handle the click", row.performClick())
                    clicked = true
                }
            }
            if (clicked) break
            Thread.sleep(16L)
        }
        assertTrue("visible bound wheel row $value must exist for tapping within 5s: $reason", clicked)
        onView(withId(wheelId)).perform(WaitForWheelCentered(value))
        instrumentation.waitForIdleSync()
    }

    private fun waitForPeriodDialogFocus(scenario: ActivityScenario<MainActivity>) {
        val deadline = SystemClock.uptimeMillis() + 5000L
        var reason = "dialog is not showing"
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            var ready = false
            scenario.onActivity { activity ->
                val dialog = currentStatisticsFragment(activity).activePeriodDialogForTest
                val decor = dialog?.window?.decorView
                val wheels = listOfNotNull(
                    decor?.findViewById<View>(R.id.picker_month),
                    decor?.findViewById<View>(R.id.picker_year)
                )
                val wheel = wheels.firstOrNull {
                    it.visibility == View.VISIBLE && it.isLaidOut && it.width > 0 && it.height > 0
                } ?: wheels.firstOrNull()
                val wheelRecycler = wheel as? RecyclerView
                val selected = wheelRecycler?.let { recycler ->
                    (0 until recycler.childCount)
                        .mapNotNull { recycler.getChildAt(it) as? TextView }
                        .firstOrNull { it.isSelected }
                }
                val selectionCentered = selected != null && wheel != null &&
                    abs((selected.top + selected.bottom) / 2 - wheel.height / 2) <= 1
                ready = dialog?.isShowing == true && decor != null &&
                    decor.isAttachedToWindow && decor.windowVisibility == View.VISIBLE &&
                    decor.hasWindowFocus() && wheel != null && wheel.visibility == View.VISIBLE &&
                    wheel.isLaidOut && wheel.width > 0 && wheel.height > 0 && !decor.isLayoutRequested &&
                    wheelRecycler?.scrollState == RecyclerView.SCROLL_STATE_IDLE && selectionCentered
                reason = "showing=${dialog?.isShowing}, attached=${decor?.isAttachedToWindow}, " +
                    "visibility=${decor?.windowVisibility}, focused=${decor?.hasWindowFocus()}, " +
                    "laidOut=${wheel?.isLaidOut}, side=${wheel?.width}x${wheel?.height}, " +
                    "layoutRequested=${decor?.isLayoutRequested}, " +
                    "scrollState=${wheelRecycler?.scrollState}, selectionCentered=$selectionCentered"
            }
            if (ready) return
            Thread.sleep(16L)
        }
        throw AssertionError("Period dialog did not gain focus and finish wheel centering before input: $reason")
    }

    private fun selectedWheelValue(scenario: ActivityScenario<MainActivity>, wheelId: Int): Int {
        var selected = -1
        scenario.onActivity { activity -> selected = selectedWheelValue(activity, wheelId) }
        return selected
    }

    private fun expectedMonthLabel(context: Context, year: Int, month: Int): String {
        val date = Calendar.getInstance().apply {
            clear()
            set(year, month, 1)
        }.time
        return SimpleDateFormat(
            context.getString(R.string.statistics_month_pattern),
            LanguageHelper.getCurrentLocale(context)
        ).format(date)
    }

    private fun localizedRange(context: Context, range: LedgerDateRange): String {
        val locale = LanguageHelper.getStatisticsDateLocale(context)
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMd")
        val formatter = SimpleDateFormat(pattern, locale)
        val separator = if (locale.language == "zh") "–" else " – "
        return "${formatter.format(LedgerPeriodHelper.parseIsoDate(requireNotNull(range.startDate)))}$separator" +
            formatter.format(LedgerPeriodHelper.parseIsoDate(requireNotNull(range.endDate)))
    }

    private fun localizedDate(context: Context, isoDate: String): String {
        val locale = LanguageHelper.getStatisticsDateLocale(context)
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMd")
        return SimpleDateFormat(pattern, locale).format(LedgerPeriodHelper.parseIsoDate(isoDate))
    }

    private fun isoDate(day: Int): String =
        String.format(Locale.US, "%04d-%02d-%02d", testYear, testMonth + 1, day)

    private fun currentStatisticsFragment(activity: MainActivity): StatisticsFragment =
        activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as StatisticsFragment

    private fun currentStatistics(activity: MainActivity): View =
        currentStatisticsFragment(activity).requireView()

    private inner class WaitForWheelCentered(private val expectedValue: Int) : ViewAction {
        override fun getConstraints(): Matcher<View> = isAssignableFrom(RecyclerView::class.java)

        override fun getDescription(): String = "wait for wheel value $expectedValue to settle at center"

        override fun perform(uiController: UiController, view: View) {
            waitForWheelIdle(uiController, view as RecyclerView, expectedValue)
        }
    }

}
