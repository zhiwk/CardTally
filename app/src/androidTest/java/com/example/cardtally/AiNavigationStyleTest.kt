package com.example.cardtally

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.RadioButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.core.widget.NestedScrollView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiEntryStyle
import com.example.cardtally.util.AiEntryPosition
import com.example.cardtally.util.AssetDisplayHelper
import com.example.cardtally.util.BottomNavigationPreferences
import com.example.cardtally.util.BottomNavigationDestination
import com.example.cardtally.util.BottomNavigationOrder
import com.example.cardtally.util.QuickAddHelper
import com.example.cardtally.util.RecordEntryMode
import com.example.cardtally.util.RecordEntryModePreferences
import com.example.cardtally.util.StartupDestination
import com.example.cardtally.util.StartupDestinationPreferences
import com.example.cardtally.view.ElasticBottomNavigationView
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.hamcrest.Matcher

@RunWith(AndroidJUnit4::class)
class AiNavigationStyleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var savedPreferences: Map<Pair<String, String>, Any?>

    @Before
    fun setUp() {
        check(context.packageName.endsWith(".verification")) { "Use the isolated verification variant" }
        savedPreferences = listOf(
            "bottom_navigation_prefs" to "style",
            "bottom_navigation_prefs" to "ai_entry_style",
            "bottom_navigation_prefs" to "ai_entry_position",
            "bottom_navigation_prefs" to "item_order",
            "navigation_compat_prefs" to "ai_entry_style_resolved",
            "ai_assistant_settings_prefs" to "ai_assistant_enabled",
            "asset_display_prefs" to "show_asset_enabled",
            "quick_add_prefs" to "quick_add_enabled",
            "quick_add_prefs" to "startup_destination"
        ).associateWith { (name, key) -> context.getSharedPreferences(name, Context.MODE_PRIVATE).all[key] }
        BottomNavigationPreferences.saveDocked(context, false)
        BottomNavigationPreferences.resetMenuOrder(context)
        BottomNavigationPreferences.saveAiEntryStyle(context, AiEntryStyle.IN_MENU)
        context.getSharedPreferences("bottom_navigation_prefs", Context.MODE_PRIVATE).edit()
            .remove("ai_entry_position").commit()
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
        AssetDisplayHelper.saveShowAsset(context, true)
        QuickAddHelper.saveQuickAdd(context, false)
    }

    @After
    fun restorePreferences() {
        if (!::savedPreferences.isInitialized) return
        savedPreferences.forEach { (entry, value) ->
            val (name, key) = entry
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().apply {
                when (value) {
                    null -> remove(key)
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    else -> error("Unexpected navigation preference type")
                }
            }.commit()
        }
    }

    private fun assertOnlyChecked(menu: Menu, expectedId: Int) {
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            assertEquals("checked state for item ${item.itemId}", item.itemId == expectedId, item.isChecked)
        }
    }

    @Test
    fun settingsPreserveBothIndependentChoicesAcrossRecreation() {
        BottomNavigationPreferences.saveAiEntryStyle(context, AiEntryStyle.SEPARATE_CIRCLE)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    .menu.findItem(R.id.nav_agent).isVisible)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.ai_navigation_button).visibility)
                assertEquals(AiEntryStyle.SEPARATE_CIRCLE, BottomNavigationPreferences.getAiEntryStyle(activity))
                assertEquals(AiEntryPosition.LEFT, BottomNavigationPreferences.getAiEntryPosition(activity))
                assertTrue(activity.findViewById<View>(R.id.ai_navigation_button).right <
                    activity.findViewById<View>(R.id.bottom_navigation).left)
                activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId = R.id.nav_settings
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                    .requireView().findViewById<View>(R.id.card_bottom_navigation).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                assertTrue(root.findViewById<RadioButton>(R.id.radio_ai_entry_circle).isChecked)
                assertTrue(root.findViewById<RadioButton>(R.id.radio_ai_entry_left).isChecked)
                assertEquals(View.VISIBLE, root.findViewById<View>(R.id.section_ai_entry_position).visibility)
                val previewShell = root.findViewById<android.widget.LinearLayout>(R.id.navigation_preview_shell)
                val previewDock = root.findViewById<BottomNavigationView>(R.id.navigation_preview_dock)
                val previewAi = root.findViewById<View>(R.id.navigation_preview_ai)
                assertNotNull(previewShell)
                assertEquals(View.VISIBLE, previewAi.visibility)
                assertEquals(previewAi.height, previewDock.height)
                assertEquals(previewAi.width, previewAi.height)
                assertFalse(previewDock.menu.findItem(R.id.nav_agent).isVisible)
                previewDock.selectedItemId = R.id.nav_ledger
                assertEquals(R.id.nav_ledger, previewDock.selectedItemId)
                assertOnlyChecked(previewDock.menu, R.id.nav_ledger)
                assertFalse(previewAi.isSelected)
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    is BottomNavigationSettingsFragment)
                assertEquals(R.id.nav_settings, activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId)
                previewAi.performClick()
                assertTrue(previewAi.isSelected)
                assertOnlyChecked(previewDock.menu, R.id.nav_agent)
                assertEquals(R.id.nav_settings, activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId)
                root.findViewById<View>(R.id.row_ai_entry_right).performClick()
                root.findViewById<View>(R.id.row_ai_entry_circle).performClick()
                root.findViewById<View>(R.id.row_navigation_docked).performClick()
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(previewShell.childCount - 1, previewShell.indexOfChild(previewAi))
            }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                assertTrue(root.findViewById<RadioButton>(R.id.radio_ai_entry_circle).isChecked)
                assertTrue(root.findViewById<RadioButton>(R.id.radio_navigation_docked).isChecked)
                assertTrue(root.findViewById<RadioButton>(R.id.radio_ai_entry_right).isChecked)
                assertFalse(root.findViewById<RadioButton>(R.id.radio_ai_entry_menu).isChecked)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                val previewShell = root.findViewById<android.widget.LinearLayout>(R.id.navigation_preview_shell)
                val previewDock = root.findViewById<BottomNavigationView>(R.id.navigation_preview_dock)
                val previewAi = root.findViewById<View>(R.id.navigation_preview_ai)
                assertNotNull(previewShell)
                assertEquals(previewAi.height, previewDock.height)
                assertEquals(previewAi.width, previewAi.height)
                assertTrue(previewDock.background is android.graphics.drawable.ColorDrawable)
                root.findViewById<View>(R.id.row_ai_entry_menu).performClick()
                assertEquals(View.GONE, root.findViewById<View>(R.id.section_ai_entry_position).visibility)
                assertEquals(AiEntryPosition.RIGHT, BottomNavigationPreferences.getAiEntryPosition(activity))
                assertEquals(View.GONE, previewAi.visibility)
                assertTrue(previewDock.menu.findItem(R.id.nav_agent).isVisible)
                assertEquals(R.id.nav_ledger, previewDock.menu.getItem(0).itemId)
                root.findViewById<View>(R.id.row_ai_entry_circle).performClick()
                assertEquals(View.VISIBLE, root.findViewById<View>(R.id.section_ai_entry_position).visibility)
                assertTrue(root.findViewById<RadioButton>(R.id.radio_ai_entry_right).isChecked)
                root.findViewById<View>(R.id.btn_back).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.ai_navigation_button).visibility)
                assertFalse(activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    .menu.findItem(R.id.nav_agent).isVisible)
                BottomNavigationPreferences.saveAiEntryStyle(activity, AiEntryStyle.IN_MENU)
                activity.refreshBottomNavigationStyle()
                assertTrue(BottomNavigationPreferences.isDocked(activity))
                assertEquals(AiEntryPosition.RIGHT, BottomNavigationPreferences.getAiEntryPosition(activity))
                assertEquals(View.GONE, activity.findViewById<View>(R.id.ai_navigation_button).visibility)
                assertTrue(activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    .menu.findItem(R.id.nav_agent).isVisible)
            }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(AiEntryStyle.IN_MENU, BottomNavigationPreferences.getAiEntryStyle(activity))
                assertEquals(AiEntryPosition.RIGHT, BottomNavigationPreferences.getAiEntryPosition(activity))
                assertEquals(View.GONE, activity.findViewById<View>(R.id.ai_navigation_button).visibility)
                assertTrue(activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    .menu.findItem(R.id.nav_agent).isVisible)
            }
            verifyMenuOrderControls(scenario)
        }
    }

    private fun verifyMenuOrderControls(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                .requireView().findViewById<View>(R.id.card_bottom_navigation).performClick()
        }
        instrumentation.waitForIdleSync()
        verifyMenuDragGestures(scenario)
        scenario.onActivity { activity ->
            val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
            val list = fragment.requireView().findViewById<RecyclerView>(R.id.recycler_navigation_order)
            assertEquals("in-menu AI participates in sorting", 5, list.adapter!!.itemCount)
            val first = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
            assertTrue(first.performAccessibilityAction(R.id.action_navigation_order_down, null))
            assertSame(fragment, activity.supportFragmentManager.findFragmentById(R.id.fragment_container))
            assertEquals(R.id.nav_settings, activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId)
            val previewDock = fragment.requireView().findViewById<BottomNavigationView>(R.id.navigation_preview_dock)
            assertEquals(R.id.nav_statistics, previewDock.menu.getItem(0).itemId)
            assertEquals(R.id.nav_ledger, previewDock.menu.getItem(1).itemId)
        }
        scenario.recreate()
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
            val menu = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).menu
            assertEquals(BottomNavigationDestination.STATISTICS, BottomNavigationPreferences.getMenuOrder(activity).first())
            assertEquals(R.id.nav_statistics, menu.getItem(0).itemId)
            assertTrue(menu.findItem(R.id.nav_settings).isChecked)
            val list = root.findViewById<RecyclerView>(R.id.recycler_navigation_order)
            assertEquals(activity.getString(R.string.nav_statistics),
                requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
                    .findViewById<TextView>(R.id.text_navigation_order).text.toString())
            root.findViewById<View>(R.id.row_ai_entry_circle).performClick()
            assertEquals("independent AI is not an in-menu sort row", 4, list.adapter!!.itemCount)
            AssetDisplayHelper.saveShowAsset(activity, false)
            root.findViewById<View>(R.id.row_ai_entry_circle).performClick()
            assertEquals("hidden assets do not become enabled by sorting", 3, list.adapter!!.itemCount)
            val previewDock = root.findViewById<BottomNavigationView>(R.id.navigation_preview_dock)
            assertFalse(previewDock.menu.findItem(R.id.nav_asset).isVisible)
            root.findViewById<View>(R.id.button_reset_navigation_order).performClick()
            assertEquals(R.id.nav_ledger, previewDock.menu.getItem(0).itemId)
            assertFalse(previewDock.menu.findItem(R.id.nav_asset).isVisible)
            assertEquals(BottomNavigationOrder.defaultOrder, BottomNavigationPreferences.getMenuOrder(activity))
            assertFalse(AssetDisplayHelper.getShowAsset(activity))
            assertEquals(AiEntryStyle.SEPARATE_CIRCLE, BottomNavigationPreferences.getAiEntryStyle(activity))
            assertEquals(AiEntryPosition.RIGHT, BottomNavigationPreferences.getAiEntryPosition(activity))
            assertTrue(BottomNavigationPreferences.isDocked(activity))
            assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
        }
    }

    private fun verifyMenuDragGestures(scenario: ActivityScenario<MainActivity>) {
        var expected = BottomNavigationPreferences.getMenuOrder(context)
        // Exercise fresh immediate/held presses repeatedly, not the adapter or accessibility shortcut.
        for (holdMillis in listOf(0L, 450L, 0L, 450L)) {
            onView(withId(R.id.recycler_navigation_order)).perform(MenuHandleGesture(holdMillis, cancel = false))
            expected = expected.toMutableList().apply { add(1, removeAt(0)) }
            scenario.onActivity { activity ->
                assertEquals("every handle gesture must reorder and persist", expected,
                    BottomNavigationPreferences.getMenuOrder(activity))
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertTrue(fragment is BottomNavigationSettingsFragment)
                assertEquals(R.id.nav_settings, activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId)
                val preview = fragment!!.requireView().findViewById<BottomNavigationView>(R.id.navigation_preview_dock)
                assertEquals(expected.map { it.menuId }, (0 until preview.menu.size()).map { preview.menu.getItem(it).itemId })
            }
        }
        onView(withId(R.id.recycler_navigation_order)).perform(MenuHandleGesture(0L, cancel = true))
        assertEquals("cancelling before movement must not change the saved order", expected,
            BottomNavigationPreferences.getMenuOrder(context))
        onView(withId(R.id.recycler_navigation_order)).perform(MenuHandleGesture(0L, cancel = false))
        expected = expected.toMutableList().apply { add(1, removeAt(0)) }
        assertEquals("a fresh drag must still work after cancellation", expected,
            BottomNavigationPreferences.getMenuOrder(context))
        scenario.onActivity { activity ->
            activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                .findViewById<View>(R.id.button_reset_navigation_order).performClick()
        }
        instrumentation.waitForIdleSync()
    }

    /** Inject through the window, so NestedScrollView and RecyclerView must arbitrate real touch. */
    private class MenuHandleGesture(private val holdMillis: Long, private val cancel: Boolean) : ViewAction {
        override fun getConstraints(): Matcher<View> = isAssignableFrom(RecyclerView::class.java)
        override fun getDescription() = "press the first menu handle, then drag or cancel through the real touch hierarchy"

        override fun perform(uiController: UiController, view: View) {
            val list = view as RecyclerView
            val first = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
            val second = requireNotNull(list.findViewHolderForAdapterPosition(1)).itemView
            list.requestRectangleOnScreen(Rect(0, first.top, list.width, second.bottom), true)
            uiController.loopMainThreadUntilIdle()
            val handle = first.findViewById<View>(R.id.handle_navigation_order)
            val visible = Rect()
            assertTrue("the handle must be visible before injecting touch", handle.getGlobalVisibleRect(visible))
            val handleLocation = IntArray(2).also(handle::getLocationOnScreen)
            val targetLocation = IntArray(2).also(second::getLocationOnScreen)
            val x = handleLocation[0] + handle.width / 2f
            val startY = handleLocation[1] + handle.height / 2f
            // Cross the adjacent row's center far enough for ItemTouchHelper's drop threshold.
            val endY = targetLocation[1] + second.height * .75f
            val scroll = requireNotNull(generateSequence(list.parent) { it.parent }
                .filterIsInstance<NestedScrollView>().firstOrNull())
            val initialScrollY = scroll.scrollY
            val downTime = SystemClock.uptimeMillis()
            fun inject(action: Int, y: Float) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try {
                    assertTrue("touch injection must succeed", uiController.injectMotionEvent(event))
                } finally {
                    event.recycle()
                }
            }
            inject(MotionEvent.ACTION_DOWN, startY)
            if (holdMillis > 0) uiController.loopMainThreadForAtLeast(holdMillis)
            if (cancel) {
                inject(MotionEvent.ACTION_CANCEL, startY)
            } else {
                for (step in 1..8) {
                    inject(MotionEvent.ACTION_MOVE, startY + (endY - startY) * step / 8f)
                    uiController.loopMainThreadForAtLeast(16L)
                }
                inject(MotionEvent.ACTION_UP, endY)
            }
            // Let ItemTouchHelper's release/recovery animation reach clearView and persist.
            uiController.loopMainThreadForAtLeast(600L)
            uiController.loopMainThreadUntilIdle()
            assertEquals("dragging the handle must not scroll the outer page", initialScrollY, scroll.scrollY)
        }
    }

    @Test
    fun bothAiEntriesOpenImmersivePageAndReturnToTrueSourceAcrossRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                nav.selectedItemId = R.id.nav_settings
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                assertTrue("in-menu AI entry must be visible", nav.menu.findItem(R.id.nav_agent).isVisible)
                // In-menu entry from Settings, tapped twice rapidly: one immersive page, one stack entry.
                nav.findViewById<View>(R.id.nav_agent).performClick()
                nav.findViewById<View>(R.id.nav_agent).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is AgentFragment)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.bottom_navigation).visibility)
                assertEquals(1, activity.supportFragmentManager.backStackEntryCount)
                val agent = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as AgentFragment
                assertFalse("AI entry must not focus the composer", agent.requireView()
                    .findViewById<EditText>(R.id.edit_agent_message).hasFocus())
                assertEquals(activity.getString(R.string.content_description_back),
                    agent.requireView().findViewById<View>(R.id.button_agent_back).contentDescription.toString())
                assertNotNull(agent.requireView().findViewById<View>(R.id.button_agent_history))
                agent.requireView().findViewById<View>(R.id.button_agent_back).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is SettingsFragment)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(R.id.nav_settings, nav.selectedItemId)
                assertOnlyChecked(nav.menu, R.id.nav_settings)
                BottomNavigationPreferences.saveAiEntryStyle(activity, AiEntryStyle.SEPARATE_CIRCLE)
                activity.refreshBottomNavigationStyle()
                nav.selectedItemId = R.id.nav_statistics
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                val circle = activity.findViewById<View>(R.id.ai_navigation_button)
                assertEquals(View.VISIBLE, circle.visibility)
                assertFalse(nav.menu.findItem(R.id.nav_agent).isVisible)
                assertEquals(R.id.nav_statistics, nav.selectedItemId)
                // Separate-circle entry from Statistics; repeated taps must not duplicate the stack.
                circle.performClick()
                circle.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is AgentFragment)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(1, activity.supportFragmentManager.backStackEntryCount)
            }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue("AI page must survive recreation", activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) is AgentFragment)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.bottom_navigation).visibility)
                activity.onBackPressedDispatcher.onBackPressed()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                assertTrue("system Back must return to the real source",
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is StatisticsFragment)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(R.id.nav_statistics, nav.selectedItemId)
                assertOnlyChecked(nav.menu, R.id.nav_statistics)
            }
        }
    }

    @Test
    fun startupDestinationLegacyInheritanceAndAiFallbackArePermanent() {
        val prefs = context.getSharedPreferences("quick_add_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        assertEquals(StartupDestination.LEDGER, StartupDestinationPreferences.normalize(context))
        assertEquals("ledger", prefs.getString("startup_destination", null))
        assertEquals(false, prefs.getBoolean("quick_add_enabled", true))

        // Legacy quick-add flag inherits as direct record entry on a fresh restore/install.
        prefs.edit().clear().putBoolean("quick_add_enabled", true).commit()
        assertEquals(StartupDestination.ADD_RECORD, StartupDestinationPreferences.normalize(context))
        assertEquals("add_record", prefs.getString("startup_destination", null))
        assertEquals(true, prefs.getBoolean("quick_add_enabled", false))

        // New key wins and both stored keys converge instead of contradicting each other.
        prefs.edit().putBoolean("quick_add_enabled", true)
            .putString("startup_destination", "ledger").commit()
        assertEquals(StartupDestination.LEDGER, StartupDestinationPreferences.normalize(context))
        assertEquals(false, prefs.getBoolean("quick_add_enabled", true))

        // Enabling AI never selects AI or overwrites the saved start page.
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
        assertEquals(StartupDestination.LEDGER, StartupDestinationPreferences.normalize(context))
        StartupDestinationPreferences.save(context, StartupDestination.AGENT)
        assertEquals(StartupDestination.AGENT, StartupDestinationPreferences.get(context))

        // Disabling AI falls back to Ledger permanently; re-enabling does not bring AI back.
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, false)
        assertEquals(StartupDestination.LEDGER, StartupDestinationPreferences.get(context))
        assertEquals("ledger", prefs.getString("startup_destination", null))
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
        assertEquals(StartupDestination.LEDGER, StartupDestinationPreferences.normalize(context))
        assertEquals("ledger", prefs.getString("startup_destination", null))

        // Saving AI while hidden is normalized to Ledger, and unknown values stay safe.
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, false)
        StartupDestinationPreferences.save(context, StartupDestination.AGENT)
        assertEquals(StartupDestination.LEDGER, StartupDestinationPreferences.get(context))
        prefs.edit().putString("startup_destination", "future_page").commit()
        assertEquals(StartupDestination.LEDGER, StartupDestinationPreferences.normalize(context))
        assertEquals("ledger", prefs.getString("startup_destination", null))
    }

    @Test
    fun startupDestinationColdStartsRouteOnceAndKeepExistingPageOnRecreation() {
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, false)
        StartupDestinationPreferences.save(context, StartupDestination.LEDGER)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.nav_shell).visibility)
                activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId = R.id.nav_settings
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                    .requireView()
                assertEquals(activity.getString(R.string.startup_destination_ledger),
                    root.findViewById<TextView>(R.id.text_startup_destination).text.toString())
                root.findViewById<View>(R.id.card_startup_destination).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                    .requireView()
                assertTrue(root.findViewById<RadioButton>(R.id.radio_startup_destination_ledger).isChecked)
                assertFalse(root.findViewById<RadioButton>(R.id.radio_startup_destination_agent).isChecked)
                assertFalse("AI start page is disabled while AI entry is off",
                    root.findViewById<View>(R.id.row_startup_destination_agent).isEnabled)
                root.findViewById<View>(R.id.row_startup_destination_add_record).performClick()
                assertTrue(root.findViewById<RadioButton>(R.id.radio_startup_destination_add_record).isChecked)
                assertEquals(StartupDestination.ADD_RECORD, StartupDestinationPreferences.get(activity))
                root.findViewById<View>(R.id.btn_back).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val settings = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                assertEquals(activity.getString(R.string.startup_destination_add_record),
                    settings.requireView().findViewById<TextView>(R.id.text_startup_destination).text.toString())
            }
            // Recreation keeps the current page and does not re-run startup routing.
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is SettingsFragment)
            }
        }

        // Legacy quick_add=true cold-starts AddRecord and honors the existing entry mode.
        context.getSharedPreferences("quick_add_prefs", Context.MODE_PRIVATE).edit()
            .clear().putBoolean("quick_add_enabled", true).commit()
        val previousEntryMode = RecordEntryModePreferences.getMode(context)
        RecordEntryModePreferences.saveMode(context, RecordEntryMode.QUICK)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    assertTrue(fragment is AddRecordFragment)
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                    val root = fragment!!.requireView()
                    assertEquals(View.VISIBLE, root.findViewById<View>(R.id.recycler_quick_categories).visibility)
                    assertEquals(View.GONE, root.findViewById<View>(R.id.recycler_standard_categories).visibility)
                    assertEquals("add_record", context.getSharedPreferences("quick_add_prefs",
                        Context.MODE_PRIVATE).getString("startup_destination", null))
                }
            }
        } finally {
            RecordEntryModePreferences.saveMode(context, previousEntryMode)
        }

        // AI cold start opens directly, does not send/focus, Back goes to Ledger, then exits.
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
        StartupDestinationPreferences.save(context, StartupDestination.AGENT)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as? AgentFragment
                assertNotNull(agent)
                val agentFragment = requireNotNull(agent)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(0, activity.supportFragmentManager.backStackEntryCount)
                assertFalse("cold AI start must not focus the composer", agentFragment.requireView()
                    .findViewById<EditText>(R.id.edit_agent_message).hasFocus())
                assertFalse("cold AI start must not send a request", agentFragment.isSending)
                activity.onBackPressedDispatcher.onBackPressed()
            }
            instrumentation.waitForIdleSync()
            var returnedLedgerActivity: MainActivity? = null
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.nav_shell).visibility)
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                assertEquals(R.id.nav_ledger, nav.selectedItemId)
                assertOnlyChecked(nav.menu, R.id.nav_ledger)
                returnedLedgerActivity = activity
                activity.onBackPressedDispatcher.onBackPressed()
            }
            instrumentation.waitForIdleSync()
            assertTrue(
                "Back from returned Ledger follows normal exit",
                requireNotNull(returnedLedgerActivity).isFinishing
            )
        }
    }

    @Test
    fun bothMenuPositionsRespectToggleAssetVisibilityAndContentClearance() {
        BottomNavigationPreferences.saveAiEntryStyle(context, AiEntryStyle.SEPARATE_CIRCLE)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                assertEquals(R.id.nav_ledger, nav.selectedItemId)
                assertOnlyChecked(nav.menu, R.id.nav_ledger)
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
            }
            for ((docked, position) in listOf(false, true).flatMap { docked ->
                AiEntryPosition.entries.map { position -> docked to position }
            }) {
                scenario.onActivity { activity ->
                    BottomNavigationPreferences.saveDocked(activity, docked)
                    BottomNavigationPreferences.saveAiEntryPosition(activity, position)
                    AssetDisplayHelper.saveShowAsset(activity, true)
                    activity.refreshBottomNavigationStyle()
                }
                instrumentation.waitForIdleSync()
                var separateMenuWidth = 0
                scenario.onActivity { activity ->
                    val nav = activity.findViewById<ElasticBottomNavigationView>(R.id.bottom_navigation)
                    val menu = nav as View
                    val circle = activity.findViewById<View>(R.id.ai_navigation_button)
                    val shell = activity.findViewById<View>(R.id.nav_shell)
                    val page = activity.findViewById<View>(R.id.fragment_container)
                    val density = activity.resources.displayMetrics.density
                    fun dp(value: Int) = (value * density + 0.5f).toInt()
                    assertEquals(R.id.nav_ledger, nav.selectedItemId)
                    assertOnlyChecked(nav.menu, R.id.nav_ledger)
                    val rowHeight = dp(60)
                    assertEquals(rowHeight, circle.height)
                    assertEquals(rowHeight, menu.height)
                    assertEquals(circle.width, circle.height)
                    assertEquals(menu.top, circle.top)
                    assertEquals(menu.bottom, circle.bottom)
                    assertEquals(rowHeight + shell.paddingTop + shell.paddingBottom, shell.height)
                    val selectedItem = nav.findViewById<View>(R.id.nav_ledger)
                    assertEquals(nav.paddingTop + nav.paddingBottom,
                        nav.height - nav.selectedCapsuleHeight(nav.height))
                    assertTrue(nav.paddingTop in dp(3)..dp(5))
                    assertTrue(nav.paddingBottom in dp(3)..dp(5))
                    val capsuleWidth = nav.selectedCapsuleWidth(selectedItem.width)
                    assertTrue(selectedItem.width - capsuleWidth >= dp(7))
                    assertTrue(capsuleWidth <= dp(72))
                    if (position == AiEntryPosition.LEFT) {
                        assertTrue(circle.right < menu.left)
                    } else {
                        assertTrue(menu.right < circle.left)
                    }
                    assertTrue(circle.left >= shell.paddingLeft)
                    assertTrue(circle.right <= shell.width - shell.paddingRight)
                    val params = circle.layoutParams as android.widget.LinearLayout.LayoutParams
                    val gap = dp(8)
                    val edge = if (docked) dp(8) else 0
                    assertEquals(if (position == AiEntryPosition.LEFT) edge else gap, params.marginStart)
                    assertEquals(if (position == AiEntryPosition.LEFT) gap else edge, params.marginEnd)
                    assertEquals(0, params.topMargin)
                    assertEquals(0, params.bottomMargin)
                    if (docked) assertTrue(page.bottom <= shell.top) else assertEquals(shell.bottom, page.bottom)
                    val fab = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                        .requireView().findViewById<View>(R.id.fab_add)
                    val location = IntArray(2)
                    fab.getLocationInWindow(location)
                    val shellLocation = IntArray(2)
                    shell.getLocationInWindow(shellLocation)
                    assertTrue(location[1] + fab.height <= shellLocation[1] + shell.paddingTop)
                    separateMenuWidth = menu.width
                    AiAssistantSettingsHelper.saveAiAssistantEnabled(activity, false)
                    activity.refreshBottomNavigationStyle()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    val menu = nav.menu
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.ai_navigation_button).visibility)
                    assertFalse(menu.findItem(R.id.nav_agent).isVisible)
                    assertTrue(nav.width >= separateMenuWidth)
                    assertEquals(R.id.nav_ledger, nav.selectedItemId)
                    assertOnlyChecked(menu, R.id.nav_ledger)
                    assertEquals(AiEntryStyle.SEPARATE_CIRCLE, BottomNavigationPreferences.getAiEntryStyle(activity))
                    assertEquals(position, BottomNavigationPreferences.getAiEntryPosition(activity))
                    AiAssistantSettingsHelper.saveAiAssistantEnabled(activity, true)
                    AssetDisplayHelper.saveShowAsset(activity, false)
                    activity.refreshBottomNavigationStyle()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    val menu = nav.menu
                    assertFalse(menu.findItem(R.id.nav_asset).isVisible)
                    assertFalse(menu.findItem(R.id.nav_agent).isVisible)
                    assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.ai_navigation_button).visibility)
                    assertEquals(R.id.nav_ledger, nav.selectedItemId)
                    assertOnlyChecked(menu, R.id.nav_ledger)
                }
            }
        }
    }
}
