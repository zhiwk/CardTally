package com.example.cardtally

import android.content.Context
import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.cardtally.adapter.IconPickerDialog
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.TablerIconCatalog
import com.google.android.material.checkbox.MaterialCheckBox

class LedgerSetupFragment : Fragment() {
    companion object {
        private const val ARG_LEDGER_ID = "ledger_id"
        private const val STATE_NAME = "ledger_draft_name"
        private const val STATE_ICON = "ledger_draft_icon"
        private const val STATE_ASSETS = "ledger_draft_assets"
        private const val STATE_FUTURE = "ledger_draft_future"

        fun newCreateInstance() = LedgerSetupFragment()

        fun newEditInstance(ledgerId: Long) = LedgerSetupFragment().apply {
            arguments = Bundle().apply { putLong(ARG_LEDGER_ID, ledgerId) }
        }
    }

    private lateinit var database: DatabaseHelper
    private lateinit var nameInput: EditText
    private lateinit var titleView: TextView
    private lateinit var iconView: ImageView
    private lateinit var accountContainer: LinearLayout
    private lateinit var accountCount: TextView
    private lateinit var selectAllButton: MaterialCheckBox
    private lateinit var futureSwitch: com.google.android.material.materialswitch.MaterialSwitch
    private lateinit var saveButton: com.google.android.material.button.MaterialButton
    private lateinit var previewPanel: View
    private lateinit var previewText: TextView
    private var selectedIconName = "tabler_book"
    private val selectedAssetIds = linkedSetOf<Long>()
    private var initialAssetIds = emptySet<Long>()
    private var includeFuture = true
    private var initialIncludeFuture = true
    private var initialName = ""
    private var initialIcon = "tabler_book"
    private var previewVisible = false
    private var submitting = false
    private var saved = false
    private var pendingEditPreview: DatabaseHelper.AssetAvailabilityChangePreview? = null
    private var pendingCreatePreview: DatabaseHelper.NewLedgerAvailabilityPreview? = null
    private var iconPicker: Dialog? = null
    private var discardDialog: AlertDialog? = null
    private var closeBackCallback: OnBackPressedCallback? = null

    private val editingLedgerId: Long?
        get() = arguments?.getLong(ARG_LEDGER_ID, -1L)?.takeIf { it > 0L }

    private val isCreate: Boolean get() = editingLedgerId == null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_ledger_setup, container, false)
        database = DatabaseHelper(requireContext())
        nameInput = root.findViewById(R.id.ledger_setup_name)
        titleView = root.findViewById(R.id.ledger_setup_title)
        iconView = root.findViewById(R.id.ledger_setup_icon)
        accountContainer = root.findViewById(R.id.ledger_setup_accounts)
        accountCount = root.findViewById(R.id.ledger_setup_accounts_title)
        selectAllButton = root.findViewById(R.id.ledger_setup_toggle_all)
        futureSwitch = root.findViewById(R.id.ledger_setup_future)
        saveButton = root.findViewById(R.id.button_ledger_setup_save)
        previewPanel = root.findViewById(R.id.ledger_setup_preview)
        previewText = root.findViewById(R.id.ledger_setup_preview_text)

        initializeDraft(state)
        titleView.text = if (isCreate) getString(R.string.ledger_direct_create_title)
            else nameInput.text.toString().ifBlank { initialName }
        root.findViewById<ImageButton>(R.id.button_ledger_setup_back).setOnClickListener { requestClose() }
        root.findViewById<ImageButton>(R.id.ledger_setup_edit_identity).setOnClickListener {
            nameInput.requestFocus()
            (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.showSoftInput(nameInput, InputMethodManager.SHOW_IMPLICIT)
        }
        root.findViewById<View>(R.id.ledger_setup_icon_picker).apply {
            contentDescription = getString(R.string.ledger_setup_change_icon)
            setOnClickListener { openIconPicker() }
        }
        nameInput.doAfterTextChanged {
            clearPendingPreview()
            if (!isCreate) titleView.text = it?.toString()?.ifBlank { initialName } ?: initialName
            updateActions()
        }
        selectAllButton.setOnClickListener {
            clearPendingPreview()
            val activeIds = database.getAllAssets().mapTo(mutableSetOf()) { it.id }
            if (selectedAssetIds.containsAll(activeIds)) selectedAssetIds.clear()
            else {
                selectedAssetIds.clear()
                selectedAssetIds.addAll(activeIds)
            }
            renderAccounts()
            updateActions()
        }
        futureSwitch.setOnCheckedChangeListener { _, checked ->
            clearPendingPreview()
            includeFuture = checked
            updateActions()
        }
        root.findViewById<View>(R.id.ledger_setup_preview_cancel).setOnClickListener {
            previewVisible = false
            pendingEditPreview = null
            pendingCreatePreview = null
            renderPreview()
            updateActions()
        }
        root.findViewById<View>(R.id.ledger_setup_preview_confirm).setOnClickListener { saveSettings(confirmScope = true) }
        saveButton.setOnClickListener { saveSettings(confirmScope = false) }
        renderIcon()
        renderAccounts()
        renderPreview()
        updateActions()
        return root
    }

    override fun onResume() {
        super.onResume()
        if (closeBackCallback == null) {
            val callback = object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = requestClose()
            }
            closeBackCallback = callback
            requireActivity().onBackPressedDispatcher.addCallback(callback)
        }
    }

    override fun onPause() {
        closeBackCallback?.remove()
        closeBackCallback = null
        super.onPause()
    }

    private fun initializeDraft(state: Bundle?) {
        val ledger = editingLedgerId?.let { id -> database.getLedgers().firstOrNull { it.id == id } }
        if (editingLedgerId != null && ledger == null) {
            parentFragmentManager.popBackStack()
            return
        }
        initialName = ledger?.name.orEmpty()
        initialIcon = ledger?.iconName ?: "tabler_book"
        selectedIconName = initialIcon
        nameInput.setText(initialName)
        initialAssetIds = if (isCreate) database.getNewLedgerDefaultAssetIds()
        else database.getLedgerAvailableAssets(requireNotNull(editingLedgerId)).mapTo(mutableSetOf()) { it.id }
        initialIncludeFuture = if (isCreate) true else database.getLedgerIncludesFutureAssets(requireNotNull(editingLedgerId))
        if (state != null) {
            nameInput.setText(state.getString(STATE_NAME, initialName))
            selectedIconName = state.getString(STATE_ICON, initialIcon) ?: initialIcon
            selectedAssetIds.clear()
            selectedAssetIds.addAll(state.getLongArray(STATE_ASSETS)?.toList() ?: initialAssetIds.toList())
            includeFuture = state.getBoolean(STATE_FUTURE, initialIncludeFuture)
        } else {
            selectedAssetIds.clear()
            selectedAssetIds.addAll(initialAssetIds)
            includeFuture = initialIncludeFuture
        }
        futureSwitch.isChecked = includeFuture
    }

    private fun renderIcon() {
        iconView.setImageResource(
            TablerIconCatalog.resourceId(selectedIconName).takeIf { it != 0 } ?: R.drawable.ic_book
        )
    }

    private fun renderAccounts() {
        val assets = database.getAllAssets()
        selectedAssetIds.retainAll(assets.mapTo(mutableSetOf()) { it.id })
        accountContainer.removeAllViews()
        accountCount.text = getString(R.string.ledger_direct_accounts_count, selectedAssetIds.size, assets.size)
        val allSelected = assets.isNotEmpty() && assets.all { it.id in selectedAssetIds }
        selectAllButton.isChecked = allSelected
        selectAllButton.isEnabled = assets.isNotEmpty()
        selectAllButton.contentDescription =
            getString(if (allSelected) R.string.ledger_direct_clear_all else R.string.ledger_direct_select_all)
        assets.forEach { asset -> accountContainer.addView(accountRow(asset)) }
    }

    private fun accountRow(asset: Asset): View {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            isClickable = true
            isFocusable = true
        }
        val icon = ImageView(context).apply {
            val iconId = TablerIconCatalog.resourceId(asset.categoryIconName).takeIf { it != 0 } ?: R.drawable.ic_book
            setImageResource(iconId)
            imageTintList = androidx.core.content.ContextCompat.getColorStateList(context, R.color.onSurfaceVariant_light)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(com.example.cardtally.util.ThemeColorHelper.resolveThemeAwareResource(context, R.color.surface_container_high))
                cornerRadius = dp(12).toFloat()
            }
        }
        row.addView(icon)
        row.addView(TextView(context).apply {
            text = asset.name
            textSize = 15f
            setTextColor(com.example.cardtally.util.ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurface_light))
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val check = AppCompatCheckBox(context).apply {
            isChecked = asset.id in selectedAssetIds
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(check, LinearLayout.LayoutParams(dp(48), dp(48)))
        row.setOnClickListener {
            clearPendingPreview()
            if (!selectedAssetIds.add(asset.id)) selectedAssetIds.remove(asset.id)
            check.isChecked = asset.id in selectedAssetIds
            renderAccounts()
            updateActions()
        }
        row.contentDescription = "${asset.name}, ${getString(if (asset.id in selectedAssetIds) {
            R.string.ledger_direct_checked
        } else R.string.ledger_direct_unchecked)}"
        return row
    }

    private fun updateActions() {
        if (!::saveButton.isInitialized || saved) return
        val identityChanged = nameInput.text.toString().trim() != initialName.trim() || selectedIconName != initialIcon
        val scopeChanged = selectedAssetIds != initialAssetIds || includeFuture != initialIncludeFuture
        val dirty = identityChanged || scopeChanged
        saveButton.visibility = if (dirty && !previewVisible) View.VISIBLE else View.GONE
        saveButton.isEnabled = !submitting && nameInput.text.toString().isNotBlank()
        saveButton.text = getString(
            when {
                scopeChanged -> R.string.ledger_direct_view_changes
                isCreate -> R.string.ledger_direct_save_create
                else -> R.string.ledger_direct_save_edit
            }
        )
        futureSwitch.isChecked = includeFuture
    }

    private fun saveSettings(confirmScope: Boolean) {
        if (submitting || saved) return
        val name = nameInput.text.toString().trim()
        if (name.isBlank()) {
            nameInput.error = getString(R.string.ledger_direct_name_required)
            nameInput.requestFocus()
            return
        }
        val editPreview = if (isCreate) null else if (confirmScope) pendingEditPreview else database.previewLedgerAssetScope(
            requireNotNull(editingLedgerId), selectedAssetIds, includeFuture
        )
        val createPreview = if (!isCreate) null else if (confirmScope) pendingCreatePreview
            else database.previewNewLedgerAssetScope(selectedAssetIds, includeFuture)
        if (confirmScope && editPreview == null && createPreview == null) return
        val hasScopeChanges = editPreview?.hasChanges ?: createPreview?.hasChanges ?: false
        if (hasScopeChanges && !confirmScope) {
            pendingEditPreview = editPreview
            pendingCreatePreview = createPreview
            previewVisible = true
            previewText.text = buildPreviewText(
                editPreview?.addedNames ?: createPreview?.addedNames.orEmpty(),
                editPreview?.removedNames ?: createPreview?.removedNames.orEmpty()
            )
            renderPreview()
            updateActions()
            return
        }
        submitting = true
        updateActions()
        val success = if (isCreate) {
            val id = database.createLedgerWithSettings(name, selectedIconName, requireNotNull(createPreview))
            if (id != null) LedgerSession.setCurrentId(requireContext(), id)
            id != null
        } else {
            database.saveLedgerSettings(requireNotNull(editingLedgerId), name, selectedIconName, requireNotNull(editPreview))
        }
        submitting = false
        if (success) {
            saved = true
            pendingEditPreview = null
            pendingCreatePreview = null
            hideKeyboard()
            parentFragmentManager.popBackStack()
        } else {
            pendingEditPreview = null
            pendingCreatePreview = null
            previewVisible = false
            renderPreview()
            updateActions()
            Toast.makeText(requireContext(), R.string.ledger_direct_scope_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun buildPreviewText(added: List<String>, removed: List<String>): String = buildList {
        if (added.isNotEmpty()) add(getString(R.string.ledger_direct_preview_added, added.joinToString("、")))
        if (removed.isNotEmpty()) add(getString(R.string.ledger_direct_preview_removed, removed.joinToString("、")))
        add(getString(if (includeFuture) R.string.ledger_direct_preview_future_on else R.string.ledger_direct_preview_future_off))
        add(getString(R.string.ledger_direct_scope_note))
    }.joinToString("\n")

    private fun renderPreview() {
        previewPanel.visibility = if (previewVisible) View.VISIBLE else View.GONE
    }

    private fun clearPendingPreview() {
        if (!previewVisible) return
        previewVisible = false
        pendingEditPreview = null
        pendingCreatePreview = null
        renderPreview()
    }

    private fun openIconPicker() {
        hideKeyboard()
        iconPicker?.dismiss()
        val picker = IconPickerDialog.show(requireContext(), initialSelectedIcon = selectedIconName) { icon ->
            clearPendingPreview()
            selectedIconName = icon ?: "tabler_book"
            renderIcon()
            updateActions()
        }
        iconPicker = picker
        picker.setOnDismissListener { if (iconPicker === picker) iconPicker = null }
    }

    private fun requestClose() {
        if (submitting || discardDialog?.isShowing == true) return
        if (saved || !isDirty()) {
            parentFragmentManager.popBackStack()
            return
        }
        val dialog = AppDialogs.confirm(
            context = requireContext(),
            title = getString(R.string.ledger_setup_discard_title),
            message = getString(R.string.ledger_setup_discard_message),
            confirmLabel = getString(R.string.ledger_setup_discard),
            cancelLabel = getString(R.string.ledger_setup_continue_editing),
            onConfirm = { parentFragmentManager.popBackStack() }
        )
        discardDialog = dialog
        dialog.setOnDismissListener { if (discardDialog === dialog) discardDialog = null }
        dialog.show()
    }

    private fun isDirty(): Boolean =
        nameInput.text.toString().trim() != initialName.trim() || selectedIconName != initialIcon ||
            selectedAssetIds != initialAssetIds || includeFuture != initialIncludeFuture

    private fun hideKeyboard() {
        (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(nameInput.windowToken, 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_NAME, nameInput.text?.toString().orEmpty())
        outState.putString(STATE_ICON, selectedIconName)
        outState.putLongArray(STATE_ASSETS, selectedAssetIds.toLongArray())
        outState.putBoolean(STATE_FUTURE, includeFuture)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        closeBackCallback?.remove()
        closeBackCallback = null
        iconPicker?.dismiss()
        iconPicker = null
        discardDialog?.dismiss()
        discardDialog = null
        super.onDestroyView()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
