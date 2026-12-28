package com.example.cardtally

import android.content.Context
import android.os.Bundle
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.DefaultRecordAssetPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordAssetSelectionMemoryTest {
    private lateinit var context: Context
    private lateinit var databaseHelper: DatabaseHelper
    private var expenseAssetId = 0L
    private var incomeAssetId = 0L
    private var transferSourceAssetId = 0L
    private var transferDestinationAssetId = 0L

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("CardTally.db")
        databaseHelper = DatabaseHelper(context)
        expenseAssetId = databaseHelper.addAsset(Asset(name = "默认支出"))
        incomeAssetId = databaseHelper.addAsset(Asset(name = "默认收入"))
        transferSourceAssetId = databaseHelper.addAsset(Asset(name = "转出账户"))
        transferDestinationAssetId = databaseHelper.addAsset(Asset(name = "转入账户"))
        DefaultRecordAssetPreferences.saveExpenseAssetId(context, expenseAssetId)
        DefaultRecordAssetPreferences.saveIncomeAssetId(context, incomeAssetId)
    }

    @After
    fun tearDown() {
        DefaultRecordAssetPreferences.saveExpenseAssetId(context, null)
        DefaultRecordAssetPreferences.saveIncomeAssetId(context, null)
        databaseHelper.close()
        context.deleteDatabase("CardTally.db")
    }

    @Test
    fun typeSwitches_keepIndependentExpenseIncomeAndTransferSelections() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, AddRecordFragment())
                    .commitNow()
                val root = requireNotNull(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                )
                assertEquals("默认支出", root.findViewById<TextView>(R.id.text_asset_single_value).text)

                root.findViewById<TextView>(R.id.btn_transfer).performClick()
                assertEquals(
                    activity.getString(R.string.record_transfer_from_asset_hint),
                    root.findViewById<TextView>(R.id.text_asset_value).text
                )
                assertEquals(
                    activity.getString(R.string.record_transfer_to_asset_hint),
                    root.findViewById<TextView>(R.id.text_destination_asset_value).text
                )

                fun select(id: Long, destination: Boolean) {
                    activity.supportFragmentManager.setFragmentResult(
                        RecordAssetPickerBottomSheetFragment.RESULT_KEY,
                        Bundle().apply {
                            putLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID, id)
                            putBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION, destination)
                        }
                    )
                }
                select(transferSourceAssetId, false)
                select(transferDestinationAssetId, true)

                root.findViewById<TextView>(R.id.btn_income).performClick()
                assertEquals("默认收入", root.findViewById<TextView>(R.id.text_asset_single_value).text)

                root.findViewById<TextView>(R.id.btn_expense).performClick()
                assertEquals("默认支出", root.findViewById<TextView>(R.id.text_asset_single_value).text)

                root.findViewById<TextView>(R.id.btn_transfer).performClick()
                assertEquals("转出账户", root.findViewById<TextView>(R.id.text_asset_value).text)
                assertEquals("转入账户", root.findViewById<TextView>(R.id.text_destination_asset_value).text)
                select(RecordAssetPickerBottomSheetFragment.NO_ASSET_ID, false)
                assertEquals("转出账户", root.findViewById<TextView>(R.id.text_asset_value).text)

                root.findViewById<TextView>(R.id.btn_expense).performClick()
                select(RecordAssetPickerBottomSheetFragment.NO_ASSET_ID, false)
                assertEquals(activity.getString(R.string.record_asset_no_selection),
                    root.findViewById<TextView>(R.id.text_asset_single_value).text)
                root.findViewById<TextView>(R.id.btn_income).performClick()
                assertEquals("默认收入", root.findViewById<TextView>(R.id.text_asset_single_value).text)
                root.findViewById<TextView>(R.id.btn_expense).performClick()
                assertEquals(activity.getString(R.string.record_asset_no_selection),
                    root.findViewById<TextView>(R.id.text_asset_single_value).text)
            }
            scenario.recreate()
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                assertEquals(activity.getString(R.string.record_asset_no_selection),
                    root.findViewById<TextView>(R.id.text_asset_single_value).text)
            }
        }
        assertAssetDetailAccounts()
    }

    private fun assertAssetDetailAccounts() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                manager.beginTransaction()
                    .replace(R.id.fragment_container,
                        AssetRecordsFragment.newInstance("转出账户", 0.0, 0, transferSourceAssetId))
                    .commitNow()
            }
            onView(withId(R.id.action_record))
                .check(matches(isDisplayed()))
                .perform(click())
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                manager.executePendingTransactions()
                val root = manager.findFragmentById(R.id.fragment_container)!!.requireView()
                assertEquals("转出账户", root.findViewById<TextView>(R.id.text_asset_single_value).text)
            }
            // Unvisited types must keep the entry asset after recreation as well.
            scenario.recreate()
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val manager = activity.supportFragmentManager
                val root = manager.findFragmentById(R.id.fragment_container)!!.requireView()
                assertEquals("转出账户", root.findViewById<TextView>(R.id.text_asset_single_value).text)
                root.findViewById<TextView>(R.id.btn_income).performClick()
                assertEquals("转出账户", root.findViewById<TextView>(R.id.text_asset_single_value).text)
                root.findViewById<TextView>(R.id.btn_transfer).performClick()
                assertEquals("转出账户", root.findViewById<TextView>(R.id.text_asset_value).text)
                assertEquals(activity.getString(R.string.record_transfer_to_asset_hint),
                    root.findViewById<TextView>(R.id.text_destination_asset_value).text)
                root.findViewById<TextView>(R.id.btn_expense).performClick()
                assertEquals("转出账户", root.findViewById<TextView>(R.id.text_asset_single_value).text)
                // A subsequent user choice must win over the entry seed on toggles/recreation.
                manager.setFragmentResult(RecordAssetPickerBottomSheetFragment.RESULT_KEY, Bundle().apply {
                    putLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID, expenseAssetId)
                    putBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION, false)
                })
                root.findViewById<TextView>(R.id.btn_income).performClick()
                manager.setFragmentResult(RecordAssetPickerBottomSheetFragment.RESULT_KEY, Bundle().apply {
                    putLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID,
                        RecordAssetPickerBottomSheetFragment.NO_ASSET_ID)
                    putBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION, false)
                })
                root.findViewById<TextView>(R.id.btn_expense).performClick()
                assertEquals("默认支出", root.findViewById<TextView>(R.id.text_asset_single_value).text)
                root.findViewById<TextView>(R.id.btn_transfer).performClick()
                listOf(incomeAssetId to false, transferDestinationAssetId to true).forEach { (id, destination) ->
                    manager.setFragmentResult(RecordAssetPickerBottomSheetFragment.RESULT_KEY, Bundle().apply {
                        putLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID, id)
                        putBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION, destination)
                    })
                }
                root.findViewById<TextView>(R.id.btn_income).performClick()
                assertEquals(activity.getString(R.string.record_asset_no_selection),
                    root.findViewById<TextView>(R.id.text_asset_single_value).text)
                root.findViewById<TextView>(R.id.btn_transfer).performClick()
                assertEquals("默认收入", root.findViewById<TextView>(R.id.text_asset_value).text)
                assertEquals("转入账户", root.findViewById<TextView>(R.id.text_destination_asset_value).text)
            }
            scenario.recreate()
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                assertEquals("默认收入", root.findViewById<TextView>(R.id.text_asset_value).text)
                assertEquals("转入账户", root.findViewById<TextView>(R.id.text_destination_asset_value).text)
                root.findViewById<TextView>(R.id.btn_expense).performClick()
                assertEquals("默认支出", root.findViewById<TextView>(R.id.text_asset_single_value).text)
                root.findViewById<TextView>(R.id.btn_income).performClick()
                assertEquals(activity.getString(R.string.record_asset_no_selection),
                    root.findViewById<TextView>(R.id.text_asset_single_value).text)
            }
        }
        assertEquals(expenseAssetId, requireNotNull(DefaultRecordAssetPreferences.getExpenseAssetId(context)))
        assertEquals(incomeAssetId, requireNotNull(DefaultRecordAssetPreferences.getIncomeAssetId(context)))
    }

    @Test
    fun recurringTransfer_consumesBothAssetPickerResults() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, RecurringRecordEditFragment())
                    .commitNow()
                val root = requireNotNull(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                )
                root.findViewById<TextView>(R.id.recurring_type_transfer).performClick()
                listOf(transferSourceAssetId to false, transferDestinationAssetId to true).forEach { (id, destination) ->
                    activity.supportFragmentManager.setFragmentResult(
                        RecordAssetPickerBottomSheetFragment.RESULT_KEY,
                        Bundle().apply {
                            putLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID, id)
                            putBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION, destination)
                        }
                    )
                }
                assertEquals("转出账户", root.findViewById<TextView>(R.id.value_recurring_asset).text)
                assertEquals("转入账户", root.findViewById<TextView>(R.id.value_recurring_destination_asset).text)
            }
        }
    }
}
