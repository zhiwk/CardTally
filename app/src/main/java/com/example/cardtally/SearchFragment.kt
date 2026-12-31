package com.example.cardtally

import android.app.DatePickerDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.adapter.DateGroupAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import com.example.cardtally.model.DateGroup
import com.example.cardtally.model.Record
import com.example.cardtally.util.Money
import com.example.cardtally.util.RecordAssetDisplay
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.deleteRecordSafely
import com.example.cardtally.util.isSuccessfulDeletion
import com.example.cardtally.util.recordDeletionFailureMessage
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

internal data class SearchDisplayCatalog(
    val categoryPaths: Map<Long, String>,
    val categoryIconsById: Map<Long, String>,
    val categoryIconsByName: Map<String, String>,
    val assetNamesById: Map<Long, String>
) {
    companion object {
        fun from(categories: List<Category>, assets: List<Asset>): SearchDisplayCatalog {
            val iconCategories = categories.filter { !it.icon.isNullOrEmpty() }
            return SearchDisplayCatalog(
                categoryPaths = com.example.cardtally.util.RecordCategoryDisplay.paths(categories),
                categoryIconsById = iconCategories.associate { it.id to it.icon.orEmpty() },
                categoryIconsByName = iconCategories.associate { it.name to it.icon.orEmpty() },
                assetNamesById = RecordAssetDisplay.names(assets)
            )
        }
    }
}

class SearchFragment : Fragment() {
    private lateinit var recyclerRecords: RecyclerView
    private lateinit var textEmpty: TextView
    private lateinit var editSearch: EditText
    private lateinit var layoutSummary: View
    private lateinit var textTotals: TextView
    private lateinit var textFilter: TextView
    private lateinit var databaseHelper: DatabaseHelper
    private var adapter: DateGroupAdapter? = null

    private var searchKeyword: String = ""
    private var rangeStart: String? = null
    private var rangeEnd: String? = null
    private var rangeLabel = ""
    private var categoryFilterId: Long? = null
    private var amountSorted = false
    private var queryExecutor = Executors.newSingleThreadExecutor()
    private val searchHandler = Handler(Looper.getMainLooper())
    private var pendingSearch: Runnable? = null
    @Volatile private var queryVersion = 0
    private var nextCursor: DatabaseHelper.RecordListCursor? = null
    private var nextAmountCursor: DatabaseHelper.SearchAmountCursor? = null
    private var loadingPage = false
    private val loadedRecords = mutableListOf<Record>()
    private var searchDisplayCatalog: SearchDisplayCatalog? = null
    private var refreshCatalogOnResume = false

    companion object {
        private const val STATE_KEYWORD = "search_keyword"
        private const val STATE_START = "search_start"
        private const val STATE_END = "search_end"
        private const val STATE_LABEL = "search_label"
        private const val STATE_CATEGORY_ID = "search_category_id"
        private const val STATE_AMOUNT_SORTED = "search_amount_sorted"
        fun newInstance(
            keyword: String,
            rangeStart: String? = null,
            rangeEnd: String? = null,
            categoryId: Long? = null
        ): SearchFragment {
            val fragment = SearchFragment()
            val args = Bundle()
            args.putString("keyword", keyword)
            rangeStart?.let { args.putString("range_start", it) }
            rangeEnd?.let { args.putString("range_end", it) }
            categoryId?.let { args.putLong("category_id", it) }
            fragment.arguments = args
            return fragment
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            searchKeyword = it.getString("keyword", "")
            rangeStart = it.getString("range_start")
            rangeEnd = it.getString("range_end")
            if (it.containsKey("category_id")) categoryFilterId = it.getLong("category_id")
            rangeLabel = if (rangeStart != null && rangeEnd != null) {
                formatRangeLabel("$rangeStart - $rangeEnd")
            } else {
                ""
            }
        }
        savedInstanceState?.let {
            searchKeyword = it.getString(STATE_KEYWORD, searchKeyword)
            rangeStart = it.getString(STATE_START, rangeStart)
            rangeEnd = it.getString(STATE_END, rangeEnd)
            rangeLabel = it.getString(STATE_LABEL, rangeLabel)
            categoryFilterId = if (it.containsKey(STATE_CATEGORY_ID)) it.getLong(STATE_CATEGORY_ID) else null
            amountSorted = it.getBoolean(STATE_AMOUNT_SORTED, false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_KEYWORD, searchKeyword)
        outState.putString(STATE_START, rangeStart)
        outState.putString(STATE_END, rangeEnd)
        outState.putString(STATE_LABEL, rangeLabel)
        categoryFilterId?.let { outState.putLong(STATE_CATEGORY_ID, it) }
        outState.putBoolean(STATE_AMOUNT_SORTED, amountSorted)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_search, container, false)
        if (queryExecutor.isShutdown) queryExecutor = Executors.newSingleThreadExecutor()

        recyclerRecords = view.findViewById(R.id.recycler_records)
        textEmpty = view.findViewById(R.id.text_empty)
        editSearch = view.findViewById(R.id.edit_search)
        val buttonSort = view.findViewById<ImageButton>(R.id.button_search_sort)
        layoutSummary = view.findViewById(R.id.layout_search_summary)
        textTotals = view.findViewById(R.id.text_search_totals)
        textFilter = view.findViewById(R.id.text_search_filter)
        if (rangeLabel.isNotBlank()) {
            textFilter.text = formatRangeLabel(rangeLabel)
        }
        textFilter.setOnClickListener { showDateRangeDialog() }
        fun updateSortButton() {
            buttonSort.setImageResource(
                if (amountSorted) R.drawable.tabler_coins else R.drawable.tabler_clock
            )
            buttonSort.contentDescription = getString(
                if (amountSorted) R.string.search_sort_amount_accessibility
                else R.string.search_sort_time_accessibility
            )
        }
        updateSortButton()
        buttonSort.setOnClickListener {
            amountSorted = !amountSorted
            updateSortButton()
            recyclerRecords.scrollToPosition(0)
            searchRecords()
        }

        databaseHelper = DatabaseHelper(requireContext())

        view.findViewById<ImageButton>(R.id.button_search_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        recyclerRecords.layoutManager = LinearLayoutManager(requireContext())
        recyclerRecords.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val manager = recyclerView.layoutManager as LinearLayoutManager
                if (dy > 0 && manager.findLastVisibleItemPosition() >= (adapter?.itemCount ?: 0) - 5) {
                    loadNextPage()
                }
            }
        })

        editSearch.setText(searchKeyword)
        editSearch.setSelection(editSearch.text.length)
        editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchKeyword = s?.toString().orEmpty().trim()
                categoryFilterId = null
                searchRecords()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        editSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                editSearch.clearFocus()
                val keyboard = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                keyboard.hideSoftInputFromWindow(editSearch.windowToken, 0)
                true
            } else {
                false
            }
        }
        view.findViewById<TextView>(R.id.button_search_cancel).setOnClickListener {
            editSearch.setText("")
            editSearch.requestFocus()
            editSearch.post {
                val keyboard = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                keyboard.showSoftInput(editSearch, InputMethodManager.SHOW_IMPLICIT)
            }
        }

        refreshCatalogOnResume = false
        searchDisplayCatalog = null
        searchRecords()

        editSearch.requestFocus()
        editSearch.post {
            val keyboard = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            keyboard.showSoftInput(editSearch, InputMethodManager.SHOW_IMPLICIT)
        }

        return view
    }

    override fun onResume() {
        super.onResume()
        if (refreshCatalogOnResume) {
            refreshCatalogOnResume = false
            searchRecords(reloadDisplayCatalog = true)
        }
        hideBottomNav()
    }

    override fun onPause() {
        super.onPause()
        refreshCatalogOnResume = true
        showBottomNav()
    }

    override fun onDestroyView() {
        queryVersion++
        pendingSearch?.let { searchHandler.removeCallbacks(it) }
        pendingSearch = null
        queryExecutor.shutdownNow()
        super.onDestroyView()
    }

    private fun searchRecords(reloadDisplayCatalog: Boolean = false) {
        pendingSearch?.let { searchHandler.removeCallbacks(it) }
        pendingSearch = null
        queryVersion++
        nextCursor = null
        nextAmountCursor = null
        loadingPage = false
        loadedRecords.clear()
        val cachedDisplayCatalog = if (reloadDisplayCatalog) null else searchDisplayCatalog
        if (reloadDisplayCatalog) {
            searchDisplayCatalog = null
            adapter = null
            recyclerRecords.adapter = null
        }
        if (searchKeyword.isBlank()) {
            layoutSummary.visibility = View.GONE
            textEmpty.visibility = View.GONE
            recyclerRecords.visibility = View.GONE
            return
        }
        adapter?.updateDateGroups(emptyList(), showDateTotals = !amountSorted)
        layoutSummary.visibility = View.VISIBLE
        textTotals.text = ""
        textEmpty.visibility = View.GONE
        recyclerRecords.visibility = View.GONE
        val version = queryVersion
        val keyword = searchKeyword
        val start = rangeStart
        val end = rangeEnd
        val categoryId = categoryFilterId
        val sortByAmount = amountSorted
        loadingPage = true
        val task = Runnable {
            pendingSearch = null
            queryExecutor.execute {
                val totals = databaseHelper.getSearchTotals(start, end, keyword, categoryId)
                val page = if (sortByAmount) {
                    databaseHelper.getSearchAmountPage(start, end, keyword, categoryId)
                } else {
                    databaseHelper.getRecordsPage(start, end, keyword, categoryId)
                }
                val displayCatalog = cachedDisplayCatalog ?: SearchDisplayCatalog.from(
                    databaseHelper.getAllCategories(),
                    databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets()
                )
                activity?.runOnUiThread {
                    if (view == null || version != queryVersion) return@runOnUiThread
                    searchDisplayCatalog = displayCatalog
                    textTotals.text = getString(
                        R.string.search_totals,
                        Money.toMajorDouble(totals.expenseMinor),
                        Money.toMajorDouble(totals.incomeMinor)
                    )
                    loadingPage = false
                    if (sortByAmount) {
                        page as DatabaseHelper.SearchAmountPage
                        appendAmountPage(page, displayCatalog)
                    } else {
                        page as DatabaseHelper.RecordListPage
                        appendPage(page, displayCatalog)
                    }
                }
            }
        }
        pendingSearch = task
        searchHandler.postDelayed(task, 200L)
    }

    private fun loadNextPage() {
        if (loadingPage) return
        loadingPage = true
        val version = queryVersion
        val keyword = searchKeyword
        val start = rangeStart
        val end = rangeEnd
        val categoryId = categoryFilterId
        val sortByAmount = amountSorted
        if (sortByAmount) {
            val amountCursor = nextAmountCursor
            if (amountCursor == null) {
                loadingPage = false
                return
            }
            queryExecutor.execute {
                val page = databaseHelper.getSearchAmountPage(start, end, keyword, categoryId, amountCursor)
                activity?.runOnUiThread {
                    if (view == null || version != queryVersion) return@runOnUiThread
                    loadingPage = false
                    appendAmountPage(page)
                }
            }
            return
        }
        val cursor = nextCursor
        if (cursor == null) {
            loadingPage = false
            return
        }
        queryExecutor.execute {
            val page = databaseHelper.getRecordsPage(start, end, keyword, categoryId, cursor)
            activity?.runOnUiThread {
                if (view == null || version != queryVersion) return@runOnUiThread
                loadingPage = false
                appendPage(page)
            }
        }
    }

    private fun appendPage(page: DatabaseHelper.RecordListPage, displayCatalog: SearchDisplayCatalog? = null) {
        val catalog = displayCatalog ?: searchDisplayCatalog ?: return
        nextCursor = page.nextCursor
        appendRecords(page.records, catalog)
    }

    private fun appendAmountPage(page: DatabaseHelper.SearchAmountPage, displayCatalog: SearchDisplayCatalog? = null) {
        val catalog = displayCatalog ?: searchDisplayCatalog ?: return
        nextAmountCursor = page.nextCursor
        appendRecords(page.records, catalog)
    }

    private fun appendRecords(records: List<Record>, displayCatalog: SearchDisplayCatalog) {
        loadedRecords.addAll(records)
        if (loadedRecords.isEmpty()) {
            textEmpty.visibility = View.VISIBLE
            recyclerRecords.visibility = View.GONE
        } else {
            textEmpty.visibility = View.GONE
            recyclerRecords.visibility = View.VISIBLE
            val dateGroups = groupRecordsByDate(loadedRecords, amountSorted)

            if (adapter == null) {
                adapter = DateGroupAdapter(dateGroups, object : DateGroupAdapter.OnRecordActionListener {
                    override fun onOpenDetails(record: Record) {
                        parentFragmentManager.beginTransaction()
                            .replace(R.id.fragment_container, RecordDetailFragment.newInstance(record.id))
                            .addToBackStack(null)
                            .commit()
                    }

                    override fun onEdit(record: Record) {
                        val editFragment = EditRecordFragment.newInstance(record.id)
                        parentFragmentManager.beginTransaction()
                            .replace(R.id.fragment_container, editFragment)
                            .addToBackStack(null)
                            .commit()
                    }

                    override fun onDelete(record: Record) {
                        showDeleteDialog(record)
                    }

                    override fun onMultiSelectChanged(selectedCount: Int) {
                    }

                    override fun onDeleteSelected(records: List<Record>) {
                    }

                    override fun onEnterMultiSelectMode(record: Record) {
                    }

                    override fun onToggleMultiSelect(record: Record) {
                    }
                }, displayCatalog.categoryIconsById, displayCatalog.categoryIconsByName,
                    showTypeSubtitle = false, categoryPathsById = displayCatalog.categoryPaths,
                    assetNamesById = displayCatalog.assetNamesById,
                    showDateTotals = !amountSorted)
                recyclerRecords.adapter = adapter
            } else {
                adapter?.updateDateGroups(
                    dateGroups,
                    displayCatalog.categoryPaths,
                    displayCatalog.assetNamesById,
                    showDateTotals = !amountSorted
                )
                if (recyclerRecords.adapter == null) {
                    recyclerRecords.adapter = adapter
                }
            }
        }
    }

    private fun groupRecordsByDate(records: List<Record>, amountSort: Boolean): List<DateGroup> {
        val grouped = records.groupBy { it.date }
        val groups = grouped.map { (date, dayRecords) ->
            DateGroup(
                date,
                if (amountSort) {
                    dayRecords.sortedWith(
                        compareByDescending<Record> { abs(it.amount) }
                            .thenByDescending { it.sortOrder }
                            .thenByDescending { it.id }
                    )
                } else {
                    dayRecords
                }
            )
        }
        return if (amountSort) {
            groups.sortedWith(
                compareByDescending<DateGroup> { group -> group.records.maxOfOrNull { abs(it.amount) } ?: 0.0 }
                    .thenByDescending { it.date }
            )
        } else {
            groups.sortedByDescending { it.date }
        }
    }

    private fun showDateRangeDialog() {
        val dialog = BottomSheetDialog(requireContext())
        val content = layoutInflater.inflate(R.layout.dialog_search_date_range, null)
        val startButton = content.findViewById<Button>(R.id.button_range_start)
        val endButton = content.findViewById<Button>(R.id.button_range_end)
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        fun applyRange(start: String?, end: String?, label: String) {
            rangeStart = start
            rangeEnd = end
            rangeLabel = label
            startButton.text = start ?: getString(R.string.search_start_date)
            endButton.text = end ?: getString(R.string.search_end_date)
        }

        fun rangeForPreset(preset: String) {
            val now = Calendar.getInstance()
            val end = now.clone() as Calendar
            val start = now.clone() as Calendar
            when (preset) {
                "all" -> applyRange(null, null, getString(R.string.search_all_time))
                "month" -> {
                    start.set(Calendar.DAY_OF_MONTH, 1)
                    end.set(Calendar.DAY_OF_MONTH, end.getActualMaximum(Calendar.DAY_OF_MONTH))
                    applyRange(format.format(start.time), format.format(end.time), getString(R.string.search_range_this_month))
                }
                "lastMonth" -> {
                    start.add(Calendar.MONTH, -1)
                    start.set(Calendar.DAY_OF_MONTH, 1)
                    end.time = start.time
                    end.set(Calendar.DAY_OF_MONTH, end.getActualMaximum(Calendar.DAY_OF_MONTH))
                    applyRange(format.format(start.time), format.format(end.time), getString(R.string.search_range_last_month))
                }
                "week" -> {
                    val delta = (start.get(Calendar.DAY_OF_WEEK) -
                        com.example.cardtally.util.WeekStartPreferences.get(requireContext()) + 7) % 7
                    start.add(Calendar.DAY_OF_MONTH, -delta)
                    end.time = start.time
                    end.add(Calendar.DAY_OF_MONTH, 6)
                    applyRange(format.format(start.time), format.format(end.time), getString(R.string.search_range_this_week))
                }
                "three", "six" -> {
                    start.add(Calendar.MONTH, if (preset == "three") -2 else -5)
                    start.set(Calendar.DAY_OF_MONTH, 1)
                    applyRange(format.format(start.time), format.format(end.time), getString(if (preset == "three") R.string.search_range_three_months else R.string.search_range_six_months))
                }
                "year" -> {
                    start.set(Calendar.MONTH, Calendar.JANUARY)
                    start.set(Calendar.DAY_OF_MONTH, 1)
                    end.set(Calendar.MONTH, Calendar.DECEMBER)
                    end.set(Calendar.DAY_OF_MONTH, 31)
                    applyRange(format.format(start.time), format.format(end.time), getString(R.string.search_range_this_year))
                }
                "lastYear" -> {
                    start.add(Calendar.YEAR, -1)
                    start.set(Calendar.MONTH, Calendar.JANUARY)
                    start.set(Calendar.DAY_OF_MONTH, 1)
                    end.time = start.time
                    end.set(Calendar.MONTH, Calendar.DECEMBER)
                    end.set(Calendar.DAY_OF_MONTH, 31)
                    applyRange(format.format(start.time), format.format(end.time), getString(R.string.search_range_last_year))
                }
            }
        }

        val chips = mapOf(
            R.id.chip_range_all to "all", R.id.chip_range_this_month to "month",
            R.id.chip_range_last_month to "lastMonth", R.id.chip_range_this_week to "week",
            R.id.chip_range_three_months to "three", R.id.chip_range_six_months to "six",
            R.id.chip_range_this_year to "year", R.id.chip_range_last_year to "lastYear"
        )
        chips.forEach { (id, preset) -> content.findViewById<Button>(id).setOnClickListener { rangeForPreset(preset) } }

        fun pickDate(target: Boolean) {
            val selected = Calendar.getInstance()
            val current = if (target) rangeStart else rangeEnd
            if (current != null) selected.time = format.parse(current) ?: selected.time
            DatePickerDialog(requireContext(), { _, year, month, day ->
                val picked = Calendar.getInstance().apply { set(year, month, day) }
                val value = format.format(picked.time)
                if (target) rangeStart = value else rangeEnd = value
                rangeLabel = "$value - ${rangeEnd ?: value}"
                startButton.text = rangeStart
                endButton.text = rangeEnd ?: getString(R.string.search_end_date)
            }, selected.get(Calendar.YEAR), selected.get(Calendar.MONTH), selected.get(Calendar.DAY_OF_MONTH)).apply {
                datePicker.firstDayOfWeek = com.example.cardtally.util.WeekStartPreferences.get(requireContext())
            }.show()
        }
        startButton.setOnClickListener { pickDate(true) }
        endButton.setOnClickListener { pickDate(false) }
        content.findViewById<TextView>(R.id.button_range_cancel).setOnClickListener { dialog.dismiss() }
        content.findViewById<TextView>(R.id.button_range_done).setOnClickListener {
            textFilter.text = if (rangeLabel.isBlank()) {
                getString(R.string.search_all_time)
            } else {
                formatRangeLabel(rangeLabel)
            }
            dialog.dismiss()
            searchRecords()
        }
        dialog.setContentView(content)
        dialog.show()
    }

    private fun formatRangeLabel(label: String): String {
        val parts = label.split(" - ")
        if (parts.size != 2 || parts.any { !it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }) {
            return label
        }
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val start = parser.parse(parts[0]) ?: return label
        val end = parser.parse(parts[1]) ?: return label
        val sameYear = parts[0].take(4) == parts[1].take(4)
        val startFormat = SimpleDateFormat(
            if (sameYear) "M月d日" else "yyyy年M月d日",
            Locale.CHINA
        )
        val endFormat = SimpleDateFormat("M月d日", Locale.CHINA)
        return "${startFormat.format(start)} - ${endFormat.format(end)}"
    }

    private fun showDeleteDialog(record: Record) {
        AppDialogs.alertBuilder(requireContext(), dangerous = true)
            .setTitle("删除记录")
            .setMessage("确定要删除这条记录吗？")
            .setPositiveButton("确定") { _, _ ->
                val result = databaseHelper.deleteRecordSafely(record.id)
                if (result.isSuccessfulDeletion) {
                    Toast.makeText(requireContext(), "删除成功", Toast.LENGTH_SHORT).show()
                    searchRecords()
                } else {
                    Toast.makeText(
                        requireContext(),
                        requireContext().recordDeletionFailureMessage(result),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun hideBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.GONE
    }

    private fun showBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.VISIBLE
    }
}
