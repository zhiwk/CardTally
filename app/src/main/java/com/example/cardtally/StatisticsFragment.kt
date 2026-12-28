package com.example.cardtally

import android.os.Bundle
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.example.cardtally.view.FabScrollView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.MarginPageTransformer
import com.example.cardtally.adapter.DateGroupAdapter
import com.example.cardtally.adapter.LedgerCalendarAdapter
import com.example.cardtally.adapter.StatisticsAdapter
import com.example.cardtally.adapter.StatisticsPeriodWheelAdapter
import com.example.cardtally.adapter.StatisticsPeriodSnapHelper
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.DateGroup
import com.example.cardtally.model.Record
import com.example.cardtally.state.ChartMode
import com.example.cardtally.state.FilterSurface
import com.example.cardtally.state.LedgerScreenState
import com.example.cardtally.state.LedgerViewState
import com.example.cardtally.state.PeriodPreset
import com.example.cardtally.state.StatisticsType
import com.example.cardtally.util.IncomeExpenseColorScheme
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.LedgerAggregationHelper
import com.example.cardtally.util.LanguageHelper
import com.example.cardtally.util.WeekStartPreferences
import com.example.cardtally.util.LedgerDateRange
import com.example.cardtally.util.LedgerCalendarDay
import com.example.cardtally.util.LedgerDisplayHelper
import com.example.cardtally.util.LedgerPeriodHelper
import com.example.cardtally.util.Money
import com.example.cardtally.util.RecordAssetDisplay
import com.example.cardtally.util.LedgerPeriodPreset
import com.example.cardtally.util.LedgerUxPreferences
import com.example.cardtally.util.LedgerView
import com.example.cardtally.util.ThemeColorHelper
import com.example.cardtally.util.normalizeStatisticsCategoryLabel
import com.example.cardtally.util.StatisticsPeriodSelection
import com.example.cardtally.util.StatisticsRankingMode
import com.example.cardtally.util.StatisticsRankingModePreferences
import com.example.cardtally.util.StatisticsRankingBuilder
import com.example.cardtally.util.deleteRecordSafely
import com.example.cardtally.util.isSuccessfulDeletion
import com.example.cardtally.util.recordDeletionFailureMessage
import com.example.cardtally.view.LedgerDonutChartView
import com.example.cardtally.view.LedgerLineChartView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import java.util.Calendar
import java.text.SimpleDateFormat

private data class StatisticsPeriodWheel(
    val layoutManager: LinearLayoutManager,
    val snapHelper: LinearSnapHelper,
    val adapter: StatisticsPeriodWheelAdapter
) {
    fun selectedValue(): Int {
        val snappedPosition = snapHelper.findSnapView(layoutManager)
            ?.let(layoutManager::getPosition)
            ?.takeIf { it != RecyclerView.NO_POSITION }
            ?.minus(1)
        val position = (snappedPosition ?: adapter.centeredPosition)
            .coerceIn(0, adapter.itemCount - 3)
        adapter.setCenteredPosition(position)
        return adapter.valueAtPosition(position)
    }
}

class StatisticsFragment : Fragment() {
    private var statisticsPager: androidx.viewpager2.widget.ViewPager2? = null
    private var statisticsPages = emptyList<View>()
    private var statisticsPageAdapters = emptyList<StatisticsAdapter>()
    private class StatisticsPageHolder(view: View) : RecyclerView.ViewHolder(view)
    private val heightObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = resizeStatisticsPager()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = resizeStatisticsPager()
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = resizeStatisticsPager()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = resizeStatisticsPager()
    }
    private val statisticsPageCallback = object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            currentStatsType = position
            bindStatisticsPage(position)
            updateChrome()
        }
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            val progress = (position + positionOffset).coerceIn(0f, 1f)
            moveTypeIndicator(progress)
            val active = ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorOnSurface)
            val inactive = ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.editorial_text_muted)
            val evaluator = android.animation.ArgbEvaluator()
            textTypeExpense.setTextColor(evaluator.evaluate(progress, active, inactive) as Int)
            textTypeIncome.setTextColor(evaluator.evaluate(progress, inactive, active) as Int)
        }
    }
    private fun moveTypeIndicator(progress: Float) {
        indicatorTypeExpense.translationX = (textTypeExpense.width - indicatorTypeExpense.width) / 2f +
            textTypeExpense.width * progress
    }
    private fun resizeStatisticsPager() {
        statisticsPager?.post {
            val pager = statisticsPager ?: return@post
            if (pager.width == 0) return@post
            val widthSpec = View.MeasureSpec.makeMeasureSpec(pager.width, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            val height = statisticsPages.maxOfOrNull { page ->
                val content = page.findViewById<View>(R.id.statistics_page_content)
                content.measure(widthSpec, heightSpec)
                content.measuredHeight
            } ?: 0
            if (height > 0 && pager.layoutParams.height != height) {
                pager.layoutParams = pager.layoutParams.apply { this.height = height }
            }
        }
    }
    private fun bindStatisticsPage(type: Int) {
        val page = statisticsPages[type]
        textEmpty = page.findViewById(R.id.text_empty)
        textStatisticsSectionTitle = page.findViewById(R.id.text_statistics_section_title)
        btnToggleRankingMode = page.findViewById(R.id.btn_toggle_ranking_mode)
        textChartTitle = page.findViewById(R.id.text_chart_title)
        textChartSubtitle = page.findViewById(R.id.text_chart_subtitle)
        recyclerStatistics = page.findViewById(R.id.recycler_statistics)
        viewStatisticsChart = page.findViewById(R.id.view_statistics_chart)
        viewStatisticsLineChart = page.findViewById(R.id.view_statistics_line_chart)
        toggleChartMode = page.findViewById(R.id.toggle_chart_mode)
        layoutChartLegend = page.findViewById(R.id.layout_chart_legend)
        layoutLineAxis = page.findViewById(R.id.layout_line_axis)
        textAxisStart = page.findViewById(R.id.text_axis_start)
        textAxisMid = page.findViewById(R.id.text_axis_mid)
        textAxisEnd = page.findViewById(R.id.text_axis_end)
        cardStatisticsRanking = page.findViewById(R.id.card_statistics_ranking)
        if (statisticsPageAdapters.isNotEmpty()) statisticsAdapter = statisticsPageAdapters[type]
    }
    override fun onDestroyView() {
        activePeriodDialogForTest?.dismiss()
        activePeriodDialogForTest = null
        fabScroll?.disposeFab()
        fabScroll = null
        statisticsPager?.unregisterOnPageChangeCallback(statisticsPageCallback)
        statisticsPager?.adapter = null
        statisticsPager = null
        statisticsPageAdapters.forEach { it.unregisterAdapterDataObserver(heightObserver) }
        statisticsPageAdapters = emptyList()
        statisticsPages = emptyList()
        super.onDestroyView()
    }


    private lateinit var togglePeriodPreset: MaterialButtonToggleGroup
    private lateinit var textEmpty: TextView
    private lateinit var textRangeValue: TextView
    private lateinit var textRangeDetail: TextView
    private lateinit var btnRangePrevious: ImageButton
    private lateinit var btnRangeNext: ImageButton
    private lateinit var textTypeExpense: MaterialButton
    private lateinit var textTypeIncome: MaterialButton
    private lateinit var indicatorTypeExpense: View
    private lateinit var indicatorTypeIncome: View
    private lateinit var textViewModeHint: TextView
    private lateinit var textSummaryExpense: TextView
    private lateinit var textSummaryIncome: TextView
    private lateinit var textSummaryBalance: TextView
    private lateinit var textChartSubtitle: TextView
    private lateinit var recyclerStatistics: RecyclerView
    private lateinit var recyclerRecords: RecyclerView
    private lateinit var viewStatisticsChart: LedgerDonutChartView
    private lateinit var viewStatisticsLineChart: LedgerLineChartView
    private lateinit var toggleChartMode: ImageButton
    private lateinit var btnToggleRankingMode: ImageButton
    private lateinit var layoutChartLegend: LinearLayout
    private lateinit var layoutLineAxis: LinearLayout
    private lateinit var textAxisStart: TextView
    private lateinit var textAxisMid: TextView
    private lateinit var textAxisEnd: TextView
    private lateinit var fabAdd: FloatingActionButton
    private var fabScroll: FabScrollView? = null
    private lateinit var layoutModeSelector: View
    private lateinit var layoutStatisticsContent: View
    private lateinit var cardStatisticsRanking: View
    private lateinit var layoutRecordsContent: View
    private lateinit var layoutRangeSelector: View
    private lateinit var textStatisticsSectionTitle: TextView
    private lateinit var textChartTitle: TextView
    private lateinit var databaseHelper: DatabaseHelper
    private lateinit var statisticsAdapter: StatisticsAdapter
    private var recordsAdapter: DateGroupAdapter? = null
    private val detailRecords = mutableListOf<Record>()
    private var detailCursor: DatabaseHelper.RecordListCursor? = null
    private var detailLoading = false

    private var currentViewMode = VIEW_MODE_STATISTICS
    private var currentStatsType = TYPE_EXPENSE
    private var currentPeriodPreset = LedgerPeriodPreset.WEEK
    private var currentRange = LedgerPeriodHelper.resolveRange(LedgerPeriodPreset.WEEK)
    private var lastWeekStart: Int? = null
    // The user's choice, independent of periods that can only render a pie chart.
    private var currentChartMode = CHART_MODE_LINE
    private var currentRankingMode = StatisticsRankingMode.SECONDARY
    private var openFilterSurface = FilterSurface.NONE
    private var restoredLedgerState: LedgerScreenState? = null
    private var suppressPeriodToggleCallback = false
    internal var activePeriodDialogForTest: BottomSheetDialog? = null

    companion object {
        private const val VIEW_MODE_STATISTICS = 0
        private const val VIEW_MODE_RECORDS = 1
        private const val TYPE_EXPENSE = 0
        private const val TYPE_INCOME = 1
        private const val CHART_MODE_LINE = 0
        private const val CHART_MODE_PIE = 1
        private const val MENU_MODE_STATS_EXPENSE = 1
        private const val MENU_MODE_STATS_INCOME = 2
        private const val MENU_MODE_RECORDS = 3
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.fragment_statistics, container, false)
        statisticsPages = List(2) { inflater.inflate(R.layout.item_statistics_type_page, null, false) }
        val expensePage = statisticsPages[TYPE_EXPENSE]
        statisticsPager = view.findViewById(R.id.layout_statistics_content)

        togglePeriodPreset = view.findViewById(R.id.toggle_period_preset)
        textEmpty = expensePage.findViewById(R.id.text_empty)
        textRangeValue = view.findViewById(R.id.text_range_value)
        textRangeDetail = view.findViewById(R.id.text_range_detail)
        textTypeExpense = view.findViewById(R.id.text_type_expense)
        textTypeIncome = view.findViewById(R.id.text_type_income)
        indicatorTypeExpense = view.findViewById(R.id.indicator_type_expense)
        indicatorTypeIncome = view.findViewById(R.id.indicator_type_income)
        textViewModeHint = view.findViewById(R.id.text_view_mode_hint)
        textSummaryExpense = view.findViewById(R.id.text_summary_expense)
        textSummaryIncome = view.findViewById(R.id.text_summary_income)
        textSummaryBalance = view.findViewById(R.id.text_summary_balance)
        textStatisticsSectionTitle = expensePage.findViewById(R.id.text_statistics_section_title)
        btnToggleRankingMode = expensePage.findViewById(R.id.btn_toggle_ranking_mode)
        textChartTitle = expensePage.findViewById(R.id.text_chart_title)
        textChartSubtitle = expensePage.findViewById(R.id.text_chart_subtitle)
        recyclerStatistics = expensePage.findViewById(R.id.recycler_statistics)
        recyclerRecords = view.findViewById(R.id.recycler_records)
        viewStatisticsChart = expensePage.findViewById(R.id.view_statistics_chart)
        viewStatisticsLineChart = expensePage.findViewById(R.id.view_statistics_line_chart)
        toggleChartMode = expensePage.findViewById(R.id.toggle_chart_mode)
        layoutChartLegend = expensePage.findViewById(R.id.layout_chart_legend)
        layoutLineAxis = expensePage.findViewById(R.id.layout_line_axis)
        textAxisStart = expensePage.findViewById(R.id.text_axis_start)
        textAxisMid = expensePage.findViewById(R.id.text_axis_mid)
        textAxisEnd = expensePage.findViewById(R.id.text_axis_end)
        fabAdd = view.findViewById(R.id.fab_add)
        layoutModeSelector = view.findViewById(R.id.layout_mode_selector)
        layoutStatisticsContent = view.findViewById(R.id.layout_statistics_content)
        cardStatisticsRanking = expensePage.findViewById(R.id.card_statistics_ranking)
        layoutRecordsContent = view.findViewById(R.id.layout_records_content)
        layoutRangeSelector = view.findViewById(R.id.layout_range_selector)
        btnRangePrevious = view.findViewById(R.id.btn_range_previous)
        btnRangeNext = view.findViewById(R.id.btn_range_next)

        databaseHelper = DatabaseHelper(requireContext())
        currentRankingMode = StatisticsRankingModePreferences.getMode(requireContext())
        updateRankingModeUi()

        restoredLedgerState = LedgerScreenState.readFrom(savedInstanceState, resolveStartupView())
        applyLedgerState(restoredLedgerState!!)
        currentViewMode = VIEW_MODE_STATISTICS
        layoutModeSelector.visibility = View.GONE
        view.findViewById<View>(R.id.layout_statistics_legacy_header).visibility = View.GONE
        view.findViewById<ImageButton>(R.id.btn_ledger_menu).visibility = View.GONE
        textTypeExpense.setOnClickListener { selectStatisticsType(TYPE_EXPENSE) }
        textTypeIncome.setOnClickListener { selectStatisticsType(TYPE_INCOME) }
        btnRangePrevious.setOnClickListener { shiftCurrentRange(-1) }
        btnRangeNext.setOnClickListener { shiftCurrentRange(1) }
        recyclerStatistics.layoutManager = LinearLayoutManager(requireContext())
        recyclerRecords.layoutManager = LinearLayoutManager(requireContext())
        val statisticsScroll = view.findViewById<FabScrollView>(R.id.scroll_content)
        fabScroll = statisticsScroll.apply { bindFab(fabAdd) }
        statisticsScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (currentViewMode == VIEW_MODE_RECORDS) {
                val remaining = statisticsScroll.getChildAt(0).height - scrollY - statisticsScroll.height
                val preloadDistance = (300 * resources.displayMetrics.density).toInt()
                if (remaining < preloadDistance) loadMoreRecordDetails()
            }
        }
        statisticsPageAdapters = statisticsPages.map { page ->
            val adapter = StatisticsAdapter { category, categoryId ->
                val searchFragment = SearchFragment.newInstance(
                    keyword = category,
                    rangeStart = currentQueryRange()?.startDate,
                    rangeEnd = currentQueryRange()?.endDate,
                    categoryId = categoryId
                )
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, searchFragment)
                    .addToBackStack(null)
                    .commit()
            }
            page.findViewById<RecyclerView>(R.id.recycler_statistics).apply {
                layoutManager = LinearLayoutManager(requireContext())
                this.adapter = adapter
            }
            adapter.registerAdapterDataObserver(heightObserver)
            adapter

        }
        bindStatisticsPage(currentStatsType)
        statisticsPager?.apply {
            offscreenPageLimit = 1
            setPageTransformer(MarginPageTransformer(resources.getDimensionPixelSize(R.dimen.spacing_l)))
            adapter = object : RecyclerView.Adapter<StatisticsPageHolder>() {
                override fun getItemCount() = 2
                override fun getItemViewType(position: Int) = position
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StatisticsPageHolder {
                    val page = statisticsPages[viewType]
                    // Pre-inflated pages have no parent-generated LayoutParams.
                    // ViewPager2 validates both dimensions before attaching each page.
                    page.layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    return StatisticsPageHolder(page)
                }
                override fun onBindViewHolder(holder: StatisticsPageHolder, position: Int) = Unit
            }
            setCurrentItem(currentStatsType, false)
            registerOnPageChangeCallback(statisticsPageCallback)
        }

        view.findViewById<ImageButton>(R.id.btn_ledger_menu).isEnabled = false
        statisticsPages.forEachIndexed { type, page ->
            page.findViewById<ImageButton>(R.id.toggle_chart_mode).setOnClickListener {
                bindStatisticsPage(type)
                currentChartMode = if (currentChartMode == CHART_MODE_LINE) CHART_MODE_PIE else CHART_MODE_LINE
                renderCurrentView()
            }
            page.findViewById<ImageButton>(R.id.btn_toggle_ranking_mode).setOnClickListener {
                currentRankingMode = if (currentRankingMode == StatisticsRankingMode.PRIMARY) StatisticsRankingMode.SECONDARY else StatisticsRankingMode.PRIMARY
                StatisticsRankingModePreferences.saveMode(requireContext(), currentRankingMode)
                renderCurrentView()
            }
        }


        togglePeriodPreset.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (suppressPeriodToggleCallback || !isChecked) return@addOnButtonCheckedListener
            if (checkedId == R.id.btn_period_all) return@addOnButtonCheckedListener
            currentPeriodPreset = when (checkedId) {
                R.id.btn_period_week -> LedgerPeriodPreset.WEEK
                R.id.btn_period_year -> LedgerPeriodPreset.YEAR
                else -> LedgerPeriodPreset.MONTH
            }
            currentRange = resolveRangeFromPreset(currentPeriodPreset)
            renderCurrentView()
        }

        layoutModeSelector.setOnClickListener { showModeMenu() }
        layoutRangeSelector.setOnClickListener { showPeriodSheet() }
        // Click also fires when Custom is already checked and an interval is applied.
        view.findViewById<MaterialButton>(R.id.btn_period_all).setOnClickListener {
            if (currentPeriodPreset != LedgerPeriodPreset.ALL) {
                currentPeriodPreset = LedgerPeriodPreset.ALL
                renderCurrentView()
            }
        }
        fabAdd.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, AddRecordFragment())
                .addToBackStack(null)
                .commit()
        }

        checkPeriodToggle(togglePeriodPreset, currentPeriodPreset, false)

        if (currentPeriodPreset == LedgerPeriodPreset.CUSTOM || currentPeriodPreset == LedgerPeriodPreset.ALL) {
            toggleChartMode.visibility = View.GONE
        }

        view.post {
            restoreScrollPositions()
            if (openFilterSurface == FilterSurface.PERIOD) showPeriodSheet()
        }
        return view
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentLedgerState().writeTo(outState)
    }

    override fun onResume() {
        super.onResume()
        fabScroll?.resumeFab()
        val weekStart = com.example.cardtally.util.WeekStartPreferences.get(requireContext())
        if (lastWeekStart != null && lastWeekStart != weekStart && currentPeriodPreset == LedgerPeriodPreset.WEEK) {
            // Keep the browsed week's midpoint rather than unexpectedly jumping back to today.
            val anchor = Calendar.getInstance().apply {
                currentRange.startDate?.let { time = LedgerPeriodHelper.parseIsoDate(it) }
                add(Calendar.DAY_OF_YEAR, 3)
            }
            currentRange = LedgerPeriodHelper.resolveRange(LedgerPeriodPreset.WEEK, anchor.timeInMillis,
                weekStart = weekStart)
        }
        lastWeekStart = weekStart
        currentRankingMode = StatisticsRankingModePreferences.getMode(requireContext())
        updateRankingModeUi()
        renderCurrentView()
    }

    override fun onPause() {
        fabScroll?.pauseFab()
        super.onPause()
    }

    private fun updateRankingModeUi() {
        if (!::btnToggleRankingMode.isInitialized) return
        val isPrimary = currentRankingMode == StatisticsRankingMode.PRIMARY
        btnToggleRankingMode.setImageResource(
            if (isPrimary) R.drawable.tabler_list_tree else R.drawable.tabler_list
        )
        btnToggleRankingMode.contentDescription = getString(
            if (isPrimary) R.string.toast_ranking_mode_primary else R.string.toast_ranking_mode_secondary
        )
    }

    private fun selectStatisticsType(type: Int) {
        statisticsPager?.setCurrentItem(type, true)
    }

    private fun renderCurrentView() {
        updateAllRangeIfNeeded()
        if (currentViewMode == VIEW_MODE_RECORDS) {
            updateChrome()
            loadRecordDetails()
        } else {
            val selectedType = currentStatsType
            for (type in 0..1) {
                currentStatsType = type
                bindStatisticsPage(type)
                textChartTitle.setText(if (type == TYPE_EXPENSE) R.string.ledger_chart_title_expense else R.string.ledger_chart_title_income)
                updateRankingModeUi()
                updateChartModeUi()
                loadCategoryStatistics()
            }
            currentStatsType = selectedType
            bindStatisticsPage(selectedType)
            updateChrome()
            resizeStatisticsPager()
        }
    }

    private fun updateChrome() {
        layoutStatisticsContent.visibility = if (currentViewMode == VIEW_MODE_STATISTICS) View.VISIBLE else View.GONE
        layoutRecordsContent.visibility = if (currentViewMode == VIEW_MODE_RECORDS) View.VISIBLE else View.GONE
        textViewModeHint.text = if (currentViewMode == VIEW_MODE_STATISTICS) {
            if (currentStatsType == TYPE_EXPENSE) getString(R.string.ledger_mode_statistics_expense)
            else getString(R.string.ledger_mode_statistics_income)
        } else {
            getString(R.string.ledger_view_records)
        }
        updatePeriodHeader()
        textChartTitle.text = getString(
            if (currentStatsType == TYPE_EXPENSE) R.string.ledger_chart_title_expense
            else R.string.ledger_chart_title_income
        )
        updateToggleVisuals()
        updateChartModeUi()
        updateTypeTabs()
    }

    private fun updateTypeTabs() {
        val active = ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorOnSurface)
        val inactive = ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.editorial_text_muted)
        val background = android.graphics.Color.TRANSPARENT
        textTypeExpense.setTextColor(if (currentStatsType == TYPE_EXPENSE) active else inactive)
        textTypeIncome.setTextColor(if (currentStatsType == TYPE_INCOME) active else inactive)
        textTypeExpense.backgroundTintList = android.content.res.ColorStateList.valueOf(
            background
        )
        textTypeIncome.backgroundTintList = android.content.res.ColorStateList.valueOf(
            background
        )
        indicatorTypeExpense.visibility = View.VISIBLE
        indicatorTypeIncome.visibility = View.GONE
        if (statisticsPager?.scrollState == androidx.viewpager2.widget.ViewPager2.SCROLL_STATE_IDLE) {
            moveTypeIndicator(currentStatsType.toFloat())
        }
        textTypeExpense.paint.isFakeBoldText = currentStatsType == TYPE_EXPENSE
        textTypeIncome.paint.isFakeBoldText = currentStatsType == TYPE_INCOME
    }

    private fun formatPeriodDate(iso: String, pattern: Int): String =
        SimpleDateFormat(getString(pattern), LanguageHelper.getCurrentLocale(requireContext()))
            .format(LedgerPeriodHelper.parseIsoDate(iso))

    private fun formatLocalizedRangeDate(iso: String): String {
        val locale = LanguageHelper.getStatisticsDateLocale(requireContext())
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMd")
        return SimpleDateFormat(pattern, locale).format(LedgerPeriodHelper.parseIsoDate(iso))
    }

    private fun formatLocalizedRange(range: LedgerDateRange): String {
        val start = range.startDate ?: return ""
        val end = range.endDate ?: return ""
        val locale = LanguageHelper.getStatisticsDateLocale(requireContext())
        val separator = if (locale.language == "zh") "–" else " – "
        return "${formatLocalizedRangeDate(start)}$separator${formatLocalizedRangeDate(end)}"
    }

    private fun weekLabel(range: LedgerDateRange): String {
        return formatLocalizedRange(range)
    }

    private fun updatePeriodHeader() {
        val start = currentRange.startDate
        val end = currentRange.endDate
        val preset = currentPeriodPreset
        for (button in listOf(btnRangePrevious, btnRangeNext)) {
            val canShift = canShiftPeriod(if (button === btnRangePrevious) -1 else 1)
            button.isEnabled = canShift
            button.alpha = if (canShift) 1f else 0.3f
        }
        textRangeValue.text = when {
            preset == LedgerPeriodPreset.ALL || start == null || end == null -> getString(R.string.statistics_all_time)
            preset == LedgerPeriodPreset.WEEK -> weekLabel(currentRange)
            preset == LedgerPeriodPreset.MONTH -> formatPeriodDate(start, R.string.statistics_month_pattern)
            preset == LedgerPeriodPreset.YEAR -> formatPeriodDate(start, R.string.statistics_year_pattern)
            else -> formatLocalizedRange(currentRange)
        }
        textRangeValue.contentDescription = textRangeValue.text
        textRangeDetail.text = when {
            start == null || end == null -> null
            preset == LedgerPeriodPreset.MONTH -> "${start.takeLast(5)}–${end.takeLast(5)}".replace('-', '/')
            preset == LedgerPeriodPreset.YEAR -> "$start–$end".replace('-', '/')
            else -> null
        }
        textRangeDetail.visibility = if (textRangeDetail.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun canShiftPeriod(direction: Int): Boolean {
        if (currentPeriodPreset == LedgerPeriodPreset.ALL || currentPeriodPreset == LedgerPeriodPreset.CUSTOM) return false
        val start = currentRange.startDate ?: return false
        val end = currentRange.endDate ?: return false
        return if (direction < 0) start > "0001-01-01" else end < "9999-12-31"
    }

    private fun shiftCurrentRange(direction: Int) {
        if (!canShiftPeriod(direction)) return
        val start = currentRange.startDate ?: return
        val calendar = Calendar.getInstance().apply {
            time = LedgerPeriodHelper.parseIsoDate(start)
            when (currentPeriodPreset) {
                LedgerPeriodPreset.MONTH -> add(Calendar.MONTH, direction)
                LedgerPeriodPreset.YEAR -> add(Calendar.YEAR, direction)
                LedgerPeriodPreset.WEEK -> add(Calendar.DAY_OF_YEAR, direction * 7)
                else -> Unit
            }
        }
        currentRange = LedgerPeriodHelper.resolveRange(currentPeriodPreset, calendar.timeInMillis,
            weekStart = WeekStartPreferences.get(requireContext()))
        renderCurrentView()
    }

    private fun loadCategoryStatistics() {
        val range = currentQueryRange()
        val expenseTotalMinor = if (range == null) {
            databaseHelper.getTotalByTypeMinor(TYPE_EXPENSE)
        } else {
            databaseHelper.getTotalByTypeAndDateRangeMinor(TYPE_EXPENSE, range.startDate!!, range.endDate!!)
        }
        val incomeTotalMinor = if (range == null) {
            databaseHelper.getTotalByTypeMinor(TYPE_INCOME)
        } else {
            databaseHelper.getTotalByTypeAndDateRangeMinor(TYPE_INCOME, range.startDate!!, range.endDate!!)
        }
        val totals = databaseHelper.getCategoryTotalsById(
            currentStatsType, range?.startDate, range?.endDate
        )
        val categories = databaseHelper.getAllCategories()
        val categoriesById = categories.associateBy { it.id }
        fun pathFor(id: Long, snapshot: String): String {
            val names = mutableListOf<String>()
            val visited = mutableSetOf<Long>()
            var category = categoriesById[id]
            while (category != null && visited.add(category.id)) {
                names.add(category.name)
                category = category.parentId?.let(categoriesById::get)
            }
            return if (names.isEmpty()) snapshot else names.asReversed().joinToString(" / ")
        }
        val labels = mutableSetOf<String>()
        val rows = totals.map { total ->
            val path = pathFor(total.categoryId, total.categoryPathSnapshot)
            val label = if (labels.add(path)) path else "$path (#${total.categoryId})"
            StatisticsRankingBuilder.CategoryRow(
                categoryId = total.categoryId,
                label = label,
                amount = Money.toMajorDouble(total.amountMinor) * if (currentStatsType == TYPE_EXPENSE) -1 else 1,
                entryCount = total.entryCount,
                iconName = categoriesById[total.categoryId]?.icon
            )
        }
        val entryCounts = rows.associate { it.label to it.entryCount }
        val normalizedStats = rows.associate { row ->
            val label = row.label
            val prefixed = if (currentStatsType == TYPE_EXPENSE) {
                getString(R.string.statistics_expense_prefix, label)
            } else {
                getString(R.string.statistics_income_prefix, label)
            }
            prefixed to row.amount
        }

        textSummaryExpense.text = "¥${Money.formatYuan(expenseTotalMinor)}"
        textSummaryIncome.text = "¥${Money.formatYuan(incomeTotalMinor)}"
        textSummaryExpense.setTextColor(IncomeExpenseColorScheme.expensePrimary(requireContext()))
        textSummaryIncome.setTextColor(IncomeExpenseColorScheme.incomePrimary(requireContext()))
        textSummaryBalance.text = "¥${Money.formatYuan(incomeTotalMinor - expenseTotalMinor)}"
        textStatisticsSectionTitle.text = getString(
            if (currentStatsType == TYPE_EXPENSE) {
                R.string.ledger_statistics_ranking_expense
            } else {
                R.string.ledger_statistics_ranking_income
            }
        )
        if (normalizedStats.isEmpty()) {
            textEmpty.visibility = View.VISIBLE
            cardStatisticsRanking.visibility = View.GONE
            recyclerStatistics.visibility = View.GONE
            textEmpty.text = getString(R.string.ledger_empty_statistics)
            bindChart(emptyMap(), emptyMap())
        } else {
            textEmpty.visibility = View.GONE
            cardStatisticsRanking.visibility = View.VISIBLE
            recyclerStatistics.visibility = View.VISIBLE
            if (currentRankingMode == StatisticsRankingMode.PRIMARY) {
                val (parentItems, overallTotal) = StatisticsRankingBuilder.buildById(rows, categoriesById)
                statisticsAdapter.updateTreeData(parentItems, overallTotal)
            } else {
                statisticsAdapter.updateFlatItems(rows.map { row ->
                    StatisticsAdapter.StatisticsAdapterItem(
                        type = StatisticsAdapter.ItemType.SECONDARY,
                        label = row.label,
                        amount = row.amount,
                        categoryId = row.categoryId,
                        entryCount = row.entryCount,
                        iconName = row.iconName
                    )
                })
            }
            bindChart(normalizedStats, entryCounts)
        }
    }

    private fun loadRecordDetails() {
        val range = currentQueryRange()
        detailRecords.clear()
        detailLoading = false
        appendRecordDetailPage(databaseHelper.getRecordsPage(range?.startDate, range?.endDate))
    }

    private fun loadMoreRecordDetails() {
        val cursor = detailCursor ?: return
        if (detailLoading) return
        detailLoading = true
        val range = currentQueryRange()
        val page = databaseHelper.getRecordsPage(range?.startDate, range?.endDate, after = cursor)
        detailLoading = false
        appendRecordDetailPage(page)
    }

    private fun appendRecordDetailPage(page: DatabaseHelper.RecordListPage) {
        detailCursor = page.nextCursor
        detailRecords.addAll(page.records)

        if (detailRecords.isEmpty()) {
            textEmpty.visibility = View.VISIBLE
            recyclerRecords.visibility = View.GONE
            textEmpty.text = getString(R.string.ledger_empty_records)
        } else {
            textEmpty.visibility = View.GONE
            recyclerRecords.visibility = View.VISIBLE
            val dateGroups = groupRecordsByDate(detailRecords)
            val categoryPaths = com.example.cardtally.util.RecordCategoryDisplay.paths(databaseHelper.getAllCategories())
            val assetNames = RecordAssetDisplay.names(databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets())
            if (recordsAdapter == null) {
                recordsAdapter = DateGroupAdapter(dateGroups, object : DateGroupAdapter.OnRecordActionListener {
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

                    override fun onMultiSelectChanged(selectedCount: Int) {}
                    override fun onDeleteSelected(records: List<Record>) {}
                    override fun onEnterMultiSelectMode(record: Record) {}
                    override fun onToggleMultiSelect(record: Record) {}
                }, categoryPathsById = categoryPaths, assetNamesById = assetNames)
            } else {
                recordsAdapter?.updateDateGroups(dateGroups, categoryPaths, assetNames)
            }
            if (recyclerRecords.adapter !== recordsAdapter) recyclerRecords.adapter = recordsAdapter
        }
    }

    private fun currentQueryRange(): LedgerDateRange? {
        return if (currentPeriodPreset == LedgerPeriodPreset.ALL || currentRange.startDate == null || currentRange.endDate == null) {
            null
        } else {
            currentRange
        }
    }

    private fun updateAllRangeIfNeeded() {
        if (currentPeriodPreset != LedgerPeriodPreset.ALL) {
            return
        }
        val bounds = databaseHelper.getRecordDateBounds()
        currentRange = if (bounds == null) {
            LedgerDateRange(null, null)
        } else {
            LedgerDateRange(bounds.first, bounds.second)
        }
    }

    private fun bindChart(stats: Map<String, Double>, entryCounts: Map<String, Int>) {
        val context = requireContext()
        val palette = listOf(
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_blue),
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_mint),
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_apricot),
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_lavender),
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_rose),
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_aqua),
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_butter),
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.chart_sage)
        )
        fun sliceColor(index: Int): Int {
            val base = palette[index % palette.size]
            if (index < palette.size) return base
            // Extend theme-derived pastel hues without limiting or merging categories.
            val hsl = FloatArray(3)
            androidx.core.graphics.ColorUtils.colorToHSL(base, hsl)
            hsl[0] = (hsl[0] + (index / palette.size) * 17f) % 360f
            return androidx.core.graphics.ColorUtils.HSLToColor(hsl)
        }
        val summary = LedgerAggregationHelper.summarize(stats)
        val slices = summary.slices.mapIndexed { index, slice ->
            LedgerDonutChartView.Slice(
                value = slice.amount.toFloat(),
                color = sliceColor(index),
                label = normalizeStatisticsCategoryLabel(slice.label)
            )
        }

        viewStatisticsChart.submitData(
            slices = slices,
            totalLabel = getString(if (currentStatsType == TYPE_EXPENSE)
                R.string.chart_period_expense else R.string.chart_period_income),
            totalValue = "¥${Money.formatYuan(summary.completeTotal)}"
        )

        val showLineChart = currentPeriodPreset == LedgerPeriodPreset.WEEK ||
                currentPeriodPreset == LedgerPeriodPreset.MONTH ||
                currentPeriodPreset == LedgerPeriodPreset.YEAR

        if (showLineChart) {
            val range = currentRange
            val grouped = databaseHelper.getTrendByDate(
                currentStatsType, range.startDate!!, range.endDate!!,
                currentPeriodPreset == LedgerPeriodPreset.YEAR
            )

            val dateLabelToAmount: Map<String, Float>
            if (currentPeriodPreset == LedgerPeriodPreset.YEAR) {
                val startYear = range.startDate?.substring(0, 4)?.toIntOrNull() ?: return

                dateLabelToAmount = (1..12).associate { month ->
                    val monthKey = String.format(java.util.Locale.US, "%04d-%02d", startYear, month)
                    monthKey to Money.toMajorDouble(grouped[monthKey] ?: 0L).toFloat()
                }
            } else {
                val startCal = LedgerPeriodHelper.parseIsoDate(range.startDate!!)
                val endCal = LedgerPeriodHelper.parseIsoDate(range.endDate!!)
                val calendar = java.util.Calendar.getInstance().apply { time = startCal }

                val dateLabelToAmountBuilder = mutableMapOf<String, Float>()
                while (!calendar.time.after(endCal)) {
                    val isoDate = LedgerPeriodHelper.formatIsoDateForExternal(calendar.time)
                    dateLabelToAmountBuilder[isoDate] = Money.toMajorDouble(grouped[isoDate] ?: 0L).toFloat()
                    calendar.add(java.util.Calendar.DAY_OF_YEAR, 1)
                }
                dateLabelToAmount = dateLabelToAmountBuilder
            }

            val linePoints = dateLabelToAmount.map { (date, amount) ->
                LedgerLineChartView.Point(amount, date)
            }
            viewStatisticsLineChart.submitData(linePoints)
            bindLineAxis(dateLabelToAmount.keys.toList())
        } else {
            viewStatisticsLineChart.submitData(emptyList())
            bindLineAxis(emptyList())
        }

        layoutChartLegend.removeAllViews()
        summary.slices.forEachIndexed { index, slice ->
            val legendView = layoutInflater.inflate(R.layout.item_ledger_chart_legend, layoutChartLegend, false)
            val dot = legendView.findViewById<View>(R.id.view_legend_dot)
            val label = legendView.findViewById<TextView>(R.id.text_legend_label)
            val value = legendView.findViewById<TextView>(R.id.text_legend_value)
            dot.backgroundTintList = android.content.res.ColorStateList.valueOf(slices[index].color)

            val entryCount = slice.sourceLabels.sumOf { sourceLabel ->
                val normalizedLabel = normalizeStatisticsCategoryLabel(sourceLabel)
                entryCounts[normalizedLabel] ?: 0
            }
            val displayLabel = normalizeStatisticsCategoryLabel(slice.label)
            val percentage = if (summary.completeTotal == 0.0) {
                0.0
            } else {
                slice.amount / summary.completeTotal * 100.0
            }
            label.text = String.format(
                java.util.Locale.getDefault(),
                "%s  %.1f%%  ·  %s",
                displayLabel,
                percentage,
                LedgerDisplayHelper.formatEntriesMeta(entryCount)
            )
            value.text = "¥${Money.formatYuan(slice.amount)}"
            layoutChartLegend.addView(legendView)
        }

        updateChartModeUi()
    }

    private fun updateChartModeUi() {
        val showLineChart = currentPeriodPreset == LedgerPeriodPreset.WEEK ||
                currentPeriodPreset == LedgerPeriodPreset.MONTH ||
                currentPeriodPreset == LedgerPeriodPreset.YEAR
        // Custom/all periods temporarily show a pie without overwriting the saved choice.
        val isPie = !showLineChart || currentChartMode == CHART_MODE_PIE

        viewStatisticsChart.visibility = if (isPie && currentViewMode == VIEW_MODE_STATISTICS) View.VISIBLE else View.GONE
        layoutChartLegend.visibility = View.GONE
        (viewStatisticsChart.parent as? View)?.let { chartContainer ->
            val targetHeight = if (isPie) 200 else 120
            chartContainer.layoutParams = chartContainer.layoutParams.apply {
                height = (targetHeight * resources.displayMetrics.density *
                    (if (isPie) maxOf(1f, resources.configuration.fontScale) else 1f)).toInt()
            }
            chartContainer.requestLayout()
        }
        viewStatisticsLineChart.visibility = if (!isPie && currentViewMode == VIEW_MODE_STATISTICS && showLineChart) View.VISIBLE else View.GONE
        layoutLineAxis.visibility = if (!isPie && currentViewMode == VIEW_MODE_STATISTICS && showLineChart) View.VISIBLE else View.GONE
        textChartSubtitle.text = if (isPie) {
            getString(R.string.ledger_chart_subtitle_pie)
        } else {
            getString(R.string.ledger_chart_subtitle_line)
        }

        toggleChartMode.setImageResource(
            if (isPie) R.drawable.tabler_chart_donut else R.drawable.tabler_chart_line
        )
        toggleChartMode.setContentDescription(getString(if (isPie)
            R.string.chart_switch_line else R.string.chart_switch_donut))
        val showChartToggle = currentViewMode == VIEW_MODE_STATISTICS &&
                currentPeriodPreset != LedgerPeriodPreset.CUSTOM &&
                currentPeriodPreset != LedgerPeriodPreset.ALL
        toggleChartMode.visibility = if (showChartToggle) View.VISIBLE else View.INVISIBLE
        toggleChartMode.isEnabled = showChartToggle
    }

    private fun bindLineAxis(dates: List<String>) {
        layoutLineAxis.removeAllViews()
        if (dates.isEmpty()) {
            return
        }

        val labels = when (currentPeriodPreset) {
            LedgerPeriodPreset.WEEK -> dates.map(::formatWeekAxisLabel)
            LedgerPeriodPreset.MONTH -> {
                val lastDay = dates.size
                listOf(1, 5, 10, 15, 20, 25, lastDay)
                    .distinct()
                    .filter { it in 1..lastDay }
                    .map(Int::toString)
            }
            LedgerPeriodPreset.YEAR -> dates.map { "${it.substring(5, 7).toInt()}月" }
            else -> emptyList()
        }

        labels.forEach { labelText ->
            val label = TextView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                gravity = android.view.Gravity.CENTER
                text = labelText
                setTextColor(ThemeColorHelper.resolveThemeAwareResource(this@StatisticsFragment.requireContext(), R.color.editorial_text_muted))
                textSize = 9f
                maxLines = 1
            }
            layoutLineAxis.addView(label)
        }
    }

    private fun formatWeekAxisLabel(date: String): String {
        val calendar = Calendar.getInstance().apply {
            time = LedgerPeriodHelper.parseIsoDate(date)
        }
        return when (calendar.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "周一"
            Calendar.TUESDAY -> "周二"
            Calendar.WEDNESDAY -> "周三"
            Calendar.THURSDAY -> "周四"
            Calendar.FRIDAY -> "周五"
            Calendar.SATURDAY -> "周六"
            else -> "周日"
        }
    }

    private fun showModeMenu() {
        val popupMenu = PopupMenu(requireContext(), layoutModeSelector)
        popupMenu.menu.add(0, MENU_MODE_STATS_EXPENSE, 0, getString(R.string.ledger_mode_statistics_expense))
        popupMenu.menu.add(0, MENU_MODE_STATS_INCOME, 1, getString(R.string.ledger_mode_statistics_income))
        popupMenu.menu.add(0, MENU_MODE_RECORDS, 2, getString(R.string.ledger_view_records))
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_MODE_STATS_EXPENSE -> {
                    currentViewMode = VIEW_MODE_STATISTICS
                    currentStatsType = TYPE_EXPENSE
                }

                MENU_MODE_STATS_INCOME -> {
                    currentViewMode = VIEW_MODE_STATISTICS
                    currentStatsType = TYPE_INCOME
                }

                MENU_MODE_RECORDS -> {
                    currentViewMode = VIEW_MODE_RECORDS
                }

                else -> return@setOnMenuItemClickListener false
            }
            LedgerUxPreferences.saveLastView(requireContext(), currentLedgerViewPreference())
            renderCurrentView()
            true
        }
        popupMenu.show()
    }

    private fun resolveRangeFromPreset(preset: LedgerPeriodPreset): LedgerDateRange {
        return if (preset == LedgerPeriodPreset.ALL) {
            resolveAllRange()
        } else {
            LedgerPeriodHelper.resolveRange(preset,
                weekStart = com.example.cardtally.util.WeekStartPreferences.get(requireContext()))
        }
    }

    private fun showPeriodSheet() {
        if (activePeriodDialogForTest?.isShowing == true) return
        // Draft dates live only in this dialog and are never persisted or applied until Confirm.
        // Recreation keeps the applied period and reopens the picker from that applied state.
        openFilterSurface = FilterSurface.PERIOD
        val dialog = BottomSheetDialog(requireContext())
        activePeriodDialogForTest = dialog
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_ledger_period, null)
        dialog.setContentView(sheetView)
        dialog.setOnDismissListener {
            if (activePeriodDialogForTest === dialog) {
                activePeriodDialogForTest = null
                openFilterSurface = FilterSurface.NONE
            }
        }
        sheetView.findViewById<ImageButton>(R.id.btn_close_period_sheet).setOnClickListener {
            dialog.dismiss()
        }
        val preset = currentPeriodPreset
        if (preset == LedgerPeriodPreset.MONTH || preset == LedgerPeriodPreset.YEAR) {
            bindPeriodWheels(sheetView, dialog, preset)
        } else {
            bindPeriodCalendar(sheetView, dialog, preset == LedgerPeriodPreset.WEEK)
        }
        dialog.setOnShowListener {
            dialog.behavior.skipCollapsed = true
            dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.show()
    }

    private fun bindPeriodWheels(sheet: View, dialog: BottomSheetDialog, preset: LedgerPeriodPreset) {
        val showMonth = preset == LedgerPeriodPreset.MONTH
        val start = requireNotNull(currentRange.startDate)
        sheet.findViewById<View>(R.id.layout_period_calendar_section).visibility = View.GONE
        sheet.findViewById<View>(R.id.btn_close_period_sheet).visibility = View.GONE
        val heading = sheet.findViewById<View>(R.id.layout_period_sheet_heading)
        val headingParams = heading.layoutParams as ViewGroup.MarginLayoutParams
        headingParams.topMargin = resources.getDimensionPixelSize(R.dimen.spacing_l)
        heading.layoutParams = headingParams
        sheet.findViewById<MaterialCardView>(R.id.card_active_range).apply {
            setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
            radius = 0f
            strokeWidth = 0
        }
        sheet.findViewById<TextView>(R.id.text_period_selection_value).apply {
            setText(if (showMonth) R.string.statistics_pick_month else R.string.statistics_pick_year)
            alpha = 1f
            textSize = 22f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface))
        }
        val wheels = sheet.findViewById<android.view.ViewStub>(R.id.period_wheels).inflate()
        val yearWheel = bindPeriodWheel(
            recyclerView = wheels.findViewById(R.id.picker_year),
            minValue = 1,
            maxValue = 9999,
            initialValue = start.take(4).toInt(),
            labelForValue = { getString(R.string.statistics_year_number, it) },
            accessibilityLabelForValue = { getString(R.string.statistics_year_accessibility, it) }
        )
        val monthView = wheels.findViewById<RecyclerView>(R.id.picker_month)
        val monthWheel = if (showMonth) {
            bindPeriodWheel(
                recyclerView = monthView,
                minValue = 1,
                maxValue = 12,
                initialValue = start.substring(5, 7).toInt(),
                labelForValue = { getString(R.string.statistics_month_number, it) },
                accessibilityLabelForValue = { getString(R.string.statistics_month_accessibility, it) },
                cyclic = true
            )
        } else {
            monthView.visibility = View.GONE
            null
        }
        sheet.findViewById<MaterialButton>(R.id.btn_period_clear).apply {
            setText(R.string.dialog_cancel)
            setOnClickListener { dialog.dismiss() }
        }
        sheet.findViewById<MaterialButton>(R.id.btn_period_apply).apply {
            setText(R.string.dialog_confirm)
            setOnClickListener {
                val anchor = Calendar.getInstance().apply {
                    clear()
                    set(yearWheel.selectedValue(), (monthWheel?.selectedValue() ?: 1) - 1, 1)
                }
                currentRange = LedgerPeriodHelper.resolveRange(preset, anchor.timeInMillis)
                dialog.dismiss()
                renderCurrentView()
            }
        }
    }

    private fun bindPeriodWheel(
        recyclerView: RecyclerView,
        minValue: Int,
        maxValue: Int,
        initialValue: Int,
        labelForValue: (Int) -> String,
        accessibilityLabelForValue: (Int) -> String,
        cyclic: Boolean = false
    ): StatisticsPeriodWheel {
        val layoutManager = LinearLayoutManager(requireContext(), RecyclerView.VERTICAL, false)
        lateinit var adapter: StatisticsPeriodWheelAdapter
        var programmaticSelection: Int? = null
        fun centerOffset(): Int = resources.getDimensionPixelSize(R.dimen.period_wheel_edge_padding)
        fun centerOnSelection(position: Int) {
            val target = position.coerceIn(0, adapter.itemCount - 3)
            programmaticSelection = target
            recyclerView.stopScroll()
            adapter.setCenteredPosition(target)
            layoutManager.scrollToPositionWithOffset(target + 1, centerOffset())
            recyclerView.post {
                if (programmaticSelection == target) {
                    layoutManager.scrollToPositionWithOffset(target + 1, centerOffset())
                    adapter.setCenteredPosition(target)
                }
            }
        }
        adapter = StatisticsPeriodWheelAdapter(
            minValue = minValue,
            maxValue = maxValue,
            initialValue = initialValue,
            labelForValue = labelForValue,
            accessibilityLabelForValue = accessibilityLabelForValue,
            cyclic = cyclic
        ) { position ->
            centerOnSelection(position)
        }
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter
        recyclerView.itemAnimator = null
        val snapHelper = StatisticsPeriodSnapHelper()
        snapHelper.attachToRecyclerView(recyclerView)
        fun updateCenteredPosition() {
            val snapped = snapHelper.findSnapView(layoutManager) ?: return
            val position = layoutManager.getPosition(snapped)
            if (position == RecyclerView.NO_POSITION) return
            val valuePosition = position - 1
            val pendingSelection = programmaticSelection
            if (pendingSelection != null) {
                if (valuePosition == pendingSelection) {
                    adapter.setCenteredPosition(valuePosition)
                    programmaticSelection = null
                }
                return
            }
            adapter.setCenteredPosition(valuePosition)
        }
        var updateScheduled = false
        fun scheduleCenteredPositionUpdate() {
            if (updateScheduled) return
            updateScheduled = true
            recyclerView.postOnAnimation {
                updateScheduled = false
                updateCenteredPosition()
            }
        }
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                scheduleCenteredPositionUpdate()
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) {
                    programmaticSelection = null
                }
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    scheduleCenteredPositionUpdate()
                    recyclerView.post {
                        if (recyclerView.scrollState != RecyclerView.SCROLL_STATE_IDLE) return@post
                        if (programmaticSelection != null) return@post
                        val snapped = snapHelper.findSnapView(layoutManager) ?: return@post
                        val adapterPosition = layoutManager.getPosition(snapped)
                        if (adapterPosition == RecyclerView.NO_POSITION) return@post
                        val position = adapterPosition - 1
                        adapter.setCenteredPosition(position)
                        if (adapter.shouldRecenter(position)) {
                            val middlePosition = adapter.middleCyclePosition(position)
                            layoutManager.scrollToPositionWithOffset(middlePosition + 1, centerOffset())
                            adapter.setCenteredPosition(middlePosition)
                        }
                    }
                }
            }
        })
        val initialPosition = adapter.centeredPosition
        recyclerView.post {
            layoutManager.scrollToPositionWithOffset(initialPosition + 1, centerOffset())
            adapter.setCenteredPosition(initialPosition)
        }
        return StatisticsPeriodWheel(layoutManager, snapHelper, adapter)
    }

    private fun bindPeriodCalendar(sheetView: View, dialog: BottomSheetDialog, week: Boolean) {
        WeekStartPreferences.bindHeader(sheetView)
        val weekStart = WeekStartPreferences.get(requireContext())

        val textSheetHint = sheetView.findViewById<TextView>(R.id.text_period_sheet_hint)
        textSheetHint.setText(if (week) R.string.statistics_pick_week_hint else R.string.statistics_period_sheet_hint)
        val monthTitle = sheetView.findViewById<TextView>(R.id.text_period_month_title)
        val selectionValue = sheetView.findViewById<TextView>(R.id.text_period_selection_value)
        val recyclerCalendar = sheetView.findViewById<RecyclerView>(R.id.recycler_period_calendar)
        val btnPrevMonth = sheetView.findViewById<ImageButton>(R.id.btn_period_prev_month)
        val btnNextMonth = sheetView.findViewById<ImageButton>(R.id.btn_period_next_month)
        val btnApply = sheetView.findViewById<MaterialButton>(R.id.btn_period_apply)
        val btnClear = sheetView.findViewById<MaterialButton>(R.id.btn_period_clear)
        btnClear.setText(if (week) R.string.dialog_cancel else R.string.statistics_period_reset_all)
        if (week) {
            sheetView.findViewById<View>(R.id.btn_close_period_sheet).visibility = View.GONE
            btnApply.setText(R.string.dialog_confirm)
        }

        var localRange = if (week) currentRange else StatisticsPeriodSelection.initialRange(currentPeriodPreset, currentRange)
        val baseDate = localRange.startDate ?: databaseHelper.getCurrentDate()
        var displayYear = baseDate.substring(0, 4).toInt()
        var displayMonth = baseDate.substring(5, 7).toInt() - 1
        lateinit var adapter: LedgerCalendarAdapter
        textSheetHint.visibility = View.VISIBLE
        fun refresh() {
            val selection = localRange
            val first = String.format(java.util.Locale.US, "%04d-%02d-01", displayYear, displayMonth + 1)
            monthTitle.text = formatPeriodDate(first, R.string.statistics_month_pattern)
            selectionValue.text = when {
                week -> weekLabel(selection)
                selection.startDate == null -> getString(R.string.ledger_period_all_range)
                selection.endDate == null -> formatLocalizedRangeDate(selection.startDate)
                else -> formatLocalizedRange(selection)
            }
            selectionValue.contentDescription = selectionValue.text
            val cells = LedgerPeriodHelper.buildMonthCells(displayYear, displayMonth, selection, weekStart = weekStart)
            adapter.submitList(withCalendarTotals(cells))
            btnApply.isEnabled = week || StatisticsPeriodSelection.canConfirm(selection)
            btnApply.alpha = if (btnApply.isEnabled) 1f else 0.5f
        }
        adapter = LedgerCalendarAdapter(showAmounts = true, rangeSelectionStyle = true) { day ->
            val date = day.isoDate ?: return@LedgerCalendarAdapter
            localRange = if (week) {
                LedgerPeriodHelper.resolveRange(LedgerPeriodPreset.WEEK,
                    LedgerPeriodHelper.parseIsoDate(date).time, weekStart = weekStart)
            } else {
                StatisticsPeriodSelection.selectDate(localRange.startDate, localRange.endDate, date)
            }
            refresh()
        }
        recyclerCalendar.layoutManager = GridLayoutManager(requireContext(), 7)
        recyclerCalendar.adapter = adapter
        fun browse(delta: Int) {
            val shifted = LedgerPeriodHelper.shiftMonth(displayYear, displayMonth, delta)
            displayYear = shifted.first
            displayMonth = shifted.second
            refresh()
        }
        btnPrevMonth.setOnClickListener { browse(-1) }
        btnNextMonth.setOnClickListener { browse(1) }
        btnClear.setOnClickListener {
            if (week) dialog.dismiss() else {
                localRange = StatisticsPeriodSelection.resetRange()
                refresh()
            }
        }
        btnApply.setOnClickListener {
            if (!StatisticsPeriodSelection.canConfirm(localRange)) return@setOnClickListener
            if (!week) currentPeriodPreset = StatisticsPeriodSelection.confirmedPreset(localRange)
            currentRange = localRange
            dialog.dismiss()
            renderCurrentView()
        }
        refresh()
    }

    private fun withCalendarTotals(cells: List<LedgerCalendarDay>): List<LedgerCalendarDay> {
        // Include adjacent-month cells too, independently of the currently selected range.
        val dates = cells.mapNotNull { it.isoDate }
        val totals = if (dates.isEmpty()) emptyMap() else
            databaseHelper.getDailyTotals(dates.first(), dates.last())
        return cells.map { day ->
            val total = day.isoDate?.let(totals::get)
            day.copy(
                income = Money.toMajorDouble(total?.incomeMinor ?: 0L),
                expense = Money.toMajorDouble(total?.expenseMinor ?: 0L)
            )
        }
    }

    private fun checkPeriodToggle(
        group: MaterialButtonToggleGroup,
        preset: LedgerPeriodPreset,
        isSheet: Boolean
    ) {
        val checkedId = when (preset) {
            LedgerPeriodPreset.WEEK -> if (isSheet) -1 else R.id.btn_period_week
            LedgerPeriodPreset.MONTH -> if (isSheet) -1 else R.id.btn_period_month
            LedgerPeriodPreset.YEAR -> if (isSheet) -1 else R.id.btn_period_year
            LedgerPeriodPreset.ALL -> if (isSheet) -1 else R.id.btn_period_all
            LedgerPeriodPreset.CUSTOM -> if (isSheet) -1 else R.id.btn_period_all
        }
        if (checkedId != -1) {
            suppressPeriodToggleCallback = true
            try {
                group.check(checkedId)
            } finally {
                suppressPeriodToggleCallback = false
            }
        }
    }

    private fun updateToggleVisuals() {
        updatePeriodToggleStyles(togglePeriodPreset, false)
    }

    private fun updateToggleButtonState(button: MaterialButton, selected: Boolean) {
        val context = button.context
        val background = android.graphics.Color.TRANSPARENT
        val textColor = if (selected) {
            ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer)
        } else {
            ThemeColorHelper.resolveThemeAwareResource(context, R.color.editorial_text_muted)
        }
        button.backgroundTintList = android.content.res.ColorStateList.valueOf(background)
        button.setTextColor(textColor)
        button.isSelected = selected
    }

    private fun groupRecordsByDate(records: List<Record>): List<DateGroup> {
        return records.groupBy { it.date }
            .map { (date, groupedRecords) -> DateGroup(date, groupedRecords) }
            .sortedByDescending { it.date }
    }

    private fun resolveAllRange(): LedgerDateRange {
        val bounds = databaseHelper.getRecordDateBounds()
        return if (bounds == null) {
            LedgerDateRange(null, null)
        } else {
            LedgerDateRange(bounds.first, bounds.second)
        }
    }

    private fun resolveStartupView(): LedgerViewState {
        return when (LedgerUxPreferences.resolveStartupView(requireContext())) {
            LedgerView.DETAILS -> LedgerViewState.DETAILS
            LedgerView.STATISTICS_EXPENSE -> LedgerViewState.STATISTICS_EXPENSE
            LedgerView.STATISTICS_INCOME -> LedgerViewState.STATISTICS_INCOME
        }
    }

    private fun applyLedgerState(state: LedgerScreenState) {
        currentViewMode = if (state.view == LedgerViewState.DETAILS) VIEW_MODE_RECORDS else VIEW_MODE_STATISTICS
        currentStatsType = if (state.statisticsType == StatisticsType.INCOME) TYPE_INCOME else TYPE_EXPENSE
        currentPeriodPreset = when (state.periodPreset) {
            PeriodPreset.WEEK -> LedgerPeriodPreset.WEEK
            PeriodPreset.MONTH -> LedgerPeriodPreset.MONTH
            PeriodPreset.YEAR -> LedgerPeriodPreset.YEAR
            PeriodPreset.ALL -> LedgerPeriodPreset.ALL
            PeriodPreset.CUSTOM -> LedgerPeriodPreset.CUSTOM
        }
        currentRange = when (state.periodPreset) {
            PeriodPreset.ALL -> resolveAllRange()
            PeriodPreset.CUSTOM -> LedgerDateRange(state.customStartDate, state.customEndDate)
            else -> LedgerPeriodHelper.resolveRange(currentPeriodPreset,
                nowMillis = state.periodAnchor?.let { LedgerPeriodHelper.parseIsoDate(it).time }
                    ?: System.currentTimeMillis(),
                weekStart = com.example.cardtally.util.WeekStartPreferences.get(requireContext()))
        }
        currentChartMode = if (state.chartMode == ChartMode.LINE) {
            CHART_MODE_LINE
        } else {
            CHART_MODE_PIE
        }
        openFilterSurface = state.openFilterSurface
    }

    private fun currentLedgerState(): LedgerScreenState {
        val previous = restoredLedgerState ?: LedgerScreenState.defaults(resolveStartupView())
        val detailsPosition = recyclerScrollState(recyclerRecords)
        val statisticsPosition = recyclerScrollState(recyclerStatistics)
        return LedgerScreenState(
            view = when {
                currentViewMode == VIEW_MODE_RECORDS -> LedgerViewState.DETAILS
                currentStatsType == TYPE_INCOME -> LedgerViewState.STATISTICS_INCOME
                else -> LedgerViewState.STATISTICS_EXPENSE
            },
            statisticsType = if (currentStatsType == TYPE_INCOME) StatisticsType.INCOME else StatisticsType.EXPENSE,
            periodPreset = when (currentPeriodPreset) {
                LedgerPeriodPreset.WEEK -> PeriodPreset.WEEK
                LedgerPeriodPreset.MONTH -> PeriodPreset.MONTH
                LedgerPeriodPreset.YEAR -> PeriodPreset.YEAR
                LedgerPeriodPreset.ALL -> PeriodPreset.ALL
                LedgerPeriodPreset.CUSTOM -> PeriodPreset.CUSTOM
            },
            customStartDate = if (currentPeriodPreset == LedgerPeriodPreset.CUSTOM) currentRange.startDate else null,
            customEndDate = if (currentPeriodPreset == LedgerPeriodPreset.CUSTOM) currentRange.endDate else null,
            periodAnchor = when (currentPeriodPreset) {
                LedgerPeriodPreset.WEEK -> currentRange.startDate?.let { start ->
                    val midpoint = Calendar.getInstance().apply {
                        time = LedgerPeriodHelper.parseIsoDate(start)
                        add(Calendar.DAY_OF_YEAR, 3)
                    }
                    LedgerPeriodHelper.formatIsoDateForExternal(midpoint.time)
                }
                LedgerPeriodPreset.MONTH, LedgerPeriodPreset.YEAR -> currentRange.startDate
                else -> null
            },
            chartMode = if (currentChartMode == CHART_MODE_LINE) ChartMode.LINE else ChartMode.PIE,
            detailsScrollPosition = detailsPosition?.first ?: previous.detailsScrollPosition,
            detailsScrollOffset = detailsPosition?.second ?: previous.detailsScrollOffset,
            statisticsScrollPosition = statisticsPosition?.first ?: previous.statisticsScrollPosition,
            statisticsScrollOffset = statisticsPosition?.second ?: previous.statisticsScrollOffset,
            openFilterSurface = openFilterSurface
        )
    }

    private fun currentLedgerViewPreference(): LedgerView {
        return when {
            currentViewMode == VIEW_MODE_RECORDS -> LedgerView.DETAILS
            currentStatsType == TYPE_INCOME -> LedgerView.STATISTICS_INCOME
            else -> LedgerView.STATISTICS_EXPENSE
        }
    }

    private fun recyclerScrollState(recyclerView: RecyclerView): Pair<Int, Int>? {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return null
        val position = layoutManager.findFirstVisibleItemPosition()
        if (position == RecyclerView.NO_POSITION) return null
        val offset = layoutManager.findViewByPosition(position)?.top ?: 0
        return position to offset
    }

    private fun restoreScrollPositions() {
        val state = restoredLedgerState ?: return
        (recyclerRecords.layoutManager as LinearLayoutManager)
            .scrollToPositionWithOffset(state.detailsScrollPosition, state.detailsScrollOffset)
        (recyclerStatistics.layoutManager as LinearLayoutManager)
            .scrollToPositionWithOffset(state.statisticsScrollPosition, state.statisticsScrollOffset)
    }

    private fun updatePeriodToggleStyles(group: MaterialButtonToggleGroup, isSheet: Boolean) {
        if (isSheet) return
        val buttonIds = listOf(
            R.id.btn_period_week,
            R.id.btn_period_month,
            R.id.btn_period_year,
            R.id.btn_period_all
        )
        buttonIds.forEach { buttonId ->
            val selected = group.checkedButtonId == buttonId ||
                    (buttonId == R.id.btn_period_all && currentPeriodPreset == LedgerPeriodPreset.CUSTOM)
            updateToggleButtonState(group.findViewById(buttonId), selected)
        }
    }

    private fun showDeleteDialog(record: Record) {
        AppDialogs.alertBuilder(requireContext(), dangerous = true)
            .setTitle(R.string.delete_record_title)
            .setMessage(R.string.delete_record_message)
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                val result = databaseHelper.deleteRecordSafely(record.id)
                if (result.isSuccessfulDeletion) {
                    Toast.makeText(requireContext(), R.string.toast_delete_success, Toast.LENGTH_SHORT).show()
                    renderCurrentView()
                } else {
                    Toast.makeText(
                        requireContext(),
                        requireContext().recordDeletionFailureMessage(result),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }
}
