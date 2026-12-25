package com.example.cardtally

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.database.DatabaseHelper.AssetAvailabilityBlockReason
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Ledger
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.radiobutton.MaterialRadioButton

/** Shared editor for the two ends of a ledger/asset availability relationship. */
internal object AssetAvailabilityDialog {
    private enum class ScopeSide { ASSET, LEDGER }

    fun forLedger(
        context: Context,
        db: DatabaseHelper,
        ledger: Ledger,
        onChanged: () -> Unit = {}
    ) {
        val assets = db.getAllAssets() + db.getArchivedAssets()
        val effectiveIndices = assets.indices.filterTo(mutableSetOf()) { db.isAssetAvailable(ledger.id, assets[it].id) }
        choose(
            context = context,
            title = context.getString(R.string.asset_availability_ledger_title, ledger.name),
            side = ScopeSide.LEDGER,
            allLabel = context.getString(R.string.asset_availability_all_assets),
            names = assets.map { it.name },
            reasons = assets.map { db.getAssetAvailabilityBlockReasons(ledger.id, it.id) },
            selected = if (db.isLedgerAssetScopeAll(ledger.id)) null else (
                db.getLedgerAssetAllowList(ledger.id)?.let { ids ->
                    assets.indices.filterTo(mutableSetOf()) { assets[it].id in ids }
                } ?: mutableSetOf()
            ),
            effectiveSelection = effectiveIndices,
            blockedIndices = assets.indices.filterTo(mutableSetOf()) { it !in effectiveIndices },
            counterpartReason = AssetAvailabilityBlockReason.ASSET_SCOPE,
            counterpartActionRes = R.string.asset_availability_open_asset_scope,
            openCounterpart = { index -> forAsset(context, db, assets[index], onChanged) },
            previewChange = { all, indexes ->
                db.previewLedgerAssetAvailability(ledger.id, all, indexes.mapTo(mutableSetOf()) { assets[it].id })
            },
            applyChange = db::applyAssetAvailabilityChange,
            onApplied = onChanged
        )
    }

    fun forAsset(
        context: Context,
        db: DatabaseHelper,
        asset: Asset,
        onChanged: () -> Unit = {}
    ) {
        val ledgers = db.getLedgers()
        val effectiveIndices = ledgers.indices.filterTo(mutableSetOf()) { db.isAssetAvailable(ledgers[it].id, asset.id) }
        choose(
            context = context,
            title = context.getString(R.string.asset_availability_asset_title, asset.name),
            side = ScopeSide.ASSET,
            allLabel = context.getString(R.string.asset_availability_all_ledgers),
            names = ledgers.map { it.name },
            reasons = ledgers.map { db.getAssetAvailabilityBlockReasons(it.id, asset.id) },
            selected = if (db.isAssetLedgerScopeAll(asset.id)) null else (
                db.getAssetLedgerAllowList(asset.id)?.let { ids ->
                    ledgers.indices.filterTo(mutableSetOf()) { ledgers[it].id in ids }
                } ?: mutableSetOf()
            ),
            effectiveSelection = effectiveIndices,
            blockedIndices = ledgers.indices.filterTo(mutableSetOf()) { it !in effectiveIndices },
            counterpartReason = AssetAvailabilityBlockReason.LEDGER_SCOPE,
            counterpartActionRes = R.string.asset_availability_open_ledger_scope,
            openCounterpart = { index -> forLedger(context, db, ledgers[index], onChanged) },
            previewChange = { all, indexes ->
                db.previewAssetLedgerAvailability(asset.id, all, indexes.mapTo(mutableSetOf()) { ledgers[it].id })
            },
            applyChange = db::applyAssetAvailabilityChange,
            onApplied = onChanged
        )
    }

    /** Concise read-only summary shared by asset detail and edit screens. */
    fun assetScopeSummary(context: Context, db: DatabaseHelper, assetId: Long): String {
        val allowedLedgers = db.getAssetLedgerAllowList(assetId)
        return if (allowedLedgers == null) {
            context.getString(R.string.asset_page_all_ledgers)
        } else {
            val names = db.getLedgers().filter { it.id in allowedLedgers }.map { it.name }
            context.getString(R.string.asset_page_selected_ledgers, names.joinToString("、"))
        }
    }

    private fun blockReasonText(
        context: Context,
        reasons: Set<AssetAvailabilityBlockReason>
    ): String? = when {
        reasons.isEmpty() -> null
        AssetAvailabilityBlockReason.EXPLICIT_PAIR in reasons ->
            context.getString(R.string.asset_availability_reason_pair)
        AssetAvailabilityBlockReason.LEDGER_SCOPE in reasons &&
            AssetAvailabilityBlockReason.ASSET_SCOPE in reasons ->
            context.getString(R.string.asset_availability_reason_both)
        AssetAvailabilityBlockReason.LEDGER_SCOPE in reasons ->
            context.getString(R.string.asset_availability_reason_ledger)
        else -> context.getString(R.string.asset_availability_reason_asset)
    }

    private fun buildSummary(
        context: Context,
        side: ScopeSide,
        initialAll: Boolean,
        effectiveSelection: Set<Int>,
        blockedIndices: Set<Int>,
        reasons: List<Set<AssetAvailabilityBlockReason>>
    ): String {
        if (blockedIndices.isEmpty()) {
            return if (initialAll) {
                context.getString(
                    if (side == ScopeSide.ASSET) R.string.asset_availability_asset_all_open
                    else R.string.asset_availability_ledger_all_open,
                    effectiveSelection.size
                )
            } else {
                context.getString(
                    if (side == ScopeSide.ASSET) R.string.asset_availability_asset_specific_current
                    else R.string.asset_availability_ledger_specific_current,
                    effectiveSelection.size
                )
            }
        }
        val blockedReasons = blockedIndices.map { reasons[it] }
        val sourceLines = buildList {
            blockedReasons.count { AssetAvailabilityBlockReason.ASSET_SCOPE in it }.takeIf { it > 0 }?.let {
                add(context.getString(R.string.asset_availability_source_asset, it))
            }
            blockedReasons.count { AssetAvailabilityBlockReason.LEDGER_SCOPE in it }.takeIf { it > 0 }?.let {
                add(context.getString(R.string.asset_availability_source_ledger, it))
            }
            blockedReasons.count { AssetAvailabilityBlockReason.EXPLICIT_PAIR in it }.takeIf { it > 0 }?.let {
                add(context.getString(R.string.asset_availability_source_pair, it))
            }
        }.joinToString("\n")
        return context.getString(
            R.string.asset_availability_summary_restricted,
            effectiveSelection.size,
            blockedIndices.size,
            sourceLines,
            context.getString(R.string.asset_availability_unlock_hint)
        )
    }

    private fun choose(
        context: Context,
        title: String,
        side: ScopeSide,
        allLabel: String,
        names: List<String>,
        reasons: List<Set<AssetAvailabilityBlockReason>>,
        selected: MutableSet<Int>?,
        effectiveSelection: Set<Int>,
        blockedIndices: Set<Int>,
        counterpartReason: AssetAvailabilityBlockReason,
        counterpartActionRes: Int,
        openCounterpart: (Int) -> Unit,
        previewChange: (all: Boolean, selected: Set<Int>) -> DatabaseHelper.AssetAvailabilityChangePreview,
        applyChange: (DatabaseHelper.AssetAvailabilityChangePreview) -> Boolean,
        onApplied: () -> Unit = {}
    ) {
        val initialAll = selected == null
        val checked = selected?.toMutableSet() ?: effectiveSelection.toMutableSet()
        val content = LayoutInflater.from(context)
            .inflate(R.layout.dialog_asset_availability, null, false)
        val summaryView = content.findViewById<TextView>(R.id.text_asset_availability_summary)
        val radioGroup = content.findViewById<RadioGroup>(R.id.group_asset_availability_mode)
        val allRadio = content.findViewById<MaterialRadioButton>(R.id.radio_asset_availability_all)
        val specificRadio = content.findViewById<MaterialRadioButton>(R.id.radio_asset_availability_specific)
        val modeHint = content.findViewById<TextView>(R.id.text_asset_availability_mode_hint)
        val itemsContainer = content.findViewById<LinearLayout>(R.id.container_asset_availability_items)

        summaryView.text = buildSummary(
            context, side, initialAll, effectiveSelection, blockedIndices, reasons
        )
        allRadio.text = allLabel
        var dialog: AlertDialog? = null

        names.indices.forEach { index ->
            val row = LayoutInflater.from(context)
                .inflate(R.layout.item_asset_availability_choice, itemsContainer, false)
            val checkBox = row.findViewById<MaterialCheckBox>(R.id.check_asset_availability_item)
            val reasonView = row.findViewById<TextView>(R.id.text_asset_availability_reason)
            val counterpartButton = row.findViewById<MaterialButton>(R.id.button_asset_availability_counterpart)
            val reasonText = blockReasonText(context, reasons[index])
            checkBox.text = names[index]
            checkBox.isChecked = index in checked
            checkBox.isSaveEnabled = false
            checkBox.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) checked.add(index) else checked.remove(index)
            }
            if (reasonText == null) {
                reasonView.visibility = View.GONE
                checkBox.contentDescription = names[index]
            } else {
                reasonView.visibility = View.VISIBLE
                reasonView.text = reasonText
                checkBox.contentDescription = context.getString(
                    R.string.asset_availability_item_accessibility, names[index], reasonText
                )
            }
            if (counterpartReason in reasons[index]) {
                counterpartButton.visibility = View.VISIBLE
                counterpartButton.text = context.getString(counterpartActionRes)
                counterpartButton.setOnClickListener {
                    dialog?.dismiss()
                    openCounterpart(index)
                }
            } else {
                counterpartButton.visibility = View.GONE
            }
            itemsContainer.addView(row)
        }

        fun updateModeUi() {
            val all = allRadio.isChecked
            itemsContainer.visibility = if (all) View.GONE else View.VISIBLE
            modeHint.text = context.getString(
                if (all) R.string.asset_availability_all_mode_hint
                else R.string.asset_availability_specific_mode_hint
            )
        }

        if (initialAll) allRadio.isChecked = true else specificRadio.isChecked = true
        radioGroup.setOnCheckedChangeListener { _, _ -> updateModeUi() }
        updateModeUi()

        val created = AlertDialog.Builder(context)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.asset_availability_save, null)
            .create()
        dialog = created
        created.setOnShowListener {
            created.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val preview = if (allRadio.isChecked) {
                    previewChange(true, emptySet())
                } else {
                    previewChange(false, checked.toSet())
                }
                if (!preview.hasChanges) {
                    Toast.makeText(
                        context,
                        R.string.asset_availability_no_changes,
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
                created.dismiss()
                confirmPreview(context, preview, applyChange, onApplied)
            }
        }
        created.show()
    }

    private fun confirmPreview(
        context: Context,
        preview: DatabaseHelper.AssetAvailabilityChangePreview,
        applyChange: (DatabaseHelper.AssetAvailabilityChangePreview) -> Boolean,
        onApplied: () -> Unit
    ) {
        if (!preview.hasChanges) return
        val details = buildList {
            add(context.getString(
                R.string.asset_availability_preview_added,
                preview.addedNames.ifEmpty { listOf(context.getString(R.string.asset_availability_none)) }
                    .joinToString("、")
            ))
            add(context.getString(
                R.string.asset_availability_preview_removed,
                preview.removedNames.ifEmpty { listOf(context.getString(R.string.asset_availability_none)) }
                    .joinToString("、")
            ))
            add(context.getString(
                if (preview.targetAll) R.string.asset_availability_future_all
                else R.string.asset_availability_future_specific
            ))
            if (preview.explicitOverrideAllowedNames.isNotEmpty()) {
                add(context.getString(
                    R.string.asset_availability_preview_allowed_exceptions,
                    preview.explicitOverrideAllowedNames.joinToString("、")
                ))
            }
            if (preview.explicitOverrideDeniedNames.isNotEmpty()) {
                add(context.getString(
                    R.string.asset_availability_preview_denied_exceptions,
                    preview.explicitOverrideDeniedNames.joinToString("、")
                ))
            }
        }.joinToString("\n")
        AlertDialog.Builder(context)
            .setTitle(R.string.asset_availability_sync_title)
            .setMessage(details)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.asset_availability_sync_confirm) { _, _ ->
                if (applyChange(preview)) {
                    onApplied()
                } else {
                    Toast.makeText(
                        context,
                        R.string.asset_availability_stale,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .show()
    }
}
