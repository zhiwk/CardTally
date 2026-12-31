package com.example.cardtally

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.adapter.AssetAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.util.Money
import com.example.cardtally.util.IncomeExpenseColorScheme
import com.example.cardtally.util.ThemeColorHelper
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.view.FabScrollView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.snackbar.Snackbar
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class AssetFragment : Fragment() {
    interface AssetSelectionHost {
        fun onAssetSelected(asset: Asset)
        fun onAssetSelectionClosed()
        fun onNoAssetSelected() = Unit
    }

    private lateinit var recyclerAssets: RecyclerView
    private lateinit var recyclerPinnedAssets: RecyclerView
    private lateinit var recyclerCreditAssets: RecyclerView
    private lateinit var recyclerRechargeAssets: RecyclerView
    private lateinit var recyclerInvestmentAssets: RecyclerView
    private lateinit var recyclerReceivableAssets: RecyclerView
    private lateinit var recyclerPayableAssets: RecyclerView
    private lateinit var cardPinnedAssets: View
    private lateinit var cardAllAssets: View
    private lateinit var layoutFundsSection: View
    private lateinit var layoutCreditSection: View
    private lateinit var layoutRechargeSection: View
    private lateinit var layoutInvestmentSection: View
    private lateinit var layoutReceivableSection: View
    private lateinit var layoutPayableSection: View
    private lateinit var textEmpty: TextView
    private lateinit var textTotalAmount: TextView
    private lateinit var textTotalAssets: TextView
    private lateinit var textTotalLiabilities: TextView
    private lateinit var textFundsTotal: TextView
    private lateinit var textCreditTotal: TextView
    private lateinit var textRechargeTotal: TextView
    private lateinit var textInvestmentTotal: TextView
    private lateinit var textReceivableTotal: TextView
    private lateinit var textPayableTotal: TextView
    private lateinit var fabAdd: FloatingActionButton
    private var fabScroll: FabScrollView? = null
    private lateinit var btnArchive: ImageButton
    private lateinit var textLedgerFilter: ImageButton
    private lateinit var btnToggleAssetVisibility: ImageView
    private lateinit var databaseHelper: DatabaseHelper
    private lateinit var contentView: View
    private var adapter: AssetAdapter? = null
    private var pinnedAdapter: AssetAdapter? = null
    private var creditAdapter: AssetAdapter? = null
    private val additionalAdapters = mutableMapOf<Int, AssetAdapter>()
    private var amountsVisible = true
    private var pickerMode = false
    private var excludedAssetId: Long? = null
    private var selectedAssetId: Long? = null
    private var pickerLedgerId: Long? = null
    private var assetReadExecutor: ExecutorService? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var assetLoadGeneration = 0L
    private var ledgerFilterGeneration = 0L
    private var currentSnapshot: AssetPageSnapshot? = null
    private var currentSnapshotScope: AssetSnapshotScope? = null
    private var activeAssetLoadScope: AssetSnapshotScope? = null
    private var assetLoadPending = false
    private var assetDataFresh = false
    private var boundSnapshotToView = false
    private var renderedAmountsVisible: Boolean? = null
    private var savedRecyclerStates: Map<Int, Parcelable>? = null
    private var savedOuterScrollY: Int? = null
    private var pendingOuterScrollRestore = false
    private var scrollRestoreView: View? = null
    private var scrollRestoreListener: View.OnLayoutChangeListener? = null
    private var assetLoadFailureSnackbar: Snackbar? = null

    internal val loadedAssetCountForTest: Int get() = currentSnapshot?.assets?.size ?: 0
    internal val assetLoadPendingForTest: Boolean get() = assetLoadPending
    internal val assetDataFreshForTest: Boolean get() = assetDataFresh
    internal val loadedAssetIdsForTest: Set<Long>
        get() = currentSnapshot?.assets?.mapTo(mutableSetOf()) { it.id }.orEmpty()
    internal fun loadedAssetAmountForTest(assetId: Long): Double? =
        currentSnapshot?.assets?.firstOrNull { it.id == assetId }?.amount

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_asset_v2, container, false)
        contentView = view
        assetReadExecutor = Executors.newSingleThreadExecutor()
        pickerMode = arguments?.getBoolean(ARG_PICKER_MODE, false) == true
        excludedAssetId = arguments?.getLong(ARG_EXCLUDED_ASSET_ID)?.takeIf { it > 0L }
        selectedAssetId = arguments?.getLong(ARG_SELECTED_ASSET_ID)?.takeIf { it > 0L }
        pickerLedgerId = savedInstanceState?.getLong(KEY_ASSET_FILTER_LEDGER_ID)?.takeIf { it > 0L }
            ?: arguments?.getLong(ARG_PICKER_LEDGER_ID)?.takeIf { it > 0L }
        amountsVisible = requireContext().getSharedPreferences(ASSET_PREFERENCES, 0)
            .getBoolean(KEY_AMOUNTS_VISIBLE, savedInstanceState?.getBoolean(KEY_AMOUNTS_VISIBLE) ?: true)

        recyclerAssets = view.findViewById(R.id.recycler_assets)
        recyclerPinnedAssets = view.findViewById(R.id.recycler_pinned_assets)
        recyclerCreditAssets = view.findViewById(R.id.recycler_credit_assets)
        recyclerRechargeAssets = view.findViewById(R.id.recycler_recharge_assets)
        recyclerInvestmentAssets = view.findViewById(R.id.recycler_investment_assets)
        recyclerReceivableAssets = view.findViewById(R.id.recycler_receivable_assets)
        recyclerPayableAssets = view.findViewById(R.id.recycler_payable_assets)
        cardPinnedAssets = view.findViewById(R.id.card_pinned_assets)
        cardAllAssets = view.findViewById(R.id.card_all_assets)
        layoutFundsSection = view.findViewById(R.id.layout_funds_section)
        layoutCreditSection = view.findViewById(R.id.layout_credit_section)
        layoutRechargeSection = view.findViewById(R.id.layout_recharge_section)
        layoutInvestmentSection = view.findViewById(R.id.layout_investment_section)
        layoutReceivableSection = view.findViewById(R.id.layout_receivable_section)
        layoutPayableSection = view.findViewById(R.id.layout_payable_section)
        textEmpty = view.findViewById(R.id.text_empty)
        textTotalAmount = view.findViewById(R.id.text_total_amount)
        textTotalAssets = view.findViewById(R.id.text_total_assets)
        textTotalLiabilities = view.findViewById(R.id.text_total_liabilities)
        textFundsTotal = view.findViewById(R.id.text_funds_total)
        textCreditTotal = view.findViewById(R.id.text_credit_total)
        textRechargeTotal = view.findViewById(R.id.text_recharge_total)
        textInvestmentTotal = view.findViewById(R.id.text_investment_total)
        textReceivableTotal = view.findViewById(R.id.text_receivable_total)
        textPayableTotal = view.findViewById(R.id.text_payable_total)
        fabAdd = view.findViewById(R.id.fab_add)
        btnArchive = view.findViewById(R.id.btn_archive)
        textLedgerFilter = view.findViewById(R.id.text_asset_ledger_filter)
        textLedgerFilter.visibility = if (pickerMode) View.GONE else View.VISIBLE
        textLedgerFilter.setOnClickListener { showLedgerFilter() }
        btnToggleAssetVisibility = view.findViewById(R.id.btn_toggle_asset_visibility)
        updateVisibilityToggle()
        btnToggleAssetVisibility.setOnClickListener {
            amountsVisible = !amountsVisible
            requireContext().getSharedPreferences(ASSET_PREFERENCES, 0)
                .edit().putBoolean(KEY_AMOUNTS_VISIBLE, amountsVisible).apply()
            updateVisibilityToggle()
            setAdapterAmountsVisibility()
            currentSnapshot?.let(::renderTotals)
        }

        databaseHelper = DatabaseHelper(requireContext())

        recyclerAssets.layoutManager = LinearLayoutManager(requireContext())
        recyclerPinnedAssets.layoutManager = LinearLayoutManager(requireContext())
        recyclerCreditAssets.layoutManager = LinearLayoutManager(requireContext())
        recyclerRechargeAssets.layoutManager = LinearLayoutManager(requireContext())
        recyclerInvestmentAssets.layoutManager = LinearLayoutManager(requireContext())
        recyclerReceivableAssets.layoutManager = LinearLayoutManager(requireContext())
        recyclerPayableAssets.layoutManager = LinearLayoutManager(requireContext())
        if (!pickerMode) {
            listOf(
                recyclerPinnedAssets,
                recyclerAssets,
                recyclerCreditAssets,
                recyclerRechargeAssets,
                recyclerInvestmentAssets,
                recyclerReceivableAssets,
                recyclerPayableAssets
            ).forEach(::attachAssetDragSorting)
        }

        if (pickerMode) {
            configurePickerMode(view)
        } else {
            fabScroll = view.findViewById<FabScrollView>(R.id.asset_content_scroll)
                .apply { bindFab(fabAdd) }
            fabAdd.setOnClickListener {
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, AssetTypeSelectFragment())
                    .addToBackStack("asset_type_select")
                    .commit()
            }

            btnArchive.setOnClickListener {
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, ArchivedAssetsFragment())
                    .addToBackStack(null)
                    .commit()
            }
        }

        val scope = snapshotScope()
        val cached = currentSnapshot?.takeIf { currentSnapshotScope == scope }
        if (cached != null) {
            assetDataFresh = false
            applySnapshot(cached, fromCache = true)
            restoreSavedViewPosition(view)
        } else if (currentSnapshotScope != null && currentSnapshotScope != scope) {
            discardCachedScope()
        }

        return view
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_AMOUNTS_VISIBLE, amountsVisible)
        outState.putLong(KEY_ASSET_FILTER_LEDGER_ID, pickerLedgerId ?: 0L)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        fabScroll?.resumeFab()
        amountsVisible = requireContext().getSharedPreferences(ASSET_PREFERENCES, 0)
            .getBoolean(KEY_AMOUNTS_VISIBLE, true)
        updateVisibilityToggle()
        setAdapterAmountsVisibility()
        currentSnapshot?.let(::renderTotals)
        loadAssets()
    }

    override fun onPause() {
        fabScroll?.pauseFab()
        super.onPause()
    }

    override fun onDestroyView() {
        saveViewPosition()
        dismissAssetLoadFailure()
        removeScrollRestoreListener()
        assetLoadGeneration++
        ledgerFilterGeneration++
        assetLoadPending = false
        activeAssetLoadScope = null
        assetDataFresh = false
        boundSnapshotToView = false
        pendingOuterScrollRestore = false
        assetReadExecutor?.shutdownNow()
        assetReadExecutor = null
        fabScroll?.disposeFab()
        fabScroll = null
        recyclerAssets.adapter = null
        recyclerPinnedAssets.adapter = null
        recyclerCreditAssets.adapter = null
        recyclerRechargeAssets.adapter = null
        recyclerInvestmentAssets.adapter = null
        recyclerReceivableAssets.adapter = null
        recyclerPayableAssets.adapter = null
        adapter = null
        pinnedAdapter = null
        creditAdapter = null
        additionalAdapters.clear()
        if (::databaseHelper.isInitialized) databaseHelper.close()
        super.onDestroyView()
    }

    private fun loadAssets() {
        val root = view ?: return
        val executor = assetReadExecutor ?: return
        val scope = snapshotScope()
        if (assetLoadPending && activeAssetLoadScope == scope) return
        if (currentSnapshot != null && currentSnapshotScope != scope) discardCachedScope()
        dismissAssetLoadFailure()
        val generation = ++assetLoadGeneration
        val selectedLedgerId = pickerLedgerId
        val excludedId = excludedAssetId
        val appContext = requireContext().applicationContext
        assetLoadPending = true
        activeAssetLoadScope = scope
        executor.execute {
            val result = runCatching {
                DatabaseHelper(appContext).use { helper ->
                    AssetPageSnapshot.load(helper, selectedLedgerId, excludedId)
                }
            }
            mainHandler.post {
                if (generation != assetLoadGeneration || view !== root || !isAdded) return@post
                assetLoadPending = false
                activeAssetLoadScope = null
                val snapshot = result.getOrNull()
                if (snapshot == null) {
                    assetDataFresh = false
                    showAssetLoadFailure(root, scope)
                } else {
                    dismissAssetLoadFailure()
                    applySnapshot(snapshot)
                }
            }
        }
    }

    private fun showAssetLoadFailure(root: View, scope: AssetSnapshotScope) {
        dismissAssetLoadFailure()
        lateinit var snackbar: Snackbar
        snackbar = Snackbar.make(
            root,
            R.string.asset_load_failed,
            Snackbar.LENGTH_INDEFINITE
        ).setAction(R.string.asset_load_retry) {
            if (view === root && isAdded && snapshotScope() == scope) {
                loadAssets()
            }
        }
        snackbar.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                if (assetLoadFailureSnackbar === snackbar) assetLoadFailureSnackbar = null
            }
        })
        assetLoadFailureSnackbar = snackbar
        snackbar.show()
    }

    private fun dismissAssetLoadFailure() {
        val snackbar = assetLoadFailureSnackbar ?: return
        assetLoadFailureSnackbar = null
        snackbar.dismiss()
    }

    private fun applySnapshot(snapshot: AssetPageSnapshot, fromCache: Boolean = false) {
        val scope = snapshotScope()
        val sameSnapshot = currentSnapshotScope == scope && currentSnapshot == snapshot
        val shouldBind = !boundSnapshotToView || !sameSnapshot
        val hasExistingScopeView = shouldBind && boundSnapshotToView && currentSnapshotScope == scope
        val canCaptureViewport = hasExistingScopeView && !pendingOuterScrollRestore
        val viewports = if (canCaptureViewport) {
            captureRecyclerViewports()
        } else emptyMap()
        val scrollY = if (canCaptureViewport) {
            fabScroll?.scrollY
        } else null

        currentSnapshot = snapshot
        currentSnapshotScope = scope
        assetDataFresh = !fromCache
        if (!shouldBind) return

        val recyclers = assetRecyclerViews()
        val itemAnimators = if (hasExistingScopeView) recyclers.associateWith { it.itemAnimator } else emptyMap()
        itemAnimators.keys.forEach { it.itemAnimator = null }
        try {
            bindSnapshot(snapshot)
        } finally {
            itemAnimators.forEach { (recycler, animator) -> recycler.itemAnimator = animator }
        }
        boundSnapshotToView = true
        if (viewports.isNotEmpty()) restoreRecyclerViewports(viewports)
        if (scrollY != null) restoreOuterScrollPosition(contentView, scrollY)
    }

    private fun bindSnapshot(snapshot: AssetPageSnapshot) {
        renderTotals(snapshot)
        textTotalAssets.setTextColor(IncomeExpenseColorScheme.incomePrimary(requireContext()))
        textTotalLiabilities.setTextColor(IncomeExpenseColorScheme.expensePrimary(requireContext()))
        setAdapterAmountsVisibility()
        layoutFundsSection.visibility = if (snapshot.funds.isEmpty()) View.GONE else View.VISIBLE
        layoutCreditSection.visibility = if (snapshot.credit.isEmpty()) View.GONE else View.VISIBLE
        layoutRechargeSection.visibility = if (snapshot.recharge.isEmpty()) View.GONE else View.VISIBLE
        layoutInvestmentSection.visibility = if (snapshot.investment.isEmpty()) View.GONE else View.VISIBLE
        layoutReceivableSection.visibility = if (snapshot.receivable.isEmpty()) View.GONE else View.VISIBLE
        layoutPayableSection.visibility = if (snapshot.payable.isEmpty()) View.GONE else View.VISIBLE

        // Pinned assets live in their own card. They must not be counted or
        // visually mixed into the normal account list.
        cardPinnedAssets.visibility = if (snapshot.pinned.isEmpty()) View.GONE else View.VISIBLE
        if (snapshot.pinned.isNotEmpty()) {
            if (pinnedAdapter == null) {
                pinnedAdapter = createAssetAdapter(snapshot.pinned)
                recyclerPinnedAssets.adapter = pinnedAdapter
            } else {
                pinnedAdapter?.updateAssets(snapshot.pinned)
                if (recyclerPinnedAssets.adapter == null) {
                    recyclerPinnedAssets.adapter = pinnedAdapter
                }
            }
            recyclerPinnedAssets.visibility = View.VISIBLE
        } else {
            pinnedAdapter = null
            recyclerPinnedAssets.adapter = null
            recyclerPinnedAssets.visibility = View.GONE
        }

        if (snapshot.funds.isEmpty()) {
            cardAllAssets.visibility = if (snapshot.assets.isEmpty()) View.VISIBLE else View.GONE
            textEmpty.visibility = if (snapshot.assets.isEmpty()) View.VISIBLE else View.GONE
            recyclerAssets.visibility = View.GONE
            adapter?.let { recyclerAssets.adapter = null }
            adapter = null
            recyclerAssets.adapter = null
        } else {
            cardAllAssets.visibility = View.VISIBLE
            textEmpty.visibility = View.GONE
            recyclerAssets.visibility = View.VISIBLE

            if (adapter == null) {
                adapter = createAssetAdapter(snapshot.funds)
                recyclerAssets.adapter = adapter
            } else {
                adapter?.updateAssets(snapshot.funds)
                if (recyclerAssets.adapter == null) {
                    recyclerAssets.adapter = adapter
                }
            }
        }

        bindAdditionalSection(R.id.layout_recharge_section, R.id.recycler_recharge_assets, snapshot.recharge)
        bindAdditionalSection(R.id.layout_investment_section, R.id.recycler_investment_assets, snapshot.investment)
        bindAdditionalSection(R.id.layout_receivable_section, R.id.recycler_receivable_assets, snapshot.receivable)
        bindAdditionalSection(R.id.layout_payable_section, R.id.recycler_payable_assets, snapshot.payable)

        if (snapshot.credit.isEmpty()) {
            creditAdapter = null
            recyclerCreditAssets.adapter = null
        } else if (creditAdapter == null) {
            creditAdapter = createAssetAdapter(snapshot.credit)
            recyclerCreditAssets.adapter = creditAdapter
        } else {
            creditAdapter?.updateAssets(snapshot.credit)
            if (recyclerCreditAssets.adapter == null) recyclerCreditAssets.adapter = creditAdapter
        }
        bindCollapsibleSections()
    }

    private fun renderTotals(snapshot: AssetPageSnapshot) {
        textTotalAmount.text = moneyText(snapshot.totalAssetsMinor - snapshot.totalLiabilitiesMinor)
        textTotalAssets.text = moneyText(snapshot.totalAssetsMinor)
        textTotalLiabilities.text = moneyText(snapshot.totalLiabilitiesMinor)
        textFundsTotal.text = sectionSummary(snapshot.fundsSummary)
        textCreditTotal.text = sectionSummary(snapshot.creditSummary)
        textRechargeTotal.text = sectionSummary(snapshot.rechargeSummary)
        textInvestmentTotal.text = sectionSummary(snapshot.investmentSummary)
        textReceivableTotal.text = sectionSummary(snapshot.receivableSummary)
        textPayableTotal.text = sectionSummary(snapshot.payableSummary)
    }

    private fun snapshotScope() = AssetSnapshotScope(
        ledgerId = pickerLedgerId,
        excludedAssetId = excludedAssetId,
        pickerMode = pickerMode
    )

    private fun discardCachedScope() {
        dismissAssetLoadFailure()
        currentSnapshot = null
        currentSnapshotScope = null
        savedRecyclerStates = null
        savedOuterScrollY = null
        boundSnapshotToView = false
        assetDataFresh = false
        pendingOuterScrollRestore = false
        removeScrollRestoreListener()
        renderedAmountsVisible = null
        if (view == null || !::recyclerAssets.isInitialized) return
        assetRecyclerViews().forEach { it.adapter = null }
        adapter = null
        pinnedAdapter = null
        creditAdapter = null
        additionalAdapters.clear()
        cardPinnedAssets.visibility = View.GONE
        layoutFundsSection.visibility = View.GONE
        layoutCreditSection.visibility = View.GONE
        layoutRechargeSection.visibility = View.GONE
        layoutInvestmentSection.visibility = View.GONE
        layoutReceivableSection.visibility = View.GONE
        layoutPayableSection.visibility = View.GONE
        recyclerAssets.visibility = View.GONE
        textEmpty.visibility = View.VISIBLE
        cardAllAssets.visibility = View.VISIBLE
        renderTotals(
            AssetPageSnapshot.empty()
        )
    }

    private fun saveViewPosition() {
        if (currentSnapshot == null || currentSnapshotScope != snapshotScope()) {
            savedRecyclerStates = null
            savedOuterScrollY = null
            return
        }
        savedRecyclerStates = assetRecyclerViews().associate { recycler ->
            recycler.id to recycler.layoutManager?.onSaveInstanceState()
        }.filterValues { it != null }.mapValues { requireNotNull(it.value) }
        if (!pendingOuterScrollRestore) savedOuterScrollY = fabScroll?.scrollY
    }

    private fun restoreSavedViewPosition(root: View) {
        savedRecyclerStates?.forEach { (id, state) ->
            root.findViewById<RecyclerView>(id)?.layoutManager?.onRestoreInstanceState(state)
        }
        savedRecyclerStates = null
        val targetY = savedOuterScrollY ?: return
        val scroll = root.findViewById<com.example.cardtally.view.FabScrollView>(R.id.asset_content_scroll)
        scheduleOuterScrollRestore(root, scroll, targetY)
    }

    private fun assetRecyclerViews(): List<RecyclerView> = listOf(
        recyclerPinnedAssets,
        recyclerAssets,
        recyclerCreditAssets,
        recyclerRechargeAssets,
        recyclerInvestmentAssets,
        recyclerReceivableAssets,
        recyclerPayableAssets
    )

    private data class RecyclerViewport(
        val stableId: Long?,
        val position: Int,
        val topOffset: Int
    )

    private fun captureRecyclerViewports(): Map<Int, RecyclerViewport> =
        assetRecyclerViews().mapNotNull { recycler ->
            val manager = recycler.layoutManager as? LinearLayoutManager ?: return@mapNotNull null
            val adapter = recycler.adapter as? AssetAdapter ?: return@mapNotNull null
            val position = manager.findFirstVisibleItemPosition()
            if (position !in 0 until adapter.itemCount) return@mapNotNull null
            val topOffset = manager.findViewByPosition(position)?.top?.minus(recycler.paddingTop)
                ?: 0
            recycler.id to RecyclerViewport(adapter.getItemId(position), position, topOffset)
        }.toMap()

    private fun restoreRecyclerViewports(viewports: Map<Int, RecyclerViewport>) {
        viewports.forEach { (id, viewport) ->
            val recycler = assetRecyclerViews().firstOrNull { it.id == id } ?: return@forEach
            val manager = recycler.layoutManager as? LinearLayoutManager ?: return@forEach
            val adapter = recycler.adapter as? AssetAdapter ?: return@forEach
            if (adapter.itemCount == 0) return@forEach
            val stablePosition = viewport.stableId?.let { stableId ->
                (0 until adapter.itemCount).firstOrNull { adapter.getItemId(it) == stableId }
            }
            val position = (stablePosition ?: viewport.position.coerceAtMost(adapter.itemCount - 1))
                .coerceAtLeast(0)
            manager.scrollToPositionWithOffset(position, viewport.topOffset)
        }
    }

    private fun restoreOuterScrollPosition(root: View, scrollY: Int) {
        savedOuterScrollY = scrollY
        scheduleOuterScrollRestore(
            root,
            root.findViewById<FabScrollView>(R.id.asset_content_scroll),
            scrollY
        )
    }

    private fun scheduleOuterScrollRestore(
        root: View,
        scroll: FabScrollView,
        scrollY: Int
    ) {
        removeScrollRestoreListener()
        if (scroll.isLaidOut && !scroll.isLayoutRequested) {
            scroll.scrollTo(0, scrollY)
            pendingOuterScrollRestore = false
            savedOuterScrollY = null
            return
        }
        pendingOuterScrollRestore = true
        val listener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                view: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int
            ) {
                view.removeOnLayoutChangeListener(this)
                if (scrollRestoreView === view && scrollRestoreListener === this) {
                    scrollRestoreView = null
                    scrollRestoreListener = null
                    pendingOuterScrollRestore = false
                    savedOuterScrollY = null
                }
                if (this@AssetFragment.view === root) {
                    (view as? FabScrollView)?.scrollTo(0, scrollY)
                }
            }
        }
        scrollRestoreView = scroll
        scrollRestoreListener = listener
        scroll.addOnLayoutChangeListener(listener)
    }

    private fun removeScrollRestoreListener() {
        scrollRestoreView?.let { target ->
            scrollRestoreListener?.let(target::removeOnLayoutChangeListener)
        }
        scrollRestoreView = null
        scrollRestoreListener = null
    }

    private fun showLedgerFilter() {
        if (pickerMode) return
        val root = view ?: return
        val executor = assetReadExecutor ?: return
        val generation = ++ledgerFilterGeneration
        val appContext = requireContext().applicationContext
        executor.execute {
            val ledgers = runCatching {
                DatabaseHelper(appContext).use { it.getLedgers() }
            }.getOrNull()
            mainHandler.post {
                if (generation != ledgerFilterGeneration || view !== root || !isAdded ||
                    !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                ) return@post
                if (ledgers == null) return@post
                val labels = listOf(getString(R.string.asset_filter_all_ledgers)) + ledgers.map { it.name }
                val selected = pickerLedgerId?.let { id ->
                    ledgers.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.plus(1)
                } ?: 0
                AppDialogs.singleChoice(requireContext(), getString(R.string.asset_filter_title), labels, selected) { index ->
                    if (view !== root || !isAdded) return@singleChoice
                    pickerLedgerId = ledgers.getOrNull(index - 1)?.id
                    loadAssets()
                }.show()
            }
        }
    }

    private fun sectionSummary(summary: AssetSectionSummary): String = getString(
        R.string.asset_page_section_summary,
        summary.count,
        if (amountsVisible) "¥${Money.formatYuan(summary.amountMinor)}" else "***"
    )

    private fun bindCollapsibleSections() {
        listOf(
            R.id.card_pinned_assets,
            R.id.layout_funds_section,
            R.id.layout_credit_section,
            R.id.layout_recharge_section,
            R.id.layout_investment_section,
            R.id.layout_receivable_section,
            R.id.layout_payable_section
        ).forEach { sectionId ->
            val section = contentView.findViewById<View>(sectionId) as? android.view.ViewGroup
                ?: return@forEach
            val header = section.getChildAt(0) ?: return@forEach
            val body = section.getChildAt(1) ?: return@forEach
            val key = "collapsed_$sectionId"
            val preferences = requireContext().getSharedPreferences(ASSET_PREFERENCES, 0)
            val collapsed = preferences.getBoolean(key, false)
            body.visibility = if (collapsed) View.GONE else View.VISIBLE
            header.isClickable = true
            header.isFocusable = true
            header.setOnClickListener {
                val nextCollapsed = body.visibility == View.VISIBLE
                body.visibility = if (nextCollapsed) View.GONE else View.VISIBLE
                preferences.edit().putBoolean(key, nextCollapsed).apply()
                header.contentDescription = getString(
                    if (nextCollapsed) R.string.asset_page_expand_section
                    else R.string.asset_page_collapse_section
                )
            }
        }
    }

    private fun moneyText(amountMinor: Long): String =
        if (amountsVisible) "¥${Money.formatYuan(amountMinor)}" else "***"

    private fun setAdapterAmountsVisibility() {
        if (renderedAmountsVisible == amountsVisible) return
        val recyclers = assetRecyclerViews()
        val itemAnimators = recyclers.associateWith { it.itemAnimator }
        itemAnimators.keys.forEach { it.itemAnimator = null }
        try {
            adapter?.setAmountsVisible(amountsVisible)
            pinnedAdapter?.setAmountsVisible(amountsVisible)
            creditAdapter?.setAmountsVisible(amountsVisible)
            additionalAdapters.values.forEach { it.setAmountsVisible(amountsVisible) }
            renderedAmountsVisible = amountsVisible
        } finally {
            itemAnimators.forEach { (recycler, animator) -> recycler.itemAnimator = animator }
        }
    }

    private fun updateVisibilityToggle() {
        if (!::btnToggleAssetVisibility.isInitialized) return
        btnToggleAssetVisibility.setImageResource(
            if (amountsVisible) R.drawable.tabler_eye
            else R.drawable.tabler_eye_off
        )
        btnToggleAssetVisibility.contentDescription = if (amountsVisible) {
            "隐藏资产余额"
        } else {
            "显示资产余额"
        }
    }

    companion object {
        private const val ASSET_PREFERENCES = "asset_page_preferences"
        private const val KEY_AMOUNTS_VISIBLE = "asset_amounts_visible"
        private const val KEY_ASSET_FILTER_LEDGER_ID = "asset_filter_ledger_id"
        private const val ARG_PICKER_MODE = "asset_picker_mode"
        private const val ARG_EXCLUDED_ASSET_ID = "excluded_asset_id"
        private const val ARG_SELECTED_ASSET_ID = "selected_asset_id"
        private const val ARG_PICKER_LEDGER_ID = "picker_ledger_id"
        private const val ARG_ALLOW_NO_ASSET = "allow_no_asset"

        fun newPickerInstance(excludedAssetId: Long?, selectedAssetId: Long?, ledgerId: Long? = null,
                              allowNoAsset: Boolean = false): AssetFragment =
            AssetFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_PICKER_MODE, true)
                    putBoolean(ARG_ALLOW_NO_ASSET, allowNoAsset)
                    excludedAssetId?.let { putLong(ARG_EXCLUDED_ASSET_ID, it) }
                    selectedAssetId?.let { putLong(ARG_SELECTED_ASSET_ID, it) }
                    ledgerId?.let { putLong(ARG_PICKER_LEDGER_ID, it) }
                }
            }
    }

    private fun bindAdditionalSection(sectionId: Int, recyclerId: Int, assets: List<Asset>) {
        val recycler = contentView.findViewById<RecyclerView>(recyclerId)
        if (assets.isEmpty()) {
            recycler.adapter = null
            additionalAdapters.remove(sectionId)
            return
        }
        val existing = additionalAdapters[sectionId]
        if (existing == null) {
            val created = createAssetAdapter(assets)
            additionalAdapters[sectionId] = created
            recycler.adapter = created
        } else {
            existing.updateAssets(assets)
            if (recycler.adapter == null) recycler.adapter = existing
        }
    }

    private fun attachAssetDragSorting(recycler: RecyclerView) {
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            private var moved = false

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                if (!assetDataFresh) return false
                val from = viewHolder.adapterPosition
                val to = target.adapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                moved = (recyclerView.adapter as? AssetAdapter)?.moveAsset(from, to) == true || moved
                return moved
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                if (moved) {
                    if (assetDataFresh) {
                        (recyclerView.adapter as? AssetAdapter)?.assetIdsInOrder()
                            ?.let(databaseHelper::updateAssetSortOrder)
                    }
                    moved = false
                }
            }
        }).attachToRecyclerView(recycler)
    }

    private fun createAssetAdapter(assets: List<Asset>): AssetAdapter {
        return AssetAdapter(assets, object : AssetAdapter.OnAssetActionListener {
            override fun onClick(asset: Asset) {
                if (!assetDataFresh) return
                if (pickerMode) {
                    (parentFragment as? AssetSelectionHost)?.onAssetSelected(asset)
                    return
                }
                val detailFragment = AssetRecordsFragment.newInstance(
                    asset.name, asset.amount, asset.type, asset.id, asset.categoryLabel
                )
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, detailFragment)
                    .addToBackStack(null)
                    .commit()
            }

            override fun onEdit(asset: Asset) {
                if (!assetDataFresh) return
                val editFragment = AddAssetFragment.newEditInstance(asset.id)
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, editFragment)
                    .addToBackStack(null)
                    .commit()
            }

            override fun onDelete(asset: Asset) {
                if (!assetDataFresh) return
                databaseHelper.setAssetPinned(asset.id, !asset.isPinned)
                Toast.makeText(requireContext(), if (asset.isPinned) "已取消置顶" else "已置顶", Toast.LENGTH_SHORT).show()
                loadAssets()
            }

            override fun onArchive(asset: Asset) {
                if (!assetDataFresh) return
                databaseHelper.archiveAsset(asset.id)
                Toast.makeText(requireContext(), "已归档", Toast.LENGTH_SHORT).show()
                loadAssets()
            }

            override fun onMore(asset: Asset) {
                if (!assetDataFresh) return
                showAssetActions(asset)
            }
        }, pickerMode = pickerMode, selectedAssetId = selectedAssetId).also {
            it.setAmountsVisible(amountsVisible)
            renderedAmountsVisible = amountsVisible
        }
    }

    private fun showAssetActions(asset: Asset) {
        if (!assetDataFresh) return
        val popup = android.widget.PopupMenu(requireContext(), contentView.findViewById(R.id.asset_page_content))
        popup.menu.add(0, 1, 0, getString(R.string.menu_asset_edit))
        popup.menu.add(0, 2, 1, getString(if (asset.isPinned) R.string.menu_asset_unpin else R.string.menu_asset_pin))
        popup.menu.add(0, 4, 3, getString(R.string.menu_asset_balance_adjust))
        popup.menu.add(0, 5, 4, getString(R.string.menu_asset_archive))
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    parentFragmentManager.beginTransaction()
                        .replace(R.id.fragment_container, AddAssetFragment.newEditInstance(asset.id))
                        .addToBackStack(null).commit()
                    true
                }
                2 -> {
                    databaseHelper.setAssetPinned(asset.id, !asset.isPinned)
                    loadAssets()
                    true
                }
                4 -> {
                    AssetBalanceAdjustmentDialog.show(requireContext(), databaseHelper, asset.id, asset.amount) {
                        loadAssets()
                    }
                    true
                }
                5 -> {
                    databaseHelper.archiveAsset(asset.id)
                    loadAssets()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun configurePickerMode(view: View) {
        view.findViewById<View>(R.id.card_asset_summary).visibility = View.GONE
        view.findViewById<View>(R.id.fab_add).visibility = View.GONE
        view.findViewById<TextView>(R.id.text_title).setText(R.string.record_asset_sheet_title)
        btnArchive.setImageResource(R.drawable.ic_close)
        btnArchive.contentDescription = getString(R.string.dialog_cancel)
        btnArchive.setOnClickListener {
            (parentFragment as? AssetSelectionHost)?.onAssetSelectionClosed()
        }
        configureNoAssetRow(view)
        view.findViewById<androidx.core.widget.NestedScrollView>(R.id.asset_content_scroll).apply {
            isNestedScrollingEnabled = true
            setPadding(0, 0, 0, (16 * resources.displayMetrics.density).toInt())
        }
        view.findViewById<View>(R.id.asset_page_content).setPadding(
            (16 * resources.displayMetrics.density).toInt(),
            0,
            (16 * resources.displayMetrics.density).toInt(),
            0
        )
    }

    private fun configureNoAssetRow(view: View) {
        if (arguments?.getBoolean(ARG_ALLOW_NO_ASSET, false) != true) return
        view.findViewById<View>(R.id.card_record_asset_none).visibility = View.VISIBLE
        // Use the actual asset-row layout without creating a placeholder asset or category.
        val row = view.findViewById<View>(R.id.button_record_asset_none)
        val holder = AssetAdapter.AssetViewHolder(row)
        val selected = selectedAssetId == null
        holder.textAssetName.setText(R.string.record_asset_no_selection)
        holder.textAssetType.visibility = View.GONE
        holder.textAssetAmount.visibility = View.GONE
        holder.archivedActions.visibility = View.GONE
        holder.imageAssetIcon.setImageResource(R.drawable.tabler_wallet_off)
        holder.imageAssetIcon.setColorFilter(ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorPrimary))
        holder.iconContainer.backgroundTintList = android.content.res.ColorStateList.valueOf(
            ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.surface_container_low)
        )
        holder.iconAssetPinned.apply {
            visibility = if (selected) View.VISIBLE else View.GONE
            setImageResource(R.drawable.tabler_check)
            contentDescription = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        holder.cardContent.apply {
            setCardBackgroundColor(if (selected) {
                ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.primaryContainer_light)
            } else {
                android.graphics.Color.TRANSPARENT
            })
            isSelected = selected
        }
        row.isSelected = selected
        row.isFocusable = true
        row.setOnClickListener { (parentFragment as? AssetSelectionHost)?.onNoAssetSelected() }
    }

    private fun showAddDialog() {
        val builder = AppDialogs.alertBuilder(requireContext())
        builder.setTitle("添加资产")

        val view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_asset, null)
        builder.setView(view)

        val editName = view.findViewById<EditText>(R.id.edit_asset_name)
        val editAmount = view.findViewById<EditText>(R.id.edit_asset_amount)
        val radioGroupType = view.findViewById<RadioGroup>(R.id.radio_group_asset_type)

        builder.setPositiveButton("确定") { _, _ ->
            val name = editName.text.toString().trim()
            val amountStr = editAmount.text.toString().trim()
            val type = when (radioGroupType.checkedRadioButtonId) {
                R.id.radio_cash -> 0
                R.id.radio_bank -> 1
                R.id.radio_alipay -> 2
                R.id.radio_wechat -> 3
                else -> 4
            }

            if (name.isEmpty()) {
                Toast.makeText(requireContext(), "请输入资产名称", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }

            if (amountStr.isEmpty()) {
                Toast.makeText(requireContext(), "请输入金额", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }

            val amount = Money.evaluateYuanExpression(amountStr)?.let(Money::toMajorDouble) ?: run {
                Toast.makeText(requireContext(), "请输入有效的金额", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }

            val asset = Asset(name = name, amount = amount, type = type)
            val id = databaseHelper.addAsset(asset)
            if (id != -1L) {
                Toast.makeText(requireContext(), "添加成功", Toast.LENGTH_SHORT).show()
                loadAssets()
            } else {
                Toast.makeText(requireContext(), "添加失败", Toast.LENGTH_SHORT).show()
            }
        }

        builder.setNegativeButton("取消", null)

        builder.show()
    }

    private fun showEditDialog(asset: Asset) {
        val builder = AppDialogs.alertBuilder(requireContext())
        builder.setTitle("编辑资产")

        val view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_asset, null)
        builder.setView(view)

        val editName = view.findViewById<EditText>(R.id.edit_asset_name)
        val editAmount = view.findViewById<EditText>(R.id.edit_asset_amount)
        val radioGroupType = view.findViewById<RadioGroup>(R.id.radio_group_asset_type)

        editName.setText(asset.name)
        editAmount.setText(Money.formatYuan(asset.amount))

        when (asset.type) {
            0 -> view.findViewById<RadioButton>(R.id.radio_cash).isChecked = true
            1 -> view.findViewById<RadioButton>(R.id.radio_bank).isChecked = true
            2 -> view.findViewById<RadioButton>(R.id.radio_alipay).isChecked = true
            3 -> view.findViewById<RadioButton>(R.id.radio_wechat).isChecked = true
            else -> view.findViewById<RadioButton>(R.id.radio_other).isChecked = true
        }

        builder.setPositiveButton("确定") { _, _ ->
            val name = editName.text.toString().trim()
            val amountStr = editAmount.text.toString().trim()
            val type = when (radioGroupType.checkedRadioButtonId) {
                R.id.radio_cash -> 0
                R.id.radio_bank -> 1
                R.id.radio_alipay -> 2
                R.id.radio_wechat -> 3
                else -> 4
            }

            if (name.isEmpty()) {
                Toast.makeText(requireContext(), "请输入资产名称", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }

            if (amountStr.isEmpty()) {
                Toast.makeText(requireContext(), "请输入金额", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }

            val amount = Money.evaluateYuanExpression(amountStr)?.let(Money::toMajorDouble) ?: run {
                Toast.makeText(requireContext(), "请输入有效的金额", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }

            asset.name = name
            asset.amount = amount
            asset.type = type

            val rowsAffected = databaseHelper.updateAsset(asset)
            if (rowsAffected > 0) {
                Toast.makeText(requireContext(), "更新成功", Toast.LENGTH_SHORT).show()
                loadAssets()
            } else {
                Toast.makeText(requireContext(), "更新失败", Toast.LENGTH_SHORT).show()
            }
        }

        builder.setNegativeButton("取消", null)

        builder.show()
    }

    private fun showDeleteDialog(asset: Asset) {
        AppDialogs.alertBuilder(requireContext())
            .setTitle("归档资产")
            .setMessage("确定要归档\"${asset.name}\"吗？")
            .setPositiveButton("确定") { _, _ ->
                databaseHelper.archiveAsset(asset.id)
                Toast.makeText(requireContext(), "已归档", Toast.LENGTH_SHORT).show()
                loadAssets()
            }
            .setNegativeButton("取消", null)
            .show()
    }

}

private data class AssetSnapshotScope(
    val ledgerId: Long?,
    val excludedAssetId: Long?,
    val pickerMode: Boolean
)

private data class AssetSectionSummary(val count: Int, val amountMinor: Long)

private data class AssetPageSnapshot(
    val assets: List<Asset>,
    val pinned: List<Asset>,
    val funds: List<Asset>,
    val credit: List<Asset>,
    val recharge: List<Asset>,
    val investment: List<Asset>,
    val receivable: List<Asset>,
    val payable: List<Asset>,
    val totalAssetsMinor: Long,
    val totalLiabilitiesMinor: Long,
    val fundsSummary: AssetSectionSummary,
    val creditSummary: AssetSectionSummary,
    val rechargeSummary: AssetSectionSummary,
    val investmentSummary: AssetSectionSummary,
    val receivableSummary: AssetSectionSummary,
    val payableSummary: AssetSectionSummary
) {
    companion object {
        private val rechargeLabels = setOf("交通卡", "饭卡", "话费", "会员卡", "押金", "其他充值卡")
        private val investmentLabels = setOf("股票", "基金", "黄金", "其他理财")
        private val receivableLabels = setOf("借出", "其他应收")
        private val payableLabels = setOf("借入", "其他应付")
        private val creditLabels = setOf("信用卡", "花呗", "白条", "借呗", "其他信用")

        fun empty() = AssetPageSnapshot(
            assets = emptyList(),
            pinned = emptyList(),
            funds = emptyList(),
            credit = emptyList(),
            recharge = emptyList(),
            investment = emptyList(),
            receivable = emptyList(),
            payable = emptyList(),
            totalAssetsMinor = 0L,
            totalLiabilitiesMinor = 0L,
            fundsSummary = AssetSectionSummary(0, 0L),
            creditSummary = AssetSectionSummary(0, 0L),
            rechargeSummary = AssetSectionSummary(0, 0L),
            investmentSummary = AssetSectionSummary(0, 0L),
            receivableSummary = AssetSectionSummary(0, 0L),
            payableSummary = AssetSectionSummary(0, 0L)
        )

        fun load(helper: DatabaseHelper, ledgerId: Long?, excludedAssetId: Long?): AssetPageSnapshot {
            val assets = helper.getAllAssets(ledgerId).filter { it.id != excludedAssetId }
            val pinned = assets.filter { it.isPinned }
            val regular = assets.filterNot { it.isPinned }
            val credit = regular.filter { it.categoryLabel in creditLabels }
            val nonCredit = regular.filterNot { it.categoryLabel in creditLabels }
            val recharge = nonCredit.filter { it.categoryLabel in rechargeLabels }
            val investment = nonCredit.filter { it.categoryLabel in investmentLabels }
            val receivable = nonCredit.filter { it.categoryLabel in receivableLabels }
            val payable = nonCredit.filter { it.categoryLabel in payableLabels }
            val funds = nonCredit.filterNot {
                it.categoryLabel in rechargeLabels || it.categoryLabel in investmentLabels ||
                    it.categoryLabel in receivableLabels || it.categoryLabel in payableLabels
            }
            fun summary(rows: List<Asset>) = AssetSectionSummary(
                rows.size, rows.sumOf { Money.toMinor(it.amount) ?: 0L }
            )
            val included = assets.filter { it.includeInTotal }
            val totalAssets = included.filter { it.amount >= 0 }.sumOf { Money.toMinor(it.amount) ?: 0L }
            val totalLiabilities = included.filter { it.amount < 0 }
                .sumOf { -(Money.toMinor(it.amount) ?: 0L) }
            return AssetPageSnapshot(
                assets = assets,
                pinned = pinned,
                funds = funds,
                credit = credit,
                recharge = recharge,
                investment = investment,
                receivable = receivable,
                payable = payable,
                totalAssetsMinor = totalAssets,
                totalLiabilitiesMinor = totalLiabilities,
                fundsSummary = summary(funds),
                creditSummary = summary(credit),
                rechargeSummary = summary(recharge),
                investmentSummary = summary(investment),
                receivableSummary = summary(receivable),
                payableSummary = summary(payable)
            )
        }
    }
}
