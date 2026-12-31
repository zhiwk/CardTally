package com.example.cardtally

import android.Manifest
import android.app.AlertDialog
import android.app.Dialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.adapter.RecordCategoryTreeAdapter
import com.example.cardtally.adapter.RecordCategoryGroupAdapter
import com.example.cardtally.adapter.CategorySelectorAdapter
import com.example.cardtally.adapter.IconPickerDialog
import com.example.cardtally.adapter.LedgerCalendarAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import com.example.cardtally.model.Record
import com.example.cardtally.state.RecordFormState
import com.example.cardtally.state.RecordEntryValidator
import com.example.cardtally.state.RecordPhotoAttachmentChanges
import com.example.cardtally.state.RecordPhotoCaptureFlow
import com.example.cardtally.state.RecordSheet
import com.example.cardtally.state.RecordType
import com.example.cardtally.database.CategoryTreeOrdering
import com.example.cardtally.util.LedgerDateRange
import com.example.cardtally.util.LedgerPeriodHelper
import com.example.cardtally.util.ThemeColorHelper
import com.example.cardtally.util.TablerIconCatalog
import com.example.cardtally.util.AssetTypeIconCatalog
import com.example.cardtally.util.BankIconCatalog
import com.example.cardtally.util.AmountKeypadController
import com.example.cardtally.util.AmountKeypadCompletionMode
import com.example.cardtally.util.EntryAmountLayoutController
import com.example.cardtally.util.Money
import com.example.cardtally.util.RecordEntryMode
import com.example.cardtally.util.RecordEntryModePreferences
import com.example.cardtally.util.RecordCategoryOrderPreferences
import com.example.cardtally.util.DefaultRecordAssetPreferences
import com.example.cardtally.util.RecordPhotoSettingsHelper
import com.example.cardtally.util.DateSelectionSheet
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.example.cardtally.util.AppDialogs
import java.util.Calendar
import java.util.Locale
import java.io.File
import kotlin.math.roundToInt

open class AddRecordFragment : Fragment() {
    companion object {
        private const val CATEGORY_RESELECTION_REQUIRED = -1L
        private const val KEY_RECORD_ID = "record_id"
        private const val KEY_PENDING_PHOTO_URI = "pending_photo_uri"
        private const val KEY_PHOTO_PERMISSION_PENDING = "photo_permission_pending"
        private const val KEY_INITIAL_FORM_STATE = "initial_form_state"
        private const val KEY_ENTRY_LEDGER_ID = "entry_ledger_id"

        fun newAssetRecordInstance(assetId: Long, ledgerId: Long, date: String): AddRecordFragment {
            val initialState = RecordFormState.DEFAULT.copy(
                selectedDate = date,
                selectedAssetId = assetId,
                expenseAssetId = assetId,
                incomeAssetId = assetId,
                transferSourceAssetId = assetId,
                hasEnteredExpense = true,
                hasEnteredIncome = true,
                hasEnteredTransfer = true
            )
            return newEntryInstance(initialState, ledgerId)
        }

        fun newTransferInstance(sourceAssetId: Long, ledgerId: Long, date: String): AddRecordFragment {
            val initialState = RecordFormState.DEFAULT.copy(
                recordType = RecordType.TRANSFER,
                selectedDate = date,
                selectedAssetId = sourceAssetId,
                transferSourceAssetId = sourceAssetId,
                hasEnteredTransfer = true
            )
            return newEntryInstance(initialState, ledgerId)
        }

        private fun newEntryInstance(initialState: RecordFormState, ledgerId: Long): AddRecordFragment {
            return AddRecordFragment().apply {
                arguments = Bundle().apply {
                    putBundle(KEY_INITIAL_FORM_STATE, Bundle().also(initialState::writeTo))
                    putLong(KEY_ENTRY_LEDGER_ID, ledgerId)
                }
            }
        }
    }

    private lateinit var textDate: TextView
    private lateinit var textAssetValue: TextView
    private var textCategoryValue: TextView? = null
    private var imageCategoryIcon: ImageView? = null
    private lateinit var editAmount: EditText
    private lateinit var editDescription: EditText
    private lateinit var btnTakePhoto: View
    private lateinit var cardPhotoPreview: View
    private lateinit var layoutPhotoThumbnails: LinearLayout
    private lateinit var btnExpense: Button
    private lateinit var btnIncome: Button
    private lateinit var btnTransfer: Button
    private lateinit var btnClose: View
    private lateinit var btnSave: View
    private lateinit var btnSaveAndAdd: View
    private lateinit var rowDate: View
    private lateinit var rowAsset: View
    private lateinit var rowDestinationAsset: View
    private var dividerBeforeDate: View? = null
    private var dividerAfterCategory: View? = null
    private lateinit var textAssetLabel: TextView
    private var rowCategory: View? = null
    private var rowAssetSingle: View? = null
    private var textAssetSingleValue: TextView? = null
    private var textSourceAssetBalance: TextView? = null
    private var textDestinationAssetBalance: TextView? = null
    private var rowFee: View? = null
    private var editFee: EditText? = null
    private var transferAccountsBlock: View? = null
    private lateinit var textDestinationAssetValue: TextView
    private lateinit var databaseHelper: DatabaseHelper
    private lateinit var amountKeypadController: AmountKeypadController
    private var entryAmountLayoutController: EntryAmountLayoutController? = null
    private var rootView: View? = null
    private var isSystemImeVisible = false
    private var imeGlobalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var windowFocusChangeListener: ViewTreeObserver.OnWindowFocusChangeListener? = null

    private var categoryAdapter: RecordCategoryTreeAdapter? = null
    private var quickCategoryAdapter: CategorySelectorAdapter? = null
    private var standardCategoryAdapter: RecordCategoryGroupAdapter? = null
    private var isQuickMode = false
    private var isQuickCategoryMode = false
    private var currentCategories = mutableListOf<Category>()
    private var currentAssets = mutableListOf<Asset>()
    private var archivedEditAssets = emptyMap<Long, Asset>()
    private var currentType = 0
    private var selectedDate: String = ""
    private var selectedCategory: Category? = null
    // No entry means first use. A rejected choice stays blocked until the user picks a leaf.
    private val categoryChoices = mutableMapOf<Int, Long>()
    private var selectedAsset: Asset? = null
    private var selectedDestinationAsset: Asset? = null
    private var expenseAssetId: Long? = null
    private var incomeAssetId: Long? = null
    private var transferSourceAssetId: Long? = null
    private var transferDestinationAssetId: Long? = null
    private var hasEnteredExpense = false
    private var hasEnteredIncome = false
    private var hasEnteredTransfer = false
    private var openSheet = RecordSheet.NONE
    private var pendingCategoryId: Long? = null
    private lateinit var backPressedCallback: OnBackPressedCallback
    private var editingRecordId: Long? = null
    private var editingRecord: Record? = null
    private var archivedEditDialog: androidx.appcompat.app.AlertDialog? = null
    private var photoUris = mutableListOf<String>()
    private var savedPhotoUris = emptyList<String>()

    /** Current record sheet, exposed internally for device interaction tests. */
    internal var activeSheetDialogForTest: BottomSheetDialog? = null
        private set

    internal fun onAssetPickerDialogShown(dialog: BottomSheetDialog) {
        activeSheetDialogForTest = dialog
    }

    internal fun onAssetPickerSelected(assetId: Long, selectDestination: Boolean) {
        val asset = if (assetId == RecordAssetPickerBottomSheetFragment.NO_ASSET_ID) {
            if (currentType == 2 || selectDestination) return
            null
        } else {
            currentAssets.firstOrNull { it.id == assetId } ?: return
        }
        if (selectDestination) selectedDestinationAsset = asset else selectedAsset = asset
        rememberCurrentAssetSelection()
        updateAssetSummary()
        updateTransferRows()
    }

    internal fun onAssetPickerDismissed() {
        openSheet = RecordSheet.NONE
        restoreAmountKeypadAfterSheet()
        activeSheetDialogForTest = null
    }

    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        photoCaptureFlow.onCameraResult(success)
    }
    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        photoCaptureFlow.onPermissionResult(granted)
    }
    private lateinit var photoCaptureFlow: RecordPhotoCaptureFlow

    init {
        photoCaptureFlow = RecordPhotoCaptureFlow(
            createPhotoUri = ::createPhotoUri,
            launchCamera = { uri -> takePhotoLauncher.launch(Uri.parse(uri)) },
            deletePhotoUri = { uri -> deletePhotoUris(listOf(uri)) },
            onPhotoCaptured = { uri ->
                photoUris.add(uri)
                showPhotoPreview()
            },
            onUnavailable = {
                context?.let { Toast.makeText(it, R.string.record_photo_camera_unavailable, Toast.LENGTH_SHORT).show() }
            },
            onPermissionDenied = {
                context?.let { Toast.makeText(it, R.string.record_photo_camera_permission_denied, Toast.LENGTH_SHORT).show() }
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        photoCaptureFlow.restoreState(
            uri = savedInstanceState?.getString(KEY_PENDING_PHOTO_URI),
            permissionRequestPending = savedInstanceState?.getBoolean(KEY_PHOTO_PERMISSION_PENDING) == true
        )
        editingRecordId = when {
            savedInstanceState?.containsKey(KEY_RECORD_ID) == true -> savedInstanceState.getLong(KEY_RECORD_ID)
            arguments?.containsKey(KEY_RECORD_ID) == true -> arguments?.getLong(KEY_RECORD_ID)
            else -> null
        }?.takeIf { it > 0L }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        isQuickCategoryMode = RecordEntryModePreferences.getMode(requireContext()) == RecordEntryMode.QUICK
        // Both modes use the compact entry shell; only their category surface differs.
        isQuickMode = true
        val view = inflater.inflate(R.layout.fragment_add_record_quick, container, false)
        rootView = view

        textDate = view.findViewById(R.id.text_date)
        textAssetValue = view.findViewById(R.id.text_asset_value)
        textSourceAssetBalance = view.findViewById(R.id.text_source_asset_balance)
        textDestinationAssetBalance = view.findViewById(R.id.text_destination_asset_balance)
        textCategoryValue = view.findViewById(R.id.text_category_value)
        imageCategoryIcon = view.findViewById(R.id.image_category_icon)
        editAmount = view.findViewById(R.id.edit_amount)
        editDescription = view.findViewById(R.id.edit_description)
        btnTakePhoto = view.findViewById(R.id.btn_take_photo)
        cardPhotoPreview = view.findViewById(R.id.card_photo_preview)
        layoutPhotoThumbnails = view.findViewById(R.id.layout_photo_thumbnails)
        btnExpense = view.findViewById(R.id.btn_expense)
        btnIncome = view.findViewById(R.id.btn_income)
        btnTransfer = view.findViewById(R.id.btn_transfer)
        btnClose = view.findViewById(R.id.btn_close)
        btnSave = view.findViewById(R.id.keypad_confirm)
        btnSaveAndAdd = view.findViewById(R.id.btn_save_and_add)
        val amountKeypad = view.findViewById<View>(R.id.layout_amount_keypad)
        amountKeypadController = AmountKeypadController(
            requireContext(),
            editAmount,
            amountKeypad,
            normalActions = null,
            alwaysVisible = isQuickMode,
            onConfirm = {
                saveRecord(true)
            },
            completionMode = AmountKeypadCompletionMode.SAVE_RECORD,
            primaryLabel = { getString(if (isEditing()) R.string.record_update else R.string.record_quick_complete) },
            onSecondaryAction = { saveRecord(false, true) },
            // “再记” is a normal action on the record-entry page, including
            // edit mode: save the current record and then open a fresh entry.
            secondaryEnabled = { true }
        ).also { it.bind() }
        rowDate = view.findViewById(R.id.row_date)
        rowAsset = view.findViewById(R.id.row_asset)
        rowDestinationAsset = view.findViewById(R.id.row_destination_asset)
        dividerBeforeDate = view.findViewById(R.id.divider_before_date)
        dividerAfterCategory = view.findViewById(R.id.divider_after_category)
        textAssetLabel = view.findViewById(R.id.text_asset_label)
        rowCategory = view.findViewById(R.id.row_category)
        textDestinationAssetValue = view.findViewById(R.id.text_destination_asset_value)
        rowAssetSingle = view.findViewById(R.id.row_asset_single)
        textAssetSingleValue = view.findViewById(R.id.text_asset_single_value)
        rowFee = view.findViewById(R.id.row_fee)
        editFee = view.findViewById(R.id.edit_fee)
        transferAccountsBlock = view.findViewById(R.id.transfer_accounts_block)
        editFee?.let { fee ->
            amountKeypadController.bindTarget(fee)
            fee.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) prepareNumericTarget()
                false
            }
            fee.setOnClickListener {
                selectNumericTarget(fee)
                updateActiveNumericField()
            }
        }
        rowFee?.setOnClickListener {
            val fee = editFee ?: return@setOnClickListener
            selectNumericTarget(fee)
            updateActiveNumericField()
        }
        editAmount.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) prepareNumericTarget()
            false
        }
        editAmount.setOnClickListener {
            selectNumericTarget(editAmount)
            updateActiveNumericField()
        }
        (editAmount.parent as? View)?.let { amountRow ->
            entryAmountLayoutController = EntryAmountLayoutController(
                amountRow,
                editAmount,
                view.findViewById(R.id.text_amount_prefix)
            ).also { it.attach() }
        }
        view.findViewById<View>(R.id.btn_swap_transfer_assets)?.setOnClickListener {
            val source = selectedAsset
            selectedAsset = selectedDestinationAsset
            selectedDestinationAsset = source
            rememberCurrentAssetSelection()
            updateTransferRows()
        }

        val entryLedgerId = DatabaseHelper(requireContext()).use { helper ->
            editingRecordId?.let(helper::getLedgerIdForRecord)
                ?: arguments?.takeIf { it.containsKey(KEY_ENTRY_LEDGER_ID) }?.getLong(KEY_ENTRY_LEDGER_ID)
        }
        databaseHelper = DatabaseHelper(requireContext(), entryLedgerId)

        view.findViewById<RecyclerView>(R.id.recycler_quick_categories)?.let { quickGrid ->
            val columns = (resources.displayMetrics.widthPixels / resources.displayMetrics.density / 72f)
                .toInt()
                .coerceIn(3, 5)
            quickGrid.layoutManager = GridLayoutManager(requireContext(), columns)
            quickCategoryAdapter = CategorySelectorAdapter(
                emptyList(), null,
                { databaseHelper.buildCategoryPathLabel(it.id) ?: it.name }
            ) { category ->
                chooseCategory(category)
            }
            quickCategoryAdapter?.onAddCategory = ::showQuickAddCategory
            quickGrid.adapter = quickCategoryAdapter
            ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
                0
            ) {
                private var moved = false

                override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
                    if (quickCategoryAdapter?.isCategoryPosition(viewHolder.bindingAdapterPosition) == true)
                        super.getMovementFlags(recyclerView, viewHolder) else 0

                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    val from = viewHolder.adapterPosition
                    val to = target.adapterPosition
                    if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                    if (quickCategoryAdapter?.isCategoryPosition(from) != true || quickCategoryAdapter?.isCategoryPosition(to) != true) return false
                    quickCategoryAdapter?.moveCategory(from, to)
                    moved = true
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

                override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                    super.clearView(recyclerView, viewHolder)
                    if (moved) {
                        RecordCategoryOrderPreferences.saveOrder(
                            requireContext(),
                            currentType,
                            quickMode = true,
                            categoryIds = quickCategoryAdapter?.categoryIdsInOrder().orEmpty()
                        )
                        moved = false
                    }
                }
            }).attachToRecyclerView(quickGrid)
        }
        view.findViewById<RecyclerView>(R.id.recycler_standard_categories)?.let { standardGrid ->
            standardCategoryAdapter = RecordCategoryGroupAdapter(emptyList(), null) { category ->
                chooseCategory(category)
            }
            standardCategoryAdapter?.onAddCategory = ::showQuickAddCategory
            standardGrid.layoutManager = LinearLayoutManager(requireContext())
            standardGrid.adapter = standardCategoryAdapter
            ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN,
                0
            ) {
                private var moved = false

                override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
                    if (standardCategoryAdapter?.isCategoryPosition(viewHolder.bindingAdapterPosition) == true)
                        super.getMovementFlags(recyclerView, viewHolder) else 0

                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    val from = viewHolder.adapterPosition
                    val to = target.adapterPosition
                    if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                    if (standardCategoryAdapter?.isCategoryPosition(from) != true || standardCategoryAdapter?.isCategoryPosition(to) != true) return false
                    standardCategoryAdapter?.moveParent(from, to)
                    moved = true
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

                override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                    super.clearView(recyclerView, viewHolder)
                    if (moved) {
                        RecordCategoryOrderPreferences.saveOrder(
                            requireContext(),
                            currentType,
                            quickMode = false,
                            categoryIds = standardCategoryAdapter?.parentIdsInOrder().orEmpty()
                        )
                        moved = false
                    }
                }
            }).attachToRecyclerView(standardGrid)
        }
        view.findViewById<RecyclerView>(R.id.recycler_quick_categories)?.visibility =
            if (isQuickCategoryMode) View.VISIBLE else View.GONE
        view.findViewById<RecyclerView>(R.id.recycler_standard_categories)?.visibility =
            if (isQuickCategoryMode) View.GONE else View.VISIBLE

        editDescription.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                amountKeypadController.hideForSoftKeyboard()
                updateQuickTransferLayout()
            } else if (openSheet == RecordSheet.NONE) {
                amountKeypadController.restoreAfterSoftKeyboard()
                updateQuickTransferLayout()
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            onSystemImeVisibilityChanged(insets.isVisible(WindowInsetsCompat.Type.ime()))
            insets
        }
        observeSystemImeVisibility(view)
        observeWindowFocus(view)
        ViewCompat.requestApplyInsets(view)


        editingRecord = editingRecordId?.let(databaseHelper::getRecordById)
        val defaultState = editingRecord?.let { record ->
            RecordFormState(
                amountBuffer = Money.formatYuan(record.amount),
                recordType = when (record.type) {
                    1 -> RecordType.INCOME
                    2 -> RecordType.TRANSFER
                    else -> RecordType.EXPENSE
                },
                selectedDate = record.date,
                selectedAssetId = record.assetId,
                selectedDestinationAssetId = record.destinationAssetId,
                selectedCategoryId = record.categoryId,
                description = record.description.orEmpty(),
                feeBuffer = if (record.type == 2 && record.fee > 0.0) Money.formatYuan(record.fee) else "",
                photoUri = record.photoUri,
                photoUris = record.photoUris,
                openSheet = RecordSheet.NONE,
                pendingCategoryId = null
            )
        } ?: RecordFormState.readFrom(
            arguments?.getBundle(KEY_INITIAL_FORM_STATE),
            RecordFormState.DEFAULT.copy(selectedDate = databaseHelper.getCurrentDate())
        )
        val restoredState = RecordFormState.readFrom(savedInstanceState, defaultState)
        currentType = when (restoredState.recordType) {
            RecordType.INCOME -> 1
            RecordType.TRANSFER -> 2
            else -> 0
        }
        selectedDate = restoredState.selectedDate
        openSheet = restoredState.openSheet
        pendingCategoryId = restoredState.pendingCategoryId
        restoreAssetMemory(restoredState)
        editAmount.setText(restoredState.amountBuffer)
        if (isQuickMode && editAmount.text.toString() == getString(R.string.amount_default)) {
            editAmount.setText("")
        }
        editDescription.setText(restoredState.description)
        editFee?.setText(restoredState.feeBuffer)
        photoUris = restoredState.photoUris.toMutableList().ifEmpty {
            restoredState.photoUri?.let { mutableListOf(it) } ?: mutableListOf()
        }
        savedPhotoUris = editingRecord?.photoUris ?: emptyList()
        showPhotoPreview()

        restoredState.expenseCategoryId?.let { categoryChoices[0] = it }
        restoredState.incomeCategoryId?.let { categoryChoices[1] = it }
        if (currentType != 2) restoredState.selectedCategoryId?.let { categoryChoices.putIfAbsent(currentType, it) }
        editingRecord?.let { record ->
            if (record.type != 2) categoryChoices.putIfAbsent(record.type, record.categoryId ?: CATEGORY_RESELECTION_REQUIRED)
        }
        loadCategories(currentType)
        loadAssets()
        if (savedInstanceState != null) {
            restoreSelections(restoredState)
        }
        updateDisplayedDate()
        if (isEditing()) {
            view.findViewById<TextView>(R.id.text_save_label)?.text = getString(R.string.record_update)
            (btnSave as? TextView)?.text = getString(R.string.record_update)
        }
        amountKeypadController.refreshActions()
        updateTypeStyle()
        updateActiveNumericField()

        rowDate.setOnClickListener { showDateSheet() }
        rowAsset.setOnClickListener { showAssetSheet() }
        rowDestinationAsset.setOnClickListener { showAssetSheet(selectDestination = true) }
        rowAssetSingle?.setOnClickListener { showAssetSheet() }
        rowCategory?.setOnClickListener { showCategorySheet() }
        btnTakePhoto.setOnClickListener { takePhoto() }

        btnExpense.setOnClickListener {
            selectRecordType(0)
        }

        btnIncome.setOnClickListener {
            selectRecordType(1)
        }

        btnClose.setOnClickListener { navigateBack() }

        view.post {
            if (openSheet == RecordSheet.NONE) {
                amountKeypadController.selectTarget(editAmount)
            } else {
                view.requestFocus()
                hideSystemIme()
            }
            restoreOpenSheet()
        }
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupBackNavigation()
        parentFragmentManager.setFragmentResultListener(RecordCategoryAddSheetFragment.RESULT, viewLifecycleOwner) { _, result ->
            openSheet = RecordSheet.NONE
            val id = result.getLong("id")
            if (id > 0 && result.getInt("type") == currentType && currentType != 2) {
                categoryChoices[currentType] = id
                loadCategories(currentType)
            }
            restoreAmountKeypadAfterSheet()
        }
        parentFragmentManager.setFragmentResultListener(
            RecordAssetPickerBottomSheetFragment.RESULT_KEY,
            viewLifecycleOwner
        ) { _, result ->
            onAssetPickerSelected(
                result.getLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID),
                result.getBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION)
            )
        }
    }

    private fun selectNumericTarget(target: EditText) {
        prepareNumericTarget()
        amountKeypadController.selectTarget(target)
    }

    private fun selectRecordType(type: Int) {
        if (currentType == type) return

        // Type tabs must leave note-editing mode before changing the quick layout.
        selectNumericTarget(editAmount)
        hideSystemIme()
        rememberCurrentAssetSelection()
        currentType = type
        activateAssetSelectionForCurrentType()
        pendingCategoryId = null
        updateTypeStyle()
        loadCategories(type)
    }

    private fun prepareNumericTarget() {
        editDescription.clearFocus()
        hideSystemIme()
    }

    private fun hideSystemIme() {
        val root = rootView ?: view ?: return
        val inputMethod = requireContext().getSystemService(InputMethodManager::class.java)
        fun hide() {
            val hostActivity = activity ?: return
            inputMethod?.hideSoftInputFromWindow(root.windowToken, 0)
            WindowInsetsControllerCompat(hostActivity.window, root).hide(WindowInsetsCompat.Type.ime())
        }
        hide()
        root.post { hide() }
        root.postDelayed({ hide() }, 250)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        RecordFormState(
            amountBuffer = editAmount.text.toString(),
            recordType = when (currentType) {
                1 -> RecordType.INCOME
                2 -> RecordType.TRANSFER
                else -> RecordType.EXPENSE
            },
            selectedDate = selectedDate,
            selectedAssetId = selectedAsset?.id,
            selectedDestinationAssetId = selectedDestinationAsset?.id,
            selectedCategoryId = selectedCategory?.id,
            expenseCategoryId = categoryChoices[0],
            incomeCategoryId = categoryChoices[1],
            description = editDescription.text.toString(),
            feeBuffer = editFee?.text?.toString().orEmpty(),
            photoUri = photoUris.firstOrNull(),
            photoUris = photoUris,
            openSheet = openSheet,
            pendingCategoryId = pendingCategoryId,
            expenseAssetId = expenseAssetId,
            incomeAssetId = incomeAssetId,
            transferSourceAssetId = transferSourceAssetId,
            transferDestinationAssetId = transferDestinationAssetId,
            hasEnteredExpense = hasEnteredExpense,
            hasEnteredIncome = hasEnteredIncome,
            hasEnteredTransfer = hasEnteredTransfer
        ).writeTo(outState)
        // An editor can become a new-entry form after “再记”. Persist that
        // transition explicitly so restoration cannot fall back to its old id.
        outState.putLong(KEY_RECORD_ID, editingRecordId ?: 0L)
        photoCaptureFlow.pendingUri()?.let { outState.putString(KEY_PENDING_PHOTO_URI, it) }
        outState.putBoolean(
            KEY_PHOTO_PERMISSION_PENDING,
            photoCaptureFlow.permissionRequestPending()
        )
    }

    override fun onResume() {
        super.onResume()
        hideBottomNav()
        if (isEditing()) loadAssets()
        if (parentFragmentManager.findFragmentByTag(RecordCategoryAddSheetFragment.TAG) != null) openSheet = RecordSheet.CATEGORY
        suppressSystemImeForNumericInput()
        if (parentFragmentManager.findFragmentByTag(RecordCategoryAddSheetFragment.TAG) != null) hideAmountKeypad()
    }

    override fun onPause() {
        suppressSystemImeForNumericInput()
        super.onPause()
        showBottomNav()
    }

    private fun updateTypeStyle() {
        val buttons = listOf(btnExpense, btnIncome, btnTransfer)
        buttons.forEach { button ->
            button.setBackgroundResource(android.R.color.transparent)
            button.setTextColor(ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.editorial_text_muted))
            button.setTypeface(null, Typeface.NORMAL)
            button.isSelected = false
        }

        btnTransfer.setOnClickListener {
            selectRecordType(2)
        }
        val selectedButton = when (currentType) {
            1 -> btnIncome
            2 -> btnTransfer
            else -> btnExpense
        }
        selectedButton.setBackgroundResource(R.drawable.bg_record_type_tab_selected)
        selectedButton.setTextColor(ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorOnSurface))
        selectedButton.setTypeface(null, Typeface.BOLD)
        selectedButton.isSelected = true
        updateTransferRows()
    }

    private fun updateTransferRows() {
        val visible = currentType == 2
        transferAccountsBlock?.visibility = if (visible) View.VISIBLE else View.GONE
        rowAssetSingle?.visibility = if (visible) View.GONE else View.VISIBLE
        rowFee?.visibility = if (visible) View.VISIBLE else View.GONE
        rowCategory?.visibility = if (visible) View.GONE else View.VISIBLE
        rootView?.findViewById<View>(R.id.card_quick_categories)?.visibility =
            if (visible) View.GONE else View.VISIBLE
        dividerAfterCategory?.visibility = if (visible) View.GONE else View.VISIBLE
        textAssetLabel.setText(R.string.record_transfer_from_asset)
        updateAssetSummary()
        if (isQuickMode) {
            val destinationSelected = selectedDestinationAsset != null
            textDestinationAssetValue.setTypeface(
                null,
                if (destinationSelected) Typeface.BOLD else Typeface.NORMAL
            )
            textDestinationAssetValue.setTextColor(
                ThemeColorHelper.resolveColor(
                    requireContext(),
                    if (destinationSelected) {
                        com.google.android.material.R.attr.colorOnSurface
                    } else {
                        com.google.android.material.R.attr.colorOnSurfaceVariant
                    }
                )
            )
        }
        updateQuickTransferLayout()
        if (!visible) {
            editFee?.setText("")
            if (::amountKeypadController.isInitialized) {
                amountKeypadController.resetTarget(editAmount)
                updateActiveNumericField()
            }
        }
    }

    private fun updateActiveNumericField() {
        if (!isQuickMode || !::amountKeypadController.isInitialized) return
        val feeActive = amountKeypadController.currentTarget() === editFee
        val activeColor = ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorPrimary)
        val normalColor = ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorOnSurface)
        editAmount.setTextColor(if (feeActive) normalColor else activeColor)
        editFee?.setTextColor(if (feeActive) activeColor else normalColor)
    }

    private fun chooseCategory(category: Category) {
        if (currentType == 2 || category.type != currentType || !isLeafCategory(category)) return
        categoryChoices[currentType] = category.id
        selectedCategory = category
        updateCategorySummary()
    }

    private fun loadCategories(type: Int) {
        quickCategoryAdapter?.showAddCategory = type != 2
        standardCategoryAdapter?.showAddCategory = type != 2
        if (type == 2) {
            currentCategories = mutableListOf()
            selectedCategory = null
            quickCategoryAdapter?.updateCategories(emptyList())
            quickCategoryAdapter?.setSelectedCategoryId(null)
            standardCategoryAdapter?.updateCategories(emptyList())
            standardCategoryAdapter?.setSelectedCategoryId(null)
            updateQuickCategoryEmpty()
            updateCategorySummary()
            return
        }
        currentCategories = databaseHelper.getCategoryTreeByType(type).toMutableList()
        val quickModeCategories = RecordCategoryOrderPreferences.orderForMode(
            requireContext(),
            currentCategories,
            quickMode = true
        )
        val standardModeCategories = standardModeCategoriesInOrder()
        val selectedCategoryId = categoryChoices[type]
        selectedCategory = when {
            selectedCategoryId != null -> quickModeCategories.firstOrNull { it.id == selectedCategoryId }
            else -> RecordCategoryOrderPreferences.firstLeafCategory(
                if (isQuickCategoryMode) quickModeCategories else standardModeCategories
            )
        }
        if (selectedCategoryId != null || selectedCategory != null) {
            categoryChoices[type] = selectedCategory?.id ?: CATEGORY_RESELECTION_REQUIRED
        }
        quickCategoryAdapter?.updateCategories(quickModeCategories)
        quickCategoryAdapter?.setSelectedCategoryId(selectedCategory?.id)
        standardCategoryAdapter?.updateCategories(standardModeCategories)
        standardCategoryAdapter?.setSelectedCategoryId(
            selectedCategory?.id,
            expandParent = !isQuickCategoryMode && (isEditing() || selectedCategoryId != null)
        )
        updateQuickCategoryEmpty()
        updateCategorySummary()
        if (selectedCategoryId != null && selectedCategory != null) {
            val gridId = if (isQuickCategoryMode) R.id.recycler_quick_categories else R.id.recycler_standard_categories
            val index = if (isQuickCategoryMode) quickCategoryAdapter?.categoryIdsInOrder()?.indexOf(selectedCategoryId)
                else standardCategoryAdapter?.let { adapter ->
                    adapter.rootIdForLeaf(selectedCategoryId)?.let { adapter.parentIdsInOrder().indexOf(it) }
                }
            index?.takeIf { it >= 0 }?.let { rootView?.findViewById<RecyclerView>(gridId)?.scrollToPosition(it) }
        }
    }

    private fun updateQuickCategoryEmpty() {
        val grid = rootView?.findViewById<RecyclerView>(
            if (isQuickCategoryMode) R.id.recycler_quick_categories
            else R.id.recycler_standard_categories
        ) ?: return
        val empty = rootView?.findViewById<TextView>(R.id.text_quick_category_empty)
        val count = if (isQuickCategoryMode) {
            quickCategoryAdapter?.itemCount ?: 0
        } else {
            standardCategoryAdapter?.itemCount ?: 0
        }
        grid.visibility = if (count == 0) View.GONE else View.VISIBLE
        empty?.visibility = if (count == 0) View.VISIBLE else View.GONE
    }


    private fun loadAssets() {
        currentAssets = databaseHelper.getLedgerAvailableAssets().toMutableList()
        // Only resolve existing edit selections against archived assets; the picker remains active-only.
        archivedEditAssets = if (isEditing()) databaseHelper.getArchivedAssets().associateBy { it.id } else emptyMap()
        activateAssetSelectionForCurrentType()
        updateTransferRows()
    }

    private fun restoreAssetMemory(state: RecordFormState) {
        expenseAssetId = state.expenseAssetId
        incomeAssetId = state.incomeAssetId
        transferSourceAssetId = state.transferSourceAssetId
        transferDestinationAssetId = state.transferDestinationAssetId
        hasEnteredExpense = state.hasEnteredExpense
        hasEnteredIncome = state.hasEnteredIncome
        hasEnteredTransfer = state.hasEnteredTransfer

        // Bundles saved before per-type selections existed retain only the active type.
        if (state.selectedAssetId != null || state.selectedDestinationAssetId != null) {
            when (state.recordType) {
                RecordType.EXPENSE -> {
                    if (!hasEnteredExpense) {
                        expenseAssetId = state.selectedAssetId
                        hasEnteredExpense = true
                    }
                }
                RecordType.INCOME -> {
                    if (!hasEnteredIncome) {
                        incomeAssetId = state.selectedAssetId
                        hasEnteredIncome = true
                    }
                }
                RecordType.TRANSFER -> {
                    if (!hasEnteredTransfer) {
                        transferSourceAssetId = state.selectedAssetId
                        transferDestinationAssetId = state.selectedDestinationAssetId
                        hasEnteredTransfer = true
                    }
                }
            }
        }
    }

    private fun activateAssetSelectionForCurrentType() {
        when (currentType) {
            1 -> {
                if (!hasEnteredIncome) {
                    hasEnteredIncome = true
                    incomeAssetId = resolveDefaultAssetId(forIncome = true)
                }
                selectedAsset = assetForId(incomeAssetId)
                selectedDestinationAsset = null
            }
            2 -> {
                hasEnteredTransfer = true
                selectedAsset = assetForId(transferSourceAssetId)
                selectedDestinationAsset = assetForId(transferDestinationAssetId)
            }
            else -> {
                if (!hasEnteredExpense) {
                    hasEnteredExpense = true
                    expenseAssetId = resolveDefaultAssetId(forIncome = false)
                }
                selectedAsset = assetForId(expenseAssetId)
                selectedDestinationAsset = null
            }
        }
    }

    private fun resolveDefaultAssetId(forIncome: Boolean): Long? {
        if (isEditing()) return null
        val ledgerId = databaseHelper.getCurrentLedger()?.id ?: return null
        val assetId = if (forIncome) {
            DefaultRecordAssetPreferences.getIncomeAssetId(requireContext(), ledgerId)
        } else {
            DefaultRecordAssetPreferences.getExpenseAssetId(requireContext(), ledgerId)
        }
        if (assetId != null && assetForId(assetId) == null) {
            if (forIncome) {
                DefaultRecordAssetPreferences.saveIncomeAssetId(requireContext(), null, ledgerId)
            } else {
                DefaultRecordAssetPreferences.saveExpenseAssetId(requireContext(), null, ledgerId)
            }
            return null
        }
        return assetId
    }

    private fun assetForId(assetId: Long?): Asset? {
        if (assetId == null) return null
        return archivedEditAssets[assetId] ?: currentAssets.firstOrNull { it.id == assetId }
    }

    private fun rememberCurrentAssetSelection() {
        when (currentType) {
            1 -> {
                incomeAssetId = selectedAsset?.id
                hasEnteredIncome = true
            }
            2 -> {
                transferSourceAssetId = selectedAsset?.id
                transferDestinationAssetId = selectedDestinationAsset?.id
                hasEnteredTransfer = true
            }
            else -> {
                expenseAssetId = selectedAsset?.id
                hasEnteredExpense = true
            }
        }
    }

    private fun standardModeCategoriesInOrder(): List<Category> {
        val orderedParents = RecordCategoryOrderPreferences.orderForMode(
            requireContext(),
            currentCategories,
            quickMode = false
        )
        return CategoryTreeOrdering.order(orderedParents + currentCategories.filter { it.parentId != null })
    }

    private fun hideAmountKeypad() {
        if (::amountKeypadController.isInitialized) {
            amountKeypadController.hideForModal()
        }
    }

    private fun restoreAmountKeypadAfterSheet() {
        if (::amountKeypadController.isInitialized) {
            amountKeypadController.restoreAfterModal()
        }
        updateQuickTransferLayout()
    }

    private fun updateQuickTransferLayout() {
        if (!isQuickMode) return
        val root = rootView ?: return
        val transferBlock = root.findViewById<View>(R.id.transfer_accounts_block) ?: return
        val categoryCard = root.findViewById<View>(R.id.card_quick_categories) ?: return
        val panel = root.findViewById<View>(R.id.quick_record_panel) ?: return
        val keypad = root.findViewById<View>(R.id.layout_amount_keypad) ?: return
        val transferParams = transferBlock.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val categoryParams = categoryCard.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val panelParams = panel.layoutParams as? ConstraintLayout.LayoutParams ?: return

        if (currentType == 2) {
            // Transfer uses the same content-card chain as income and expense.
            transferParams.height = 0
            transferParams.bottomToTop = panel.id
            transferParams.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            panelParams.topToBottom = ConstraintLayout.LayoutParams.UNSET
        } else {
            // A gone transfer card must not participate in the form's vertical chain.
            panelParams.topToBottom = ConstraintLayout.LayoutParams.UNSET
            categoryParams.bottomToTop = panel.id
        }
        panelParams.bottomToTop = keypad.id
        panelParams.bottomToBottom = ConstraintLayout.LayoutParams.UNSET

        transferBlock.layoutParams = transferParams
        categoryCard.layoutParams = categoryParams
        panel.layoutParams = panelParams
    }

    private fun restoreQuickAmountKeypadAfterImeDismissal() {
        if (!isQuickMode || openSheet != RecordSheet.NONE || !editDescription.hasFocus()) return

        editDescription.clearFocus()
        updateQuickTransferLayout()
        amountKeypadController.selectTarget(amountKeypadController.currentTarget())
        updateActiveNumericField()
    }

    private fun observeSystemImeVisibility(root: View) {
        imeGlobalLayoutListener = ViewTreeObserver.OnGlobalLayoutListener {
            if (!isAdded || view !== root) return@OnGlobalLayoutListener
            val visibleFrame = Rect()
            root.getWindowVisibleDisplayFrame(visibleFrame)
            onSystemImeVisibilityChanged(root.rootView.height - visibleFrame.bottom > 120.dp())
        }
        root.viewTreeObserver.addOnGlobalLayoutListener(imeGlobalLayoutListener)
    }

    private fun onSystemImeVisibilityChanged(imeVisible: Boolean) {
        val imeWasVisible = isSystemImeVisible
        isSystemImeVisible = imeVisible
        if (imeVisible && shouldSuppressSystemImeForNumericInput()) {
            rootView?.post { suppressSystemImeForNumericInput() }
            return
        }
        if (imeWasVisible && !imeVisible) {
            restoreQuickAmountKeypadAfterImeDismissal()
        }
    }

    private fun observeWindowFocus(root: View) {
        windowFocusChangeListener = ViewTreeObserver.OnWindowFocusChangeListener { hasWindowFocus ->
            if (hasWindowFocus) {
                root.post { suppressSystemImeForNumericInput() }
            }
        }
        root.viewTreeObserver.addOnWindowFocusChangeListener(windowFocusChangeListener)
    }

    private fun shouldSuppressSystemImeForNumericInput(): Boolean =
        isQuickMode && openSheet == RecordSheet.NONE && !editDescription.hasFocus()

    private fun suppressSystemImeForNumericInput() {
        if (shouldSuppressSystemImeForNumericInput()) {
            hideSystemIme()
        }
    }

    private fun dismissKeyboardAndClearFocus() {
        view?.clearFocus()
        activity?.currentFocus?.clearFocus()
        hideSystemIme()
    }

    private fun showDateSheet() {
        openSheet = RecordSheet.DATE
        dismissKeyboardAndClearFocus()
        hideAmountKeypad()
        val dialog = DateSelectionSheet.create(requireContext(), selectedDate) { picked ->
            selectedDate = picked
            updateDisplayedDate()
        }
        activeSheetDialogForTest = dialog
        dialog.setOnDismissListener {
            openSheet = RecordSheet.NONE
            restoreAmountKeypadAfterSheet()
            if (activeSheetDialogForTest === dialog) activeSheetDialogForTest = null
        }
        dialog.show()
    }

    private fun showAssetSheet(selectDestination: Boolean = false) {
        openSheet = RecordSheet.ASSET
        dismissKeyboardAndClearFocus()
        hideAmountKeypad()
        val selectedId = if (selectDestination) selectedDestinationAsset?.id else selectedAsset?.id
        RecordAssetPickerBottomSheetFragment.newInstance(
            selectDestination = selectDestination,
            excludedAssetId = if (selectDestination) selectedAsset?.id else selectedDestinationAsset?.id,
            selectedAssetId = selectedId,
            ledgerId = databaseHelper.getCurrentLedger()?.id,
            allowNoAsset = currentType != 2,
            globalAssetScope = currentType == 2
        ).show(parentFragmentManager, RecordAssetPickerBottomSheetFragment.TAG)
    }

    private fun showCategorySheet() {
        openSheet = RecordSheet.CATEGORY
        dismissKeyboardAndClearFocus()
        hideAmountKeypad()
        val dialog = BottomSheetDialog(requireContext())
        activeSheetDialogForTest = dialog
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_record_category, null)
        dialog.setContentView(sheetView)

        val btnCloseSheet = sheetView.findViewById<ImageButton>(R.id.btn_close_sheet)
        val recyclerCategories = sheetView.findViewById<RecyclerView>(R.id.recycler_categories)

        var pendingCategory = pendingCategoryId?.let { id -> currentCategories.firstOrNull { it.id == id } }
            ?: selectedCategory
        pendingCategoryId = pendingCategory?.id
        categoryAdapter = RecordCategoryTreeAdapter(
            currentCategories,
            pendingCategoryId,
            onCategorySelected = { category ->
                pendingCategory = category
                pendingCategoryId = category.id
                chooseCategory(category)
                dialog.dismiss()
            },
            onAddChild = { parent ->
                showAddChildCategoryDialog(parent) { created ->
                    currentCategories = databaseHelper.getCategoryTreeByType(currentType).toMutableList()
                    pendingCategoryId = created.id
                    chooseCategory(created)
                    dialog.dismiss()
                }
            }
        )

        recyclerCategories.layoutManager = LinearLayoutManager(requireContext())
        recyclerCategories.adapter = categoryAdapter

        dialog.setOnDismissListener {
            openSheet = RecordSheet.NONE
            pendingCategoryId = null
            restoreAmountKeypadAfterSheet()
            if (activeSheetDialogForTest === dialog) activeSheetDialogForTest = null
        }
        btnCloseSheet.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showQuickAddCategory() {
        if (currentType == 2 || parentFragmentManager.findFragmentByTag(RecordCategoryAddSheetFragment.TAG) != null) return
        openSheet = RecordSheet.CATEGORY
        dismissKeyboardAndClearFocus()
        hideAmountKeypad()
        val parents = databaseHelper.getRecordCategoryParents(currentType)
        val initial = selectedCategory?.let { standardCategoryAdapter?.rootIdForLeaf(it.id) }
        RecordCategoryAddSheetFragment.newInstance(currentType, initial?.takeIf { id -> parents.any { it.id == id } })
            .showNow(parentFragmentManager, RecordCategoryAddSheetFragment.TAG)
    }

    private fun showAddChildCategoryDialog(parent: Category, onCreated: (Category) -> Unit) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_add_category, null)
        val editName = dialogView.findViewById<EditText>(R.id.edit_category_name)
        val imageIcon = dialogView.findViewById<ImageView>(R.id.image_category_icon)
        var selectedIcon: String? = null
        bindCategoryIcon(imageIcon, selectedIcon)
        imageIcon.setOnClickListener {
            showIconPickerDialog(selectedIcon) { icon ->
                selectedIcon = icon
                bindCategoryIcon(imageIcon, selectedIcon)
            }
        }

        val dialog = AppDialogs.alertBuilder(requireContext())
            .setTitle(R.string.category_add_title)
            .setView(dialogView)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = editName.text.toString().trim()
                if (TextUtils.isEmpty(name)) {
                    Toast.makeText(requireContext(), R.string.category_error_empty_name, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val category = Category(
                    name = name,
                    type = currentType,
                    icon = selectedIcon,
                    parentId = parent.id
                )
                try {
                    val id = databaseHelper.addCategory(category)
                    if (id == -1L) {
                        Toast.makeText(requireContext(), R.string.category_add_failed, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    category.id = id
                    onCreated(category)
                    dialog.dismiss()
                } catch (exception: DatabaseHelper.CategoryOperationException) {
                    Toast.makeText(requireContext(), exception.message ?: getString(R.string.category_add_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun bindCategoryIcon(imageView: ImageView, icon: String?) {
        val resourceId = icon?.let { name ->
            TablerIconCatalog.resourceId(name).takeIf { it != 0 }
                ?: requireContext().resources.getIdentifier(name, "drawable", requireContext().packageName)
        }?.takeIf { it != 0 } ?: R.drawable.ic_category_other
        imageView.setImageResource(resourceId)
    }

    private fun showIconPickerDialog(selectedIcon: String?, onIconSelected: (String?) -> Unit) {
        dismissKeyboardAndClearFocus()
        IconPickerDialog.show(requireContext(), initialSelectedIcon = selectedIcon, onIconSelected = onIconSelected)
    }


    private fun updateDisplayedDate() {
        textDate.text = if (isQuickMode && selectedDate == databaseHelper.getCurrentDate()) {
            getString(R.string.record_date_today)
        } else {
            formatDisplayDate(selectedDate)
        }
    }

    private fun formatDisplayDate(rawDate: String): String {
        val parts = rawDate.split("-")
        return if (parts.size == 3) {
            getString(R.string.record_date_display, parts[1].toInt(), parts[2].toInt())
        } else {
            rawDate
        }
    }

    private fun updateAssetSummary() {
        val noneLabel = R.string.record_asset_no_selection
        val sourceLabel = selectedAsset?.recordAssetLabel(requireContext())
        textAssetSingleValue?.text = sourceLabel ?: getString(noneLabel)
        val sourceSelected = selectedAsset != null
        textAssetValue.text = sourceLabel
            ?: if (currentType == 2) {
                getString(R.string.record_transfer_from_asset_hint)
            } else {
                getString(noneLabel)
            }
        textDestinationAssetValue.text = selectedDestinationAsset?.recordAssetLabel(requireContext())
            ?: getString(R.string.record_transfer_to_asset_hint)
        textSourceAssetBalance?.text = transferBalanceLabel(selectedAsset)
        textDestinationAssetBalance?.text = transferBalanceLabel(selectedDestinationAsset)
        bindTransferAssetIcon(R.id.image_source_asset_icon, selectedAsset)
        bindTransferAssetIcon(R.id.image_destination_asset_icon, selectedDestinationAsset)
        bindTransferAccountVisibility(rowAsset, selectedAsset, R.id.image_source_asset_icon,
            R.id.text_asset_label, R.id.text_source_asset_balance)
        bindTransferAccountVisibility(rowDestinationAsset, selectedDestinationAsset, R.id.image_destination_asset_icon,
            R.id.text_destination_asset_label, R.id.text_destination_asset_balance)
        if (isQuickMode && currentType == 2) {
            textAssetValue.setTypeface(null, if (sourceSelected) Typeface.BOLD else Typeface.NORMAL)
            textAssetValue.setTextColor(
                ThemeColorHelper.resolveColor(
                    requireContext(),
                    if (sourceSelected) {
                        com.google.android.material.R.attr.colorOnSurface
                    } else {
                        com.google.android.material.R.attr.colorOnSurfaceVariant
                    }
                )
            )
        }
    }

    private fun transferBalanceLabel(asset: Asset?): String {
        if (asset == null) return getString(R.string.record_transfer_balance_unselected)
        val number = java.text.NumberFormat.getNumberInstance(Locale.getDefault()).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
            isGroupingUsed = true
        }.format(java.math.BigDecimal(Money.formatYuan(asset.amount)))
        return "¥$number"
    }

    private fun bindTransferAccountVisibility(row: View, asset: Asset?, iconId: Int, labelId: Int, balanceId: Int) {
        val visibility = if (asset == null) View.GONE else View.VISIBLE
        (row.findViewById<ImageView>(iconId).parent as View).visibility = visibility
        row.findViewById<View>(labelId).visibility = visibility
        row.findViewById<TextView>(balanceId).apply {
            this.visibility = visibility
            contentDescription = if (asset == null) null else
                getString(R.string.record_transfer_current_balance, text.toString().removePrefix("¥"))
        }
    }

    private fun bindTransferAssetIcon(viewId: Int, asset: Asset?) {
        val icon = rootView?.findViewById<ImageView>(viewId) ?: return
        val customIcon = asset?.categoryIconName?.takeIf {
            it.isNotBlank() && it !in setOf("tabler_category", "ic_category_other", "ic_asset")
        }?.let(TablerIconCatalog::resourceId)?.takeIf { it != 0 }
        val bank = asset?.let { BankIconCatalog.forCard(it.categoryLabel, it.categoryIconName, it.type) }
        val resource = bank?.iconRes
            ?: asset?.let { AssetTypeIconCatalog.resourceForLabel(it.categoryLabel) }
            ?: customIcon
            ?: when (asset?.type) {
                0 -> R.drawable.tabler_cash
                1 -> R.drawable.tabler_building_bank
                2 -> R.drawable.ic_asset_brand_alipay
                3 -> R.drawable.ic_asset_brand_wechat
                else -> R.drawable.ic_asset
            }
        AssetTypeIconCatalog.bindIcon(icon, resource, 20,
            ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorOnPrimaryContainer))
        (icon.parent as? View)?.backgroundTintList = ColorStateList.valueOf(
            if (AssetTypeIconCatalog.isBrandIcon(resource)) {
                ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.surface_container_lowest)
            } else {
                ThemeColorHelper.resolveColor(requireContext(), com.google.android.material.R.attr.colorPrimaryContainer)
            }
        )
    }

    private fun updateCategorySummary() {
        rootView?.findViewById<View>(R.id.record_category_reselect)?.visibility =
            if (currentType in categoryChoices && selectedCategory == null) View.VISIBLE else View.GONE
        textCategoryValue?.text = selectedCategory?.id?.let(databaseHelper::buildCategoryPathLabel)
            ?: getString(R.string.record_category_unselected)
        imageCategoryIcon?.let { bindCategoryIcon(it, selectedCategory?.icon) }
        quickCategoryAdapter?.setSelectedCategoryId(selectedCategory?.id)
        standardCategoryAdapter?.setSelectedCategoryId(selectedCategory?.id)
    }

    private fun getAssetTypeLabel(type: Int): String {
        return when (type) {
            0 -> getString(R.string.asset_type_cash)
            1 -> getString(R.string.asset_type_bank)
            2 -> getString(R.string.asset_type_alipay)
            3 -> getString(R.string.asset_type_wechat)
            else -> getString(R.string.record_asset_none)
        }
    }

    private fun isLeafCategory(category: Category): Boolean {
        return currentCategories.none { it.parentId == category.id }
    }

    private fun restoreSelections(state: RecordFormState) {
        pendingCategoryId = state.pendingCategoryId?.takeIf { id -> currentCategories.any { it.id == id && isLeafCategory(it) } }
        updateAssetSummary()
        updateTransferRows()
        updateCategorySummary()
    }

    private fun restoreOpenSheet() {
        if (parentFragmentManager.findFragmentByTag(RecordCategoryAddSheetFragment.TAG) != null) {
            openSheet = RecordSheet.CATEGORY
            hideAmountKeypad()
            return
        }
        when (openSheet) {
            RecordSheet.NONE -> Unit
            RecordSheet.DATE -> showDateSheet()
            RecordSheet.ASSET -> showAssetSheet()
            RecordSheet.CATEGORY -> showCategorySheet()
        }
    }

    private fun refreshSelectedLeaf(): Boolean {
        if (currentType == 2) return true
        val selected = selectedCategory ?: return true // Missing selection is handled by RecordEntryValidator.
        val leaf = databaseHelper.getLeafCategoriesByType(currentType).firstOrNull { it.id == selected.id }
        if (leaf != null) {
            selectedCategory = leaf
            return true
        }
        categoryChoices[currentType] = CATEGORY_RESELECTION_REQUIRED
        loadCategories(currentType)
        Toast.makeText(requireContext(), R.string.record_category_reselect, Toast.LENGTH_SHORT).show()
        return false
    }

    private fun saveRecord(shouldReturn: Boolean, openNewEntry: Boolean = false) {
        if (showArchivedEditWarning() || !refreshSelectedLeaf()) return
        val amountStr = editAmount.text.toString().trim()
        val category = if (currentType == 2) "资产转资产" else selectedCategory?.name
        val description = editDescription.text.toString().trim()
        val validation = RecordEntryValidator.validate(
            RecordEntryValidator.Input(
                type = currentType,
                date = selectedDate,
                amount = amountStr,
                fee = editFee?.text?.toString()?.trim().orEmpty(),
                sourceAssetId = selectedAsset?.id,
                destinationAssetId = selectedDestinationAsset?.id,
                hasCategory = category != null,
                categoryIsLeaf = selectedCategory?.let(::isLeafCategory) == true
            ),
            ::evaluateAmountExpression
        )
        val validated = (validation as? RecordEntryValidator.Result.Valid)?.value ?: run {
            val message = when ((validation as RecordEntryValidator.Result.Invalid).error) {
                RecordEntryValidator.Error.DATE_REQUIRED -> R.string.validation_select_date
                RecordEntryValidator.Error.AMOUNT_REQUIRED -> R.string.validation_enter_amount
                RecordEntryValidator.Error.AMOUNT_INVALID -> R.string.validation_enter_valid_amount
                RecordEntryValidator.Error.AMOUNT_ZERO -> R.string.validation_zero_amount
                RecordEntryValidator.Error.FEE_INVALID -> R.string.record_fee_invalid
                RecordEntryValidator.Error.TRANSFER_ASSETS_REQUIRED -> R.string.record_transfer_select_assets
                RecordEntryValidator.Error.TRANSFER_ASSETS_MUST_DIFFER -> R.string.record_transfer_same_asset
                RecordEntryValidator.Error.CATEGORY_REQUIRED ->
                    if (currentType in categoryChoices)
                        R.string.record_category_reselect else R.string.record_category_leaf_required
                RecordEntryValidator.Error.CATEGORY_MUST_BE_LEAF -> R.string.record_category_leaf_required
            }
            Toast.makeText(requireContext(), getString(message), Toast.LENGTH_SHORT).show()
            return
        }
        val amount = validated.amount
        val fee = validated.fee

        val record = Record(
            date = selectedDate,
            amount = amount,
            category = category.orEmpty(),
            categoryId = selectedCategory?.id,
            categoryNameSnapshot = selectedCategory?.name,
            categoryPathSnapshot = selectedCategory?.id?.let(databaseHelper::buildCategoryPathLabel) ?: category.orEmpty(),
            type = currentType,
            description = description,
            fee = fee,
            assetId = selectedAsset?.id,
            destinationAssetId = selectedDestinationAsset?.id,
            assetSource = selectedAsset?.name,
            destinationAssetSource = selectedDestinationAsset?.name,
            photoUri = photoUris.firstOrNull(),
            photoUris = photoUris
        )
        val success = if (isEditing()) {
            val existing = editingRecord ?: return
            record.id = existing.id
            record.sortOrder = existing.sortOrder
            databaseHelper.updateRecord(record) > 0
        } else {
            databaseHelper.addRecord(record) != -1L
        }

        if (success) {
            val oldPhotoUris = editingRecord?.photoUris.orEmpty()
            if (isEditing()) {
                deletePhotoUris(RecordPhotoAttachmentChanges.removedAfterSave(oldPhotoUris, photoUris))
            }
            savedPhotoUris = photoUris.toList()
            Toast.makeText(
                requireContext(),
                getString(if (isEditing()) R.string.toast_update_success else R.string.toast_save_success),
                Toast.LENGTH_SHORT
            ).show()
            if (openNewEntry) {
                openFreshRecord()
            } else if (shouldReturn) {
                navigateBack()
            } else {
                clearAmountAndDescription()
            }
        } else {
            // The account can be archived after the form check but before the write transaction.
            if (showArchivedEditWarning() || !refreshSelectedLeaf()) return
            Toast.makeText(
                requireContext(),
                getString(if (isEditing()) R.string.toast_update_failed else R.string.toast_save_failed),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun showArchivedEditWarning(): Boolean {
        val editingId = editingRecordId ?: return false
        if (archivedEditDialog?.isShowing == true) return true
        val original = databaseHelper.getRecordById(editingId) ?: return false
        val sourceId = when (currentType) {
            1 -> incomeAssetId
            2 -> transferSourceAssetId
            else -> expenseAssetId
        }
        val destinationId = transferDestinationAssetId.takeIf { currentType == 2 }
        val affectedIds = setOfNotNull(original.assetId, original.destinationAssetId, sourceId, destinationId)
        if (affectedIds.isEmpty() || databaseHelper.getArchivedAssets().none { it.id in affectedIds }) return false

        loadAssets()
        archivedEditDialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.record_update)
            .setMessage(R.string.record_edit_archived_asset)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.content_description_back) { _, _ -> navigateBack() }
            .show()
        return true
    }

    private fun isEditing(): Boolean = editingRecordId != null && editingRecord != null

    /** Supports simple left-to-right expressions such as 12+3-1.5. */
    private fun evaluateAmountExpression(expression: String): Double? =
        Money.evaluateYuanExpression(expression)?.let(Money::toMajorDouble)

    private fun clearAmountAndDescription() {
        editAmount.setText(getString(R.string.amount_default))
        editDescription.setText("")
        savedPhotoUris = photoUris.toList()
        photoUris.clear()
        cardPhotoPreview.visibility = View.GONE
        layoutPhotoThumbnails.removeAllViews()
    }

    private fun takePhoto() {
        val maxPhotos = RecordPhotoSettingsHelper.getMaxPhotos(requireContext())
        if (photoUris.size >= maxPhotos) {
            Toast.makeText(requireContext(), getString(R.string.record_photo_limit_reached, maxPhotos), Toast.LENGTH_SHORT).show()
            return
        }

        if (currentType == 2) {
            if (selectedAsset == null || selectedDestinationAsset == null) {
                Toast.makeText(requireContext(), getString(R.string.record_transfer_select_assets), Toast.LENGTH_SHORT).show()
                return
            }
            if (selectedAsset?.id == selectedDestinationAsset?.id) {
                Toast.makeText(requireContext(), getString(R.string.record_transfer_same_asset), Toast.LENGTH_SHORT).show()
                return
            }
        }
        photoCaptureFlow.requestCapture(
            hasCameraPermission = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED,
            requestPermission = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
        )
    }

    private fun createPhotoUri(): String {
        val directory = File(requireContext().filesDir, "record_photos").apply { mkdirs() }
        val photoFile = File(directory, "record_${System.currentTimeMillis()}.jpg")
        try {
            return FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                photoFile
            ).toString()
        } catch (error: Exception) {
            runCatching { if (photoFile.exists()) photoFile.delete() }
            throw error
        }
    }

    private fun showPhotoPreview() {
        val maxPhotos = RecordPhotoSettingsHelper.getMaxPhotos(requireContext())
        rootView?.findViewById<TextView>(R.id.text_photo_count)?.text =
            getString(R.string.record_attachment_count, photoUris.size, maxPhotos)
        layoutPhotoThumbnails.removeAllViews()
        if (photoUris.isEmpty()) {
            cardPhotoPreview.visibility = View.GONE
            return
        }
        val thumbSize = if (isQuickMode) 64.dp() else 88.dp()
        photoUris.forEachIndexed { index, uriString ->
            val frame = FrameLayout(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                    if (index > 0) marginStart = 8.dp()
                }
            }
            val image = ImageView(requireContext()).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = getString(R.string.record_photo_preview_description, index + 1)
                setImageURI(Uri.parse(uriString))
                setOnClickListener { showPhotoFullScreen(uriString) }
            }
            val remove = ImageButton(requireContext()).apply {
                layoutParams = FrameLayout.LayoutParams(24.dp(), 24.dp(), Gravity.TOP or Gravity.END)
                background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_circle_primary_container)
                setImageResource(R.drawable.ic_close)
                imageTintList = ColorStateList.valueOf(
                    ThemeColorHelper.resolveThemeAwareResource(requireContext(), R.color.error_primary)
                )
                contentDescription = getString(R.string.record_photo_delete_description, index + 1)
                setPadding(4.dp(), 4.dp(), 4.dp(), 4.dp())
                setOnClickListener {
                    photoUris.removeAt(index)
                    showPhotoPreview()
                }
            }
            frame.addView(image)
            frame.addView(remove)
            layoutPhotoThumbnails.addView(frame)
        }
        cardPhotoPreview.visibility = View.VISIBLE
    }

    private fun showPhotoFullScreen(uriString: String) {
        val uri = Uri.parse(uriString)
        val dialog = Dialog(requireContext())
        val imageView = ImageView(requireContext()).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageURI(uri)
            setOnClickListener { dialog.dismiss() }
            contentDescription = getString(R.string.record_photo_fullscreen_description)
        }
        dialog.setContentView(imageView)
        dialog.window?.setBackgroundDrawableResource(android.R.color.black)
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).roundToInt()

    private fun deletePhotoUris(uris: Collection<String>) {
        uris.forEach { uriString ->
            runCatching {
                context?.applicationContext?.contentResolver?.delete(Uri.parse(uriString), null, null)
            }
        }
    }

    override fun onDestroyView() {
        archivedEditDialog?.dismiss()
        archivedEditDialog = null
        rootView?.viewTreeObserver?.let { observer ->
            imeGlobalLayoutListener?.let(observer::removeOnGlobalLayoutListener)
            windowFocusChangeListener?.let(observer::removeOnWindowFocusChangeListener)
        }
        imeGlobalLayoutListener = null
        windowFocusChangeListener = null
        entryAmountLayoutController?.detach()
        entryAmountLayoutController = null
        deletePhotoUris(RecordPhotoAttachmentChanges.unsavedForAbandon(savedPhotoUris, photoUris))
        super.onDestroyView()
    }

    private fun setupBackNavigation() {
        backPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBack()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)
    }

    private fun openFreshRecord() {
        rememberCurrentAssetSelection()
        val initialState = RecordFormState.DEFAULT.copy(
            recordType = when (currentType) {
                1 -> RecordType.INCOME
                2 -> RecordType.TRANSFER
                else -> RecordType.EXPENSE
            },
            selectedDate = selectedDate,
            selectedCategoryId = selectedCategory?.id,
            expenseCategoryId = categoryChoices[0],
            incomeCategoryId = categoryChoices[1],
            selectedAssetId = selectedAsset?.id,
            selectedDestinationAssetId = selectedDestinationAsset?.id,
            expenseAssetId = expenseAssetId,
            incomeAssetId = incomeAssetId,
            transferSourceAssetId = transferSourceAssetId,
            transferDestinationAssetId = transferDestinationAssetId,
            hasEnteredExpense = hasEnteredExpense,
            hasEnteredIncome = hasEnteredIncome,
            hasEnteredTransfer = hasEnteredTransfer
        )
        // Keep the fragment owned by the original back-stack transaction.
        // Replacing it without a back-stack entry leaves the replacement on
        // screen when that transaction later restores the calling page.
        editingRecordId = null
        editingRecord = null
        arguments = Bundle(arguments ?: Bundle()).apply {
            remove(KEY_RECORD_ID)
            putBundle(KEY_INITIAL_FORM_STATE, Bundle().also(initialState::writeTo))
            databaseHelper.getCurrentLedger()?.id?.let { putLong(KEY_ENTRY_LEDGER_ID, it) }
        }
        clearAmountAndDescription()
        editAmount.setText("")
        editFee?.setText("")
        openSheet = RecordSheet.NONE
        pendingCategoryId = null
        loadAssets()
        rootView?.findViewById<TextView>(R.id.text_save_label)?.setText(R.string.record_quick_complete)
        amountKeypadController.refreshActions()
        selectNumericTarget(editAmount)
        updateActiveNumericField()
    }

    private fun navigateBack() {
        if (parentFragmentManager.backStackEntryCount > 0) {
            parentFragmentManager.popBackStack()
            return
        }

        // Quick-add can be the root page while Ledger is already checked in
        // the navigation bar. Reselecting it does not invoke its navigation listener.
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, LedgerFragment())
            .commit()
        requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
            .menu.findItem(R.id.nav_ledger).isChecked = true
    }

    private fun hideBottomNav() {
        requireActivity().findViewById<View>(R.id.nav_shell)?.visibility = View.GONE
    }

    private fun showBottomNav() {
        requireActivity().findViewById<View>(R.id.nav_shell)?.visibility = View.VISIBLE
    }
}
