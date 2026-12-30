package com.example.cardtally

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.testing.WindowFocusWait
import com.example.cardtally.util.LedgerSession
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.materialswitch.MaterialSwitch
import org.hamcrest.CoreMatchers.sameInstance
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device checks for the direct ledger create/edit page and its account scope review flow.
 *
 * Everything runs against the isolated verification build and a scratch database;
 * every ledger/account created here is removed in teardown.
 */
@RunWith(AndroidJUnit4::class)
class LedgerSetupFormTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var databaseHelper: DatabaseHelper

    private val syntheticLedgerName = "ZzVerificationLedger"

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

    private fun launchSetup(action: (LedgerSetupFragment) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, LedgerSetupFragment.newCreateInstance())
                    .commitNow()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as LedgerSetupFragment
                action(fragment)
            }
            instrumentation.waitForIdleSync()
        }
    }

    private fun launchEdit(ledgerId: Long, action: (LedgerSetupFragment) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, LedgerSetupFragment.newEditInstance(ledgerId))
                    .commitNow()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as LedgerSetupFragment
                action(fragment)
            }
            instrumentation.waitForIdleSync()
        }
    }

    private fun account(name: String, balance: Double = 10.0): Long =
        databaseHelper.addAsset(Asset(name = name, amount = balance, type = 0, categoryLabel = "Cash"))

    @Test
    fun newLedgerForm_inflatesWithVisibleIdentityAndAccountControls() {
        launchSetup { fragment ->
            val view = requireNotNull(fragment.view)
            assertEquals(
                "name field must be visible",
                View.VISIBLE,
                view.findViewById<View>(R.id.ledger_setup_name).visibility
            )
            assertEquals(
                "icon picker must be visible",
                View.VISIBLE,
                view.findViewById<View>(R.id.ledger_setup_icon_picker).visibility
            )
            val accountsTitle = view.findViewById<TextView>(R.id.ledger_setup_accounts_title)
            assertEquals(View.VISIBLE, accountsTitle.visibility)
            assertEquals(context.getString(R.string.ledger_direct_accounts_count, 0, 0), accountsTitle.text.toString())
            assertTrue("the account list must be shown", view.findViewById<View>(R.id.ledger_setup_accounts).isVisible)
            val future = view.findViewById<MaterialSwitch>(R.id.ledger_setup_future)
            assertTrue("the future-account switch must be shown", future.isVisible)
            assertTrue("new ledgers automatically include future accounts", future.isChecked)
            val selectAll = view.findViewById<MaterialCheckBox>(R.id.ledger_setup_toggle_all)
            assertFalse("empty available-asset lists keep select all unchecked", selectAll.isChecked)
            assertFalse("empty available-asset lists disable select all", selectAll.isEnabled)

            val save = view.findViewById<View>(R.id.button_ledger_setup_save)
            val name = view.findViewById<EditText>(R.id.ledger_setup_name)
            assertEquals("unchanged create form hides the bottom action", View.GONE, save.visibility)
            name.setText("   ")
            assertEquals("blank trimmed name keeps the action hidden", View.GONE, save.visibility)
            future.isChecked = false
            assertEquals("changing the future scope reveals the action", View.VISIBLE, save.visibility)
            assertFalse("whitespace names disable creation", save.isEnabled)
            name.setText(syntheticLedgerName)
            assertTrue("valid names enable creation", save.isEnabled)

            assertTrue(
                "the icon picker must meet the 48dp touch target",
                view.findViewById<View>(R.id.ledger_setup_icon_picker).height >= dp(48f)
            )
            assertTrue(
                "the save button must meet the 52dp minimum",
                (save as TextView).minHeight >= dp(52f)
            )
        }
    }

    @Test
    fun newLedgerForm_defaultsRespectLegacyRestrictionsAndSelectAllTogglesAllActive() {
        val master = databaseHelper.getMasterLedgerId()
        val allowedId = account("ZzVerificationAllowed")
        val restrictedId = account("ZzVerificationRestricted")
        databaseHelper.updateAssetLedgerAvailability(
            restrictedId,
            allLedgers = false,
            ledgerIds = setOf(master)
        )

        launchSetup { fragment ->
            val view = requireNotNull(fragment.view)
            assertTrue(
                "the asset-side allowed account starts checked",
                checkbox(accountRow(view, "ZzVerificationAllowed")).isChecked
            )
            assertFalse(
                "a stored legacy restriction is not expanded by default",
                checkbox(accountRow(view, "ZzVerificationRestricted")).isChecked
            )
            assertTrue(
                "unrestricted accounts remain available",
                databaseHelper.isAssetAvailable(databaseHelper.getLedgers().first().id, allowedId)
            )
            val toggle = view.findViewById<MaterialCheckBox>(R.id.ledger_setup_toggle_all)
            assertFalse("partial asset selection appears unchecked", toggle.isChecked)
            assertTrue("select all is available when active assets exist", toggle.isEnabled)
            assertEquals(context.getString(R.string.ledger_direct_select_all), toggle.contentDescription.toString())
            accountRow(view, "ZzVerificationAllowed").performClick()
            assertFalse("single-asset changes refresh the select-all checkbox", toggle.isChecked)
            assertFalse(checkbox(accountRow(view, "ZzVerificationAllowed")).isChecked)
            toggle.performClick()
            assertTrue(checkbox(accountRow(view, "ZzVerificationAllowed")).isChecked)
            assertTrue("Select all covers every active account", checkbox(accountRow(view, "ZzVerificationRestricted")).isChecked)
            assertTrue("all-selected assets show the checkbox checked", toggle.isChecked)
            assertEquals(context.getString(R.string.ledger_direct_clear_all), toggle.contentDescription.toString())
            toggle.performClick()
            assertFalse(checkbox(accountRow(view, "ZzVerificationAllowed")).isChecked)
            assertFalse(checkbox(accountRow(view, "ZzVerificationRestricted")).isChecked)
            assertFalse("clearing all returns the checkbox to unchecked", toggle.isChecked)
            assertEquals(context.getString(R.string.ledger_direct_select_all), toggle.contentDescription.toString())
            assertTrue("future-account policy is independent of select all", view.findViewById<MaterialSwitch>(R.id.ledger_setup_future).isChecked)
        }
    }

    @Test
    fun newLedgerForm_explicitlyCheckingLegacyRestrictedAssetOpensOnlyThatPair() {
        val master = databaseHelper.getMasterLedgerId()
        val restrictedId = account("ZzVerificationRestricted")
        databaseHelper.updateAssetLedgerAvailability(
            restrictedId,
            allLedgers = false,
            ledgerIds = setOf(master)
        )

        launchSetup { fragment ->
            val view = requireNotNull(fragment.view)
            assertFalse(checkbox(accountRow(view, "ZzVerificationRestricted")).isChecked)
            view.findViewById<EditText>(R.id.ledger_setup_name).setText(syntheticLedgerName)
            accountRow(view, "ZzVerificationRestricted").performClick()
            view.findViewById<View>(R.id.button_ledger_setup_save).performClick()
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.ledger_setup_preview).visibility)
            view.findViewById<View>(R.id.ledger_setup_preview_confirm).performClick()
        }

        val ledger = databaseHelper.getLedgers().single { it.name == syntheticLedgerName }
        assertTrue("ledger-side confirmation must control the effective pair",
            databaseHelper.isAssetAvailable(ledger.id, restrictedId))
        assertTrue("new ledger future-asset policy remains independent",
            databaseHelper.getLedgerIncludesFutureAssets(ledger.id))
    }

    @Test
    fun newLedgerForm_previewListsChangesAndCancelKeepsDraftWithoutWriting() {
        val master = databaseHelper.getMasterLedgerId()
        account("ZzVerificationRemoved")
        account("ZzVerificationKept")
        val addedId = account("ZzVerificationAdded")
        databaseHelper.updateAssetLedgerAvailability(
            addedId,
            allLedgers = false,
            ledgerIds = setOf(master)
        )

        launchSetup { fragment ->
            val view = requireNotNull(fragment.view)
            val name = view.findViewById<EditText>(R.id.ledger_setup_name)
            name.setText(syntheticLedgerName)
            assertFalse(
                "restricted account is not selected by default",
                checkbox(accountRow(view, "ZzVerificationAdded")).isChecked
            )
            accountRow(view, "ZzVerificationAdded").performClick()
            accountRow(view, "ZzVerificationRemoved").performClick()
            val future = view.findViewById<MaterialSwitch>(R.id.ledger_setup_future)
            future.isChecked = false

            val save = view.findViewById<View>(R.id.button_ledger_setup_save)
            assertEquals(context.getString(R.string.ledger_direct_view_changes), (save as TextView).text.toString())
            assertTrue(save.isVisible)
            save.performClick()

            val preview = view.findViewById<View>(R.id.ledger_setup_preview)
            assertEquals(View.VISIBLE, preview.visibility)
            val previewText = view.findViewById<TextView>(R.id.ledger_setup_preview_text).text.toString()
            assertTrue(
                "preview must name added accounts: $previewText",
                previewText.contains(context.getString(R.string.ledger_direct_preview_added, "ZzVerificationAdded"))
            )
            assertTrue(
                "preview must name removed accounts: $previewText",
                previewText.contains(context.getString(R.string.ledger_direct_preview_removed, "ZzVerificationRemoved"))
            )
            assertTrue(previewText.contains(context.getString(R.string.ledger_direct_preview_future_off)))
            assertEquals(View.GONE, view.findViewById<View>(R.id.button_ledger_setup_save).visibility)

            view.findViewById<View>(R.id.ledger_setup_preview_cancel).performClick()
            assertEquals(View.GONE, preview.visibility)
            assertTrue(view.findViewById<View>(R.id.button_ledger_setup_save).isVisible)
            assertEquals(syntheticLedgerName, name.text.toString())
            assertTrue(checkbox(accountRow(view, "ZzVerificationAdded")).isChecked)
            assertFalse(checkbox(accountRow(view, "ZzVerificationRemoved")).isChecked)
            assertTrue(checkbox(accountRow(view, "ZzVerificationKept")).isChecked)
            assertFalse(future.isChecked)
            assertTrue(
                "cancelling the preview must not create a ledger",
                databaseHelper.getLedgers().none { it.name == syntheticLedgerName }
            )
        }
    }

    @Test
    fun newLedgerForm_confirmPreviewCreatesLedgerOnceWithExplicitScope() {
        val removedId = account("ZzVerificationRemoved")
        val keptId = account("ZzVerificationKept", balance = 25.0)

        launchSetup { fragment ->
            val view = requireNotNull(fragment.view)
            view.findViewById<EditText>(R.id.ledger_setup_name).setText(syntheticLedgerName)
            accountRow(view, "ZzVerificationRemoved").performClick()
            view.findViewById<MaterialSwitch>(R.id.ledger_setup_future).isChecked = false
            view.findViewById<View>(R.id.button_ledger_setup_save).performClick()
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.ledger_setup_preview).visibility)

            val confirm = view.findViewById<View>(R.id.ledger_setup_preview_confirm)
            confirm.performClick()
            confirm.performClick()
        }

        val created = databaseHelper.getLedgers().filter { it.name == syntheticLedgerName }
        assertEquals("repeated confirmation must not create duplicate ledgers", 1, created.size)
        val ledgerId = created.single().id
        assertFalse(databaseHelper.isAssetAvailable(ledgerId, removedId))
        assertTrue(databaseHelper.isAssetAvailable(ledgerId, keptId))
        assertFalse(databaseHelper.getLedgerIncludesFutureAssets(ledgerId))
        assertEquals(ledgerId, LedgerSession.getCurrentId(context) ?: -1L)
        assertEquals(2, databaseHelper.getAllAssets().size)
        assertEquals(35.0, databaseHelper.getAllAssets().sumOf { it.amount }, 0.0)
    }

    @Test
    fun editLedgerForm_loadsEffectiveScopeAndKeepsArchivedAssetsHidden() {
        val ledgerId = databaseHelper.addLedger("ZzVerificationOriginal")
        val activeId = account("ZzVerificationActive")
        val excludedId = account("ZzVerificationExcluded")
        val archivedId = account("ZzVerificationArchived")
        databaseHelper.archiveAsset(archivedId)
        val preview = databaseHelper.previewLedgerAssetScope(ledgerId, setOf(activeId), includeFuture = true)
        assertTrue(databaseHelper.saveLedgerSettings(ledgerId, "ZzVerificationOriginal", "tabler_book", preview))
        assertFalse(databaseHelper.isAssetAvailable(ledgerId, archivedId))

        launchEdit(ledgerId) { fragment ->
            val view = requireNotNull(fragment.view)
            val name = view.findViewById<EditText>(R.id.ledger_setup_name)
            assertEquals("ZzVerificationOriginal", name.text.toString())
            assertTrue(checkbox(accountRow(view, "ZzVerificationActive")).isChecked)
            assertFalse(checkbox(accountRow(view, "ZzVerificationExcluded")).isChecked)
            assertTrue("saved future policy is restored", view.findViewById<MaterialSwitch>(R.id.ledger_setup_future).isChecked)
            assertTrue(
                "archived accounts are not listed as editable active accounts",
                accountRows(view).none { row -> texts(row).contains("ZzVerificationArchived") }
            )
            assertEquals(View.GONE, view.findViewById<View>(R.id.button_ledger_setup_save).visibility)

            name.setText("ZzVerificationRenamed")
            val save = view.findViewById<View>(R.id.button_ledger_setup_save)
            assertEquals(View.VISIBLE, save.visibility)
            assertEquals(context.getString(R.string.ledger_direct_save_edit), (save as TextView).text.toString())
            save.performClick()
            assertEquals(
                "identity-only edits save without opening a scope preview",
                View.GONE,
                view.findViewById<View>(R.id.ledger_setup_preview).visibility
            )
        }

        assertEquals("ZzVerificationRenamed", databaseHelper.getLedgers().first { it.id == ledgerId }.name)
        assertTrue(databaseHelper.isAssetAvailable(ledgerId, activeId))
        assertFalse(databaseHelper.isAssetAvailable(ledgerId, excludedId))
        assertFalse("ledger edits must not make archived assets available",
            databaseHelper.isAssetAvailable(ledgerId, archivedId))
    }

    @Test
    fun editLedgerForm_scopePreviewCancelWritesNothingAndConfirmSavesIdentityAndRangeTogether() {
        val ledgerId = databaseHelper.addLedger("ZzVerificationEditable")
        val activeId = account("ZzVerificationActive")
        val keptId = account("ZzVerificationKept")
        val archivedId = account("ZzVerificationArchived")
        databaseHelper.archiveAsset(archivedId)
        assertFalse(databaseHelper.isAssetAvailable(ledgerId, archivedId))

        launchEdit(ledgerId) { fragment ->
            val view = requireNotNull(fragment.view)
            view.findViewById<EditText>(R.id.ledger_setup_name).setText("ZzVerificationScoped")
            accountRow(view, "ZzVerificationActive").performClick()
            val future = view.findViewById<MaterialSwitch>(R.id.ledger_setup_future)
            future.isChecked = false

            val save = view.findViewById<View>(R.id.button_ledger_setup_save)
            assertEquals(context.getString(R.string.ledger_direct_view_changes), (save as TextView).text.toString())
            save.performClick()
            val preview = view.findViewById<View>(R.id.ledger_setup_preview)
            assertEquals(View.VISIBLE, preview.visibility)
            val previewText = view.findViewById<TextView>(R.id.ledger_setup_preview_text).text.toString()
            assertTrue(
                "preview must name removed accounts: $previewText",
                previewText.contains(context.getString(R.string.ledger_direct_preview_removed, "ZzVerificationActive"))
            )
            assertTrue(previewText.contains(context.getString(R.string.ledger_direct_preview_future_off)))

            view.findViewById<View>(R.id.ledger_setup_preview_cancel).performClick()
            assertEquals(View.GONE, preview.visibility)
            assertTrue(view.findViewById<View>(R.id.button_ledger_setup_save).isVisible)
            assertEquals("ZzVerificationEditable", databaseHelper.getLedgers().first { it.id == ledgerId }.name)
            assertTrue(databaseHelper.isAssetAvailable(ledgerId, activeId))
            assertTrue(databaseHelper.getLedgerIncludesFutureAssets(ledgerId))

            view.findViewById<View>(R.id.button_ledger_setup_save).performClick()
            assertEquals(View.VISIBLE, preview.visibility)
            view.findViewById<View>(R.id.ledger_setup_preview_confirm).performClick()
        }

        assertEquals("ZzVerificationScoped", databaseHelper.getLedgers().first { it.id == ledgerId }.name)
        assertFalse(databaseHelper.isAssetAvailable(ledgerId, activeId))
        assertTrue(databaseHelper.isAssetAvailable(ledgerId, keptId))
        assertFalse(databaseHelper.getLedgerIncludesFutureAssets(ledgerId))
        assertFalse("confirming active scope must not make archived assets available",
            databaseHelper.isAssetAvailable(ledgerId, archivedId))
        assertEquals(0, databaseHelper.getLedgerRecordCount(ledgerId))
    }

    @Test
    fun discardConfirmation_onToolbarAndSystemBack_preservesDraftAcrossRecreate() {
        account("ZzVerificationAccount")
        val discardTitle = context.getString(R.string.ledger_setup_discard_title)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, LedgerFragment())
                    .commitNow()
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, LedgerSetupFragment.newCreateInstance())
                    .addToBackStack("ledger-setup-test")
                    .commit()
                activity.supportFragmentManager.executePendingTransactions()
            }
            instrumentation.waitForIdleSync()
            waitForActivityWindowFocus(scenario)
            scenario.onActivity { activity ->
                val view = (activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as LedgerSetupFragment).requireView()
                view.findViewById<EditText>(R.id.ledger_setup_name).setText(syntheticLedgerName)
                view.findViewById<MaterialSwitch>(R.id.ledger_setup_future).isChecked = false
            }

            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val view = (activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as LedgerSetupFragment).requireView()
                assertEquals(syntheticLedgerName, view.findViewById<EditText>(R.id.ledger_setup_name).text.toString())
                assertFalse(view.findViewById<MaterialSwitch>(R.id.ledger_setup_future).isChecked)
                assertTrue(checkbox(accountRow(view, "ZzVerificationAccount")).isChecked)
                assertTrue(
                    "restored all-selected asset draft restores the select-all checkbox",
                    view.findViewById<MaterialCheckBox>(R.id.ledger_setup_toggle_all).isChecked
                )
                view.findViewById<View>(R.id.button_ledger_setup_back).performClick()
            }
            val firstDiscard = WindowFocusWait.waitForFocusedWindowWithText(
                discardTitle, "discard confirmation"
            )
            onView(withText(discardTitle))
                .inRoot(RootMatchers.withDecorView(sameInstance(firstDiscard.root)))
                .check(matches(isDisplayed()))
            onView(withText(R.string.ledger_setup_continue_editing))
                .inRoot(RootMatchers.withDecorView(sameInstance(firstDiscard.root)))
                .perform(click())
            WindowFocusWait.waitForWindowDetached(firstDiscard.root, "discard confirmation")
            waitForActivityWindowFocus(scenario)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as? LedgerSetupFragment
                assertTrue("setup page must be resumed before system back", fragment?.isResumed == true)
                val view = requireNotNull(fragment).requireView()
                assertTrue(
                    "setup view must belong to the focused activity window",
                    view.isAttachedToWindow && fragment.requireActivity() === activity &&
                        activity.window.decorView.hasWindowFocus()
                )
                assertEquals(syntheticLedgerName, view.findViewById<EditText>(R.id.ledger_setup_name).text.toString())
                assertEquals(
                    "cancelled discard must keep the draft dirty before system back",
                    View.VISIBLE,
                    view.findViewById<View>(R.id.button_ledger_setup_save).visibility
                )
                fragment.requireActivity().onBackPressedDispatcher.onBackPressed()
            }
            val secondDiscard = WindowFocusWait.waitForFocusedWindowWithText(
                discardTitle, "second discard confirmation"
            )
            onView(withText(discardTitle))
                .inRoot(RootMatchers.withDecorView(sameInstance(secondDiscard.root)))
                .check(matches(isDisplayed()))
            onView(withText(R.string.ledger_setup_discard_message))
                .inRoot(RootMatchers.withDecorView(sameInstance(secondDiscard.root)))
                .check(matches(isDisplayed()))
            onView(withText(R.string.ledger_setup_continue_editing))
                .inRoot(RootMatchers.withDecorView(sameInstance(secondDiscard.root)))
                .check(matches(isDisplayed()))
            onView(withText(R.string.ledger_setup_discard))
                .inRoot(RootMatchers.withDecorView(sameInstance(secondDiscard.root)))
                .perform(click())
            WindowFocusWait.waitForWindowDetached(secondDiscard.root, "second discard confirmation")
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                assertTrue(
                    "discard must return to the caller",
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment
                )
                assertTrue(
                    "discarding must not create a ledger",
                    databaseHelper.getLedgers().none { it.name == syntheticLedgerName }
                )
            }
        }
    }

    @Test
    fun assetHistoryQuery_seesRecordsFromEveryLedger() {
        val assetId = account("ZzVerificationCash")
        val second = databaseHelper.addLedger(syntheticLedgerName)
        LedgerSession.setCurrentId(context, second)
        databaseHelper.addRecord(
            Record(
                date = "2026-09-11",
                amount = 3.0,
                category = "餐饮",
                type = 0,
                assetId = assetId
            )
        )

        val history = databaseHelper.getAllRecordsByAssetId(assetId)
        assertEquals("the global asset history must include the other ledger's record", 1, history.size)
        assertEquals(second, history.first().ledgerId ?: -1L)
    }

    private fun waitForActivityWindowFocus(
        scenario: ActivityScenario<MainActivity>,
        timeoutMs: Long = 10_000L
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no activity state inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            var ready = false
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                lastState = "attached=${decor.isAttachedToWindow} focus=${decor.hasWindowFocus()} " +
                    "layoutRequested=${decor.isLayoutRequested}"
                ready = decor.isAttachedToWindow && decor.hasWindowFocus() && !decor.isLayoutRequested
            }
            if (ready) { return }
            Thread.sleep(25L)
        }
        throw AssertionError("Activity window did not become focused within ${timeoutMs}ms: $lastState")
    }

    private fun accountRows(root: View): List<View> {
        val container = root.findViewById<ViewGroup>(R.id.ledger_setup_accounts)
        return (0 until container.childCount).map { container.getChildAt(it) }
    }

    private fun accountRow(root: View, name: String): View =
        accountRows(root).firstOrNull { row -> texts(row).contains(name) }
            ?: error("Missing account row: $name")

    private fun texts(root: View): List<String> {
        val result = mutableListOf<String>()
        if (root is TextView) result += root.text?.toString().orEmpty()
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) result += texts(root.getChildAt(index))
        }
        return result
    }

    private fun checkbox(root: View): CheckBox = findCheckBox(root) ?: error("Missing account checkbox")

    private fun findCheckBox(root: View): CheckBox? {
        if (root is CheckBox) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findCheckBox(root.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun dp(value: Float): Int = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
    }
}
