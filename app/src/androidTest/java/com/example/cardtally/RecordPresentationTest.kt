package com.example.cardtally

import android.graphics.Typeface
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.adapter.DateGroupAdapter
import com.example.cardtally.adapter.CategorySelectorAdapter
import com.example.cardtally.adapter.RecordCategoryGroupAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import com.example.cardtally.model.DateGroup
import com.example.cardtally.model.Record
import com.example.cardtally.model.RecurringRecord
import com.example.cardtally.state.RecordFormState
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.CategoryHierarchySettingsHelper
import com.example.cardtally.util.RecordEntryMode
import com.example.cardtally.util.RecordEntryModePreferences
import com.example.cardtally.util.RecordCategoryOrderPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordPresentationTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun recordRows_showCategoryAndNoteOnSeparateLines_andTransferRouteAsTitle() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(
                instrumentation.targetContext,
                R.style.Theme_CardTally_Light
            )
            val parent = FrameLayout(context)
            val view = LayoutInflater.from(context).inflate(R.layout.item_record, parent, false)
            val holder = DateGroupAdapter.RecordViewHolder(view)
            val listener = object : DateGroupAdapter.OnRecordActionListener {
                override fun onOpenDetails(record: Record) = Unit
                override fun onEdit(record: Record) = Unit
                override fun onDelete(record: Record) = Unit
                override fun onMultiSelectChanged(selectedCount: Int) = Unit
                override fun onDeleteSelected(records: List<Record>) = Unit
                override fun onEnterMultiSelectMode(record: Record) = Unit
                override fun onToggleMultiSelect(record: Record) = Unit
            }

            holder.bind(
                Record(
                    category = "餐饮",
                    categoryNameSnapshot = "早餐",
                    description = "和同事一起吃饭",
                    type = 0,
                    assetId = 1,
                    assetSource = "招商银行"
                ),
                listener,
                isMultiSelect = false,
                isSelected = false,
                showTypeSubtitle = false,
                assetNamesById = mapOf(1L to "日常账户")
            )
            assertEquals("早餐", view.findViewById<TextView>(R.id.text_category).text.toString())
            assertEquals(
                Typeface.NORMAL,
                view.findViewById<TextView>(R.id.text_category).typeface.style
            )
            assertEquals("和同事一起吃饭", view.findViewById<TextView>(R.id.text_description).text.toString())
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.text_description).visibility)
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.text_asset).visibility)
            assertEquals("日常账户", view.findViewById<TextView>(R.id.text_asset).text.toString())

            holder.bind(
                Record(
                    category = "资产转资产",
                    categoryNameSnapshot = "不应显示",
                    description = null,
                    type = 2,
                    assetSource = "余额宝",
                    destinationAssetSource = "支付宝一般基金"
                ),
                listener,
                isMultiSelect = false,
                isSelected = false,
                showTypeSubtitle = false
            )
            assertEquals(
                "余额宝 → 支付宝一般基金",
                view.findViewById<TextView>(R.id.text_category).text.toString()
            )
            assertEquals(
                Typeface.NORMAL,
                view.findViewById<TextView>(R.id.text_category).typeface.style
            )
            assertEquals(View.GONE, view.findViewById<View>(R.id.text_description).visibility)
            assertEquals(View.GONE, view.findViewById<View>(R.id.text_asset).visibility)

            val transfer = Record(type = 2, assetId = 1, destinationAssetId = 2,
                assetSource = "旧转出账户", destinationAssetSource = "旧转入账户")
            holder.bind(transfer, listener, false, false,
                assetNamesById = mapOf(1L to "新转出账户", 2L to "新转入账户"))
            assertEquals("新转出账户 → 新转入账户", view.findViewById<TextView>(R.id.text_category).text.toString())
            assertEquals("旧转出账户", transfer.assetSource)
            assertEquals("旧转入账户", transfer.destinationAssetSource)

            val groups = listOf(DateGroup("2026-10-31", listOf(transfer)))
            val adapter = DateGroupAdapter(groups, listener,
                assetNamesById = mapOf(1L to "新转出账户", 2L to "新转入账户"))
            adapter.onBindViewHolder(holder, 1)
            assertEquals("新转出账户 → 新转入账户", view.findViewById<TextView>(R.id.text_category).text.toString())
            adapter.updateDateGroups(groups, assetNamesById = mapOf(1L to "再次改名", 2L to "新转入账户"))
            adapter.onBindViewHolder(holder, 1)
            assertEquals("再次改名 → 新转入账户", view.findViewById<TextView>(R.id.text_category).text.toString())

            holder.bind(
                Record(category = "工资", description = "本月工资", type = 1),
                listener,
                isMultiSelect = false,
                isSelected = false,
                showTypeSubtitle = false
            )
            assertEquals("工资", view.findViewById<TextView>(R.id.text_category).text.toString())
            assertEquals("本月工资", view.findViewById<TextView>(R.id.text_description).text.toString())
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.text_description).visibility)
            assertEquals(View.GONE, view.findViewById<View>(R.id.text_asset).visibility)
        }
    }

    @Test
    fun recordClick_opensDetailsWithoutRevealingSwipeActions() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_CardTally_Light)
            val root = LayoutInflater.from(context).inflate(R.layout.item_record, FrameLayout(context), false)
            var openedId = 0L
            val listener = object : DateGroupAdapter.OnRecordActionListener {
                override fun onOpenDetails(record: Record) { openedId = record.id }
                override fun onEdit(record: Record) { throw AssertionError("Click must open details") }
                override fun onDelete(record: Record) = Unit
                override fun onMultiSelectChanged(selectedCount: Int) = Unit
                override fun onDeleteSelected(records: List<Record>) = Unit
                override fun onEnterMultiSelectMode(record: Record) = Unit
                override fun onToggleMultiSelect(record: Record) = Unit
            }
            DateGroupAdapter.RecordViewHolder(root).bind(Record(id = 42, category = "Fixture"), listener, false, false)
            root.findViewById<View>(R.id.card_content).performClick()
            assertEquals(42L, openedId)
            assertEquals(View.GONE, root.findViewById<View>(R.id.layout_actions).visibility)
            assertEquals(0f, root.findViewById<View>(R.id.card_content).translationX, 0f)
        }
    }

    @Test
    fun crossLedgerDetails_editAndSaveAgain_keepLedgerDateAndAccount() = withIsolatedDatabase { helper ->
        val currentLedger = helper.getCurrentLedger()!!.id
        val otherLedger = helper.addLedgerWithAssetPool("Detail fixture ledger")
        DatabaseHelper(instrumentation.targetContext, otherLedger).use { scoped ->
            val assetId = scoped.addAsset(Asset(name = "Detail fixture wallet", amount = 100.0))
            val categoryId = scoped.addCategory(Category(name = "Detail fixture category", type = 1))
            val id = scoped.addRecord(Record(date = "2026-08-03", amount = 8.0, type = 1,
                category = "Detail fixture category", categoryId = categoryId,
                assetId = assetId, assetSource = "Detail fixture wallet", description = "Detail fixture note"))
            assertTrue(id > 0)
            withDetail(id) { scenario ->
                scenario.onActivity { activity ->
                    val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                    assertTrue(allText(root).contains("Detail fixture ledger"))
                    assertTrue(allText(root).contains("Detail fixture note"))
                    assertEquals(View.GONE, root.findViewById<View>(R.id.recycler_detail_photos).visibility)
                    root.findViewById<View>(R.id.button_detail_edit).performClick()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                    root.findViewById<EditText>(R.id.edit_amount).setText("9")
                    root.findViewById<View>(R.id.btn_save_and_add).performClick()
                }
                instrumentation.waitForIdleSync()
                scenario.recreate()
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    assertTrue(fragment is AddRecordFragment)
                    val root = fragment!!.requireView()
                    assertNull(root.findViewById<View>(R.id.text_title))
                    assertTrue(root.findViewById<View>(R.id.btn_income).isSelected)
                    assertEquals("", root.findViewById<EditText>(R.id.edit_amount).text.toString())
                    assertEquals("", root.findViewById<EditText>(R.id.edit_description).text.toString())
                    assertEquals("Detail fixture wallet", root.findViewById<TextView>(R.id.text_asset_single_value).text.toString())
                    assertEquals(activity.getString(R.string.record_date_display, 8, 3), root.findViewById<TextView>(R.id.text_date).text.toString())
                    root.findViewById<EditText>(R.id.edit_amount).setText("2")
                    root.findViewById<View>(R.id.keypad_confirm).performClick()
                }
                instrumentation.waitForIdleSync()
                assertEquals(9.0, scoped.getRecordById(id)!!.amount, 0.0)
                assertEquals(2, scoped.getAllRecords().size)
                assertTrue(scoped.getAllRecords().all { it.date == "2026-08-03" && it.assetId == assetId && it.type == 1 })
                assertEquals(currentLedger, LedgerSession.getCurrentId(instrumentation.targetContext))
                scenario.onActivity { activity ->
                    assertSinglePage(activity, RecordDetailFragment::class.java)
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity -> assertSinglePage(activity, LedgerFragment::class.java) }
            }
        }
    }

    @Test
    fun saveAgain_repeatedSavesAndBack_leaveOnlyLedgerPage() = checkSaveAgainReturn(stacked = true)

    @Test
    fun saveAgain_rootEntryAndRecreation_returnToLedgerWithoutOverlay() = checkSaveAgainReturn(stacked = false)

    private fun checkSaveAgainReturn(stacked: Boolean) = withIsolatedDatabase { helper ->
        val originalCount = helper.getAllRecords().size
        val categoryId = helper.addCategory(Category(name = "Save again category", type = 0))
        val initialState = RecordFormState.DEFAULT.copy(
            selectedDate = "2026-08-03",
            selectedCategoryId = categoryId,
            hasEnteredExpense = true
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fm = activity.supportFragmentManager
                fm.beginTransaction().replace(R.id.fragment_container, LedgerFragment()).commitNow()
                val entry = AddRecordFragment().apply {
                    arguments = Bundle().apply {
                        putBundle("initial_form_state", Bundle().also(initialState::writeTo))
                    }
                }
                val transaction = fm.beginTransaction().replace(R.id.fragment_container, entry)
                if (stacked) transaction.addToBackStack(null)
                transaction.commit()
            }
            instrumentation.waitForIdleSync()
            repeat(2) { index ->
                scenario.onActivity { activity ->
                    val fm = activity.supportFragmentManager
                    val entry = fm.findFragmentById(R.id.fragment_container)!!
                    val root = entry.requireView()
                    root.findViewById<EditText>(R.id.edit_amount).setText((index + 5).toString())
                    root.findViewById<EditText>(R.id.edit_description).setText("Save again fixture")
                    root.findViewById<View>(R.id.btn_save_and_add).performClick()
                    assertEquals(if (stacked) 1 else 0, fm.backStackEntryCount)
                    assertEquals("", root.findViewById<EditText>(R.id.edit_amount).text.toString())
                    assertEquals("", root.findViewById<EditText>(R.id.edit_description).text.toString())
                }
                instrumentation.waitForIdleSync()
            }
            assertEquals(originalCount + 2, helper.getAllRecords().size)
            val saved = helper.getAllRecords().filter { it.categoryId == categoryId }
            assertEquals(2, saved.size)
            assertTrue(saved.all { it.date == initialState.selectedDate && it.assetId == null })
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                if (stacked) {
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                        .requireView().findViewById<View>(R.id.btn_close).performClick()
                } else {
                    activity.onBackPressedDispatcher.onBackPressed()
                }
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertSinglePage(activity, LedgerFragment::class.java)
                assertEquals(0, activity.supportFragmentManager.backStackEntryCount)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.nav_shell).visibility)
            }
            assertEquals(originalCount + 2, helper.getAllRecords().size)
        }
    }

    private fun assertSinglePage(activity: MainActivity, page: Class<out androidx.fragment.app.Fragment>) {
        val fm = activity.supportFragmentManager
        assertTrue(page.isInstance(fm.findFragmentById(R.id.fragment_container)))
        assertEquals(1, fm.fragments.count { it.isAdded && it.id == R.id.fragment_container })
        assertEquals(1, activity.findViewById<ViewGroup>(R.id.fragment_container).childCount)
    }

    @Test
    fun detailDelete_cancelKeepsRecord_confirmReturnsAndRefundsExpense() = withIsolatedDatabase { helper ->
        val assetId = helper.addAsset(Asset(name = "Deletion fixture wallet", amount = 100.0))
        val categoryId = helper.addCategory(Category(name = "Deletion fixture category", type = 0))
        val id = helper.addRecord(Record(date = "2026-08-03", amount = 8.0, type = 0,
            category = "Deletion fixture category", categoryId = categoryId, assetId = assetId))
        withDetail(id) { scenario ->
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as RecordDetailFragment
                fragment.requireView().findViewById<View>(R.id.button_detail_delete).performClick()
                detailDeleteDialog(fragment).getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
                assertTrue(helper.getRecordById(id) != null)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as RecordDetailFragment
                fragment.requireView().findViewById<View>(R.id.button_detail_delete).performClick()
                detailDeleteDialog(fragment).getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            assertNull(helper.getRecordById(id))
            assertEquals(100.0, helper.getAllAssets().first { it.id == assetId }.amount, 0.0)
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
            }
        }
    }

    @Test
    fun detailDelete_transferWithoutUndoTokenStillSucceeds() = withIsolatedDatabase { helper ->
        val source = helper.addAsset(Asset(name = "Transfer source", amount = 100.0))
        val destination = helper.addAsset(Asset(name = "Transfer destination", amount = 0.0))
        val id = helper.addRecord(Record(date = "2026-08-03", amount = 8.0, type = 2,
            assetId = source, destinationAssetId = destination, fee = 1.0))
        withDetail(id) { scenario ->
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as RecordDetailFragment
                fragment.requireView().findViewById<View>(R.id.button_detail_delete).performClick()
                detailDeleteDialog(fragment).getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            assertNull(helper.getRecordById(id))
            assertEquals(100.0, helper.getAllAssets().first { it.id == source }.amount, 0.0)
            assertEquals(0.0, helper.getAllAssets().first { it.id == destination }.amount, 0.0)
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is LedgerFragment)
            }
        }
    }

    @Test
    fun standardEntry_deepSameNameLeavesSurviveReorderingAndTransferRecreation() =
        checkCategoryChoices(RecordEntryMode.STANDARD, editing = false)

    @Test
    fun quickEditor_keepsSeparateChoicesAcrossTransferRecreationAndSavesLeaf() =
        checkCategoryChoices(RecordEntryMode.QUICK, editing = true)

    @Test
    fun standardEditor_restoresOriginalLeafButNeverSubstitutesForAnInvalidNewChoice() =
        checkCategoryChoices(RecordEntryMode.STANDARD, editing = true, invalidate = true)

    @Test
    fun quickEntry_invalidChoiceRequiresReselectionEvenAfterRecreation() =
        checkCategoryChoices(RecordEntryMode.QUICK, editing = false, invalidate = true)

    @Test
    fun firstDefault_survivesReorderingBeforeFirstTypeSwitch() = withIsolatedDatabase { helper ->
        val context = instrumentation.targetContext
        val oldMode = RecordEntryModePreferences.getMode(context)
        val prefs = context.getSharedPreferences("record_category_order_prefs", android.content.Context.MODE_PRIVATE)
        val oldOrder = prefs.getString("quick_0", null)
        val first = helper.addCategory(Category(name = "Initial"))
        val second = helper.addCategory(Category(name = "Moved"))
        try {
            RecordEntryModePreferences.saveMode(context, RecordEntryMode.QUICK)
            RecordCategoryOrderPreferences.saveOrder(context, 0, true, listOf(first, second))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val entry = AddRecordFragment()
                    activity.supportFragmentManager.beginTransaction().replace(R.id.fragment_container, entry).commitNow()
                    val root = entry.requireView()
                    val grid = root.findViewById<RecyclerView>(R.id.recycler_quick_categories)
                    val adapter = grid.adapter as CategorySelectorAdapter
                    assertEquals(first, adapter.getSelectedCategoryId())
                    RecordCategoryOrderPreferences.saveOrder(context, 0, true, listOf(second, first))
                    root.findViewById<View>(R.id.btn_income).performClick()
                    root.findViewById<View>(R.id.btn_expense).performClick()
                    assertEquals(second, adapter.categoryIdsInOrder().first())
                    assertEquals(first, adapter.getSelectedCategoryId())
                }
            }
        } finally {
            prefs.edit().putString("quick_0", oldOrder).apply()
            RecordEntryModePreferences.saveMode(context, oldMode)
        }
    }

    @Test
    fun recurringEditor_tappingCurrentTypePreservesVisibleBranchButChangingTypeClearsIt() =
        withIsolatedDatabase { helper ->
            val group = helper.addCategory(Category(name = "First", type = 1))
            val other = helper.addCategory(Category(name = "Second", type = 1))
            val leaf = helper.addCategory(Category(name = "Same", type = 1, parentId = group))
            helper.addCategory(Category(name = "Same", type = 1, parentId = other))
            val id = helper.saveRecurringRecord(RecurringRecord(
                ledgerId = helper.getCurrentLedger()!!.id, type = 1, name = "Fixture", amountMinor = 100L,
                categoryId = leaf, categoryName = "Same", categoryPath = "First / Same",
                startDate = "2099-01-01", enabled = false
            ))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val entry = RecurringRecordEditFragment.newInstance(id)
                    activity.supportFragmentManager.beginTransaction().replace(R.id.fragment_container, entry).commitNow()
                    val root = entry.requireView()
                    val label = root.findViewById<TextView>(R.id.value_recurring_category)
                    assertEquals("First / Same", label.text.toString())
                    root.findViewById<View>(R.id.recurring_type_income).performClick()
                    assertEquals("First / Same", label.text.toString())
                    root.findViewById<View>(R.id.recurring_type_expense).performClick()
                    assertEquals(activity.getString(R.string.recurring_select), label.text.toString())
                }
            }
        }

    private fun checkCategoryChoices(mode: RecordEntryMode, editing: Boolean, invalidate: Boolean = false) =
        withIsolatedDatabase { helper ->
            val context = instrumentation.targetContext
            val oldMode = RecordEntryModePreferences.getMode(context)
            val oldDepth = CategoryHierarchySettingsHelper.getCategoryMaxDepth(context)
            try {
                RecordEntryModePreferences.saveMode(context, mode)
                CategoryHierarchySettingsHelper.saveCategoryMaxDepth(context, 5)
                fun add(name: String, parent: Long? = null, type: Int = 0) =
                    helper.addCategory(Category(name = name, parentId = parent, type = type)).also { assertTrue(it > 0) }
                val group = add("Fixture")
                val original = add("Shared", add("Nested", add("A", group)))
                val branch = add("B", group)
                val chosen = add("Shared", add("Nested", branch))
                val ordinary = add("Unique")
                val income = add("Pay", type = 1)
                val recordId = if (editing) helper.addRecord(Record(
                    date = "2026-08-03", amount = 1.0, type = 0, category = "Shared", categoryId = original
                )).also { assertTrue(it > 0) } else null
                fun standard(root: View) = root.findViewById<RecyclerView>(R.id.recycler_standard_categories)
                    .adapter as RecordCategoryGroupAdapter
                fun quick(root: View) = root.findViewById<RecyclerView>(R.id.recycler_quick_categories)
                    .adapter as CategorySelectorAdapter
                fun selected(root: View) = if (mode == RecordEntryMode.STANDARD)
                    standard(root).getSelectedCategoryId() else quick(root).getSelectedCategoryId()
                fun pick(root: View, id: Long) {
                    val parent = FrameLayout(root.context)
                    if (mode == RecordEntryMode.QUICK) {
                        val adapter = quick(root)
                        val holder = adapter.createViewHolder(parent, 0)
                        if (id == chosen) {
                            adapter.onBindViewHolder(holder, adapter.categoryIdsInOrder().indexOf(original))
                            assertEquals("Fixture / A / Nested / Shared", holder.textName.text.toString())
                            adapter.onBindViewHolder(holder, adapter.itemCount - 1)
                            assertEquals(context.getString(R.string.record_category_quick_add), holder.textName.text.toString())
                            assertEquals(1, holder.textName.maxLines)
                            adapter.onBindViewHolder(holder, adapter.categoryIdsInOrder().indexOf(ordinary))
                            assertEquals("Unique", holder.textName.text.toString())
                            assertEquals(1, holder.textName.maxLines)
                            assertTrue(holder.textName.isSelected)
                        }
                        adapter.bindViewHolder(holder, adapter.categoryIdsInOrder().indexOf(id))
                        assertEquals(helper.buildCategoryPathLabel(id), holder.itemView.contentDescription.toString())
                        if (id == chosen) {
                            assertEquals("Fixture / B / Nested / Shared", holder.textName.text.toString())
                            assertEquals(View.VISIBLE, holder.textName.visibility)
                            holder.itemView.measure(
                                View.MeasureSpec.makeMeasureSpec((64 * context.resources.displayMetrics.density).toInt(), View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                            )
                            holder.itemView.layout(0, 0, holder.itemView.measuredWidth, holder.itemView.measuredHeight)
                            val layout = requireNotNull(holder.textName.layout)
                            assertTrue(layout.lineCount > 1)
                            assertEquals(holder.textName.length(), layout.getLineEnd(layout.lineCount - 1))
                            assertNull(holder.textName.ellipsize)
                            adapter.onBindViewHolder(holder, adapter.categoryIdsInOrder().indexOf(chosen))
                            assertEquals("Fixture / B / Nested / Shared", holder.textName.text.toString())
                            adapter.onBindViewHolder(holder, adapter.categoryIdsInOrder().indexOf(original))
                            assertEquals("Fixture / A / Nested / Shared", holder.textName.text.toString())
                            // The previous assertion deliberately rebound the reused holder to
                            // the other leaf; bind the intended row again before performing its click.
                            adapter.onBindViewHolder(holder, adapter.categoryIdsInOrder().indexOf(chosen))
                            assertEquals("Fixture / B / Nested / Shared", holder.textName.text.toString())
                        } else assertEquals(1, holder.textName.maxLines)
                        holder.itemView.performClick()
                    } else {
                        val adapter = standard(root)
                        val index = adapter.parentIdsInOrder().indexOf(if (id == chosen) group else id)
                        adapter.moveParent(index, 0)
                        fun bindCard(): View = adapter.createViewHolder(parent, 0).also { adapter.bindViewHolder(it, 0) }.itemView
                        var card = bindCard()
                        val header = card.findViewById<View>(R.id.record_category_group_header)
                        if (id == chosen) {
                            assertTrue(!header.isSelected)
                            if (card.findViewById<View>(R.id.children_container).visibility != View.VISIBLE) {
                                header.performClick()
                                card = bindCard()
                            }
                            assertTrue(allText(card).contains("Fixture / B / Nested"))
                            val matches = ArrayList<View>()
                            card.findViewsWithText(matches, "Fixture / B / Nested / Shared", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                            matches.single().performClick()
                        } else header.performClick()
                    }
                    assertEquals(id, selected(root))
                }
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    instrumentation.waitForIdleSync()
                    scenario.onActivity { activity ->
                        val entry = recordId?.let { EditRecordFragment.newInstance(it) } ?: AddRecordFragment()
                        activity.supportFragmentManager.beginTransaction().replace(R.id.fragment_container, entry).commitNow()
                        val root = entry.requireView()
                        if (editing) {
                            root.findViewById<View>(R.id.btn_transfer).performClick()
                            root.findViewById<View>(R.id.btn_expense).performClick()
                            assertEquals(original, selected(root))
                        }
                        pick(root, chosen)
                        root.findViewById<View>(R.id.btn_income).performClick()
                        pick(root, income)
                        root.findViewById<View>(R.id.btn_transfer).performClick()
                        assertNull(selected(root))
                    }
                    if (invalidate) {
                        if (editing) add("Child", chosen) else helper.deleteCategory(chosen)
                    }
                    scenario.recreate()
                    instrumentation.waitForIdleSync()
                    scenario.onActivity { activity ->
                        val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
                        root.findViewById<View>(R.id.btn_income).performClick()
                        assertEquals(income, selected(root))
                        root.findViewById<View>(R.id.btn_expense).performClick()
                        if (invalidate) {
                            assertNull(selected(root))
                            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.record_category_reselect).visibility)
                            root.findViewById<View>(R.id.btn_income).performClick()
                            root.findViewById<View>(R.id.btn_expense).performClick()
                            assertNull(selected(root))
                        } else assertEquals(chosen, selected(root))
                        root.findViewById<EditText>(R.id.edit_amount).setText("7")
                        root.findViewById<View>(R.id.btn_save_and_add).performClick()
                    }
                    val records = helper.getAllRecords()
                    if (invalidate) {
                        assertEquals(if (editing) listOf(original) else emptyList<Long>(), records.map { it.categoryId })
                    } else {
                        assertEquals(chosen, records.single().categoryId)
                        assertEquals("Fixture / B / Nested / Shared", records.single().categoryPathSnapshot)
                    }
                }
            } finally {
                RecordEntryModePreferences.saveMode(context, oldMode)
                CategoryHierarchySettingsHelper.saveCategoryMaxDepth(context, oldDepth)
            }
        }

    private fun withIsolatedDatabase(check: (DatabaseHelper) -> Unit) {
        IsolatedTestGuard.requireIsolatedBuild()
        val context = instrumentation.targetContext
        val previousLedger = LedgerSession.getCurrentId(context)
        context.deleteDatabase("CardTally.db")
        LedgerSession.setCurrentId(context, 1L)
        try {
            DatabaseHelper(context).use { helper ->
                helper.getCurrentLedger()
                check(helper)
            }
        } finally {
            context.deleteDatabase("CardTally.db")
            LedgerSession.setCurrentId(context, previousLedger ?: 1L)
        }
    }

    private fun withDetail(id: Long, check: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, LedgerFragment()).commitNow()
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, RecordDetailFragment.newInstance(id))
                    .addToBackStack(null).commit()
            }
            instrumentation.waitForIdleSync()
            check(scenario)
        }
    }

    private fun detailDeleteDialog(fragment: RecordDetailFragment): androidx.appcompat.app.AlertDialog {
        val field = RecordDetailFragment::class.java.getDeclaredField("deleteDialog").apply { isAccessible = true }
        return field.get(fragment) as androidx.appcompat.app.AlertDialog
    }

    private fun allText(view: View): String = when (view) {
        is TextView -> view.text.toString()
        is ViewGroup -> (0 until view.childCount).joinToString(" ") { allText(view.getChildAt(it)) }
        else -> ""
    }

}
