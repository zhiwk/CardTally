package com.example.cardtally

import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.fragment.app.Fragment
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Ledger
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.RecurringRecordScheduler
import com.example.cardtally.util.TablerIconCatalog
import com.example.cardtally.util.ThemeColorHelper

class LedgerManagementFragment : Fragment() {
    companion object {
        private const val ARG_MODE = "mode"
        private const val MODE_SELECTOR = "selector"
        private const val MODE_MANAGEMENT = "management"

        fun newLedgerSelectorInstance() = LedgerManagementFragment().apply {
            arguments = Bundle().apply { putString(ARG_MODE, MODE_SELECTOR) }
        }

        fun newLedgerManagementInstance() = LedgerManagementFragment().apply {
            arguments = Bundle().apply { putString(ARG_MODE, MODE_MANAGEMENT) }
        }

        fun newAssetManagementInstance() = newLedgerManagementInstance()
    }

    private lateinit var database: DatabaseHelper
    private lateinit var list: LinearLayout
    private lateinit var selectButton: ImageButton
    private lateinit var newButton: ImageButton
    private lateinit var selectionHeader: View
    private lateinit var selectionActions: View
    private lateinit var selectionCount: TextView
    private lateinit var selectionHint: TextView
    private lateinit var selectionAction: com.google.android.material.button.MaterialButton
    private lateinit var archiveAction: com.google.android.material.button.MaterialButton
    private lateinit var deleteAction: com.google.android.material.button.MaterialButton
    private var selectionMode = false
    private val selectedIds = linkedSetOf<Long>()
    private var activeDialog: Dialog? = null
    private var selectionBackCallback: OnBackPressedCallback? = null

    private val isManagement: Boolean
        get() = arguments?.getString(ARG_MODE) == MODE_MANAGEMENT

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_ledger_management, container, false)
        database = DatabaseHelper(requireContext())
        selectionMode = state?.getBoolean("ledger_selection_mode") ?: false
        selectedIds.clear()
        state?.getLongArray("ledger_selected_ids")?.let { selectedIds.addAll(it.toList()) }
        list = root.findViewById(R.id.ledger_management_list)
        selectButton = root.findViewById(R.id.button_ledger_management_manage)
        selectionBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                exitSelectionMode()
            }
        }.also { requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, it) }
        selectionHeader = root.findViewById(R.id.ledger_management_selection_header)
        selectionActions = root.findViewById(R.id.ledger_management_selection_actions)
        selectionCount = root.findViewById(R.id.ledger_management_selection_count)
        selectionHint = root.findViewById(R.id.ledger_management_selection_reason)
        selectionAction = root.findViewById(R.id.button_ledger_management_selection_action)
        archiveAction = root.findViewById(R.id.button_ledger_management_archive_selected)
        deleteAction = root.findViewById(R.id.button_ledger_management_delete_selected)

        root.findViewById<View>(R.id.button_ledger_management_back).setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        root.findViewById<TextView>(R.id.ledger_management_title).setText(
            if (isManagement) R.string.ledger_direct_title else R.string.ledger_direct_selector_title
        )
        newButton = root.findViewById<ImageButton>(R.id.button_ledger_management_add).apply {
            visibility = if (isManagement && selectionMode) View.GONE else View.VISIBLE
            contentDescription = getString(R.string.ledger_direct_new)
            setOnClickListener {
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, LedgerSetupFragment.newCreateInstance())
                    .addToBackStack(null)
                    .commit()
            }
        }
        selectButton.visibility = if (isManagement) View.VISIBLE else View.GONE
        selectButton.setOnClickListener {
            selectionMode = !selectionMode
            selectedIds.clear()
            render()
        }
        selectionAction.setOnClickListener { actOnSelection() }
        archiveAction.setOnClickListener { confirmArchiveLedgers(selectedIds.toSet()) }
        deleteAction.setOnClickListener { confirmDeleteLedgers(selectedIds.toSet()) }
        render()
        return root
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized && isAdded) render()
    }

    private fun render() {
        if (!::list.isInitialized || !isAdded) return
        val ledgers = database.getLedgers()
        selectedIds.retainAll(ledgers.map { it.id }.toSet())
        val archivedLedgers = database.getArchivedLedgers()
        selectButton.setImageResource(
            if (selectionMode) R.drawable.ic_ledger_selection_cancel else R.drawable.ic_ledger_select_multiple
        )
        selectButton.contentDescription =
            getString(if (selectionMode) R.string.ledger_direct_cancel else R.string.ledger_direct_select)
        selectionBackCallback?.isEnabled = isManagement && selectionMode && activeDialog == null
        newButton.visibility = if (isManagement && selectionMode) View.GONE else View.VISIBLE
        selectionHeader.visibility = if (isManagement && selectionMode) View.VISIBLE else View.GONE
        selectionActions.visibility = if (isManagement && selectionMode) View.VISIBLE else View.GONE
        selectionCount.text = getString(R.string.ledger_direct_selected_count, selectedIds.size)
        selectionHint.setText(R.string.ledger_direct_selection_hint)
        selectionAction.isEnabled = selectedIds.size >= 2
        archiveAction.isEnabled = selectedIds.isNotEmpty() && selectedIds.size < ledgers.size
        deleteAction.isEnabled = selectedIds.isNotEmpty() && selectedIds.size < ledgers.size
        deleteAction.contentDescription = getString(R.string.ledger_direct_delete_selected)
        selectionAction.alpha = if (selectionAction.isEnabled) 1f else .48f
        archiveAction.alpha = if (archiveAction.isEnabled) 1f else .48f
        deleteAction.alpha = if (deleteAction.isEnabled) 1f else .48f

        list.removeAllViews()
        val currentId = LedgerSession.getCurrentId(requireContext()) ?: database.getDefaultLedgerId()
        val activeTotal = database.getAllAssets().size
        ledgers.forEach { ledger ->
            list.addView(
            createRow(ledger, currentId, activeTotal),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }
        if (isManagement && archivedLedgers.isNotEmpty()) {
            list.addView(sectionLabel(R.string.ledger_direct_archived_section))
            archivedLedgers.forEach { ledger ->
                list.addView(
                    createArchivedRow(ledger),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )
            }
        }
    }

    private fun createRow(ledger: Ledger, currentId: Long, activeTotal: Int): View {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(76)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(ThemeColorHelper.resolveCardSurface(context))
                cornerRadius = dp(16).toFloat()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (selectionMode) toggleSelection(ledger.id)
                else if (isManagement) editLedger(ledger.id)
                else {
                    LedgerSession.setCurrentId(context, ledger.id)
                    parentFragmentManager.popBackStack()
                }
            }
        }
        if (selectionMode) {
            row.addView(AppCompatCheckBox(context).apply {
                isChecked = ledger.id in selectedIds
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(40), dp(48)))
        }
        row.addView(ImageView(context).apply {
            setImageResource(TablerIconCatalog.resourceId(ledger.iconName).takeIf { it != 0 } ?: R.drawable.ic_book)
            imageTintList = android.content.res.ColorStateList.valueOf(
                ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurfaceVariant_light)
            )
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            background = GradientDrawable().apply {
                setColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.surface_container_high))
                cornerRadius = dp(13).toFloat()
            }
            setPadding(dp(9), dp(9), dp(9), dp(9))
        })
        val details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        details.addView(TextView(context).apply {
            text = ledger.name
            textSize = 16f
            setTextColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurface_light))
        })
        val available = database.getLedgerAvailableAssets(ledger.id).size
        val summary = when {
            activeTotal == 0 -> getString(R.string.ledger_direct_no_accounts)
            available == activeTotal && database.getLedgerIncludesFutureAssets(ledger.id) ->
                getString(R.string.ledger_direct_all_accounts)
            else -> getString(
                R.string.ledger_direct_account_count,
                available,
                activeTotal,
                getString(if (database.getLedgerIncludesFutureAssets(ledger.id)) {
                    R.string.ledger_direct_future_on_short
                } else R.string.ledger_direct_future_off_short)
            )
        }
        details.addView(TextView(context).apply {
            text = summary
            textSize = 13f
            setTextColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurfaceVariant_light))
            setPadding(0, dp(4), 0, 0)
        })
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (ledger.id == currentId) row.addView(statusBadge(R.string.ledger_direct_current))
        row.addView(TextView(context).apply {
            text = "›"
            textSize = 22f
            setTextColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurfaceVariant_light))
            setPadding(dp(6), 0, 0, 0)
            contentDescription = getString(R.string.ledger_direct_open)
        })
        row.contentDescription = buildString {
            append(ledger.name).append(", ").append(summary)
            if (ledger.id == currentId) append(", ").append(getString(R.string.ledger_direct_current))
        }
        return row
    }

    private fun createArchivedRow(ledger: Ledger): View {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(76)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(ThemeColorHelper.resolveCardSurface(context))
                cornerRadius = dp(16).toFloat()
            }
        }
        row.addView(ImageView(context).apply {
            setImageResource(TablerIconCatalog.resourceId(ledger.iconName).takeIf { it != 0 } ?: R.drawable.ic_book)
            imageTintList = android.content.res.ColorStateList.valueOf(
                ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurfaceVariant_light)
            )
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setPadding(dp(9), dp(9), dp(9), dp(9))
        })
        row.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            addView(TextView(context).apply {
                text = ledger.name
                textSize = 16f
                setTextColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurface_light))
            })
            addView(TextView(context).apply {
                text = getString(R.string.ledger_direct_archived_summary, database.getLedgerRecordCount(ledger.id))
                textSize = 13f
                setTextColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurfaceVariant_light))
                setPadding(0, dp(4), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(com.google.android.material.button.MaterialButton(context).apply {
            text = getString(R.string.ledger_direct_restore)
            minHeight = dp(48)
            setOnClickListener { confirmRestoreLedger(ledger.id) }
        })
        row.contentDescription = getString(R.string.ledger_direct_archived_row_description, ledger.name)
        return row
    }

    private fun sectionLabel(label: Int) = TextView(requireContext()).apply {
        text = getString(label)
        textSize = 14f
        setTextColor(ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.onSurfaceVariant_light))
        setPadding(dp(4), dp(18), dp(4), dp(8))
    }

    private fun statusBadge(label: Int) = TextView(requireContext()).apply {
        text = getString(label)
        textSize = 11f
        setTextColor(ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.onPrimaryContainer_light))
        setPadding(dp(7), dp(4), dp(7), dp(4))
        background = GradientDrawable().apply {
            setColor(ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.primaryContainer_light))
            cornerRadius = dp(9).toFloat()
        }
    }

    private fun editLedger(ledgerId: Long) {
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, LedgerSetupFragment.newEditInstance(ledgerId))
            .addToBackStack(null)
            .commit()
    }

    private fun toggleSelection(id: Long) {
        if (!selectedIds.add(id)) selectedIds.remove(id)
        render()
    }

    private fun exitSelectionMode() {
        if (!selectionMode) return
        selectionMode = false
        selectedIds.clear()
        render()
    }

    private fun actOnSelection() {
        if (selectedIds.size >= 2) chooseBatchMergeTarget(selectedIds.toSet())
    }

    private fun confirmDeleteLedgers(deleting: Set<Long>) {
        val preview = database.previewLedgerDeletion(deleting) ?: return
        val expectedRecordCounts = preview.selectedLedgers.associate { it.ledgerId to it.recordCount }
        val expectedRecurringCounts = preview.selectedLedgers.associate { it.ledgerId to it.recurringCount }
        val namesAndCounts = preview.selectedLedgers.joinToString("\n") {
            val futureAssetSetting = when {
                !it.futureAssetSettingExplicit ->
                    getString(R.string.ledger_direct_delete_future_assets_implicit)
                it.futureAssetsAutomaticallyIncluded ->
                    getString(R.string.ledger_direct_delete_future_assets_enabled)
                else -> getString(R.string.ledger_direct_delete_future_assets_disabled)
            }
            getString(
                R.string.ledger_direct_delete_item,
                it.ledgerName,
                it.recordCount,
                it.recurringCount,
                futureAssetSetting
            )
        }
        val currentId = LedgerSession.getCurrentId(requireContext()) ?: database.getDefaultLedgerId()
        val selectedCurrent = preview.selectedLedgers.firstOrNull { it.ledgerId == currentId }
        val currentOutcome = selectedCurrent?.let { current ->
            val fallback = preview.survivingActiveLedgers.firstOrNull()?.ledgerName ?: return
            getString(R.string.ledger_direct_delete_current_fallback, current.ledgerName, fallback)
        } ?: getString(R.string.ledger_direct_delete_current_unchanged)
        showDialog(AppDialogs.confirm(
            context = requireContext(),
            title = getString(R.string.ledger_direct_delete_title),
            message = getString(
                R.string.ledger_direct_delete_message,
                namesAndCounts,
                preview.totalRecordCount,
                preview.totalRecurringCount,
                formatLedgerDeletionImpact(preview),
                currentOutcome
            ),
            confirmLabel = getString(R.string.ledger_direct_delete_confirm),
            cancelLabel = getString(R.string.dialog_cancel),
            dangerous = true,
            onConfirm = {
                val currentId = LedgerSession.getCurrentId(requireContext()) ?: database.getDefaultLedgerId()
                if (database.deleteLedgers(
                        deleting,
                        expectedRecordCounts,
                        expectedRecurringCounts,
                        preview.fingerprint
                    )
                ) {
                    RecurringRecordScheduler.schedule(requireContext())
                    if (currentId in deleting) {
                        val activeIds = database.getLedgers().map { it.id }.toSet()
                        val nextId = preview.survivingActiveLedgers.firstOrNull {
                            it.ledgerId in activeIds
                        }?.ledgerId ?: activeIds.firstOrNull()
                        nextId?.let { LedgerSession.setCurrentId(requireContext(), it) }
                    }
                    selectionMode = false
                    selectedIds.clear()
                    render()
                } else Toast.makeText(requireContext(), R.string.ledger_direct_operation_failed, Toast.LENGTH_LONG).show()
            }
        ))
    }

    private fun formatLedgerDeletionImpact(
        preview: DatabaseHelper.LedgerDeletionPreview
    ): String = buildList {
        if (preview.assets.isEmpty()) {
            add(getString(R.string.ledger_direct_delete_assets_none))
        } else {
            add(getString(R.string.ledger_direct_delete_assets_heading))
            preview.assets.forEach { asset ->
                val label = asset.assetName?.let { name ->
                    if (asset.archived) getString(R.string.ledger_direct_delete_archived_asset, name) else name
                } ?: getString(R.string.ledger_direct_delete_missing_asset, asset.assetId)
                val deleted = asset.deletedRecordReferences
                    .joinToString { reference ->
                        getString(
                            R.string.ledger_direct_delete_asset_reference,
                            reference.ledgerName ?: getString(R.string.ledger_direct_delete_unknown_ledger, reference.ledgerId),
                            reference.recordCount
                        )
                    }.ifBlank { getString(R.string.ledger_direct_delete_none) }
                val retained = asset.retainedRecordReferences
                    .joinToString { reference ->
                        val referenceLedgerName = reference.ledgerName
                            ?: getString(R.string.ledger_direct_delete_unknown_ledger, reference.ledgerId)
                        val archivedMarker = if (reference.archived == true) {
                            getString(R.string.ledger_direct_delete_archived_marker)
                        } else ""
                        getString(
                            R.string.ledger_direct_delete_asset_reference,
                            referenceLedgerName + archivedMarker,
                            reference.recordCount
                        )
                    }.ifBlank { getString(R.string.ledger_direct_delete_none) }
                val removedScope = asset.removedScopeReferences
                    .joinToString { it.ledgerName }
                    .ifBlank { getString(R.string.ledger_direct_delete_none) }
                val consequence = if (asset.assetExists) {
                    getString(R.string.ledger_direct_delete_asset_retained)
                } else {
                    getString(R.string.ledger_direct_delete_missing_asset_consequence)
                }
                add(
                    getString(
                        R.string.ledger_direct_delete_asset_item,
                        label,
                        deleted,
                        retained,
                        removedScope,
                        consequence
                    )
                )
            }
        }
        if (preview.legacyAssetReferences.isNotEmpty()) {
            add(getString(R.string.ledger_direct_delete_legacy_assets_heading))
            preview.legacyAssetReferences.forEach { reference ->
                add(
                    getString(
                        R.string.ledger_direct_delete_legacy_asset_reference,
                        reference.ledgerName,
                        reference.snapshotName,
                        reference.recordReferenceCount
                    )
                )
            }
        }
        if (preview.sharedPoolLinks.isNotEmpty()) {
            add(getString(R.string.ledger_direct_delete_shared_pool_heading))
            preview.sharedPoolLinks.forEach { link ->
                val sourceName = link.sourceLedgerName
                    ?: getString(R.string.ledger_direct_delete_unknown_ledger, link.sourceLedgerId)
                val memberName = link.memberLedgerName
                    ?: getString(R.string.ledger_direct_delete_unknown_ledger, link.memberLedgerId)
                add(
                    getString(
                        R.string.ledger_direct_delete_shared_pool_link,
                        sourceName,
                        memberName
                    )
                )
            }
        }
        if (preview.retainedLegacyAssetLinks.isNotEmpty()) {
            add(getString(R.string.ledger_direct_delete_legacy_links_retained_heading))
            preview.retainedLegacyAssetLinks.forEach { link ->
                val assetLabel = link.assetName
                    ?: getString(R.string.ledger_direct_delete_missing_asset, link.assetId)
                val retainedLinks = link.retainedLedgerLinks.joinToString { reference ->
                    val name = reference.ledgerName
                        ?: getString(R.string.ledger_direct_delete_unknown_ledger, reference.ledgerId)
                    val archivedMarker = if (reference.archived == true) {
                        getString(R.string.ledger_direct_delete_archived_marker)
                    } else ""
                    getString(
                        R.string.ledger_direct_delete_legacy_link_reference,
                        name + archivedMarker,
                        reference.linkCount
                    )
                }.ifBlank { getString(R.string.ledger_direct_delete_none) }
                add(
                    getString(
                        R.string.ledger_direct_delete_legacy_link_retained,
                        link.selectedLedgerName,
                        assetLabel,
                        retainedLinks
                    )
                )
            }
        }
    }.joinToString("\n")

    private fun confirmArchiveLedgers(ledgerIds: Set<Long>) {
        val ledgers = database.getLedgers()
        val selected = ledgers.filter { it.id in ledgerIds }
        if (selected.isEmpty() || selected.size != ledgerIds.size || selected.size >= ledgers.size) return
        val expectedRecordCounts = selected.associate { it.id to database.getLedgerRecordCount(it.id) }
        val expectedRecurringCounts = selected.associate { it.id to database.getLedgerRecurringRecordCount(it.id) }
        val details = selected.joinToString("\n") {
            getString(
                R.string.ledger_direct_archive_item,
                it.name,
                expectedRecordCounts.getValue(it.id),
                expectedRecurringCounts.getValue(it.id)
            )
        }
        val recordTotal = expectedRecordCounts.values.sum()
        val recurringTotal = expectedRecurringCounts.values.sum()
        showDialog(AppDialogs.confirm(
            context = requireContext(),
            title = getString(R.string.ledger_direct_archive_selected_title),
            message = getString(
                R.string.ledger_direct_archive_selected_message,
                details,
                recordTotal,
                recurringTotal
            ),
            confirmLabel = getString(R.string.ledger_direct_archive_selected),
            cancelLabel = getString(R.string.dialog_cancel),
            onConfirm = {
                val currentId = LedgerSession.getCurrentId(requireContext()) ?: database.getDefaultLedgerId()
                if (database.archiveLedgers(ledgerIds, expectedRecordCounts, expectedRecurringCounts)) {
                    RecurringRecordScheduler.schedule(requireContext())
                    if (currentId in ledgerIds) {
                        database.getLedgers().firstOrNull()?.id?.let {
                            LedgerSession.setCurrentId(requireContext(), it)
                        }
                    }
                    selectionMode = false
                    selectedIds.clear()
                    render()
                } else {
                    Toast.makeText(requireContext(), R.string.ledger_direct_operation_failed, Toast.LENGTH_LONG).show()
                }
            }
        ))
    }

    private fun confirmRestoreLedger(ledgerId: Long) {
        val ledger = database.getArchivedLedgers().firstOrNull { it.id == ledgerId } ?: return
        showDialog(AppDialogs.confirm(
            context = requireContext(),
            title = getString(R.string.ledger_direct_restore_title),
            message = getString(R.string.ledger_direct_restore_message, ledger.name),
            confirmLabel = getString(R.string.ledger_direct_restore),
            cancelLabel = getString(R.string.dialog_cancel),
            onConfirm = {
                if (database.restoreLedger(ledgerId)) {
                    RecurringRecordScheduler.schedule(requireContext())
                    render()
                } else {
                    Toast.makeText(requireContext(), R.string.ledger_direct_operation_failed, Toast.LENGTH_LONG).show()
                }
            }
        ))
    }

    private fun chooseBatchMergeTarget(selected: Set<Long>) {
        val ledgers = database.getLedgers().filter { it.id in selected }
        if (ledgers.size < 2) return
        val defaultLedgerId = database.getDefaultLedgerId()
        val targets = ledgers
        showDialog(AppDialogs.singleChoice(
            context = requireContext(),
            title = getString(R.string.ledger_direct_choose_target),
            options = targets.map { it.name },
            selectedIndex = targets.indexOfFirst { it.id == defaultLedgerId }.takeIf { it >= 0 } ?: 0
        ) { index ->
            val target = targets[index]
            confirmMerges(selected - target.id, target.id)
        })
    }

    private fun confirmMerges(sources: Set<Long>, targetId: Long) {
        if (sources.isEmpty()) return
        val ledgers = database.getLedgers()
        if (sources.any { database.validateLedgerMerge(it, targetId) != DatabaseHelper.LedgerMergeFailure.NONE }) {
            Toast.makeText(requireContext(), R.string.ledger_direct_merge_not_available, Toast.LENGTH_LONG).show()
            return
        }
        val target = ledgers.firstOrNull { it.id == targetId } ?: return
        val sourceRows = ledgers.filter { it.id in sources }
        val expectedRecordCounts = sourceRows.associate { it.id to database.getLedgerRecordCount(it.id) }
        val expectedRecurringCounts = sourceRows.associate { it.id to database.getLedgerRecurringRecordCount(it.id) }
        val details = sourceRows.joinToString("\n") {
            getString(
                R.string.ledger_direct_merge_item,
                it.name,
                expectedRecordCounts.getValue(it.id),
                expectedRecurringCounts.getValue(it.id)
            )
        }
        val totalRecords = expectedRecordCounts.values.sum()
        val totalRecurring = expectedRecurringCounts.values.sum()
        showDialog(AppDialogs.confirm(
            context = requireContext(),
            title = getString(R.string.ledger_direct_merge_title),
            message = getString(R.string.ledger_direct_merge_message, details, target.name, totalRecords, totalRecurring),
            confirmLabel = getString(R.string.ledger_direct_merge_confirm),
            cancelLabel = getString(R.string.dialog_cancel),
            onConfirm = {
                val currentId = LedgerSession.getCurrentId(requireContext()) ?: database.getDefaultLedgerId()
                if (database.mergeLedgersInto(sources, target.id, expectedRecordCounts, expectedRecurringCounts)) {
                    RecurringRecordScheduler.schedule(requireContext())
                    if (currentId in sources) {
                        LedgerSession.setCurrentId(requireContext(), target.id)
                    }
                    selectionMode = false
                    selectedIds.clear()
                    render()
                } else Toast.makeText(requireContext(), R.string.ledger_direct_operation_failed, Toast.LENGTH_LONG).show()
            }
        ))
    }

    private fun showDialog(dialog: Dialog) {
        activeDialog?.dismiss()
        activeDialog = dialog
        selectionBackCallback?.isEnabled = false
        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
                selectionBackCallback?.isEnabled = isManagement && selectionMode
            }
        }
        dialog.show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("ledger_selection_mode", selectionMode)
        outState.putLongArray("ledger_selected_ids", selectedIds.toLongArray())
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        activeDialog?.dismiss()
        activeDialog = null
        super.onDestroyView()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
