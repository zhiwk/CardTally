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
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.adapter.DateGroupAdapter
import com.example.cardtally.adapter.AssetHistoryAdapter
import com.example.cardtally.database.DatabaseHelper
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
import com.google.android.material.bottomnavigation.BottomNavigationView

class AssetRecordsFragment : Fragment() {
    private lateinit var textTitle: TextView
    private lateinit var textAssetInfo: TextView
    private lateinit var textAssetType: TextView
    private lateinit var imageAssetDetailIcon: ImageView
    private lateinit var textAssetBalance: TextView
    private lateinit var textAssetTotalInclusion: TextView
    private lateinit var textAssetAvailability: TextView
    private lateinit var toggleDetailAmountVisibility: ImageButton
    private lateinit var textHistoryLedgerFilter: TextView
    private lateinit var buttonScanUnboundHistory: TextView
    private lateinit var textEmpty: TextView
    private lateinit var recyclerRecords: RecyclerView
    private lateinit var databaseHelper: DatabaseHelper
    private var adapter: AssetHistoryAdapter? = null
    private val loadedRecords = mutableListOf<AssetHistoryEntry>()
    private var nextCursor: DatabaseHelper.AssetHistoryCursor? = null
    private var nextUnboundRecordCursor: DatabaseHelper.RecordListCursor? = null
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
        if (showUnboundHistoryOnly && nextUnboundRecordCursor == null) return false
        if (!showUnboundHistoryOnly && nextCursor == null) return false
        loadNextPage()
        return true
    }

    private var assetName: String = ""
    private var assetAmount: Double = 0.0
    private var assetType: Int = 0
    private var assetCategoryLabel: String = ""
    private var assetId: Long = 0L
    private var selectedHistoryLedgerId: Long? = null
    private var showUnboundHistoryOnly = false
    private var historyLedgerNames: Map<Long, String> = emptyMap()

    companion object {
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
        arguments?.let {
            assetName = it.getString("asset_name", "")
            assetAmount = it.getDouble("asset_amount", 0.0)
            assetType = it.getInt("asset_type", 0)
            assetId = it.getLong("asset_id", 0L)
            assetCategoryLabel = it.getString("asset_category_label", "")
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_asset_records, container, false)

        textTitle = view.findViewById(R.id.text_title)
        textAssetInfo = view.findViewById(R.id.text_asset_info)
        textAssetType = view.findViewById(R.id.text_asset_type)
        imageAssetDetailIcon = view.findViewById(R.id.image_asset_detail_icon)
        textAssetBalance = view.findViewById(R.id.text_asset_balance)
        textAssetTotalInclusion = view.findViewById(R.id.text_asset_total_inclusion)
        textAssetAvailability = view.findViewById(R.id.text_asset_availability)
        toggleDetailAmountVisibility = view.findViewById(R.id.btn_toggle_detail_amount_visibility)
        textHistoryLedgerFilter = view.findViewById(R.id.text_asset_history_ledger_filter)
        buttonScanUnboundHistory = view.findViewById(R.id.btn_asset_history_scan_next)
        textEmpty = view.findViewById(R.id.text_empty)
        recyclerRecords = view.findViewById(R.id.recycler_records)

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
        view.findViewById<View>(R.id.action_transfer).setOnClickListener {
            openTransfer()
        }
        view.findViewById<View>(R.id.action_record).setOnClickListener {
            openRecord()
        }
        toggleDetailAmountVisibility.setOnClickListener {
            val prefs = requireContext().getSharedPreferences("asset_page_preferences", 0)
            val visible = !prefs.getBoolean("asset_amounts_visible", true)
            prefs.edit().putBoolean("asset_amounts_visible", visible).apply()
            renderAssetSummary()
        }
        textHistoryLedgerFilter.setOnClickListener { showHistoryLedgerFilter() }
        textAssetAvailability.setOnClickListener {
            val asset = (databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets())
                .firstOrNull { it.id == assetId } ?: return@setOnClickListener
            AssetAvailabilityDialog.showReadOnlyAssetScope(requireContext(), databaseHelper, asset)
        }
        textAssetAvailability.isClickable = true
        textAssetAvailability.isFocusable = true
        buttonScanUnboundHistory.setOnClickListener { loadNextUnboundHistoryPage() }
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
        databaseHelper = DatabaseHelper(requireContext())

        textTitle.text = getString(R.string.asset_records_title)

        recyclerRecords.layoutManager = LinearLayoutManager(requireContext())
        recyclerRecords.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val manager = recyclerView.layoutManager as LinearLayoutManager
                if (dy > 0 && manager.findLastVisibleItemPosition() >= (adapter?.itemCount ?: 0) - 5) {
                    loadNextPage()
                }
            }
        })

        return view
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
        val ledgers = databaseHelper.getAssetHistoryLedgers(assetId)
        val labels = listOf(getString(R.string.asset_history_filter_all)) +
            ledgers.map { it.name } + getString(R.string.asset_history_filter_unknown)
        val selectedIndex = when {
            showUnboundHistoryOnly -> labels.lastIndex
            selectedHistoryLedgerId != null ->
                ledgers.indexOfFirst { it.id == selectedHistoryLedgerId }.takeIf { it >= 0 }?.plus(1) ?: 0
            else -> 0
        }
        val content = layoutInflater.inflate(R.layout.sheet_asset_history_filter, null, false)
        content.findViewById<TextView>(R.id.text_asset_history_filter_heading)
            .setText(R.string.asset_history_filter_title)
        val options = content.findViewById<android.widget.LinearLayout>(R.id.container_asset_history_filter_options)
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(requireContext())
        labels.forEachIndexed { index, label ->
            val row = layoutInflater.inflate(R.layout.item_asset_history_filter_option, options, false)
            row.findViewById<TextView>(R.id.text_asset_history_filter_option).text = label
            row.findViewById<View>(R.id.image_asset_history_filter_check).visibility =
                if (index == selectedIndex) View.VISIBLE else View.INVISIBLE
            if (index == labels.lastIndex) {
                row.findViewById<View>(R.id.image_asset_history_filter_unlinked).visibility = View.VISIBLE
                row.findViewById<View>(R.id.image_asset_history_filter_ledger).visibility = View.GONE
            } else if (index > 0) {
                row.findViewById<View>(R.id.image_asset_history_filter_ledger).visibility = View.VISIBLE
            }
            row.setOnClickListener {
                selectedHistoryLedgerId = ledgers.getOrNull(index - 1)?.id
                showUnboundHistoryOnly = index == labels.lastIndex
                updateHistoryLedgerFilterLabel()
                dialog.dismiss()
                loadRecords(restoreState = false)
            }
            options.addView(row)
        }
        dialog.setContentView(content)
        dialog.show()
    }

    private fun updateHistoryLedgerFilterLabel() {
        val label = when {
            showUnboundHistoryOnly -> getString(R.string.asset_history_filter_unknown)
            selectedHistoryLedgerId == null -> getString(R.string.asset_history_filter_all)
            else -> historyLedgerNames[selectedHistoryLedgerId] ?: getString(R.string.asset_history_filter_unknown)
        }
        textHistoryLedgerFilter.text = label
        val unlinkedIcon = if (showUnboundHistoryOnly) {
            val tintValue = android.util.TypedValue()
            requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurfaceVariant, tintValue, true)
            androidx.core.content.ContextCompat.getDrawable(requireContext(), R.drawable.tabler_unlink)?.mutate()
                ?.also {
                    androidx.core.graphics.drawable.DrawableCompat.setTint(
                        it, tintValue.data
                    )
                }
        } else null
        textHistoryLedgerFilter.setCompoundDrawablesRelativeWithIntrinsicBounds(
            unlinkedIcon, null, null, null
        )
        textHistoryLedgerFilter.compoundDrawablePadding = if (unlinkedIcon != null) 6 else 0
        textHistoryLedgerFilter.contentDescription =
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
            root.findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
        }
        show(R.id.text_asset_archived_status, archived)
        show(R.id.asset_record_actions, !archived)
        show(R.id.btn_edit_asset, canManage && !archived)
        show(R.id.btn_more_asset, canManage && !archived)
        show(R.id.btn_unarchive_asset, canManage && archived)
        show(R.id.btn_delete_archived_asset, canManage && archived)
        renderAssetSummary()
        return true
    }

    private fun renderAssetSummary() {
        val amountsVisible = requireContext().getSharedPreferences("asset_page_preferences", 0)
            .getBoolean("asset_amounts_visible", true)
        textAssetBalance.text = if (amountsVisible) "¥${Money.formatYuan(assetAmount)}" else "***"
        toggleDetailAmountVisibility.setImageResource(
            if (amountsVisible) R.drawable.tabler_eye else R.drawable.tabler_eye_off
        )
        toggleDetailAmountVisibility.contentDescription = getString(
            if (amountsVisible) R.string.asset_page_hide_amounts else R.string.asset_page_show_amounts
        )
        val asset = (databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets())
            .firstOrNull { it.id == assetId }
        textAssetTotalInclusion.text = getString(
            if (asset?.includeInTotal != false) R.string.asset_page_included_in_total
            else R.string.asset_page_excluded_from_total
        )
        textAssetAvailability.text = asset?.let {
            AssetAvailabilityDialog.assetScopeSummary(requireContext(), databaseHelper, it.id)
        }.orEmpty()
        val fallbackTypeText = when (assetType) {
            0 -> getString(R.string.asset_type_cash)
            1 -> getString(R.string.asset_type_bank)
            2 -> getString(R.string.asset_type_alipay)
            3 -> getString(R.string.asset_type_wechat)
            else -> getString(R.string.ledger_chart_other)
        }
        val typeText = assetCategoryLabel.ifBlank { fallbackTypeText }
        textAssetInfo.text = assetName
        textAssetType.text = typeText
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
        AssetTypeIconCatalog.bindIcon(imageAssetDetailIcon, iconRes, 28, requireContext().getColor(R.color.primary))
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
            databaseHelper.getAssetHistoryLedgers(assetId).associate { it.id to it.name }
        } else emptyMap()
        val selectedLedgerId = selectedHistoryLedgerId
        if (selectedLedgerId != null && selectedLedgerId !in historyLedgerNames) {
            selectedHistoryLedgerId = null
            showUnboundHistoryOnly = true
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
        super.onDestroyView()
    }

    private fun loadRecords(restoreState: Boolean = true) {
        val pagesToLoad = AssetHistoryRefresh.pageCountToRestore(if (restoreState) loadedPageCount else 0)
        val anchor = if (restoreState) pendingScrollAnchor else null
        loadedRecords.clear()
        nextCursor = null
        nextUnboundRecordCursor = null
        loadedPageCount = 0
        loadingPage = false
        if (showUnboundHistoryOnly && assetId > 0L) {
            loadUnboundHistoryPages(if (restoreState) pagesToLoad else 1)
            renderLoadedRecords()
            if (restoreState) restoreScrollPosition(anchor) else recyclerRecords.scrollToPosition(0)
            if (restoreState) pendingScrollAnchor = null
            return
        }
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
        if (showUnboundHistoryOnly && assetId > 0L) {
            loadNextUnboundHistoryPage()
            return
        }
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

    private fun loadUnboundHistoryPages(requestedPages: Int) {
        var remainingPages = requestedPages.coerceAtLeast(1)
        var cursor: DatabaseHelper.RecordListCursor? = null
        while (remainingPages > 0) {
            val page = databaseHelper.getAssetRecordsPage(assetId, assetName, cursor)
            loadedPageCount++
            appendUnboundRecords(page.records)
            cursor = page.nextCursor
            remainingPages--
            if (cursor == null) break
        }
        nextUnboundRecordCursor = cursor
    }

    private fun loadNextUnboundHistoryPage() {
        if (loadingPage || nextUnboundRecordCursor == null) return
        loadingPage = true
        try {
            loadUnboundHistoryPageOnce()
        } finally {
            loadingPage = false
        }
        renderLoadedRecords()
    }

    private fun loadUnboundHistoryPageOnce() {
        val cursor = nextUnboundRecordCursor ?: return
        val page = databaseHelper.getAssetRecordsPage(assetId, assetName, cursor)
        appendUnboundRecords(page.records)
        nextUnboundRecordCursor = page.nextCursor
        loadedPageCount++
    }

    private fun appendUnboundRecords(records: List<Record>) {
        val liveLedgerIds = historyLedgerNames.keys
        addEntries(records.filter { record ->
            val ledgerId = record.ledgerId
            ledgerId == null || ledgerId !in liveLedgerIds
        }.map { AssetHistoryEntry.Bill(it) })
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

    private fun renderLoadedRecords() {
        buttonScanUnboundHistory.visibility = if (
            showUnboundHistoryOnly && nextUnboundRecordCursor != null
        ) View.VISIBLE else View.GONE
        if (loadedRecords.isEmpty()) {
            textEmpty.visibility = View.VISIBLE
            textEmpty.text = if (selectedHistoryLedgerId != null || showUnboundHistoryOnly) {
                getString(R.string.asset_history_filter_empty)
            } else {
                getString(R.string.asset_records_empty)
            }
            recyclerRecords.visibility = View.GONE
            adapter = null
            recyclerRecords.adapter = null
        } else {
            textEmpty.visibility = View.GONE
            textEmpty.text = getString(R.string.asset_records_empty)
            recyclerRecords.visibility = View.VISIBLE

            val categories = databaseHelper.getAllCategories()
            val categoryPaths = com.example.cardtally.util.RecordCategoryDisplay.paths(categories)
            val categoryIconsById = categories
                .filter { !it.icon.isNullOrEmpty() }
                .associate { it.id to it.icon.orEmpty() }
            val assetNames = RecordAssetDisplay.names(databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets())

            if (adapter == null) {
                adapter = AssetHistoryAdapter(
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
                    }
                )
                recyclerRecords.adapter = adapter
            }
            adapter?.submit(
                loadedRecords.toList(),
                categoryIconsById,
                categoryPaths,
                assetNames,
                currentAssetId = assetId.takeIf { it > 0L }
            )
            if (recyclerRecords.adapter !== adapter) {
                recyclerRecords.adapter = adapter
            }
        }
    }

    private fun captureScrollAnchor() {
        if (view == null) return
        val currentAdapter = adapter ?: return
        if (!::recyclerRecords.isInitialized) return
        val manager = recyclerRecords.layoutManager as? LinearLayoutManager ?: return
        val first = manager.findFirstVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION) return
        val rowCount = currentAdapter.itemCount
        if (rowCount == 0) return
        var entryPosition = first.coerceIn(0, rowCount - 1)
        while (entryPosition < rowCount && currentAdapter.entryKeyAtRow(entryPosition) == null) {
            entryPosition++
        }
        if (entryPosition >= rowCount) entryPosition = first.coerceIn(0, rowCount - 1)
        val viewTop = manager.findViewByPosition(entryPosition)?.top ?: 0
        val offset = viewTop - recyclerRecords.paddingTop
        pendingScrollAnchor = AssetHistoryScrollAnchor(
            entryKey = currentAdapter.entryKeyAtRow(entryPosition),
            fallbackPosition = entryPosition,
            offset = offset
        )
    }

    private fun restoreScrollPosition(anchor: AssetHistoryScrollAnchor?) {
        if (anchor == null) return
        val currentAdapter = adapter ?: return
        if (!::recyclerRecords.isInitialized) return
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
}
