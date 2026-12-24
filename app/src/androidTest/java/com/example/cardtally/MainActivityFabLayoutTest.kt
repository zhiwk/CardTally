package com.example.cardtally

import android.content.Context
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicReference
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiEntryStyle
import com.example.cardtally.util.BottomNavigationPreferences
import com.example.cardtally.util.QuickAddHelper
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityFabLayoutTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        QuickAddHelper.saveQuickAdd(context, false)
    }

    @Test
    fun pagesWithBottomNav_shareFabSpacingAndAssetUsesFloatingAction() {
        val expectedGap = context.resources
            .getDimensionPixelSize(R.dimen.floating_primary_fab_gap_above_nav)
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            assertEquals(expectedGap, measureCurrentFabGap(scenario, "ledger"))

            scenario.onActivity { activity ->
                val bottomNavigation = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                bottomNavigation.selectedItemId = R.id.nav_ledger
            }
            instrumentation.waitForIdleSync()
            assertEquals(expectedGap, measureCurrentFabGap(scenario, "statistics"))

            scenario.onActivity { activity ->
                val bottomNavigation = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                bottomNavigation.selectedItemId = R.id.nav_asset
            }
            instrumentation.waitForIdleSync()
            assertEquals(expectedGap, measureCurrentFabGap(scenario, "asset"))

            scenario.onActivity { activity ->
                val assetFragmentView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                val assetFab = requireNotNull(assetFragmentView?.findViewById<FloatingActionButton>(R.id.fab_add))
                assertEquals(View.VISIBLE, assetFab.visibility)
            }
        }
    }

    @Test
    fun secondaryPages_hideFloatingNavigationShell() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val navShell = activity.findViewById<View>(R.id.nav_shell)
                assertEquals(View.VISIBLE, navShell.visibility)

                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, AddRecordFragment())
                    .addToBackStack(null)
                    .commit()
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val navShell = activity.findViewById<View>(R.id.nav_shell)
                assertEquals(View.GONE, navShell.visibility)

                activity.supportFragmentManager.popBackStack()
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val navShell = activity.findViewById<View>(R.id.nav_shell)
                assertEquals(View.VISIBLE, navShell.visibility)
            }
        }
    }

    @Test
    fun ledgerSelectorReturn_keepsScrollFabAbovePrimaryFab() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val ledgerView = requireNotNull(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                )
                ledgerView.findViewById<View>(R.id.button_ledger_switch).performClick()
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerManagementFragment)
                activity.supportFragmentManager.popBackStack()
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val ledgerView = requireNotNull(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                )
                val scrollFab = requireNotNull(ledgerView.findViewById<FloatingActionButton>(R.id.fab_scroll_top))
                val addFab = requireNotNull(ledgerView.findViewById<FloatingActionButton>(R.id.fab_add))
                scrollFab.visibility = View.VISIBLE

                assertFalse(
                    "The return-to-top FAB must not overlap the primary add FAB after returning from ledger selection.",
                    boundsOverlap(scrollFab, addFab)
                )
            }
        }
    }

    @Test
    fun aiPageHidesShell_drawerNeverRestoresIt_andBackReturnsToRealSource() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val previousAiEnabled = AiAssistantSettingsHelper.getAiAssistantEnabled(context)
        val previousAiStyle = BottomNavigationPreferences.getAiEntryStyle(context)
        try {
            AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
            BottomNavigationPreferences.saveAiEntryStyle(context, AiEntryStyle.IN_MENU)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val bottomNavigation = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    requireNotNull(bottomNavigation.findViewById<View>(R.id.nav_agent)).performClick()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val navShell = activity.findViewById<View>(R.id.nav_shell)
                    val bottomNavigation = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    val agentView = requireNotNull(
                        activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                    )
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is AgentFragment)
                    assertEquals(View.GONE, navShell.visibility)
                    assertEquals(View.GONE, bottomNavigation.visibility)

                    // System bars, IME and large text: composer and drawer stay inside safe areas.
                    val density = activity.resources.displayMetrics.density
                    val topInset = (24 * density).toInt()
                    val bottomInset = (24 * density).toInt()
                    val imeInset = (240 * density).toInt()
                    val insets = WindowInsetsCompat.Builder()
                        .setInsets(WindowInsetsCompat.Type.systemBars(),
                            Insets.of(0, topInset, 0, bottomInset))
                        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeInset))
                        .build()
                    ViewCompat.dispatchApplyWindowInsets(agentView, insets)
                    val header = agentView.findViewById<View>(R.id.appbar)
                    val composer = agentView.findViewById<View>(R.id.layout_agent_composer_container)
                    val composerShell = agentView.findViewById<View>(R.id.layout_agent_composer_shell)
                    val drawer = agentView.findViewById<View>(R.id.layout_agent_session_drawer)
                    assertTrue(header.paddingTop >= topInset)
                    assertTrue(composer.paddingBottom >= imeInset)
                    assertTrue(drawer.paddingBottom >= bottomInset)
                    assertTrue(composerShell.background != null)

                    val history = agentView.findViewById<View>(R.id.button_agent_history)
                    history.performClick()
                    assertEquals(View.VISIBLE, drawer.visibility)
                    assertEquals(View.GONE, navShell.visibility)
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val navShell = activity.findViewById<View>(R.id.nav_shell)
                    val agentView = requireNotNull(
                        activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                    )
                    // Closing the drawer must keep the immersive page and hidden shell.
                    agentView.findViewById<View>(R.id.view_agent_session_overlay).performClick()
                    assertEquals(View.GONE, navShell.visibility)
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.bottom_navigation).visibility)
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is AgentFragment)
                    // Top-left back returns to Ledger and restores the correct highlight.
                    agentView.findViewById<View>(R.id.button_agent_back).performClick()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val navShell = activity.findViewById<View>(R.id.nav_shell)
                    val bottomNavigation = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
                    assertEquals(View.VISIBLE, navShell.visibility)
                    assertEquals(R.id.nav_ledger, bottomNavigation.selectedItemId)
                    assertTrue(bottomNavigation.menu.findItem(R.id.nav_ledger).isChecked)
                    requireNotNull(bottomNavigation.findViewById<View>(R.id.nav_agent)).performClick()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val agentView = requireNotNull(
                        activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                    )
                    agentView.findViewById<View>(R.id.button_agent_history).performClick()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val navShell = activity.findViewById<View>(R.id.nav_shell)
                    val agentView = requireNotNull(
                        activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                    )
                    assertEquals(View.VISIBLE,
                        agentView.findViewById<View>(R.id.layout_agent_session_drawer).visibility)
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val navShell = activity.findViewById<View>(R.id.nav_shell)
                    // The first Back closes the drawer, not the AI page.
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is AgentFragment)
                    assertEquals(View.GONE, navShell.visibility)
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.nav_shell).visibility)
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
                }
            }
        } finally {
            BottomNavigationPreferences.saveAiEntryStyle(context, previousAiStyle)
            AiAssistantSettingsHelper.saveAiAssistantEnabled(context, previousAiEnabled)
        }
    }

    private fun measureCurrentFabGap(scenario: ActivityScenario<MainActivity>, label: String): Int {
        val measuredGap = AtomicReference<Int>()
        scenario.onActivity { activity ->
            activity.supportFragmentManager.executePendingTransactions()
            val navShell = activity.findViewById<View>(R.id.nav_shell)
            val fragmentView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
            val fab = requireNotNull(fragmentView?.findViewById<FloatingActionButton>(R.id.fab_add)) {
                "Missing fab_add for $label"
            }
            measuredGap.set(navShell.topOnScreen() - fab.bottomOnScreen())
        }
        return measuredGap.get()
    }

    private fun View.topOnScreen(): Int {
        val location = IntArray(2)
        getLocationOnScreen(location)
        return location[1]
    }

    private fun View.bottomOnScreen(): Int {
        val location = IntArray(2)
        getLocationOnScreen(location)
        return location[1] + height
    }

    private fun boundsOverlap(first: View, second: View): Boolean {
        val firstLocation = IntArray(2)
        val secondLocation = IntArray(2)
        first.getLocationOnScreen(firstLocation)
        second.getLocationOnScreen(secondLocation)
        return firstLocation[0] < secondLocation[0] + second.width &&
            firstLocation[0] + first.width > secondLocation[0] &&
            firstLocation[1] < secondLocation[1] + second.height &&
            firstLocation[1] + first.height > secondLocation[1]
    }
}
