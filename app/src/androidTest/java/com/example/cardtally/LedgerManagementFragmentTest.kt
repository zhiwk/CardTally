package com.example.cardtally

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.testing.WindowFocusWait
import com.example.cardtally.util.LedgerSession
import com.google.android.material.button.MaterialButton
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** On-device checks for the ledger selector and direct ledger management page. */
@RunWith(AndroidJUnit4::class)
class LedgerManagementFragmentTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var databaseHelper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context.deleteDatabase(DATABASE_NAME)
        databaseHelper = DatabaseHelper(context)
        LedgerSession.setCurrentId(context, databaseHelper.getMasterLedgerId())
    }

    @After
    fun tearDown() {
        databaseHelper.getLedgers()
            .filter { it.name.startsWith("ZzVerification") }
            .forEach { databaseHelper.deleteLedgers(setOf(it.id)) }
        databaseHelper.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun managementMode_toolbarAndSystemBackReturnToCaller() {
        assertToolbarAndSystemBackReturn { LedgerManagementFragment.newLedgerManagementInstance() }
    }

    @Test
    fun selectorMode_toolbarAndSystemBackReturnToCaller() {
        assertToolbarAndSystemBackReturn { LedgerManagementFragment.newLedgerSelectorInstance() }
    }

    @Test
    fun managementSelection_toolbarAndSystemBackClearSelectionBeforeLeavingPage() {
        val firstName = databaseHelper.getLedgers().first().name
        val secondName = "ZzVerificationSecond"
        databaseHelper.addLedger(secondName)

        listOf(false, true).forEach { selectLedger ->
            launchOnBackStack({ LedgerManagementFragment.newLedgerManagementInstance() }) { scenario ->
                scenario.onActivity { activity ->
                    val root = currentView(activity)
                    val manage = root.findViewById<View>(R.id.button_ledger_management_manage)
                    assertEquals(context.getString(R.string.ledger_direct_select), manage.contentDescription.toString())
                    assertTrue("merge icon control keeps a full touch target", manage.isClickable)
                    manage.performClick()
                    if (selectLedger) ledgerRow(root, firstName).performClick()

                    if (selectLedger) {
                        // Toolbar Back and system/edge Back use the same dispatcher path.
                        root.findViewById<View>(R.id.button_ledger_management_back).performClick()
                    } else {
                        activity.onBackPressedDispatcher.onBackPressed()
                    }
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerManagementFragment)
                    assertEquals(View.GONE, root.findViewById<View>(R.id.ledger_management_selection_actions).visibility)
                    assertEquals(context.getString(R.string.ledger_direct_select), manage.contentDescription.toString())
                    assertEquals(
                        context.getString(R.string.ledger_direct_selected_count, 0),
                        root.findViewById<TextView>(R.id.ledger_management_selection_count).text.toString()
                    )
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity -> assertReturnedToCaller(activity, "second back") }
            }
        }
    }

    private fun assertToolbarAndSystemBackReturn(create: () -> Fragment) {
        launchOnBackStack(create) { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.button_ledger_management_back).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertReturnedToCaller(activity, "toolbar back")
            }
        }
        launchOnBackStack(create) { scenario ->
            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.onBackPressed()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertReturnedToCaller(activity, "system back")
            }
        }
    }

    @Test
    fun selectionMode_allowsFirstLedgerAndOffersDeleteArchiveAndMergeActions() {
        val firstId = databaseHelper.getMasterLedgerId()
        val firstName = databaseHelper.getLedgers().first { it.id == firstId }.name
        val secondName = "ZzVerificationSecond"
        val thirdName = "ZzVerificationThird"
        databaseHelper.addAsset(Asset(name = "ZzVerificationAccount", amount = 10.0, type = 0, categoryLabel = "Cash"))
        databaseHelper.addLedger(secondName)
        databaseHelper.addLedger(thirdName)

        launchOnBackStack({ LedgerManagementFragment.newLedgerManagementInstance() }) { scenario ->
            scenario.onActivity { activity ->
                val root = currentView(activity)
                assertEquals(
                    "selection actions start hidden outside selection mode",
                    View.GONE,
                    root.findViewById<View>(R.id.ledger_management_selection_actions).visibility
                )
                val manage = root.findViewById<View>(R.id.button_ledger_management_manage)
                assertTrue(manage.isVisible)
                manage.performClick()

                val actions = root.findViewById<View>(R.id.ledger_management_selection_actions)
                assertEquals(
                    "entering selection mode must reveal the action bar",
                    View.VISIBLE,
                    actions.visibility
                )
                val action = root.findViewById<MaterialButton>(R.id.button_ledger_management_selection_action)
                assertTrue("the delete/merge button must be visible and reachable", action.isVisible)
                assertFalse("no selection keeps the action disabled", action.isEnabled)
                assertEquals(context.getString(R.string.ledger_direct_select_action_hint), action.text.toString())

                ledgerRow(root, firstName).performClick()
                assertTrue("the first ledger is not specially protected", action.isEnabled)
                assertEquals(context.getString(R.string.ledger_direct_delete_selected), action.text.toString())
                assertTrue(root.findViewById<MaterialButton>(R.id.button_ledger_management_archive_selected).isEnabled)

                ledgerRow(root, firstName).performClick()
                ledgerRow(root, secondName).performClick()
                assertTrue("one ledger enables deletion", action.isEnabled)
                assertEquals(context.getString(R.string.ledger_direct_delete_selected), action.text.toString())
                action.performClick()
            }

            val deleteTitle = context.getString(R.string.ledger_direct_delete_title)
            val deleteDialog = WindowFocusWait.waitForFocusedWindowWithText(deleteTitle, "delete confirmation")
            clickDialogButton(deleteDialog.root, context.getString(R.string.dialog_cancel))
            WindowFocusWait.waitForWindowDetached(deleteDialog.root, "delete confirmation")

            scenario.onActivity { activity ->
                assertTrue(
                    "cancelled deletion keeps the selected ledger",
                    databaseHelper.getLedgers().any { it.name == secondName }
                )
                val root = currentView(activity)
                val action = root.findViewById<MaterialButton>(R.id.button_ledger_management_selection_action)
                ledgerRow(root, firstName).performClick()
                assertTrue("two ledgers enable merge", action.isEnabled)
                assertEquals(context.getString(R.string.ledger_direct_merge_selected), action.text.toString())
                action.performClick()
            }

            val chooseTargetTitle = context.getString(R.string.ledger_direct_choose_target)
            val targetSheet = WindowFocusWait.waitForFocusedWindowWithText(chooseTargetTitle, "merge target sheet")
            clickDialogButton(targetSheet.root, firstName)
            WindowFocusWait.waitForWindowDetached(targetSheet.root, "merge target sheet")

            val mergeMessage = context.getString(
                R.string.ledger_direct_merge_message,
                context.getString(R.string.ledger_direct_merge_item, secondName, 0),
                firstName,
                0
            )
            val mergeDialog = WindowFocusWait.waitForFocusedWindowWithText(mergeMessage, "merge confirmation")
            clickDialogButton(mergeDialog.root, context.getString(R.string.ledger_direct_merge_confirm))
            WindowFocusWait.waitForWindowDetached(mergeDialog.root, "merge confirmation")
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val ledgers = databaseHelper.getLedgers()
                assertTrue("selected merge target is retained", ledgers.any { it.id == firstId })
                assertFalse("source ledger is removed", ledgers.any { it.name == secondName })
                assertTrue("unselected ledger remains", ledgers.any { it.name == thirdName })
                val root = currentView(activity)
                assertEquals(
                    "selection mode closes after merge",
                    View.GONE,
                    root.findViewById<View>(R.id.ledger_management_selection_actions).visibility
                )
                assertTrue(root.findViewById<View>(R.id.button_ledger_management_manage).isVisible)
                assertEquals(firstId, LedgerSession.getCurrentId(context) ?: -1L)
            }
        }
    }

    @Test
    fun managementRows_editOrCreateWithoutSwitchingCurrentLedger() {
        val masterId = databaseHelper.getMasterLedgerId()
        val secondName = "ZzVerificationSecond"
        databaseHelper.addLedger(secondName)

        launchOnBackStack({ LedgerManagementFragment.newLedgerManagementInstance() }) { scenario ->
            scenario.onActivity { activity ->
                ledgerRow(currentView(activity), secondName).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertTrue("row tap opens the ledger detail page", fragment is LedgerSetupFragment)
                assertEquals(
                    secondName,
                    fragment!!.requireView().findViewById<EditText>(R.id.ledger_setup_name).text.toString()
                )
                assertEquals("editing does not switch the current ledger", masterId, LedgerSession.getCurrentId(context) ?: -1L)
                activity.supportFragmentManager.popBackStack()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerManagementFragment)
                currentView(activity).findViewById<View>(R.id.button_ledger_management_add).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertTrue("add opens the create page", fragment is LedgerSetupFragment)
                assertEquals("", fragment!!.requireView().findViewById<EditText>(R.id.ledger_setup_name).text.toString())
                assertEquals("creating a draft does not switch the current ledger", masterId, LedgerSession.getCurrentId(context) ?: -1L)
            }
        }
    }

    @Test
    fun selectorRow_switchesCurrentLedgerAndReturns() {
        val secondName = "ZzVerificationSecond"
        val secondId = databaseHelper.addLedger(secondName)

        launchOnBackStack({ LedgerManagementFragment.newLedgerSelectorInstance() }) { scenario ->
            scenario.onActivity { activity ->
                val root = currentView(activity)
                assertEquals(View.GONE, root.findViewById<View>(R.id.button_ledger_management_add).visibility)
                assertEquals(View.GONE, root.findViewById<View>(R.id.button_ledger_management_manage).visibility)
                assertEquals(View.GONE, root.findViewById<View>(R.id.ledger_management_selection_actions).visibility)
                assertEquals(
                    context.getString(R.string.ledger_direct_selector_title),
                    root.findViewById<TextView>(R.id.ledger_management_title).text.toString()
                )
                ledgerRow(root, secondName).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
                assertEquals(secondId, LedgerSession.getCurrentId(context) ?: -1L)
            }
        }
    }

    @Test
    fun archiveCurrentLedger_switchesSafelyAndManagementCanRestoreIt() {
        val firstId = databaseHelper.getMasterLedgerId()
        val archivedName = "ZzVerificationArchived"
        val archivedId = databaseHelper.addLedger(archivedName)
        LedgerSession.setCurrentId(context, archivedId)

        launchOnBackStack({ LedgerManagementFragment.newLedgerManagementInstance() }) { scenario ->
            scenario.onActivity { activity ->
                val root = currentView(activity)
                root.findViewById<View>(R.id.button_ledger_management_manage).performClick()
                ledgerRow(root, archivedName).performClick()
                root.findViewById<View>(R.id.button_ledger_management_archive_selected).performClick()
            }
            val archiveDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_archive_title),
                "ledger archive confirmation"
            )
            clickDialogButton(archiveDialog.root, context.getString(R.string.ledger_direct_archive_confirm))
            WindowFocusWait.waitForWindowDetached(archiveDialog.root, "ledger archive confirmation")
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                assertFalse(databaseHelper.getLedgers().any { it.id == archivedId })
                assertEquals(archivedId, databaseHelper.getArchivedLedgers().single().id)
                assertEquals(firstId, LedgerSession.getCurrentId(context))
                val archivedRow = ledgerRow(currentView(activity), archivedName)
                directClickableText(archivedRow, context.getString(R.string.ledger_direct_restore))!!.performClick()
            }
            val restoreDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_restore_title),
                "ledger restore confirmation"
            )
            clickDialogButton(restoreDialog.root, context.getString(R.string.ledger_direct_restore))
            WindowFocusWait.waitForWindowDetached(restoreDialog.root, "ledger restore confirmation")
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertTrue(databaseHelper.getLedgers().any { it.id == archivedId })
                assertTrue(databaseHelper.getArchivedLedgers().isEmpty())
            }
        }
    }

    private fun launchOnBackStack(create: () -> Fragment, block: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fm = activity.supportFragmentManager
                fm.beginTransaction()
                    .replace(R.id.fragment_container, LedgerFragment())
                    .commitNow()
                fm.beginTransaction()
                    .replace(R.id.fragment_container, create())
                    .addToBackStack("ledger-management-test")
                    .commitNow()
            }
            instrumentation.waitForIdleSync()
            block(scenario)
        }
    }

    private fun assertReturnedToCaller(activity: MainActivity, label: String) {
        assertTrue(
            "$label must return to the caller",
            activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment
        )
        assertEquals(
            "$label must clear the management back-stack entry",
            0,
            activity.supportFragmentManager.backStackEntryCount
        )
    }

    private fun currentView(activity: MainActivity): View =
        requireNotNull(activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view)

    private fun ledgerRow(root: View, name: String): View {
        val list = root.findViewById<ViewGroup>(R.id.ledger_management_list)
        for (index in 0 until list.childCount) {
            val row = list.getChildAt(index)
            if (texts(row).contains(name)) return row
        }
        error("Missing ledger row: $name")
    }

    private fun clickDialogButton(root: View, label: String) {
        val target = directClickableText(root, label) ?: clickableWithText(root, label)
            ?: error("Missing clickable dialog action: $label")
        assertTrue("dialog action must be visible: $label", target.isShown)
        assertTrue("dialog action must be enabled: $label", target.isEnabled)
        target.performClick()
    }

    private fun directClickableText(root: View, label: String): View? {
        if (root is TextView && root.text?.toString() == label && root.isClickable) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                directClickableText(root.getChildAt(index), label)?.let { return it }
            }
        }
        return null
    }

    private fun clickableWithText(root: View, label: String): View? {
        if (root is TextView && root.text?.toString() == label) {
            var candidate: View? = root
            while (candidate != null) {
                if (candidate.isClickable) return candidate
                candidate = candidate.parent as? View
            }
        }
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                clickableWithText(root.getChildAt(index), label)?.let { return it }
            }
        }
        return null
    }

    private fun texts(root: View): List<String> {
        val result = mutableListOf<String>()
        if (root is TextView) result += root.text?.toString().orEmpty()
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) result += texts(root.getChildAt(index))
        }
        return result
    }

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
    }
}
