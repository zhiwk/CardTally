package com.example.cardtally

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageButton
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.example.cardtally.adapter.DateGroupAdapter
import com.example.cardtally.adapter.LedgerDateGroupAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.DateGroup
import com.example.cardtally.model.Record
import com.example.cardtally.util.IncomeExpenseColorScheme
import com.example.cardtally.util.LedgerFloatingActionsController
import com.example.cardtally.util.LedgerMonthIndex
import com.example.cardtally.util.Money
import com.example.cardtally.util.RecordAssetDisplay
import com.example.cardtally.util.ScrollTopFabHelper
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.deleteRecordSafely
import com.example.cardtally.util.isSuccessfulDeletion
import com.example.cardtally.util.recordDeletionFailureMessage
import com.google.android.material.floatingactionbutton.FloatingActionButton
import java.util.concurrent.CancellationException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask

class LedgerFragment : Fragment() {
    private companion object {
        const val STATE_LEDGER_MONTH = "ledger_month"
        const val STATE_LEDGER_ID = "ledger_id"
        const val STATE_LOADED_COUNT = "ledger_loaded_count"
        const val STATE_LOADED_MONTH = "ledger_loaded_month"
        const val STATE_SCROLL_RECORD_ID = "ledger_scroll_record_id"
        const val STATE_SCROLL_RECORD_DATE = "ledger_scroll_record_date"
        const val STATE_SCROLL_GROUP_OFFSET = "ledger_scroll_group_offset"
        const val STATE_SCROLL_RECORD_OFFSET = "ledger_scroll_record_offset"
    }

    private lateinit var databaseHelper: DatabaseHelper
    private var pager: ViewPager2? = null
    private var pages: MonthAdapter? = null
    private var floatingActions: LedgerFloatingActionsController? = null
    private var currentMonth = SimpleDateFormat("yyyy-MM", Locale.US).format(Calendar.getInstance().time)
    @Volatile private var ledgerId: Long? = null
    private val states = mutableMapOf<Int, MonthState>()
    private var categoryIcons = emptyMap<Long, String>()
    private var categoryPaths = emptyMap<Long, String>()
    private var assetNames = emptyMap<Long, String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pageExecutor: ExecutorService? = null
    private var applicationContext: Context? = null
    @Volatile private var viewGeneration = 0
    @Volatile private var dataGeneration = 0
    private var pageMetadataViewGeneration = -1
    private var pageMetadataLedgerId: Long? = null
    private var skipMetadataRefreshOnNextResume = false

    private data class RecordScrollAnchor(
        val recordId: Long,
        val recordDate: String,
        val groupOffsetPx: Int,
        val recordOffsetPx: Int
    )

    private class MonthState {
        val records = mutableListOf<Record>()
        var cursor: DatabaseHelper.RecordListCursor? = null
        var loaded = false
        var loading = false
        var refreshing = false
        var stale = false
        var loadFailed = false
        var pageLoadFailed = false
        @Volatile var requestGeneration = 0
        var loadTask: Future<*>? = null
        var minimumLoadedCount = 0
        var loadedLedgerId: Long? = null
        var income = 0L
        var expense = 0L
        var scrollAnchor: RecordScrollAnchor? = null
        var restoreAnchorPending = false
        var restoreScheduled = false
        var restoreGeneration = 0
    }

    private data class MonthLoadResult(
        val income: Long,
        val expense: Long,
        val records: List<Record>,
        val cursor: DatabaseHelper.RecordListCursor?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val savedState = savedInstanceState ?: return
        currentMonth = savedState.getString(STATE_LEDGER_MONTH) ?: currentMonth
        ledgerId = savedState.getLong(STATE_LEDGER_ID).takeIf { it > 0 }
        val savedMonth = savedState.getString(STATE_LOADED_MONTH)
        val savedLedger = savedState.getLong(STATE_LEDGER_ID).takeIf { it > 0 }
        if (savedMonth != null && savedLedger != null) {
            val anchor = savedState.getLong(STATE_SCROLL_RECORD_ID).takeIf { it > 0L }?.let { recordId ->
                savedState.getString(STATE_SCROLL_RECORD_DATE)?.let { date ->
                    RecordScrollAnchor(
                        recordId,
                        date,
                        savedState.getInt(STATE_SCROLL_GROUP_OFFSET),
                        savedState.getInt(STATE_SCROLL_RECORD_OFFSET)
                    )
                }
            }
            states[LedgerMonthIndex.position(savedMonth)] = MonthState().apply {
                minimumLoadedCount = savedState.getInt(STATE_LOADED_COUNT, 0)
                scrollAnchor = anchor
                restoreAnchorPending = anchor != null
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        saveScrollPositions()
        outState.putString(STATE_LEDGER_MONTH, currentMonth)
        ledgerId?.let { outState.putLong(STATE_LEDGER_ID, it) }
        val state = states[LedgerMonthIndex.position(currentMonth)]
        if (state != null && ledgerId != null) {
            outState.putString(STATE_LOADED_MONTH, currentMonth)
            outState.putInt(STATE_LOADED_COUNT, maxOf(state.minimumLoadedCount, state.records.size))
            state.scrollAnchor?.let { anchor ->
                outState.putLong(STATE_SCROLL_RECORD_ID, anchor.recordId)
                outState.putString(STATE_SCROLL_RECORD_DATE, anchor.recordDate)
                outState.putInt(STATE_SCROLL_GROUP_OFFSET, anchor.groupOffsetPx)
                outState.putInt(STATE_SCROLL_RECORD_OFFSET, anchor.recordOffsetPx)
            }
        }
        super.onSaveInstanceState(outState)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_ledger, container, false)
        databaseHelper = DatabaseHelper(requireContext())
        applicationContext = requireContext().applicationContext
        pageExecutor = Executors.newSingleThreadExecutor()
        val selectedLedger = databaseHelper.getCurrentLedger()
        val selectedLedgerId = selectedLedger?.id
        val restoredLedgerChanged = ledgerId != selectedLedgerId
        if (restoredLedgerChanged) {
            states.values.forEach(::cancelMonthRequest)
            states.clear()
        }
        ledgerId = selectedLedgerId
        refreshLedgerPageMetadata(selectedLedger?.name)
        skipMetadataRefreshOnNextResume = true
        pager = root.findViewById<ViewPager2>(R.id.pager_months).apply {
            // Explicit LTR keeps chronological swipe direction independent of locale.
            offscreenPageLimit = 1
            pages = MonthAdapter()
            adapter = pages
            // Detached pages must release their data rather than retaining a second month cache.
            (getChildAt(0) as RecyclerView).setItemViewCacheSize(0)
            setCurrentItem(LedgerMonthIndex.position(currentMonth), false)
            registerOnPageChangeCallback(pageCallback)
        }
        root.findViewById<View>(R.id.button_ledger_switch).setOnClickListener {
            open(LedgerManagementFragment.newLedgerSelectorInstance())
        }
        root.findViewById<View>(R.id.button_ledger_search).setOnClickListener { open(SearchFragment()) }
        root.findViewById<View>(R.id.button_ledger_calendar).setOnClickListener {
            open(CalendarFragment.newInstance(currentMonth))
        }
        val add = root.findViewById<FloatingActionButton>(R.id.fab_add).apply {
            setOnClickListener { open(AddRecordFragment()) }
        }
        val top = root.findViewById<FloatingActionButton>(R.id.fab_scroll_top).apply {
            setOnClickListener { floatingActions?.returnToTop() }
        }
        floatingActions = LedgerFloatingActionsController(root, add, top,
            activeList = { activeHolder()?.list },
            monthPaging = { pager?.scrollState != ViewPager2.SCROLL_STATE_IDLE },
            topEnabled = { isAdded && ScrollTopFabHelper.isEnabled(requireContext()) })
        return root
    }

    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            currentMonth = LedgerMonthIndex.month(position)
            floatingActions?.onMonthSelected()
            pager?.post {
                if (view != null && pager?.scrollState == ViewPager2.SCROLL_STATE_IDLE) {
                    trimMonthStates()
                    refreshFloatingActions()
                }
            }
            refreshFloatingActions()
        }
        override fun onPageScrollStateChanged(state: Int) {
            if (state == ViewPager2.SCROLL_STATE_IDLE) {
                trimMonthStates()
                refreshFloatingActions()
            }
            floatingActions?.onMonthPagingChanged()
        }
    }

    override fun onResume() {
        super.onResume()
        floatingActions?.resume()
        val selectedLedger = databaseHelper.getCurrentLedger()
        val selectedLedgerId = selectedLedger?.id
        val ledgerChanged = ledgerId != selectedLedgerId
        if (ledgerChanged) {
            dataGeneration++
            pages?.holders?.forEach { it.cancelPendingAnchorRestore() }
            states.values.forEach(::cancelMonthRequest)
            states.clear()
            pages?.holders?.forEach { it.monthPosition = -1 }
        }
        ledgerId = selectedLedgerId
        view?.findViewById<TextView>(R.id.text_month)?.text =
            selectedLedger?.name ?: getString(R.string.ledger_book_name)
        val skippedIdenticalMetadataRefresh = skipMetadataRefreshOnNextResume &&
            pageMetadataViewGeneration == viewGeneration &&
            pageMetadataLedgerId == selectedLedgerId &&
            !ledgerChanged
        skipMetadataRefreshOnNextResume = false
        if (!skippedIdenticalMetadataRefresh) {
            refreshLedgerPageMetadata(selectedLedger?.name)
        }
        if (ledgerChanged) {
            pages?.notifyDataSetChanged()
        } else if (selectedLedgerId != null) {
            refreshLoadedMonths(selectedLedgerId)
            if (!skippedIdenticalMetadataRefresh) pages?.notifyDataSetChanged()
        }
        pager?.post { if (view != null) refreshFloatingActions() }
    }

    private fun refreshLedgerPageMetadata(ledgerName: String?) {
        view?.findViewById<TextView>(R.id.text_month)?.text =
            ledgerName ?: getString(R.string.ledger_book_name)
        val categories = databaseHelper.getAllCategories()
        categoryPaths = com.example.cardtally.util.RecordCategoryDisplay.paths(categories)
        categoryIcons = categories.filter { !it.icon.isNullOrEmpty() }
            .associate { it.id to it.icon.orEmpty() }
        assetNames = RecordAssetDisplay.names(databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets())
        pageMetadataLedgerId = ledgerId
        pageMetadataViewGeneration = viewGeneration
    }

    private fun open(fragment: Fragment) {
        parentFragmentManager.beginTransaction().replace(R.id.fragment_container, fragment)
            .addToBackStack(null).commit()
    }

    private fun canOperateOnRecord(record: Record): Boolean {
        val selectedLedger = ledgerId ?: return false
        if (record.ledgerId != selectedLedger || record.date.length < 7) return false
        val position = LedgerMonthIndex.position(record.date.substring(0, 7))
        val state = states[position] ?: return false
        return state.loaded &&
            !state.stale &&
            !state.refreshing &&
            state.loadedLedgerId == selectedLedger &&
            state.records.any { it.id == record.id }
    }

    private fun showLedgerDataRefreshing() {
        context?.let { Toast.makeText(it, R.string.ledger_month_loading, Toast.LENGTH_SHORT).show() }
    }

    private fun refreshLoadedMonths(selectedLedger: Long) {
        saveScrollPositions()
        dataGeneration++
        val snapshot = states.toMap()
        snapshot.forEach { (position, state) ->
            cancelMonthRequest(state)
            state.loadFailed = false
            state.pageLoadFailed = false
            state.refreshing = false
            if (state.loaded && state.loadedLedgerId == selectedLedger) {
                state.stale = true
                state.restoreAnchorPending = state.scrollAnchor != null
                pages?.holders?.firstOrNull { it.monthPosition == position }
                    ?.keepCachedRowsVisible(state)
            } else {
                state.restoreAnchorPending = state.scrollAnchor != null
                pages?.holders?.firstOrNull { it.monthPosition == position }
                    ?.cancelPendingAnchorRestore()
                val discardLoadedScope = state.loaded && state.loadedLedgerId != selectedLedger
                state.loaded = false
                state.stale = false
                state.loadedLedgerId = null
                state.records.clear()
                state.cursor = null
                state.income = 0L
                state.expense = 0L
                if (discardLoadedScope) state.minimumLoadedCount = 0
            }
        }
        snapshot.forEach { (position, state) ->
            if (state.loaded && state.loadedLedgerId == selectedLedger) {
                requestInitialLoad(position, state, refreshCached = true)
            } else {
                requestInitialLoad(position, state)
            }
        }
    }

    private val recordListener = object : DateGroupAdapter.OnRecordActionListener {
        override fun onOpenDetails(record: Record) {
            if (canOperateOnRecord(record)) open(RecordDetailFragment.newInstance(record.id))
            else showLedgerDataRefreshing()
        }
        override fun onEdit(record: Record) {
            if (canOperateOnRecord(record)) open(EditRecordFragment.newInstance(record.id))
            else showLedgerDataRefreshing()
        }
        override fun onDelete(record: Record) {
            if (!canOperateOnRecord(record)) {
                showLedgerDataRefreshing()
                return
            }
            AppDialogs.alertBuilder(requireContext(), dangerous = true).setTitle(R.string.delete_record_title)
                .setMessage(R.string.delete_record_message).setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                    if (!canOperateOnRecord(record)) {
                        showLedgerDataRefreshing()
                        return@setPositiveButton
                    }
                    val result = databaseHelper.deleteRecordSafely(record.id)
                    if (result.isSuccessfulDeletion) {
                        Toast.makeText(requireContext(), R.string.toast_delete_success, Toast.LENGTH_SHORT).show()
                        ledgerId?.let(::refreshLoadedMonths)
                    } else {
                        Toast.makeText(
                            requireContext(),
                            requireContext().recordDeletionFailureMessage(result),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }.show()
        }
        override fun onMultiSelectChanged(selectedCount: Int) = Unit
        override fun onDeleteSelected(records: List<Record>) = Unit
        override fun onEnterMultiSelectMode(record: Record) = Unit
        override fun onToggleMultiSelect(record: Record) = Unit
    }

    private inner class MonthAdapter : RecyclerView.Adapter<MonthHolder>() {
        val holders = mutableSetOf<MonthHolder>()
        init { setHasStableIds(true) }
        override fun getItemCount() = LedgerMonthIndex.COUNT
        override fun getItemId(position: Int) = position.toLong()
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = MonthHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_ledger_month_page, parent, false)
        ).also { holders.add(it) }
        override fun onBindViewHolder(holder: MonthHolder, position: Int) {
            holders.add(holder)
            holder.bind(position)
        }
        override fun onViewRecycled(holder: MonthHolder) {
            holder.saveScroll()
            holder.release()
            holders.remove(holder)
        }
    }

    private inner class MonthHolder(root: View) : RecyclerView.ViewHolder(root) {
        val list: RecyclerView = root.findViewById(R.id.recycler_records)
        private val empty: TextView = root.findViewById(R.id.text_empty)
        var monthPosition = -1
        private lateinit var rows: LedgerDateGroupAdapter
        private var restoring = false
        private var anchorPreDrawListener: ViewTreeObserver.OnPreDrawListener? = null
        private var anchorObserver: ViewTreeObserver? = null
        private var anchorAttachListener: View.OnAttachStateChangeListener? = null
        init {
            list.layoutManager = LinearLayoutManager(root.context)
            list.itemAnimator = null
            list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (!restoring && monthPosition == LedgerMonthIndex.position(currentMonth)) {
                        floatingActions?.onScrollStateChanged(list, newState)
                    }
                }
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (monthPosition < 0 || restoring) return
                    if (monthPosition == LedgerMonthIndex.position(currentMonth)) floatingActions?.onScrolled(list, dy)
                    val manager = list.layoutManager as LinearLayoutManager
                    if (dy > 0 && manager.findLastVisibleItemPosition() >= rows.itemCount - 5) {
                        val state = states[monthPosition] ?: return
                        if (!state.loaded || state.stale || state.refreshing || state.loading ||
                            state.loadFailed || state.cursor == null
                        ) return
                        requestNextPage(monthPosition, state)
                    }
                }
            })
        }
        fun saveScroll() {
            if (monthPosition < 0 || !list.isLaidOut) return
            val state = states[monthPosition] ?: return
            if (!state.loaded) return
            if (state.restoreAnchorPending && state.restoreScheduled) return
            val outerLayout = list.layoutManager as? LinearLayoutManager ?: return
            val firstPosition = outerLayout.findFirstVisibleItemPosition()
            if (firstPosition == RecyclerView.NO_POSITION) return
            val groupPosition = maxOf(1, firstPosition)
            val group = groupRecords(state.records).getOrNull(groupPosition - 1) ?: return
            val groupView = outerLayout.findViewByPosition(groupPosition) ?: return
            val nested = groupView.findViewById<RecyclerView>(R.id.recycler_day_records) ?: return
            val innerLayout = nested.layoutManager as? LinearLayoutManager ?: return
            val recordPosition = innerLayout.findFirstVisibleItemPosition()
                .takeIf { it != RecyclerView.NO_POSITION } ?: 0
            val record = group.records.getOrNull(recordPosition) ?: return
            val recordView = innerLayout.findViewByPosition(recordPosition)
            state.scrollAnchor = RecordScrollAnchor(
                recordId = record.id,
                recordDate = record.date,
                groupOffsetPx = groupView.top,
                recordOffsetPx = recordView?.top ?: 0
            )
        }
        private fun removeAnchorPreDrawListener(listener: ViewTreeObserver.OnPreDrawListener) {
            val currentObserver = list.viewTreeObserver
            if (currentObserver.isAlive) currentObserver.removeOnPreDrawListener(listener)
            anchorObserver?.takeIf { it.isAlive && it !== currentObserver }
                ?.removeOnPreDrawListener(listener)
            if (anchorPreDrawListener === listener) {
                anchorPreDrawListener = null
                anchorObserver = null
            }
        }

        private fun registerAnchorPreDrawListener(listener: ViewTreeObserver.OnPreDrawListener) {
            if (anchorPreDrawListener !== listener) return
            val currentObserver = list.viewTreeObserver
            if (!currentObserver.isAlive || anchorObserver === currentObserver) return
            anchorObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
            currentObserver.addOnPreDrawListener(listener)
            anchorObserver = currentObserver
        }

        fun cancelPendingAnchorRestore() {
            anchorPreDrawListener?.let(::removeAnchorPreDrawListener)
            anchorAttachListener?.let(list::removeOnAttachStateChangeListener)
            anchorAttachListener = null
            if (monthPosition >= 0) {
                states[monthPosition]?.let {
                    it.restoreScheduled = false
                    it.restoreGeneration++
                }
            }
        }

        private fun watchAnchorAttachment(
            state: MonthState,
            requestedMonthPosition: Int
        ) {
            if (anchorAttachListener != null) {
                if (list.isAttachedToWindow) anchorPreDrawListener?.let(::registerAnchorPreDrawListener)
                return
            }
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    if (states[requestedMonthPosition] === state &&
                        state.restoreAnchorPending && !state.restoreScheduled
                    ) {
                        restoreScrollAnchor(state)
                    } else {
                        anchorPreDrawListener?.let(::registerAnchorPreDrawListener)
                    }
                }

                override fun onViewDetachedFromWindow(view: View) {
                    anchorPreDrawListener?.let(::removeAnchorPreDrawListener)
                    if (states[requestedMonthPosition] === state) {
                        state.restoreScheduled = false
                        state.restoreGeneration++
                    }
                }
            }
            anchorAttachListener = listener
            list.addOnAttachStateChangeListener(listener)
            if (list.isAttachedToWindow) {
                anchorPreDrawListener?.let(::registerAnchorPreDrawListener)
            }
        }

        fun release() {
            if (monthPosition >= 0) {
                states[monthPosition]?.let {
                    cancelPendingAnchorRestore()
                    it.restoreAnchorPending = it.scrollAnchor != null
                }
            }
            list.stopScroll()
            monthPosition = -1
            list.adapter = null
            rows = LedgerDateGroupAdapter(emptyList(), recordListener, {}, emptyMap())
        }
        fun bind(newPosition: Int) {
            val previousPosition = monthPosition
            saveScroll()
            if (previousPosition >= 0 && previousPosition != newPosition) {
                cancelPendingAnchorRestore()
                states[previousPosition]?.let {
                    it.restoreAnchorPending = it.scrollAnchor != null
                }
            }
            monthPosition = newPosition
            val state = states.getOrPut(monthPosition) { MonthState() }
            val month = LedgerMonthIndex.month(monthPosition)
            rows = LedgerDateGroupAdapter(emptyList(), recordListener, { header ->
                bindSummary(header, month, state)
            }, categoryIcons, categoryPaths, assetNames)
            restoring = true
            list.adapter = rows
            updateRows(state)
            if (state.loaded) {
                if (previousPosition != newPosition && state.scrollAnchor == null) list.scrollToPosition(0)
                else restoreScrollAnchor(state)
            } else if (state.records.isEmpty()) {
                list.scrollToPosition(0)
            }
            restoring = false
            if (!state.loaded && !state.loading && !state.loadFailed) requestInitialLoad(monthPosition, state)
            list.post {
                if (this@LedgerFragment.view == null || monthPosition < 0) return@post
                // Neighbour/new month views can be created after the nav shell's last layout callback.
                (activity as? MainActivity)?.applyFloatingNavigationInsets()
                if (monthPosition == LedgerMonthIndex.position(currentMonth)) refreshFloatingActions()
            }
        }
        private fun updateRows(state: MonthState) {
            val groups = groupRecords(state.records)
            rows.updateDateGroups(groups)
            when {
                state.loadFailed -> showStatus(R.string.ledger_month_load_failed_retry, retry = true, state = state)
                !state.loaded -> showStatus(R.string.ledger_month_loading, retry = false, state = state)
                groups.isEmpty() -> showStatus(R.string.ledger_empty_records, retry = false, state = state)
                else -> showStatus(null, retry = false, state = state)
            }
        }

        private fun showStatus(resource: Int?, retry: Boolean, state: MonthState) {
            if (resource == null) {
                empty.visibility = View.GONE
                empty.isClickable = false
                empty.isFocusable = false
                empty.setOnClickListener(null)
                return
            }
            empty.text = getString(resource)
            empty.contentDescription = empty.text
            empty.isClickable = retry
            empty.isFocusable = retry
            empty.setOnClickListener(if (retry) View.OnClickListener {
                if (!state.loadFailed || state.loading) return@OnClickListener
                val retryContinuation = state.loaded && state.pageLoadFailed && !state.stale
                state.loadFailed = false
                state.pageLoadFailed = false
                if (retryContinuation) {
                    empty.visibility = View.GONE
                    empty.isClickable = false
                    empty.isFocusable = false
                    empty.setOnClickListener(null)
                    requestNextPage(monthPosition, state)
                } else if (state.loaded && state.stale) {
                    empty.visibility = View.GONE
                    empty.isClickable = false
                    empty.isFocusable = false
                    empty.setOnClickListener(null)
                    requestInitialLoad(monthPosition, state, refreshCached = true)
                } else if (state.loaded) {
                    empty.visibility = View.GONE
                    empty.isClickable = false
                    empty.isFocusable = false
                    empty.setOnClickListener(null)
                    requestInitialLoad(monthPosition, state, refreshCached = true)
                } else {
                    updateRows(state)
                    requestInitialLoad(monthPosition, state)
                }
            } else null)
            empty.visibility = View.VISIBLE
        }

        private fun restoreScrollAnchor(state: MonthState) {
            if (!state.restoreAnchorPending || state.restoreScheduled) return
            val anchor = state.scrollAnchor ?: run {
                state.restoreAnchorPending = false
                return
            }
            val groups = groupRecords(state.records)
            if (groups.isEmpty()) {
                state.restoreAnchorPending = false
                return
            }
            val exactGroup = groups.indexOfFirst { group -> group.records.any { it.id == anchor.recordId } }
            val groupIndex = if (exactGroup >= 0) exactGroup else {
                groups.indexOfFirst { it.date == anchor.recordDate }
                    .takeIf { it >= 0 }
                    ?: groups.indexOfFirst { it.date < anchor.recordDate }
                        .takeIf { it >= 0 }
                    ?: groups.lastIndex
            }
            val group = groups[groupIndex]
            val recordIndex = group.records.indexOfFirst { it.id == anchor.recordId }
                .takeIf { it >= 0 } ?: 0
            val targetMonthPosition = monthPosition
            val requestedViewGeneration = viewGeneration
            val restoreGeneration = ++state.restoreGeneration
            state.restoreScheduled = true

            fun stillCurrent(): Boolean =
                this@LedgerFragment.view != null &&
                    viewGeneration == requestedViewGeneration &&
                    monthPosition == targetMonthPosition &&
                    states[targetMonthPosition] === state &&
                    state.restoreGeneration == restoreGeneration

            fun finishScheduledRestore(completed: Boolean) {
                if (state.restoreGeneration != restoreGeneration) return
                state.restoreScheduled = false
                if (completed) state.restoreAnchorPending = false
                anchorPreDrawListener?.let(::removeAnchorPreDrawListener)
                anchorAttachListener?.let(list::removeOnAttachStateChangeListener)
                anchorAttachListener = null
            }

            val outerLayout = list.layoutManager as? LinearLayoutManager ?: run {
                finishScheduledRestore(false)
                return
            }
            // Set the outer anchor while binding, before RecyclerView's first draw.
            outerLayout.scrollToPositionWithOffset(groupIndex + 1, anchor.groupOffsetPx)
            var correctionFrames = 0
            lateinit var preDrawListener: ViewTreeObserver.OnPreDrawListener
            preDrawListener = ViewTreeObserver.OnPreDrawListener {
                if (!stillCurrent()) {
                    finishScheduledRestore(false)
                    return@OnPreDrawListener true
                }
                val currentOuterLayout = list.layoutManager as? LinearLayoutManager
                val groupView = currentOuterLayout?.findViewByPosition(groupIndex + 1)
                if (currentOuterLayout == null) {
                    finishScheduledRestore(false)
                    return@OnPreDrawListener true
                }
                if (groupView == null) {
                    if (correctionFrames >= 2) {
                        finishScheduledRestore(false)
                        return@OnPreDrawListener true
                    }
                    correctionFrames++
                    currentOuterLayout.scrollToPositionWithOffset(groupIndex + 1, anchor.groupOffsetPx)
                    list.requestLayout()
                    return@OnPreDrawListener false
                }
                val outerDelta = groupView.top - anchor.groupOffsetPx
                if (kotlin.math.abs(outerDelta) > 1) {
                    val canCorrect = if (outerDelta > 0) list.canScrollVertically(1) else list.canScrollVertically(-1)
                    if (!canCorrect) {
                        // The requested offset was clamped at the content boundary; accept the legal position.
                    } else if (correctionFrames < 2) {
                        correctionFrames++
                        currentOuterLayout.scrollToPositionWithOffset(groupIndex + 1, anchor.groupOffsetPx)
                        list.requestLayout()
                        return@OnPreDrawListener false
                    } else {
                        finishScheduledRestore(false)
                        return@OnPreDrawListener true
                    }
                }
                val nested = groupView.findViewById<RecyclerView>(R.id.recycler_day_records)
                val innerLayout = nested?.layoutManager as? LinearLayoutManager
                if (nested == null || innerLayout == null) {
                    finishScheduledRestore(false)
                    return@OnPreDrawListener true
                }
                val recordView = innerLayout.findViewByPosition(recordIndex)
                if (recordView == null) {
                    if (correctionFrames >= 2) {
                        finishScheduledRestore(false)
                        return@OnPreDrawListener true
                    }
                    correctionFrames++
                    innerLayout.scrollToPositionWithOffset(recordIndex, anchor.recordOffsetPx)
                    nested.requestLayout()
                    return@OnPreDrawListener false
                }
                val innerDelta = recordView.top - anchor.recordOffsetPx
                if (kotlin.math.abs(innerDelta) > 1) {
                    val canCorrect = if (innerDelta > 0) {
                        nested.canScrollVertically(1)
                    } else {
                        nested.canScrollVertically(-1)
                    }
                    if (!canCorrect) {
                        // The nested list reached its boundary; do not hold the window for an impossible offset.
                        finishScheduledRestore(true)
                        return@OnPreDrawListener true
                    }
                    if (correctionFrames < 2) {
                        correctionFrames++
                        innerLayout.scrollToPositionWithOffset(recordIndex, anchor.recordOffsetPx)
                        nested.requestLayout()
                        return@OnPreDrawListener false
                    }
                    finishScheduledRestore(false)
                    return@OnPreDrawListener true
                }
                finishScheduledRestore(true)
                true
            }
            anchorPreDrawListener = preDrawListener
            watchAnchorAttachment(state, targetMonthPosition)
        }

        fun renderState(state: MonthState) {
            if (monthPosition >= 0 && states[monthPosition] === state) {
                updateRows(state)
                if (state.loaded) restoreScrollAnchor(state)
            }
        }

        fun keepCachedRowsVisible(state: MonthState) {
            if (monthPosition < 0 || states[monthPosition] !== state || !state.loaded) return
            empty.visibility = View.GONE
            empty.isClickable = false
            empty.isFocusable = false
            empty.setOnClickListener(null)
        }
    }

    private fun requestInitialLoad(
        position: Int,
        state: MonthState,
        refreshCached: Boolean = false
    ) {
        if (states[position] !== state || state.loading || state.loadFailed) return
        val executor = pageExecutor
        val context = applicationContext
        val selectedLedger = ledgerId
        if (executor == null || context == null || selectedLedger == null) {
            state.refreshing = false
            state.loadFailed = true
            renderBoundMonth(position, state)
            return
        }
        val keepCachedRows = refreshCached && state.loaded && state.loadedLedgerId == selectedLedger
        if (state.loaded && !keepCachedRows) return
        if (refreshCached && !keepCachedRows) return
        val month = LedgerMonthIndex.month(position)
        val range = monthRange(month)
        val targetRecordCount = maxOf(state.minimumLoadedCount, state.records.size)
        val currentViewGeneration = viewGeneration
        val currentDataGeneration = dataGeneration
        val requestGeneration = ++state.requestGeneration
        state.loading = true
        state.refreshing = keepCachedRows
        if (keepCachedRows) state.stale = true
        state.loadFailed = false
        state.pageLoadFailed = false
        if (!keepCachedRows) renderBoundMonth(position, state)
        val task = FutureTask<Unit>(Callable {
            if (!isCurrentWorkerRequest(
                    state, selectedLedger, currentViewGeneration,
                    currentDataGeneration, requestGeneration
                )
            ) return@Callable Unit
            val result = runCatching {
                DatabaseHelper(context, selectedLedger).use { reader ->
                    val income = reader.getTotalByTypeAndDateRangeMinor(1, range.first, range.second)
                    if (!isCurrentWorkerRequest(
                            state, selectedLedger, currentViewGeneration,
                            currentDataGeneration, requestGeneration
                        )
                    ) throw CancellationException()
                    val expense = reader.getTotalByTypeAndDateRangeMinor(0, range.first, range.second)
                    if (!isCurrentWorkerRequest(
                            state, selectedLedger, currentViewGeneration,
                            currentDataGeneration, requestGeneration
                        )
                    ) throw CancellationException()
                    val records = mutableListOf<Record>()
                    var page = reader.getRecordsPage(range.first, range.second)
                    records += page.records
                    var cursor = page.nextCursor
                    while (records.size < targetRecordCount && cursor != null) {
                        if (!isCurrentWorkerRequest(
                                state, selectedLedger, currentViewGeneration,
                                currentDataGeneration, requestGeneration
                            )
                        ) throw CancellationException()
                        page = reader.getRecordsPage(range.first, range.second, after = cursor)
                        records += page.records
                        cursor = page.nextCursor
                    }
                    MonthLoadResult(income, expense, records, cursor)
                }
            }
            if (!isCurrentWorkerRequest(
                    state, selectedLedger, currentViewGeneration,
                    currentDataGeneration, requestGeneration
                )
            ) return@Callable Unit
            mainHandler.post {
                if (!isCurrentRequest(
                        position, state, selectedLedger, currentViewGeneration,
                        currentDataGeneration, requestGeneration
                    )
                ) return@post
                state.loadTask = null
                state.loading = false
                state.refreshing = false
                val loaded = result.getOrNull()
                if (loaded == null) {
                    if (keepCachedRows) preserveMonthScroll(position, state)
                    state.loadFailed = true
                    state.pageLoadFailed = false
                } else {
                    val cachedDataUnchanged = keepCachedRows &&
                        state.income == loaded.income &&
                        state.expense == loaded.expense &&
                        state.cursor == loaded.cursor &&
                        state.records == loaded.records
                    if (keepCachedRows && !cachedDataUnchanged) preserveMonthScroll(position, state)
                    state.income = loaded.income
                    state.expense = loaded.expense
                    if (!cachedDataUnchanged) {
                        state.records.clear()
                        state.records.addAll(loaded.records)
                    }
                    state.cursor = loaded.cursor
                    state.loaded = true
                    state.minimumLoadedCount = loaded.records.size
                    state.loadedLedgerId = selectedLedger
                    state.stale = false
                    state.loadFailed = false
                    state.pageLoadFailed = false
                    if (cachedDataUnchanged) return@post
                }
                renderBoundMonth(position, state)
            }
            Unit
        })
        state.loadTask = task
        try {
            executor.execute(task)
        } catch (_: RuntimeException) {
            if (state.requestGeneration == requestGeneration) {
                state.loadTask = null
                state.loading = false
                state.refreshing = false
                preserveMonthScroll(position, state)
                state.loadFailed = true
                state.pageLoadFailed = false
                renderBoundMonth(position, state)
            }
        }
    }

    private fun requestNextPage(position: Int, state: MonthState) {
        if (states[position] !== state || !state.loaded || state.stale ||
            state.refreshing || state.loading || state.loadFailed
        ) return
        val executor = pageExecutor
        val context = applicationContext
        val selectedLedger = ledgerId
        val cursor = state.cursor ?: return
        if (executor == null || context == null || selectedLedger == null) {
            state.loadFailed = true
            renderBoundMonth(position, state)
            return
        }
        val range = monthRange(LedgerMonthIndex.month(position))
        val currentViewGeneration = viewGeneration
        val currentDataGeneration = dataGeneration
        val requestGeneration = ++state.requestGeneration
        state.loading = true
        state.loadFailed = false
        val task = FutureTask<Unit>(Callable {
            if (!isCurrentWorkerRequest(
                    state, selectedLedger, currentViewGeneration,
                    currentDataGeneration, requestGeneration
                )
            ) return@Callable Unit
            val page = runCatching {
                DatabaseHelper(context, selectedLedger).use { reader ->
                    reader.getRecordsPage(range.first, range.second, after = cursor)
                }
            }
            if (!isCurrentWorkerRequest(
                    state, selectedLedger, currentViewGeneration,
                    currentDataGeneration, requestGeneration
                )
            ) return@Callable Unit
            mainHandler.post {
                if (!isCurrentRequest(
                        position, state, selectedLedger, currentViewGeneration,
                        currentDataGeneration, requestGeneration
                    )
                ) return@post
                state.loadTask = null
                state.loading = false
                val loaded = page.getOrNull()
                preserveMonthScroll(position, state)
                if (loaded == null) {
                    state.loadFailed = true
                    state.pageLoadFailed = true
                } else {
                    state.records.addAll(loaded.records)
                    state.cursor = loaded.nextCursor
                    state.minimumLoadedCount = state.records.size
                    state.loadFailed = false
                    state.pageLoadFailed = false
                }
                renderBoundMonth(position, state)
            }
            Unit
        })
        state.loadTask = task
        try {
            executor.execute(task)
        } catch (_: RuntimeException) {
            if (state.requestGeneration == requestGeneration) {
                state.loadTask = null
                state.loading = false
                preserveMonthScroll(position, state)
                state.loadFailed = true
                state.pageLoadFailed = true
                renderBoundMonth(position, state)
            }
        }
    }

    private fun cancelMonthRequest(state: MonthState) {
        state.loadTask?.cancel(true)
        state.loadTask = null
        state.loading = false
        state.requestGeneration++
    }

    private fun isCurrentWorkerRequest(
        state: MonthState,
        requestedLedger: Long,
        requestedViewGeneration: Int,
        requestedDataGeneration: Int,
        requestedStateGeneration: Int
    ): Boolean =
        !Thread.currentThread().isInterrupted &&
            viewGeneration == requestedViewGeneration &&
            dataGeneration == requestedDataGeneration &&
            ledgerId == requestedLedger &&
            state.requestGeneration == requestedStateGeneration

    private fun isCurrentRequest(
        position: Int,
        state: MonthState,
        requestedLedger: Long,
        requestedViewGeneration: Int,
        requestedDataGeneration: Int,
        requestedStateGeneration: Int
    ): Boolean =
        view != null &&
            viewGeneration == requestedViewGeneration &&
            dataGeneration == requestedDataGeneration &&
            ledgerId == requestedLedger &&
            states[position] === state &&
            state.requestGeneration == requestedStateGeneration

    private fun renderBoundMonth(position: Int, state: MonthState) {
        pages?.holders?.firstOrNull { it.monthPosition == position }
            ?.takeIf { states[position] === state }
            ?.renderState(state)
    }

    private fun preserveMonthScroll(position: Int, state: MonthState) {
        val restorationStillPending = state.restoreAnchorPending && state.restoreScheduled
        val holder = pages?.holders?.firstOrNull { it.monthPosition == position }
            ?.takeIf { states[position] === state }
        if (!restorationStillPending) holder?.saveScroll()
        holder?.cancelPendingAnchorRestore()
        state.restoreAnchorPending = state.scrollAnchor != null
        state.restoreScheduled = false
        state.restoreGeneration++
    }

    private fun groupRecords(records: List<Record>): List<DateGroup> =
        records.groupBy { it.date }.toSortedMap(compareByDescending { it })
            .map { (date, dayRecords) -> DateGroup(date, dayRecords.sortedByDescending { it.sortOrder }) }

    private fun trimMonthStates() {
        saveScrollPositions()
        val position = LedgerMonthIndex.position(currentMonth)
        states.keys.filter { kotlin.math.abs(it - position) > 1 }.forEach { stalePosition ->
            pages?.holders?.filter { it.monthPosition == stalePosition }
                ?.forEach { it.cancelPendingAnchorRestore() }
            states.remove(stalePosition)?.let(::cancelMonthRequest)
        }
    }
    private fun saveScrollPositions() { pages?.holders?.forEach { it.saveScroll() } }
    private fun activeHolder() = pages?.holders?.firstOrNull { it.monthPosition == LedgerMonthIndex.position(currentMonth) }
    private fun refreshFloatingActions() { floatingActions?.refresh() }

    private fun bindSummary(header: View, month: String, state: MonthState) {
        header.findViewById<TextView>(R.id.text_month_summary_title).text = monthSummaryTitle(month)
        val status = if (state.loaded) null else getString(
            if (state.loadFailed) R.string.ledger_month_summary_unavailable else R.string.ledger_month_loading
        )
        header.findViewById<TextView>(R.id.text_month_income).apply {
            text = status ?: "¥${Money.formatYuan(state.income)}"; isSelected = true
            setTextColor(IncomeExpenseColorScheme.incomePrimary(context))
        }
        header.findViewById<TextView>(R.id.text_month_expense).apply {
            text = status ?: "¥${Money.formatYuan(state.expense)}"; isSelected = true
            setTextColor(IncomeExpenseColorScheme.expensePrimary(context))
        }
        header.findViewById<TextView>(R.id.text_month_balance).apply {
            text = status ?: "¥${Money.formatYuan(state.income - state.expense)}"; isSelected = true
        }
        header.findViewById<View>(R.id.card_month_summary).setOnClickListener { showMonthPicker() }
        header.findViewById<ImageButton>(R.id.button_month_previous).apply {
            isEnabled = LedgerMonthIndex.position(month) > 0
            alpha = if (isEnabled) 1f else 0.4f
            setOnClickListener { switchMonth(-1) }
        }
        header.findViewById<ImageButton>(R.id.button_month_next).apply {
            isEnabled = LedgerMonthIndex.position(month) < LedgerMonthIndex.COUNT - 1
            alpha = if (isEnabled) 1f else 0.4f
            setOnClickListener { switchMonth(1) }
        }
    }
    private fun switchMonth(offset: Int) {
        pager?.let { it.setCurrentItem((it.currentItem + offset).coerceIn(0, LedgerMonthIndex.COUNT - 1), true) }
    }
    private fun showMonthPicker() {
        val selected = LedgerMonthIndex.position(currentMonth)
        val picker = layoutInflater.inflate(R.layout.dialog_month_picker, null)
        val year = picker.findViewById<NumberPicker>(R.id.picker_year).apply {
            minValue = 1
            maxValue = 9999
            value = selected / 12 + 1
            wrapSelectorWheel = false
        }
        val month = picker.findViewById<NumberPicker>(R.id.picker_month).apply {
            minValue = 1; maxValue = 12; value = selected % 12 + 1; wrapSelectorWheel = true
        }
        AppDialogs.alertBuilder(requireContext()).setView(picker).setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                pager?.setCurrentItem((year.value - 1) * 12 + month.value - 1, false)
            }.show()
    }
    private fun monthRange(month: String): Pair<String, String> {
        val year = month.substring(0, 4).toInt()
        val number = month.substring(5, 7).toInt()
        val days = when (number) {
            2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return "$month-01" to String.format(Locale.US, "%s-%02d", month, days)
    }
    private fun monthSummaryTitle(month: String): String {
        val year = month.substring(0, 4).toInt()
        val number = month.substring(5, 7).toInt()
        val now = Calendar.getInstance()
        return when {
            year == now.get(Calendar.YEAR) && number == now.get(Calendar.MONTH) + 1 -> getString(R.string.ledger_month_summary)
            year == now.get(Calendar.YEAR) -> getString(R.string.ledger_month_summary_same_year, number)
            else -> getString(R.string.ledger_month_summary_other_year, year, number)
        }
    }
    override fun onPause() {
        floatingActions?.pause()
        super.onPause()
    }

    override fun onDestroyView() {
        viewGeneration++
        dataGeneration++
        saveScrollPositions()
        pages?.holders?.forEach { it.cancelPendingAnchorRestore() }
        states.values.forEach {
            cancelMonthRequest(it)
            it.refreshing = false
            if (it.loaded) it.stale = true
            it.restoreAnchorPending = it.scrollAnchor != null
            it.restoreScheduled = false
            it.restoreGeneration++
        }
        pageExecutor?.shutdownNow()
        pageExecutor = null
        applicationContext = null
        floatingActions?.dispose()
        floatingActions = null
        pages?.holders?.forEach { it.list.stopScroll() }
        pager?.unregisterOnPageChangeCallback(pageCallback)
        pager?.adapter = null
        pager = null
        pages = null
        databaseHelper.close()
        super.onDestroyView()
    }
}
