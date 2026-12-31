package com.example.cardtally

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.swipeLeft
import androidx.test.espresso.action.ViewActions.swipeRight
import androidx.test.espresso.matcher.ViewMatchers.hasDescendant
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.espresso.matcher.ViewMatchers.allOf
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager2.widget.ViewPager2
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerMonthIndex
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class LedgerMonthPagerTest {
    @Test fun swipesChangeOneMonthAndToolbarStaysOutsidePager() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        IsolatedTestGuard.requireIsolatedBuild()
        val context = instrumentation.targetContext
        val currentMonth = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
        val initial = LedgerMonthIndex.position(currentMonth)
        val markerPrefix = "ledger-pager-fixture-${UUID.randomUUID().toString().take(8)}"
        val detailMarker = "$markerPrefix-detail-row"
        val markers = (0..3).associate { offset ->
            val month = LedgerMonthIndex.month(initial - offset)
            month to "$markerPrefix-$offset"
        }
        val detailMonth = LedgerMonthIndex.month(initial - 1)
        val recordIds = mutableListOf<Long>()
        var testLedgerId = 0L
        try {
            DatabaseHelper(context).use { helper ->
                val category = helper.getLeafCategoriesByType(0).first()
                testLedgerId = requireNotNull(helper.getCurrentLedger()).id
                markers.forEach { (month, marker) ->
                    val recordId = helper.addRecord(Record(
                        date = "$month-${if (month == detailMonth) "25" else "01"}",
                        amount = 10.0,
                        category = category.name,
                        categoryId = category.id,
                        type = 0,
                        description = marker
                    ))
                    check(recordId > 0L)
                    recordIds += recordId
                }
                for (day in 2..24) {
                    val marker = if (day == 5) detailMarker else "$markerPrefix-day-$day"
                    val recordId = helper.addRecord(Record(
                        date = "$detailMonth-${day.toString().padStart(2, '0')}",
                        amount = day.toDouble(),
                        category = category.name,
                        categoryId = category.id,
                        type = 0,
                        description = marker
                    ))
                    check(recordId > 0L)
                    recordIds += recordId
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId = R.id.nav_ledger
                }
                scenario.onActivity { activity ->
                    val pager = activity.findViewById<ViewPager2>(R.id.pager_months)
                    assertEquals(initial, pager.currentItem)
                    assertFalse(pager.findViewById<View>(R.id.ledger_toolbar) != null)
                }
                onView(withId(R.id.pager_months)).perform(swipeRight())
                scenario.onActivity { activity ->
                    assertEquals(initial - 1, activity.findViewById<ViewPager2>(R.id.pager_months).currentItem)
                }
                awaitVisibleText(instrumentation, scenario, requireNotNull(markers[LedgerMonthIndex.month(initial - 1)]))
                scenario.onActivity { activity ->
                    val recycler = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler_records)
                    (recycler.layoutManager as androidx.recyclerview.widget.LinearLayoutManager)
                        .scrollToPositionWithOffset(21, -8)
                }
                awaitVisibleText(instrumentation, scenario, detailMarker)
                var savedPosition = -1
                var savedOffset = 0
                scenario.onActivity { activity ->
                    val recycler = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler_records)
                    val layout = recycler.layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                    savedPosition = layout.findFirstVisibleItemPosition()
                    savedOffset = layout.findViewByPosition(savedPosition)?.top ?: 0
                }
                onView(allOf(withId(R.id.card_content), hasDescendant(withText(detailMarker)))).perform(click())
                scenario.onActivity { activity ->
                assertTrue(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                        is RecordDetailFragment
                )
            }
            val firstLedgerFrame = AtomicReference<Pair<Int, Int>?>()
            val firstLedgerFrameReady = CountDownLatch(1)
            scenario.onActivity { activity ->
                val decorObserver = activity.window.decorView.viewTreeObserver
                lateinit var listener: ViewTreeObserver.OnPreDrawListener
                listener = ViewTreeObserver.OnPreDrawListener {
                    if (activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment) {
                        val recycler = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler_records)
                        if (recycler != null && recycler.isShown) {
                            val layout = recycler.layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                            val position = layout.findFirstVisibleItemPosition()
                            firstLedgerFrame.set(position to (layout.findViewByPosition(position)?.top ?: 0))
                            firstLedgerFrameReady.countDown()
                            if (decorObserver.isAlive) decorObserver.removeOnPreDrawListener(listener)
                        }
                    }
                    true
                }
                decorObserver.addOnPreDrawListener(listener)
            }
            pressBack()
            assertTrue("ledger first visible frame must arrive within five seconds",
                firstLedgerFrameReady.await(5, TimeUnit.SECONDS))
            assertEquals(savedPosition, firstLedgerFrame.get()?.first)
            assertEquals(savedOffset, firstLedgerFrame.get()?.second)
            awaitVisibleAnchor(
                instrumentation, scenario, detailMarker, savedPosition, savedOffset
            )
                scenario.onActivity { activity ->
                    val pager = activity.findViewById<ViewPager2>(R.id.pager_months)
                    pager.setCurrentItem(initial - 3, false)
                    pager.setCurrentItem(initial - 2, false)
                    pager.setCurrentItem(initial - 3, false)
                    assertEquals(initial - 3, pager.currentItem)
                }
                scenario.recreate()
                scenario.onActivity { activity ->
                    assertEquals(initial - 3, activity.findViewById<ViewPager2>(R.id.pager_months).currentItem)
                }
                awaitVisibleText(instrumentation, scenario, requireNotNull(markers[LedgerMonthIndex.month(initial - 3)]))
                onView(withId(R.id.pager_months)).perform(swipeLeft())
                scenario.onActivity { activity ->
                    assertEquals(initial - 2, activity.findViewById<ViewPager2>(R.id.pager_months).currentItem)
                }
                awaitVisibleText(instrumentation, scenario, requireNotNull(markers[LedgerMonthIndex.month(initial - 2)]))
            }
        } finally {
            DatabaseHelper(context).use { helper ->
                recordIds.forEach { recordId ->
                    helper.writableDatabase.delete(
                        "records",
                        "id = ? AND ledger_id = ?",
                        arrayOf(recordId.toString(), testLedgerId.toString())
                    )
                }
            }
        }
    }
    @Test fun statisticsIndicatorFollowsPagerProgress() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId = R.id.nav_statistics
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val pager = activity.findViewById<ViewPager2>(R.id.layout_statistics_content)
                pager.setCurrentItem(0, false)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val pager = activity.findViewById<ViewPager2>(R.id.layout_statistics_content)
                val indicator = activity.findViewById<android.view.View>(R.id.indicator_type_expense)
                val tab = activity.findViewById<android.view.View>(R.id.text_type_expense)
                val pages = pager.getChildAt(0) as androidx.recyclerview.widget.RecyclerView
                assertTrue(pages.childCount > 0)
                for (index in 0 until pages.childCount) {
                    val params = pages.getChildAt(index).layoutParams
                    assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, params.width)
                    assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, params.height)
                }
                val start = indicator.translationX
                assertTrue(pager.beginFakeDrag())
                pager.fakeDragBy(-pager.width * 0.4f)
                assertTrue(indicator.translationX > start)
                assertTrue(indicator.translationX < start + tab.width)
                pager.endFakeDrag()
            }
        }
    }

    private fun awaitVisibleText(
        instrumentation: android.app.Instrumentation,
        scenario: ActivityScenario<MainActivity>,
        expected: String
    ) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        var visible = false
        while (!visible && SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                visible = containsText(activity.findViewById(android.R.id.content), expected)
            }
            if (!visible) SystemClock.sleep(20L)
        }
        assertTrue("ledger row '$expected' must render within five seconds", visible)
    }

    private fun awaitVisibleAnchor(
        instrumentation: android.app.Instrumentation,
        scenario: ActivityScenario<MainActivity>,
        expected: String,
        expectedPosition: Int,
        expectedOffset: Int
    ) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        var restored = false
        while (!restored && SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.findViewById<View>(android.R.id.content)
                val recycler = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler_records)
                val layout = recycler.layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                val position = layout.findFirstVisibleItemPosition()
                val offset = layout.findViewByPosition(position)?.top ?: 0
                restored = containsText(root, expected) &&
                    position == expectedPosition &&
                    offset == expectedOffset
            }
            if (!restored) SystemClock.sleep(20L)
        }
        assertTrue("detail return must restore visible row '$expected' at its previous offset", restored)
    }

    private fun containsText(view: View, expected: String): Boolean {
        if (view is TextView && view.text?.contains(expected) == true) return true
        if (view !is ViewGroup) return false
        for (index in 0 until view.childCount) {
            if (containsText(view.getChildAt(index), expected)) return true
        }
        return false
    }

}
