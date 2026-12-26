package com.example.cardtally

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.appcompat.widget.SwitchCompat
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.state.AssetFormState
import com.example.cardtally.state.AssetType
import com.example.cardtally.util.AmountKeypadController
import com.example.cardtally.util.AmountKeypadCompletionMode
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.Money
import com.example.cardtally.util.AssetTypeIconCatalog
import com.example.cardtally.util.BankIconCatalog
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.chip.ChipGroup

class AddAssetFragment : Fragment() {
    companion object {
        private const val KEY_ASSET_TYPE = "asset_type"
        private const val KEY_ASSET_TYPE_LABEL = "asset_type_label"
        private const val KEY_ASSET_TYPE_ICON_NAME = "asset_type_icon_name"
        private const val KEY_EDIT_ASSET_ID = "edit_asset_id"

        fun newInstance(type: AssetType): AddAssetFragment {
            return newInstance(type, "", "")
        }

        fun newInstance(type: AssetType, label: String, iconName: String): AddAssetFragment {
            return AddAssetFragment().apply {
                arguments = Bundle().apply {
                    putString(KEY_ASSET_TYPE, type.token)
                    putString(KEY_ASSET_TYPE_LABEL, label)
                    putString(KEY_ASSET_TYPE_ICON_NAME, iconName)
                }
            }
        }

        fun newEditInstance(assetId: Long): AddAssetFragment {
            return AddAssetFragment().apply {
                arguments = Bundle().apply { putLong(KEY_EDIT_ASSET_ID, assetId) }
            }
        }
    }

    private lateinit var editAmount: EditText
    private lateinit var editName: EditText
    private lateinit var chipGroupType: ChipGroup
    private lateinit var btnSave: Button
    private lateinit var switchIncludeTotal: SwitchCompat
    private lateinit var databaseHelper: DatabaseHelper
    private var editingAsset: Asset? = null
    private var originalBalanceMinor: Long? = null
    private var editorDialog: android.app.Dialog? = null
    private var selectedTypeLabel: String? = null
    private var selectedIconName: String? = null
    private val isEditMode: Boolean
        get() = arguments?.getLong(KEY_EDIT_ASSET_ID, 0L) != 0L

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_add_asset, container, false)

        val btnBack = view.findViewById<ImageButton>(R.id.btn_back)
        editAmount = view.findViewById(R.id.edit_amount)
        editName = view.findViewById(R.id.edit_name)
        chipGroupType = view.findViewById(R.id.chip_group_type)
        btnSave = view.findViewById(R.id.btn_save)
        switchIncludeTotal = view.findViewById(R.id.switch_include_total)
        val textTitle = view.findViewById<TextView>(R.id.text_title)
        val btnDelete = view.findViewById<Button>(R.id.btn_delete)
        val keypad = AmountKeypadController(
            requireContext(),
            editAmount,
            view.findViewById(R.id.layout_amount_keypad),
            btnSave,
            onConfirm = {
                btnSave.performClick()
            },
            allowNegative = true,
            completionMode = AmountKeypadCompletionMode.SAVE_ASSET,
            primaryLabel = { btnSave.text.toString() }
        )
        keypad.bind()
        editName.setOnFocusChangeListener { _, focused ->
            if (focused && view.findViewById<View>(R.id.layout_amount_keypad).visibility == View.VISIBLE) {
                keypad.hide()
            }
        }

        databaseHelper = DatabaseHelper(requireContext())
        val loadedAsset = arguments?.getLong(KEY_EDIT_ASSET_ID, 0L)
            ?.takeIf { it != 0L }
            ?.let { id -> databaseHelper.getAllAssets().firstOrNull { it.id == id } }
        // A bank picker round trip can recreate just the view and restore its old input fields.
        if (editingAsset == null) originalBalanceMinor = loadedAsset?.let { Money.toMinor(it.amount) }
        editingAsset = loadedAsset
        if (isEditMode && loadedAsset == null) {
            Toast.makeText(requireContext(), R.string.asset_edit_conflict, Toast.LENGTH_LONG).show()
            view.post { parentFragmentManager.popBackStack() }
            return view
        }
        if (isEditMode) {
            textTitle.text = getString(R.string.asset_title_edit)
            btnSave.text = getString(R.string.asset_update_cta)
            btnDelete.visibility = View.VISIBLE
            btnDelete.setOnClickListener {
                if (editorDialog?.isShowing == true) return@setOnClickListener
                editorDialog = AppDialogs.confirm(
                    requireContext(), getString(R.string.asset_dialog_archive_title),
                    getString(R.string.asset_dialog_archive_message, editingAsset?.name),
                    getString(R.string.asset_dialog_archive_confirm), ::archiveAsset, getString(R.string.dialog_cancel)
                ).also { it.show() }
            }
        }

        val initialType = loadedAsset?.type?.let(AssetType::fromDatabaseValue)
            ?: arguments?.getString(KEY_ASSET_TYPE)
            ?.let { token -> AssetType.values().firstOrNull { it.token == token } }
            ?: AssetType.CASH
        val initialLabel = selectedTypeLabel ?: loadedAsset?.categoryLabel
            ?: arguments?.getString(KEY_ASSET_TYPE_LABEL).orEmpty()
        val initialIconName = selectedIconName ?: loadedAsset?.categoryIconName
            ?: arguments?.getString(KEY_ASSET_TYPE_ICON_NAME).orEmpty()
        val defaultState = AssetFormState(
            loadedAsset?.name.orEmpty(),
            loadedAsset?.let { Money.formatYuan(it.amount) }.orEmpty(),
            initialType,
            initialLabel,
            initialIconName,
            loadedAsset?.includeInTotal ?: true,
            originalBalanceMinor
        )
        val restoredState = AssetFormState.readFrom(
                savedInstanceState,
                defaultState
            )
        applyState(restoredState)
        updateTypePresentation(view, restoredState)

        btnBack.setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        btnSave.setOnClickListener {
            saveAsset()
        }

        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        parentFragmentManager.setFragmentResultListener(BankSelectFragment.RESULT_KEY, viewLifecycleOwner) { _, result ->
            if (BankIconCatalog.isCard(selectedTypeLabel.orEmpty(), currentState().assetType.databaseValue)) {
                selectedIconName = result.getString(BankSelectFragment.RESULT_ICON_NAME) ?: BankIconCatalog.OTHER_ICON_NAME
                updateTypePresentation(view, currentState())
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentState().writeTo(outState)
    }

    override fun onDestroyView() {
        editorDialog?.dismiss()
        editorDialog = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        hideBottomNav()
    }

    override fun onPause() {
        super.onPause()
        showBottomNav()
    }

    private fun saveAsset() {
        val name = editName.text.toString().trim()
        val amountStr = editAmount.text.toString().trim()
        val type = when (chipGroupType.checkedChipId) {
            R.id.chip_cash -> 0
            R.id.chip_bank -> 1
            R.id.chip_alipay -> 2
            R.id.chip_wechat -> 3
            else -> 0
        }

        if (name.isEmpty()) {
            Toast.makeText(requireContext(), getString(R.string.validation_enter_asset_name), Toast.LENGTH_SHORT).show()
            return
        }

        if (amountStr.isEmpty()) {
            Toast.makeText(requireContext(), getString(R.string.validation_enter_amount), Toast.LENGTH_SHORT).show()
            return
        }

        val amount = evaluateAmountExpression(amountStr)
        if (amount == null) {
            Toast.makeText(requireContext(), getString(R.string.validation_enter_valid_amount_edit), Toast.LENGTH_SHORT).show()
            return
        }

        val formState = currentState()
        val asset = (editingAsset ?: Asset()).copy(
            name = name,
            amount = amount,
            type = type,
            categoryLabel = formState.assetTypeLabel,
            categoryIconName = formState.assetTypeIconName,
            includeInTotal = switchIncludeTotal.isChecked
        )
        val saved = if (isEditMode) {
            // Without a baseline, an old restored draft can save metadata only at the live balance.
            val expected = originalBalanceMinor ?: Money.toMinor(amount)
            when (expected?.let { databaseHelper.saveAssetEdit(asset, it) }) {
                DatabaseHelper.AssetEditResult.SAVED -> true
                DatabaseHelper.AssetEditResult.CONFLICT -> {
                    Toast.makeText(requireContext(), R.string.asset_edit_conflict, Toast.LENGTH_LONG).show()
                    return
                }
                else -> false
            }
        } else {
            databaseHelper.addAsset(asset) != -1L
        }
        if (saved) {
            Toast.makeText(
                requireContext(),
                getString(if (isEditMode) R.string.toast_update_success else R.string.asset_toast_add_success),
                Toast.LENGTH_SHORT
            ).show()
            if (isEditMode) {
                parentFragmentManager.popBackStack()
            } else {
                parentFragmentManager.popBackStack("asset_type_select", FragmentManager.POP_BACK_STACK_INCLUSIVE)
            }
        } else {
            Toast.makeText(requireContext(), getString(if (isEditMode) R.string.toast_update_failed else R.string.asset_toast_add_failed), Toast.LENGTH_SHORT).show()
        }
    }

    private fun currentState(): AssetFormState {
        val type = when (chipGroupType.checkedChipId) {
            R.id.chip_bank -> AssetType.BANK
            R.id.chip_alipay -> AssetType.ALIPAY
            R.id.chip_wechat -> AssetType.WECHAT
            else -> AssetType.CASH
        }
        return AssetFormState(
            editName.text.toString(),
            editAmount.text.toString(),
            type,
            selectedTypeLabel.orEmpty(),
            selectedIconName.orEmpty(),
            switchIncludeTotal.isChecked,
            originalBalanceMinor
        )
    }

    private fun evaluateAmountExpression(expression: String): Double? =
        Money.evaluateYuanExpression(expression, allowNegative = true)?.let(Money::toMajorDouble)

    private fun applyState(state: AssetFormState) {
        originalBalanceMinor = state.originalBalanceMinor
        selectedTypeLabel = state.assetTypeLabel
        selectedIconName = state.assetTypeIconName
        editName.setText(state.assetName)
        editAmount.setText(state.assetAmountBuffer)
        chipGroupType.check(
            when (state.assetType) {
                AssetType.CASH -> R.id.chip_cash
                AssetType.BANK -> R.id.chip_bank
                AssetType.ALIPAY -> R.id.chip_alipay
                AssetType.WECHAT -> R.id.chip_wechat
            }
        )
        switchIncludeTotal.isChecked = state.includeInTotal
    }

    private fun updateTypePresentation(view: View, state: AssetFormState) {
        val (fallbackLabel, fallbackIcon) = when (state.assetType) {
            AssetType.CASH -> "现金" to R.drawable.tabler_cash
            AssetType.BANK -> "银行卡" to R.drawable.tabler_building_bank
            AssetType.ALIPAY -> "支付宝" to R.drawable.tabler_brand_alipay
            AssetType.WECHAT -> "微信钱包" to R.drawable.tabler_brand_wechat
        }
        val label = state.assetTypeLabel.ifBlank { fallbackLabel }
        val bank = BankIconCatalog.forCard(label, state.assetTypeIconName, state.assetType.databaseValue)
        val icon = bank?.iconRes ?: AssetTypeIconCatalog.resourceForLabel(label) ?: state.assetTypeIconName.takeIf { it.isNotBlank() }?.let {
            resources.getIdentifier(it, "drawable", requireContext().packageName)
        }?.takeIf { it != 0 } ?: fallbackIcon
        val typeLabel = view.findViewById<TextView>(R.id.text_selected_asset_type)
        typeLabel.text = bank?.let { BankIconCatalog.displayLabel(requireContext(), label, it) } ?: when (label) {
            "现金" -> getString(R.string.asset_type_cash)
            "支付宝" -> getString(R.string.asset_type_alipay)
            "微信钱包", "微信" -> getString(R.string.asset_type_wechat)
            else -> label
        }
        val typeRow = typeLabel.parent as View
        view.findViewById<View>(R.id.asset_bank_chevron).visibility = if (bank != null) View.VISIBLE else View.GONE
        typeRow.isClickable = bank != null
        typeRow.isFocusable = bank != null
        typeRow.contentDescription = bank?.let {
            getString(R.string.bank_change_description, getString(it.nameRes))
        }
        typeRow.setOnClickListener(if (bank == null) null else View.OnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, BankSelectFragment.newInstance(label, returnSelection = true))
                .addToBackStack("bank_change")
                .commit()
        })
        AssetTypeIconCatalog.bindIcon(
            view.findViewById(R.id.image_asset_type), icon, 28,
            com.example.cardtally.util.ThemeColorHelper.resolveThemeAwareResource(
                requireContext(), R.color.warning_primary
            )
        )
    }

    private fun hideBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.GONE
    }

    private fun showBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.VISIBLE
    }

    private fun archiveAsset() {
        editingAsset?.let {
            databaseHelper.archiveAsset(it.id)
            Toast.makeText(requireContext(), R.string.toast_asset_archived, Toast.LENGTH_SHORT).show()
            parentFragmentManager.popBackStack()
        }
    }
}
