package com.example.cardtally

import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.adapter.AssetHistoryAdapter
import com.example.cardtally.adapter.AssetHistoryFilterAdapter
import com.example.cardtally.adapter.DateGroupAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.AssetHistoryEntry
import com.example.cardtally.model.Record
import com.example.cardtally.util.ArchivedAssetActions
import com.example.cardtally.util.AssetHistoryRefresh
import com.example.cardtally.util.AssetHistoryScrollAnchor
import com.example.cardtally.util.Money
import com.example.cardtally.util.deleteRecordSafely
import com.example.cardtally.util.isSuccessfulDeletion
import com.example.cardtally.util.recordDeletionFailureMessage
import com.example.cardtally.util.RecordAssetDisplay
import com.example.cardtally.util.AssetTypeIconCatalog
import com.example.cardtally.util.BankIconCatalog
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.CategorySheetUi
import com.google.android.material.bottomnavigation.BottomNavigationView

class AssetRecordsFragment : Fragment() {
    private lateinit var textTitle: TextView
    private lateinit var recyclerRecords: RecyclerView
    private lateinit var databaseHelper: DatabaseHelper
    private var adapter: AssetHistoryAdapter? = null
    private var headerViews: HeaderViews? = null
    private var headerSummary: HeaderSummary? = null
    private var headerArchived = false
    private var headerActionsVisible = true
    private val loadedRecords = mutableListOf<AssetHistoryEntry>()
    private var nextCursor: DatabaseHelper.AssetHistoryCursor? = null
    private var loadingPage = false
    private var loadedPageCount = 0
    private var pendingScrollAnchor: AssetHistoryScrollAnchor? = null
    private var archivedDeleteDialog: AlertDialog? = null
    private var historyPageLimitOverride: Int? = null
    private val historyPageLimit: Int
        get() = historyPageLimitOverride ?: DatabaseHelper.MAX_RECORD_QUERY_LIMIT

    internal val loadedPageCountForTest: Int get() = loadedPageCount

    internal fun setHistoryPageLimitForTest(limit: Int) {
        require(limit in 1..DatabaseHelper.MAX_RECORD_QUERY_LIMIT)
        historyPageLimitOverride = limit
    }

    internal fun loadNextPageForTest(): Boolean {
        if (nextCursor == null) return false
        loadNextPage()
        return true
    }

    internal fun historyFilterLedgerNamesForTest(): List<String> =
        listOf(getString(R.string.asset_history_filter_all)) + currentHistoryLedgers().map { it.name }

    internal fun selectHistoryLedgerForTest(ledgerId: Long?) {
        selectedHistoryLedgerId = ledgerId
        historyLedgerNames = currentHistoryLedgers().associate { it.id to it.name }
        updateHistoryLedgerFilterLabel()
        loadRecords(restoreState = false)
    }

    private var assetName: String = ""
    private var assetAmount: Double = 0.0
    private var assetType: Int = 0
    private var assetCategoryLabel: String = ""
    private var assetId: Long = 0L
    private var selectedHistoryLedgerId: Long? = null
    private var historyLedgerNames: Map<Long, String> = emptyMap()

    companion object {
        private const val STATE_HISTORY_LEDGER_ID = "asset_history_ledger_id"

        fun newInstance(assetName: String, assetAmount: Double, assetType: Int, assetId: Long = 0L, assetCategoryLabel: String = ""): AssetRecordsFragment {
            val fragment = AssetRecordsFragment()
            val args = Bundle()
            args.putString("asset_name", assetName)
            args.putDouble("asset_amount", assetAmount)
            args.putInt("asset_type", assetType)
            args.putLong("asset_id", assetId)
            args.putString("asset_category_label", assetCategoryLabel)
            fragment.arguments = args
            return fragment
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getLong(STATE_HISTORY_LEDGER_ID, 0L)
            ?.takeIf { it > 0L }
            ?.let { selectedHistoryLedgerId = it }
        arguments?.let {
            assetName = it.getString("asset_name", "")
            assetAmount = it.getDouble("asset_amount", 0.0)
            assetType = it.getInt("asset_type", 0)
            assetId = it.getLong("asset_id", 0L)
            assetCategoryLabel = it.getString("asset_category_label", "")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(STATE_HISTORY_LEDGER_ID, selectedHistoryLedgerId ?: 0L)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_asset_records, container, false)

        textTitle = view.findViewById(R.id.text_title)
        recyclerRecords = view.findViewById(R.id.recycler_records)
        databaseHelper = DatabaseHelper(requireContext())

        view.findViewById<ImageButton>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        view.findViewById<ImageButton>(R.id.btn_edit_asset).setOnClickListener {
            if (assetId != 0L) {
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, AddAssetFragment.newEditInstance(assetId))
                    .addToBackStack(null)
                    .commit()
            }
        }
        view.findViewById<ImageButton>(R.id.btn_more_asset).setOnClickListener { anchor ->
            showAssetMoreMenu(anchor)
        }
        view.findViewById<View>(R.id.btn_unarchive_asset).apply {
            TooltipCompat.setTooltipText(this, contentDescription)
            setOnClickListener {
                ArchivedAssetActions.restore(requireContext(), databaseHelper, assetId) {
                    parentFragmentManager.popBackStack()
                }
            }
        }
        view.findViewById<View>(R.id.btn_delete_archived_asset).apply {
            TooltipCompat.setTooltipText(this, contentDescription)
            setOnClickListener {
                archivedDeleteDialog = AssetDeletionImpactDialog.show(
                    requireContext(), databaseHelper, assetId, assetName
                ) { parentFragmentManager.popBackStack() }
            }
        }

        textTitle.text = getString(R.string.asset_records_title)

        recyclerRecords.layoutManager = LinearLayoutManager(requireContext())
        adapter = createHistoryAdapter().also { recyclerRecords.adapter = it }
        recyclerRecords.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val manager = recyclerView.layoutManager as LinearLayoutManager
                if (dy > 0 && manager.findLastVisibleItemPosition() >= (adapter?.itemCount ?: 0) - 5) {
                    loadNextPage()
                }
            }
        })
        val baseBottomPadding = recyclerRecords.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(recyclerRecords) { target, insets ->
            val bottom = baseBottomPadding +
                insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            if (target.paddingBottom != bottom) {
                target.setPadding(target.paddingLeft, target.paddingTop, target.paddingRight, bottom)
            }
            insets
        }

        return view
    }

    private fun createHistoryAdapter(): AssetHistoryAdapter = AssetHistoryAdapter(
        object : DateGroupAdapter.OnRecordActionListener {
            override fun onOpenDetails(record: Record) {
                captureScrollAnchor()
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, RecordDetailFragment.newInstance(record.id))
                    .addToBackStack(null)
                    .commit()
            }

            override fun onEdit(record: Record) {
                captureScrollAnchor()
                val editFragment = EditRecordFragment.newInstance(record.id)
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, editFragment)
                    .addToBackStack(null)
                    .commit()
            }

            override fun onDelete(record: Record) {
                captureScrollAnchor()
                val result = databaseHelper.deleteRecordSafely(record.id)
                if (result.isSuccessfulDeletion) {
                    loadRecords()
                } else {
                    Toast.makeText(
                        requireContext(),
                        requireContext().recordDeletionFailureMessage(result),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            override fun onMultiSelectChanged(selectedCount: Int) {}

            override fun onDeleteSelected(records: List<Record>) {}

            override fun onEnterMultiSelectMode(record: Record) {}

            override fun onToggleMultiSelect(record: Record) {}
        },
        object : AssetHistoryAdapter.HeaderProvider {
            override fun onCreateHeaderViewHolder(parent: ViewGroup): RecyclerView.ViewHolder =
                object : RecyclerView.ViewHolder(
                    LayoutInflater.from(parent.context)
                        .inflate(R.layout.item_asset_records_header, parent, false)
                ) {}

            override fun onBindHeaderViewHolder(holder: RecyclerView.ViewHolder) {
                bindHeaderView(holder.itemView)
            }

            override fun onHeaderViewAttached(holder: RecyclerView.ViewHolder) {
                attachHeaderView(holder.itemView)
            }

            override fun onHeaderViewDetached(holder: RecyclerView.ViewHolder) {
                detachHeaderView(holder.itemView)
            }
        }
    )

    private fun bindHeaderView(root: View) {
        val header = HeaderViews(root)
        headerViews = header
        wireHeaderListeners(header)
        renderHeader(header)
    }

    private fun attachHeaderView(root: View) {
        if (headerViews?.root === root) return
        val header = HeaderViews(root)
        headerViews = header
        wireHeaderListeners(header)
        renderHeader(header)
    }

    private fun detachHeaderView(root: View) {
        if (headerViews?.root === root) headerViews = null
    }

    private fun wireHeaderListeners(header: HeaderViews) {
        header.filterButton.setOnClickListener { showHistoryLedgerFilter() }
        header.actionTransfer.setOnClickListener { openTransfer() }
        header.actionRecord.setOnClickListener { openRecord() }
    }

    private fun renderHeader(header: HeaderViews) {
        applyHeaderVisibility(header)
        renderAssetSummary()
        updateHistoryLedgerFilterLabel()
        renderHeaderHistoryState()
    }

    private fun applyHeaderVisibility(header: HeaderViews) {
        header.archivedStatus.visibility = if (headerArchived) View.VISIBLE else View.GONE
        header.recordActions.visibility = if (headerActionsVisible) View.VISIBLE else View.GONE
        header.recordDivider.visibility = if (headerActionsVisible) View.VISIBLE else View.GONE
    }

    private fun openRecord() {
        val ledgerId = databaseHelper.getCurrentLedger()?.id
        val asset = databaseHelper.getAllAssets().firstOrNull { it.id == assetId && assetId > 0L }
        if (ledgerId == null || asset == null) return
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container,
                AddRecordFragment.newAssetRecordInstance(asset.id, ledgerId, databaseHelper.getCurrentDate()))
            .addToBackStack(null)
            .commit()
    }

    private fun openTransfer() {
        val ledgerId = databaseHelper.getCurrentLedger()?.id
        // Availability follows the current ledger's shared asset pool, not ownership.
        val source = databaseHelper.getAllAssets().firstOrNull { it.id == assetId && assetId > 0L }
        if (ledgerId == null || source == null) {
            Toast.makeText(requireContext(), R.string.error_transfer_source_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        parentFragmentManager.beginTransaction()
            .replace(
                R.id.fragment_container,
                AddRecordFragment.newTransferInstance(source.id, ledgerId, databaseHelper.getCurrentDate())
            )
            .addToBackStack(null)
            .commit()
    }

    private fun showHistoryLedgerFilter() {
        if (assetId <= 0L) return
        val ledgers = currentHistoryLedgers()
        if (selectedHistoryLedgerId != null && ledgers.none { it.id == selectedHistoryLedgerId }) {
            selectedHistoryLedgerId = null
            historyLedgerNames = ledgers.associate { it.id to it.name }
            updateHistoryLedgerFilterLabel()
            loadRecords(restoreState = false)
        }
        val allLabel = getString(R.string.asset_history_filter_all)
        val selectedIndex = selectedHistoryLedgerId
            ?.let { id -> ledgers.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.plus(1) }
            ?: 0
        val options = buildList {
            add(AssetHistoryFilterAdapter.Option(
                label = allLabel,
                iconRes = R.drawable.tabler_books,
                selected = selectedIndex == 0
            ))
            ledgers.forEachIndexed { index, ledger ->
                add(AssetHistoryFilterAdapter.Option(
                    label = ledger.name,
                    iconRes = R.drawable.tabler_books,
                    selected = selectedIndex == index + 1
                ))
            }
        }
        val content = layoutInflater.inflate(R.layout.sheet_asset_history_filter, null, false)
        val heading = content.findViewById<TextView>(R.id.text_asset_history_filter_heading)
        heading.setText(R.string.asset_history_filter_title)
        ViewCompat.setAccessibilityPaneTitle(content, heading.text)
        val optionsView = content.findViewById<RecyclerView>(R.id.recycler_asset_history_filter_options)
        optionsView.layoutManager = LinearLayoutManager(requireContext())
        optionsView.itemAnimator = null
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(requireContext())
        val filterAdapter = AssetHistoryFilterAdapter { index ->
            selectedHistoryLedgerId = ledgers.getOrNull(index - 1)?.id
            updateHistoryLedgerFilterLabel()
            dialog.dismiss()
            loadRecords(restoreState = false)
        }
        optionsView.adapter = filterAdapter
        filterAdapter.submit(options)
        content.findViewById<View>(R.id.button_close_asset_history_filter)
            .setOnClickListener { dialog.dismiss() }
        val baseBottomPadding = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight,
                baseBottomPadding + insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
        dialog.setContentView(content)
        dialog.setOnShowListener { CategorySheetUi.configure(dialog, content) }
        dialog.show()
    }

    private fun currentHistoryLedgers() = databaseHelper.getLedgers()

    private fun updateHistoryLedgerFilterLabel() {
        val label = when {
            selectedHistoryLedgerId == null -> getString(R.string.asset_history_filter_all)
            else -> historyLedgerNames[selectedHistoryLedgerId]
                ?: getString(R.string.asset_history_filter_all).also { selectedHistoryLedgerId = null }
        }
        val header = headerViews ?: return
        header.filterLabel.text = label
        header.filterButton.contentDescription =
            "${getString(R.string.asset_history_filter_title)}: $label"
    }

    private fun refreshAssetSummary(root: View): Boolean {
        val asset = databaseHelper.getAllAssets().firstOrNull { it.id == assetId }
            ?: databaseHelper.getArchivedAssets().firstOrNull { it.id == assetId }
        if (assetId != 0L && asset == null) return false
        if (asset != null) {
            assetName = asset.name
            assetAmount = asset.amount
            assetType = asset.type
            assetCategoryLabel = asset.categoryLabel
        }
        val archived = asset?.isArchived == true
        val canManage = assetId == 0L || databaseHelper.canManageAsset(assetId)
        fun show(id: Int, visible: Boolean) {
            root.findViewById<View>(id)?.visibility = if (visible) View.VISIBLE else View.GONE
        }
        headerArchived = archived
        headerActionsVisible = !archived
        headerSummary = buildHeaderSummary(asset)
        headerViews?.let(::applyHeaderVisibility)
        show(R.id.btn_edit_asset, canManage && !archived)
        show(R.id.btn_more_asset, canManage && !archived)
        show(R.id.btn_unarchive_asset, canManage && archived)
        show(R.id.btn_delete_archived_asset, canManage && archived)
        renderAssetSummary()
        return true
    }

    private fun buildHeaderSummary(asset: Asset?): HeaderSummary {
        val fallbackTypeText = when (assetType) {
            0 -> getString(R.string.asset_type_cash)
            1 -> getString(R.string.asset_type_bank)
            2 -> getString(R.string.asset_type_alipay)
            3 -> getString(R.string.asset_type_wechat)
            else -> getString(R.string.ledger_chart_other)
        }
        val typeText = assetCategoryLabel.ifBlank { fallbackTypeText }
        val iconRes = asset?.let { item ->
            BankIconCatalog.forCard(item.categoryLabel, item.categoryIconName, item.type)?.iconRes
                ?: AssetTypeIconCatalog.resourceForLabel(item.categoryLabel)
        } ?: when (assetType) {
            0 -> R.drawable.tabler_cash
            1 -> R.drawable.tabler_building_bank
            2 -> R.drawable.tabler_brand_alipay
            3 -> R.drawable.tabler_brand_wechat
            else -> R.drawable.tabler_wallet
        }
        return HeaderSummary(
            name = assetName,
            typeText = typeText,
            includeInTotal = asset?.includeInTotal != false,
            iconRes = iconRes
        )
    }

    private fun balancesVisible() = requireContext().getSharedPreferences("asset_page_preferences", 0)
        .getBoolean("asset_amounts_visible", true)

    private fun renderAssetSummary() {
        val header = headerViews ?: return
        val summary = headerSummary ?: return
        header.balance.text = if (balancesVisible()) "¥${Money.formatYuan(assetAmount)}" else "***"
        header.totalInclusion.text = getString(
            if (summary.includeInTotal) R.string.asset_page_included_in_total
            else R.string.asset_page_excluded_from_total
        )
        header.assetInfo.text = summary.name
        header.assetType.text = summary.typeText
        AssetTypeIconCatalog.bindIcon(
            header.assetIcon, summary.iconRes, 28, requireContext().getColor(R.color.primary)
        )
    }

    private fun showAssetMoreMenu(anchor: View) {
        if (assetId == 0L) return
        val popup = android.widget.PopupMenu(requireContext(), anchor)
        popup.menuInflater.inflate(R.menu.menu_asset_records, popup.menu)
        val isPinned = databaseHelper.getAllAssets().firstOrNull { it.id == assetId }?.isPinned == true
        popup.menu.findItem(R.id.action_pin_asset).title = getString(
            if (isPinned) R.string.menu_asset_unpin else R.string.menu_asset_pin
        )
        val adjustBalanceItemId = android.view.Menu.FIRST + 40
        popup.menu.add(0, adjustBalanceItemId, 1, getString(R.string.menu_asset_balance_adjust))
        popup.setOnMenuItemClickListener { item ->
            if (item.itemId == adjustBalanceItemId) {
                AssetBalanceAdjustmentDialog.show(
                    requireContext(), databaseHelper, assetId, assetAmount
                ) { updatedBalance ->
                    assetAmount = updatedBalance
                    captureScrollAnchor()
                    renderAssetSummary()
                    loadRecords()
                }
                return@setOnMenuItemClickListener true
            }
            when (item.itemId) {
                R.id.action_pin_asset -> {
                    databaseHelper.setAssetPinned(assetId, !isPinned)
                    Toast.makeText(
                        requireContext(),
                        if (isPinned) R.string.toast_asset_unpinned else R.string.toast_asset_pinned,
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
                R.id.action_archive_asset -> {
                    showArchiveAssetDialog()
                    true
                }
                R.id.action_delete_asset -> {
                    showDeleteAssetDialog()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showArchiveAssetDialog() {
        if (assetId == 0L) return
        AppDialogs.alertBuilder(requireContext())
            .setTitle(R.string.asset_dialog_archive_title)
            .setMessage(getString(R.string.asset_dialog_archive_message, assetName))
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.asset_dialog_archive_confirm) { _, _ ->
                databaseHelper.archiveAsset(assetId)
                Toast.makeText(requireContext(), R.string.toast_asset_archived, Toast.LENGTH_SHORT).show()
                parentFragmentManager.popBackStack()
            }
            .show()
    }

    private fun showDeleteAssetDialog() {
        if (assetId == 0L) return
        AssetDeletionImpactDialog.show(requireContext(), databaseHelper, assetId, assetName) {
            parentFragmentManager.popBackStack()
        }
    }

    override fun onResume() {
        super.onResume()
        hideBottomNav()
        if (!refreshAssetSummary(requireView())) {
            Toast.makeText(requireContext(), R.string.error_asset_details_unavailable, Toast.LENGTH_SHORT).show()
            parentFragmentManager.popBackStack()
            return
        }
        historyLedgerNames = if (assetId > 0L) {
            currentHistoryLedgers().associate { it.id to it.name }
        } else emptyMap()
        val selectedLedgerId = selectedHistoryLedgerId
        if (selectedLedgerId != null && selectedLedgerId !in historyLedgerNames) {
            selectedHistoryLedgerId = null
        }
        updateHistoryLedgerFilterLabel()
        loadRecords()
    }

    override fun onPause() {
        captureScrollAnchor()
        super.onPause()
        showBottomNav()
    }

    override fun onDestroyView() {
        archivedDeleteDialog?.dismiss()
        archivedDeleteDialog = null
        headerViews = null
        adapter = null
        recyclerRecords.adapter = null
        super.onDestroyView()
    }

    private fun loadRecords(restoreState: Boolean = true) {
        val pagesToLoad = AssetHistoryRefresh.pageCountToRestore(if (restoreState) loadedPageCount else 0)
        val anchor = if (restoreState) pendingScrollAnchor else null
        loadedRecords.clear()
        nextCursor = null
        loadedPageCount = 0
        loadingPage = false
        val batch = databaseHelper.getAssetHistoryPages(
            assetId.takeIf { it != 0L },
            assetName,
            pagesToLoad,
            limit = historyPageLimit,
            ledgerId = selectedHistoryLedgerId
        )
        loadedPageCount = batch.pagesLoaded
        nextCursor = batch.nextCursor
        addEntries(batch.entries)
        val deduped = AssetHistoryRefresh.dedupeEntries(loadedRecords)
        if (deduped.size != loadedRecords.size) {
            loadedRecords.clear()
            loadedRecords.addAll(deduped)
        }
        renderLoadedRecords()
        if (restoreState) restoreScrollPosition(anchor) else recyclerRecords.scrollToPosition(0)
        if (restoreState) pendingScrollAnchor = null
    }

    private fun loadNextPage() {
        val cursor = nextCursor ?: return
        if (loadingPage) return
        loadingPage = true
        val page = try {
            databaseHelper.getAssetHistoryPage(
                assetId.takeIf { it != 0L },
                assetName,
                cursor,
                limit = historyPageLimit,
                ledgerId = selectedHistoryLedgerId
            )
        } finally {
            loadingPage = false
        }
        loadedPageCount++
        nextCursor = page.nextCursor
        addEntries(page.entries)
        renderLoadedRecords()
    }

    private fun addEntries(entries: List<AssetHistoryEntry>) {
        val bills = entries.filterIsInstance<AssetHistoryEntry.Bill>().map { it.record }
        val ledgerNames = databaseHelper.getLedgerNamesByIds(
            bills.mapNotNull { it.ledgerId }.toSet()
        )
        bills.forEach { record ->
            record.ledgerName = record.ledgerId?.let { ledgerNames[it] }
                ?: getString(R.string.asset_records_unknown_ledger)
        }
        val existingKeys = loadedRecords.mapTo(HashSet()) { AssetHistoryRefresh.entryKey(it) }
        entries.forEach { entry ->
            if (existingKeys.add(AssetHistoryRefresh.entryKey(entry))) {
                loadedRecords.add(entry)
            }
        }
    }

    private fun renderHeaderHistoryState() {
        val header = headerViews ?: return
        if (loadedRecords.isEmpty()) {
            header.empty.visibility = View.VISIBLE
            header.empty.text = if (selectedHistoryLedgerId != null) {
                getString(R.string.asset_history_filter_empty)
            } else {
                getString(R.string.asset_records_empty)
            }
        } else {
            header.empty.visibility = View.GONE
            header.empty.text = getString(R.string.asset_records_empty)
        }
    }

    private fun renderLoadedRecords() {
        renderHeaderHistoryState()
        val currentAdapter = adapter ?: createHistoryAdapter().also {
            adapter = it
            recyclerRecords.adapter = it
        }
        if (loadedRecords.isEmpty()) {
            currentAdapter.submit(emptyList(), emptyMap(), emptyMap(), emptyMap())
            if (recyclerRecords.adapter !== currentAdapter) {
                recyclerRecords.adapter = currentAdapter
            }
            return
        }
        val categories = databaseHelper.getAllCategories()
        val categoryPaths = com.example.cardtally.util.RecordCategoryDisplay.paths(categories)
        val categoryIconsById = categories
            .filter { !it.icon.isNullOrEmpty() }
            .associate { it.id to it.icon.orEmpty() }
        val assetNames = RecordAssetDisplay.names(databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets())
        currentAdapter.submit(
            loadedRecords.toList(),
            categoryIconsById,
            categoryPaths,
            assetNames,
            currentAssetId = assetId.takeIf { it > 0L },
            balancesVisible = balancesVisible()
        )
        if (recyclerRecords.adapter !== currentAdapter) {
            recyclerRecords.adapter = currentAdapter
        }
    }

    private fun captureScrollAnchor() {
        if (view == null) return
        val currentAdapter = adapter ?: return
        if (!::recyclerRecords.isInitialized) return
        val manager = recyclerRecords.layoutManager as? LinearLayoutManager ?: return
        val anchor = AssetHistoryRefresh.captureScrollAnchor(
            firstVisiblePosition = manager.findFirstVisibleItemPosition(),
            rowEntryKeys = currentAdapter.rowEntryKeys(),
            rowTopAt = { position -> manager.findViewByPosition(position)?.top },
            paddingTop = recyclerRecords.paddingTop
        )
        if (anchor != null) pendingScrollAnchor = anchor
    }

    private fun restoreScrollPosition(anchor: AssetHistoryScrollAnchor?) {
        if (!::recyclerRecords.isInitialized) return
        if (loadedRecords.isEmpty()) {
            recyclerRecords.scrollToPosition(0)
            return
        }
        if (anchor == null) return
        val currentAdapter = adapter ?: return
        val manager = recyclerRecords.layoutManager as? LinearLayoutManager ?: return
        val target = AssetHistoryRefresh.restorePosition(
            currentAdapter.rowEntryKeys(),
            currentAdapter.itemCount,
            anchor
        ) ?: return
        manager.scrollToPositionWithOffset(target.first, target.second)
    }

    private fun hideBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.GONE
    }

    private fun showBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.VISIBLE
    }

    private data class HeaderSummary(
        val name: String,
        val typeText: String,
        val includeInTotal: Boolean,
        val iconRes: Int
    )

    private class HeaderViews(root: View) {
        val root: View = root
        val assetIcon: ImageView = root.findViewById(R.id.image_asset_detail_icon)
        val assetInfo: TextView = root.findViewById(R.id.text_asset_info)
        val assetType: TextView = root.findViewById(R.id.text_asset_type)
        val archivedStatus: View = root.findViewById(R.id.text_asset_archived_status)
        val totalInclusion: TextView = root.findViewById(R.id.text_asset_total_inclusion)
        val balance: TextView = root.findViewById(R.id.text_asset_balance)
        val recordActions: View = root.findViewById(R.id.asset_record_actions)
        val recordDivider: View = root.findViewById(R.id.view_asset_record_divider)
        val actionTransfer: View = root.findViewById(R.id.action_transfer)
        val actionRecord: View = root.findViewById(R.id.action_record)
        val filterButton: View = root.findViewById(R.id.button_asset_history_ledger_filter)
        val filterLabel: TextView = root.findViewById(R.id.text_asset_history_ledger_filter)
        val empty: TextView = root.findViewById(R.id.text_empty)
    }
}
