package com.example.cardtally

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.ai.AiRecordAuditStore
import com.example.cardtally.ai.AiRecordEngine
import com.example.cardtally.ai.RecordToolProtocol
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.testing.WindowFocusWait
import org.hamcrest.CoreMatchers.sameInstance
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordArchivedAssetEditTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var context: Context
    private lateinit var db: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("CardTally.db")
        db = DatabaseHelper(context)
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) {
            db.close()
            context.deleteDatabase("CardTally.db")
        }
    }

    @Test
    fun archivedIncomeAndExpenseCannotClearOrChangeAccountUntilUnarchived() {
        val other = account("Replacement")
        for (type in 0..1) {
            val asset = account("Original $type")
            val before = incomeOrExpense(type, asset)
            val balanceBefore = balance(asset)
            db.archiveAsset(asset)
            val clear = before.copy(assetId = null, assetSource = null)

            assertEquals(0, db.updateRecord(before.copy(amount = 15.0)))
            assertEquals(0, db.updateRecord(before.copy(assetId = other, assetSource = "Replacement")))
            assertEquals(0, db.updateRecord(clear))
            assertEquals(before, db.getRecordById(before.id))
            assertEquals(balanceBefore, balance(asset), 0.0)
            assertEquals(100.0, balance(other), 0.0)

            assertTrue(db.unarchiveAsset(asset))
            assertEquals(1, db.updateRecord(clear))
            val unlinked = requireNotNull(db.getRecordById(before.id))
            assertNull(unlinked.assetId)
            assertNull(unlinked.assetSource)
            assertEquals(100.0, balance(asset), 0.0)
        }
    }

    @Test
    fun eitherArchivedTransferEndBlocksReplacementFromASharingLedger() {
        val sharedLedger = requireNotNull(db.createLedgerInAssetGroup("Shared", db.getMasterLedgerId()))
        DatabaseHelper(context, sharedLedger).use { sharedDb ->
            for (archiveDestination in listOf(false, true)) {
                val source = account("Source $archiveDestination")
                val destination = account("Destination $archiveDestination")
                val other = account("Replacement $archiveDestination")
                val before = transfer(source, destination, sharedDb)
                val archivedId = if (archiveDestination) destination else source
                db.archiveAsset(archivedId)
                assertTrue(sharedDb.getArchivedAssets().any { it.id == archivedId })
                val next = if (archiveDestination) before.copy(destinationAssetId = other)
                    else before.copy(assetId = other)

                assertEquals(0, sharedDb.updateRecord(next))
                assertEquals(before, sharedDb.getRecordById(before.id))
                assertEquals(89.0, balance(source), 0.0)
                assertEquals(110.0, balance(destination), 0.0)
                assertEquals(100.0, balance(other), 0.0)
            }
        }
    }

    @Test
    fun failureReapplyingSecondTransferEndRollsBackRecordAndBothBalances() {
        val source = account("Source")
        val destination = account("Destination")
        val before = transfer(source, destination)
        val next = before.copy(amount = 20.0, fee = 2.0, description = "Edited")
        db.writableDatabase.execSQL(
            "CREATE TRIGGER fail_transfer_edit BEFORE UPDATE OF amount ON assets " +
                "WHEN OLD.id = $destination AND NEW.amount > OLD.amount " +
                "BEGIN SELECT RAISE(ABORT, 'injected'); END"
        )
        assertEquals(0, db.updateRecord(next))
        assertEquals(before, db.getRecordById(before.id))
        assertEquals(89.0, balance(source), 0.0)
        assertEquals(110.0, balance(destination), 0.0)

        db.writableDatabase.execSQL("DROP TRIGGER fail_transfer_edit")
        assertEquals(1, db.updateRecord(next))
        assertEquals(78.0, balance(source), 0.0)
        assertEquals(120.0, balance(destination), 0.0)
    }

    @Test
    fun aiPreviewAndConfirmationRejectClearingAnArchivedOriginalAccount() {
        val source = account("Original")
        val before = incomeOrExpense(0, source)
        val engine = AiRecordEngine(context, db)
        val call = RecordToolProtocol.Call("clear", "update_record", JSONObject()
            .put("record_id", before.id).put("asset_id", JSONObject.NULL).toString())
        val audit = AiRecordAuditStore(db.writableDatabase)
        val proposed = engine.prepare(call)
        val ledger = requireNotNull(db.getCurrentLedger())
        val operationId = "before-archive"
        audit.propose(operationId, 1, ledger.id, "https://example.invalid", "test-model",
            call.name, before.id, proposed.fingerprint)
        db.archiveAsset(source)

        assertThrows(AiRecordEngine.ArchivedEditAssetException::class.java) { engine.prepare(call) }
        assertTrue(audit.recordConfirmation(operationId))
        assertThrows(AiRecordEngine.ArchivedEditAssetException::class.java) {
            engine.execute(proposed, operationId)
        }
        assertEquals("proposed", audit.state(operationId))
        assertEquals(before, db.getRecordById(before.id))
        assertEquals(90.0, balance(source), 0.0)
    }

    @Test
    fun aiPreviewRejectsReplacingEitherArchivedTransferEndUntilUnarchived() {
        val source = account("Source")
        val destination = account("Destination")
        val replacement = account("Replacement")
        val before = transfer(source, destination)
        val engine = AiRecordEngine(context, db)
        for ((field, archivedId) in listOf("asset_id" to source, "destination_asset_id" to destination)) {
            val call = RecordToolProtocol.Call("replace", "update_record", JSONObject()
                .put("record_id", before.id).put(field, replacement).toString())
            db.archiveAsset(archivedId)
            assertThrows(AiRecordEngine.ArchivedEditAssetException::class.java) { engine.prepare(call) }
            assertTrue(db.unarchiveAsset(archivedId))
            assertEquals(before.id, requireNotNull(engine.prepare(call).targetId))
        }
        assertEquals(before, db.getRecordById(before.id))
        assertEquals(89.0, balance(source), 0.0)
        assertEquals(110.0, balance(destination), 0.0)
        assertEquals(100.0, balance(replacement), 0.0)
    }

    @Test
    fun historicalEditDisplaysCurrentArchivedNameAndReturnsToDetail() {
        val source = account("Old name")
        val before = incomeOrExpense(1, source)
        val asset = db.getAllAssets().first { it.id == source }
        assertEquals(1, db.updateAsset(asset.copy(name = "Renamed")))
        db.archiveAsset(source)
        val label = context.getString(R.string.record_asset_archived_name, "Renamed")

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openDetail(scenario, before.id)
            onView(withText(label)).check(matches(isDisplayed()))
            openEditor(scenario)
            scenario.recreate()
            scenario.onActivity { activity ->
                val editor = currentScreen(activity)
                assertEquals(label, editor.findViewById<TextView>(R.id.text_asset_single_value).text.toString())
                editor.findViewById<View>(R.id.keypad_confirm).performClick()
            }
            confirmArchivedWarning()
            scenario.onActivity { activity ->
                assertNotNull(currentScreen(activity).findViewById<View>(R.id.layout_record_details))
            }
        }
        assertEquals(before, db.getRecordById(before.id))
        assertEquals(110.0, balance(source), 0.0)
    }

    @Test
    fun archivedTransferDeleteIsBlockedInDetailWithoutLosingRecordOrBalances() {
        val source = account("Delete source")
        val destination = account("Delete destination")
        val before = transfer(source, destination)
        db.archiveAsset(destination)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openDetail(scenario, before.id)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                currentScreen(activity).findViewById<View>(R.id.button_detail_delete).performClick()
            }
            instrumentation.waitForIdleSync()
            val deleteDialog = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.dialog_confirm), "delete confirmation"
            )
            onView(withText(R.string.dialog_confirm))
                .inRoot(RootMatchers.withDecorView(sameInstance(deleteDialog.root)))
                .perform(click())
            WindowFocusWait.waitForWindowDetached(deleteDialog.root, "delete confirmation")
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertNotNull(currentScreen(activity).findViewById<View>(R.id.layout_record_details))
            }
        }
        assertEquals(before, db.getRecordById(before.id))
        assertEquals(89.0, balance(source), 0.0)
        assertEquals(110.0, balance(destination), 0.0)
    }

    @Test
    fun transferEndArchivedAfterOpeningEditorShowsWarningAndDoesNotWrite() {
        val source = account("Source")
        val destination = account("Destination")
        val before = transfer(source, destination)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openDetail(scenario, before.id)
            openEditor(scenario)
            scenario.onActivity { activity ->
                val editor = currentScreen(activity)
                assertEquals("Destination", editor.findViewById<TextView>(R.id.text_destination_asset_value).text.toString())
                db.archiveAsset(destination)
                editor.findViewById<View>(R.id.keypad_confirm).performClick()
                assertEquals(activity.getString(R.string.record_asset_archived_name, "Destination"),
                    editor.findViewById<TextView>(R.id.text_destination_asset_value).text.toString())
            }
            confirmArchivedWarning()
        }
        assertEquals(before, db.getRecordById(before.id))
        assertEquals(89.0, balance(source), 0.0)
        assertEquals(110.0, balance(destination), 0.0)
    }

    private fun account(name: String) = db.addAsset(Asset(name = name, amount = 100.0))

    private fun balance(id: Long) = (db.getAllAssets() + db.getArchivedAssets()).first { it.id == id }.amount

    private fun incomeOrExpense(type: Int, assetId: Long): Record {
        val category = db.getLeafCategoriesByType(type).first()
        val id = db.addRecord(Record(date = "2026-10-04", amount = 10.0, type = type,
            category = category.name, categoryId = category.id, assetId = assetId,
            assetSource = db.getAllAssets().first { it.id == assetId }.name))
        return requireNotNull(db.getRecordById(id))
    }

    private fun transfer(source: Long, destination: Long, ledger: DatabaseHelper = db): Record {
        val id = ledger.addRecord(Record(date = "2026-10-04", amount = 10.0, type = 2, fee = 1.0,
            assetId = source, destinationAssetId = destination))
        return requireNotNull(ledger.getRecordById(id))
    }

    private fun openDetail(scenario: ActivityScenario<MainActivity>, recordId: Long) = scenario.onActivity { activity ->
        activity.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, RecordDetailFragment.newInstance(recordId))
            .commitNow()
    }

    private fun openEditor(scenario: ActivityScenario<MainActivity>) = scenario.onActivity { activity ->
        currentScreen(activity).findViewById<View>(R.id.button_detail_edit).performClick()
        activity.supportFragmentManager.executePendingTransactions()
    }

    private fun currentScreen(activity: MainActivity): View =
        requireNotNull(activity.supportFragmentManager.findFragmentById(R.id.fragment_container)).requireView()

    private fun confirmArchivedWarning() {
        val warning = WindowFocusWait.waitForFocusedWindowWithText(
            context.getString(R.string.record_edit_archived_asset), "archived edit warning"
        )
        onView(withText(R.string.record_edit_archived_asset))
            .inRoot(RootMatchers.withDecorView(sameInstance(warning.root)))
            .check(matches(isDisplayed()))
        onView(withText(R.string.content_description_back))
            .inRoot(RootMatchers.withDecorView(sameInstance(warning.root)))
            .perform(click())
        WindowFocusWait.waitForWindowDetached(warning.root, "archived edit warning")
    }
}
