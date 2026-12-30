package com.example.cardtally

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.testing.WindowFocusWait
import com.example.cardtally.util.LedgerSession
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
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
                val archive = root.findViewById<MaterialButton>(R.id.button_ledger_management_archive_selected)
                val delete = root.findViewById<MaterialButton>(R.id.button_ledger_management_delete_selected)
                assertTrue("the delete/merge button must be visible and reachable", action.isVisible)
                assertFalse("no selection keeps merge disabled", action.isEnabled)
                assertFalse("no selection keeps archive disabled", archive.isEnabled)
                assertFalse("no selection keeps delete disabled", delete.isEnabled)
                assertEquals(context.getString(R.string.ledger_direct_merge_selected), action.text.toString())

                ledgerRow(root, firstName).performClick()
                assertFalse("one selection cannot merge", action.isEnabled)
                assertTrue("one active ledger can be archived when another remains", archive.isEnabled)
                assertTrue("one active ledger can be deleted when another remains", delete.isEnabled)

                ledgerRow(root, firstName).performClick()
                ledgerRow(root, secondName).performClick()
                assertFalse("one selected ledger cannot merge", action.isEnabled)
                assertTrue(delete.isEnabled)
                delete.performClick()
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
                val archive = root.findViewById<MaterialButton>(R.id.button_ledger_management_archive_selected)
                val delete = root.findViewById<MaterialButton>(R.id.button_ledger_management_delete_selected)
                ledgerRow(root, firstName).performClick()
                ledgerRow(root, thirdName).performClick()
                assertTrue("all selected ledgers still permit merge", action.isEnabled)
                assertFalse("archiving all active ledgers is disabled", archive.isEnabled)
                assertFalse("deleting all active ledgers is disabled", delete.isEnabled)
                ledgerRow(root, thirdName).performClick()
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
                context.getString(R.string.ledger_direct_merge_item, secondName, 0, 0),
                firstName,
                0,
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
    fun normalSelectionEntryHasAccessibleMultiSelectDescriptionAnd48dpTarget() {
        launchOnBackStack({ LedgerManagementFragment.newLedgerManagementInstance() }) { scenario ->
            scenario.onActivity { activity ->
                val root = currentView(activity)
                val manage = root.findViewById<View>(R.id.button_ledger_management_manage)
                assertEquals(context.getString(R.string.ledger_direct_select), manage.contentDescription.toString())
                assertTrue("selection entry keeps a 48dp target", manage.width >= (48 * activity.resources.displayMetrics.density).toInt())
                manage.performClick()
                assertEquals(
                    context.getString(R.string.ledger_direct_cancel),
                    manage.contentDescription.toString()
                )
            }
        }
    }

    @Test
    fun batchDeleteUsesOneExplicitDangerConfirmationAndRemovesOnlySelectedLedgers() {
        val retainedId = databaseHelper.getMasterLedgerId()
        val firstName = "ZzVerificationDeleteFirst"
        val secondName = "ZzVerificationDeleteSecond"
        val firstId = databaseHelper.addLedger(firstName)
        val secondId = databaseHelper.addLedger(secondName)
        val retainedName = databaseHelper.getLedgers().single { it.id == retainedId }.name
        val assetName = "ZzVerificationCrossLedgerWallet"
        val assetAmount = 9_876_543.21
        val assetId = databaseHelper.addAsset(Asset(name = assetName, amount = assetAmount))
        DatabaseHelper(context, firstId).use { scoped ->
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-08", amount = 5.0, category = "Food", type = 0, assetId = assetId)
            ) > 0L)
        }
        DatabaseHelper(context, retainedId).use { scoped ->
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-09", amount = 7.0, category = "Food", type = 0, assetId = assetId)
            ) > 0L)
        }
        val balanceBeforeDelete = databaseHelper.getAllAssets().single { it.id == assetId }.amount
        LedgerSession.setCurrentId(context, firstId)

        launchOnBackStack({ LedgerManagementFragment.newLedgerManagementInstance() }) { scenario ->
            scenario.onActivity { activity ->
                val root = currentView(activity)
                root.findViewById<View>(R.id.button_ledger_management_manage).performClick()
                ledgerRow(root, firstName).performClick()
                val delete = root.findViewById<MaterialButton>(R.id.button_ledger_management_delete_selected)
                assertTrue("batch delete remains available with one unselected active ledger", delete.isEnabled)
                assertTrue(delete.text.toString().contains("删除") || delete.text.toString().contains("delete", ignoreCase = true))
                delete.performClick()
            }
            val singleDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_delete_title),
                "single ledger delete confirmation"
            )
            val singlePreview = texts(singleDialog.root).joinToString("\n")
            assertTrue("long deletion preview is inside the native dialog scroll container", hasScrollableAncestor(singleDialog.root, assetName))
            assertTrue("single delete preview identifies the affected global asset", singlePreview.contains(assetName))
            assertTrue("single delete preview identifies retained-ledger asset references", singlePreview.contains(retainedName))
            assertTrue("single delete preview shows the actual current-ledger fallback", singlePreview.contains(firstName) && singlePreview.contains(retainedName))
            assertFalse("asset amounts are not exposed in the confirmation", singlePreview.contains("9876543.21"))
            clickDialogButton(singleDialog.root, context.getString(R.string.dialog_cancel))
            WindowFocusWait.waitForWindowDetached(singleDialog.root, "cancelled single ledger delete")
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(setOf(retainedId, firstId, secondId), databaseHelper.getLedgers().map { it.id }.toSet())
                assertEquals(1, databaseHelper.getLedgerRecordCount(firstId))
                assertEquals(firstId, LedgerSession.getCurrentId(context))
                val root = currentView(activity)
                ledgerRow(root, secondName).performClick()
                root.findViewById<View>(R.id.button_ledger_management_delete_selected).performClick()
            }
            val batchDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_delete_title),
                "batch ledger delete confirmation"
            )
            val batchPreview = texts(batchDialog.root).joinToString("\n")
            assertTrue("batch preview lists both selected ledgers", batchPreview.contains(firstName) && batchPreview.contains(secondName))
            assertTrue("batch preview retains and identifies the cross-ledger reference", batchPreview.contains(assetName) && batchPreview.contains(retainedName))
            assertFalse("batch confirmation does not expose balances", batchPreview.contains("9876543.21"))
            clickDialogButton(batchDialog.root, context.getString(R.string.dialog_cancel))
            WindowFocusWait.waitForWindowDetached(batchDialog.root, "cancelled batch ledger delete")
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(setOf(retainedId, firstId, secondId), databaseHelper.getLedgers().map { it.id }.toSet())
                assertEquals(1, databaseHelper.getLedgerRecordCount(firstId))
                assertEquals(firstId, LedgerSession.getCurrentId(context))
                currentView(activity).findViewById<View>(R.id.button_ledger_management_delete_selected).performClick()
            }
            val confirmedDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_delete_title),
                "batch ledger delete confirmation after cancel"
            )
            clickDialogButton(confirmedDialog.root, context.getString(R.string.ledger_direct_delete_confirm))
            WindowFocusWait.waitForWindowDetached(confirmedDialog.root, "confirmed batch ledger delete")
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertEquals(listOf(retainedId), databaseHelper.getLedgers().map { it.id })
                assertTrue(databaseHelper.getArchivedLedgers().isEmpty())
                assertEquals(retainedId, LedgerSession.getCurrentId(context))
                assertEquals(1, databaseHelper.getLedgerRecordCount(retainedId))
                assertEquals(balanceBeforeDelete, databaseHelper.getAllAssets().single { it.id == assetId }.amount, 0.0)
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
        val originalId = LedgerSession.getCurrentId(context) ?: databaseHelper.getMasterLedgerId()

        launchOnBackStack({ LedgerManagementFragment.newLedgerSelectorInstance() }) { scenario ->
            scenario.onActivity { activity ->
                val root = currentView(activity)
                assertEquals(View.VISIBLE, root.findViewById<View>(R.id.button_ledger_management_add).visibility)
                assertEquals(View.GONE, root.findViewById<View>(R.id.button_ledger_management_manage).visibility)
                assertEquals(View.GONE, root.findViewById<View>(R.id.ledger_management_selection_actions).visibility)
                assertEquals(
                    context.getString(R.string.ledger_direct_selector_title),
                    root.findViewById<TextView>(R.id.ledger_management_title).text.toString()
                )
                root.findViewById<View>(R.id.button_ledger_management_add).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val setup = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    as? LedgerSetupFragment
                assertTrue("selector add opens the ledger create page", setup != null)
                val setupView = requireNotNull(setup).requireView()
                assertTrue(
                    "new ledgers default to automatically including future assets",
                    setupView.findViewById<MaterialSwitch>(R.id.ledger_setup_future).isChecked
                )
                setupView.findViewById<View>(R.id.button_ledger_setup_back).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val selector = currentView(activity)
                assertTrue("back returns to the ledger selector", activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) is LedgerManagementFragment)
                assertEquals(View.VISIBLE, selector.findViewById<View>(R.id.button_ledger_management_add).visibility)
                assertEquals(originalId, LedgerSession.getCurrentId(context) ?: -1L)
                ledgerRow(selector, secondName).performClick()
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
        val secondArchivedName = "ZzVerificationArchivedTwo"
        val archivedId = databaseHelper.addLedger(archivedName)
        val secondArchivedId = databaseHelper.addLedger(secondArchivedName)
        LedgerSession.setCurrentId(context, archivedId)

        launchOnBackStack({ LedgerManagementFragment.newLedgerManagementInstance() }) { scenario ->
            scenario.onActivity { activity ->
                val root = currentView(activity)
                root.findViewById<View>(R.id.button_ledger_management_manage).performClick()
                ledgerRow(root, archivedName).performClick()
                ledgerRow(root, secondArchivedName).performClick()
                root.findViewById<View>(R.id.button_ledger_management_archive_selected).performClick()
            }
            val archiveDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_archive_selected_title),
                "ledger archive confirmation"
            )
            clickDialogButton(archiveDialog.root, context.getString(R.string.dialog_cancel))
            WindowFocusWait.waitForWindowDetached(archiveDialog.root, "cancelled ledger archive confirmation")
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(databaseHelper.getLedgers().any { it.id == archivedId })
                assertTrue(databaseHelper.getLedgers().any { it.id == secondArchivedId })
                assertTrue(databaseHelper.getArchivedLedgers().isEmpty())
                val root = currentView(activity)
                root.findViewById<View>(R.id.button_ledger_management_archive_selected).performClick()
            }
            val confirmedArchiveDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_archive_selected_title),
                "ledger archive confirmation after cancel"
            )
            clickDialogButton(confirmedArchiveDialog.root, context.getString(R.string.ledger_direct_archive_selected))
            WindowFocusWait.waitForWindowDetached(confirmedArchiveDialog.root, "ledger archive confirmation")
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                assertFalse(databaseHelper.getLedgers().any { it.id == archivedId })
                assertEquals(setOf(archivedId, secondArchivedId), databaseHelper.getArchivedLedgers().map { it.id }.toSet())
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
            scenario.onActivity { activity ->
                assertTrue(databaseHelper.getLedgers().any { it.id == archivedId })
                assertTrue(databaseHelper.getArchivedLedgers().any { it.id == secondArchivedId })
                val archivedRow = ledgerRow(currentView(activity), secondArchivedName)
                directClickableText(archivedRow, context.getString(R.string.ledger_direct_restore))!!.performClick()
            }
            val secondRestoreDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.ledger_direct_restore_title),
                "second ledger restore confirmation"
            )
            clickDialogButton(secondRestoreDialog.root, context.getString(R.string.ledger_direct_restore))
            WindowFocusWait.waitForWindowDetached(secondRestoreDialog.root, "second ledger restore confirmation")
            assertTrue(databaseHelper.getArchivedLedgers().isEmpty())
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
                    .commit()
                fm.executePendingTransactions()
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
        val deadline = SystemClock.uptimeMillis() + 10_000L
        var lastState = "dialog action not inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            var clicked = false
            instrumentation.runOnMainSync {
                val attached = root.isAttachedToWindow
                val focused = root.hasWindowFocus()
                val target = if (attached) {
                    directClickableText(root, label) ?: clickableWithText(root, label)
                } else {
                    null
                }
                lastState = "attached=$attached focused=$focused target=${target != null} " +
                    "shown=${target?.isShown} enabled=${target?.isEnabled}"
                if (attached && focused && target != null) {
                    assertTrue("dialog action must be visible: $label", target.isShown)
                    assertTrue("dialog action must be enabled: $label", target.isEnabled)
                    target.performClick()
                    clicked = true
                }
            }
            if (clicked) return
            Thread.sleep(25L)
        }
        throw AssertionError(
            "Dialog action '$label' did not become focused and clickable within 10000ms: $lastState"
        )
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

    private fun hasScrollableAncestor(root: View, text: String): Boolean {
        if (root is TextView && root.text?.contains(text) == true) {
            var parent = root.parent as? View
            while (parent != null) {
                if (parent is ScrollView || parent.javaClass.simpleName.contains("NestedScrollView")) return true
                parent = parent.parent as? View
            }
        }
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                if (hasScrollableAncestor(root.getChildAt(index), text)) return true
            }
        }
        return false
    }

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
    }
}
