package com.example.cardtally

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ImageButton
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
import com.google.android.material.bottomnavigation.BottomNavigationView

class AssetRecordsFragment : Fragment() {
    private lateinit var textTitle: TextView
    private lateinit var textAssetInfo: TextView
    private lateinit var textAssetBalance: TextView
    private lateinit var textEmpty: TextView
    private lateinit var recyclerRecords: RecyclerView
    private lateinit var databaseHelper: DatabaseHelper
    private var adapter: AssetHistoryAdapter? = null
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

    private var assetName: String = ""
    private var assetAmount: Double = 0.0
    private var assetType: Int = 0
    private var assetCategoryLabel: String = ""
    private var assetId: Long = 0L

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
        textAssetBalance = view.findViewById(R.id.text_asset_balance)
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
                archivedDeleteDialog = ArchivedAssetActions.confirmDelete(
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
        textAssetBalance.text = "¥${Money.formatYuan(assetAmount)}"
        val fallbackTypeText = when (assetType) {
            0 -> getString(R.string.asset_type_cash)
            1 -> getString(R.string.asset_type_bank)
            2 -> getString(R.string.asset_type_alipay)
            3 -> getString(R.string.asset_type_wechat)
            else -> getString(R.string.ledger_chart_other)
        }
        val typeText = assetCategoryLabel.ifBlank { fallbackTypeText }
        textAssetInfo.text = String.format("%s · %s", typeText, assetName)
    }

    private fun showAssetMoreMenu(anchor: View) {
        if (assetId == 0L) return
        val popup = android.widget.PopupMenu(requireContext(), anchor)
        popup.menuInflater.inflate(R.menu.menu_asset_records, popup.menu)
        val isPinned = databaseHelper.getAllAssets().firstOrNull { it.id == assetId }?.isPinned == true
        popup.menu.findItem(R.id.action_pin_asset).title = getString(
            if (isPinned) R.string.menu_asset_unpin else R.string.menu_asset_pin
        )
        popup.setOnMenuItemClickListener { item ->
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
        AlertDialog.Builder(requireContext())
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
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.asset_dialog_delete_title)
            .setMessage(getString(R.string.asset_dialog_delete_message, assetName))
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.asset_dialog_delete_confirm) { _, _ ->
                try {
                    if (databaseHelper.deleteAsset(assetId)) {
                        Toast.makeText(requireContext(), R.string.toast_asset_deleted, Toast.LENGTH_SHORT).show()
                        parentFragmentManager.popBackStack()
                    } else {
                        Toast.makeText(requireContext(), R.string.toast_asset_delete_failed, Toast.LENGTH_SHORT).show()
                    }
                } catch (error: DatabaseHelper.AssetOperationException) {
                    Toast.makeText(requireContext(), R.string.error_asset_in_use_by_records, Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        hideBottomNav()
        if (!refreshAssetSummary(requireView())) {
            Toast.makeText(requireContext(), R.string.error_asset_details_unavailable, Toast.LENGTH_SHORT).show()
            parentFragmentManager.popBackStack()
            return
        }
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
        loadingPage = false
        val batch = databaseHelper.getAssetHistoryPages(
            assetId.takeIf { it != 0L },
            assetName,
            pagesToLoad,
            limit = historyPageLimit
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
        restoreScrollPosition(anchor)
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
                limit = historyPageLimit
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

    private fun renderLoadedRecords() {
        if (loadedRecords.isEmpty()) {
            textEmpty.visibility = View.VISIBLE
            recyclerRecords.visibility = View.GONE
            adapter = null
            recyclerRecords.adapter = null
        } else {
            textEmpty.visibility = View.GONE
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
