package com.example.cardtally.util

import android.content.Context
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.content.Context.INPUT_METHOD_SERVICE
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import androidx.appcompat.app.AlertDialog
import com.example.cardtally.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Shared entry points for ordinary app dialogs.
 *
 * Returns an AlertDialog.Builder subtype so existing create/show/getButton and onShowListener
 * call sites keep their native lifecycle and button behavior.
 */
object AppDialogs {
    @JvmStatic
    fun alertBuilder(context: Context, dangerous: Boolean = false): MaterialAlertDialogBuilder =
        MaterialAlertDialogBuilder(context, if (dangerous) {
            R.style.ThemeOverlay_CardTally_AlertDialog_Danger
        } else {
            R.style.ThemeOverlay_CardTally_AlertDialog
        })

    @JvmStatic
    fun confirm(
        context: Context,
        title: CharSequence,
        message: CharSequence,
        confirmLabel: CharSequence,
        onConfirm: () -> Unit,
        cancelLabel: CharSequence? = null,
        dangerous: Boolean = false
    ): AlertDialog = alertBuilder(context, dangerous)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton(confirmLabel) { _, _ -> onConfirm() }
        .apply { if (cancelLabel != null) setNegativeButton(cancelLabel, null) }
        .create()

    /** One-field input dialog; validation failure keeps the dialog and text in place. */
    @JvmStatic
    fun textInput(
        context: Context,
        title: CharSequence,
        label: CharSequence,
        confirmLabel: CharSequence,
        initialValue: String = "",
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        cancelLabel: CharSequence? = null,
        validate: (String) -> CharSequence? = { null },
        onConfirmed: (String) -> Unit
    ): AlertDialog {
        val field = TextInputEditText(context).apply {
            setText(initialValue)
            this.inputType = inputType
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val input = TextInputLayout(context).apply {
            hint = label
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            val radius = CategorySheetUi.dp(context, 12).toFloat()
            setBoxCornerRadii(radius, radius, radius, radius)
            addView(field, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            setPadding(CategorySheetUi.dp(context, 24), CategorySheetUi.dp(context, 8),
                CategorySheetUi.dp(context, 24), CategorySheetUi.dp(context, 4))
        }
        fun updateHintVisibility() {
            input.isHintEnabled = field.text.isNullOrEmpty()
        }
        updateHintVisibility()
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateHintVisibility()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        val dialog = alertBuilder(context).setTitle(title).setView(input)
            .setPositiveButton(confirmLabel, null)
            .apply { if (cancelLabel != null) setNegativeButton(cancelLabel, null) }
            .create()
        dialog.setOnShowListener {
            var submitted = false
            dialog.window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (submitted) return@setOnClickListener
                val value = field.text?.toString().orEmpty()
                val error = validate(value)
                if (error != null) {
                    input.error = error
                    field.requestFocus()
                    (context.getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                        ?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
                } else {
                    input.error = null
                    submitted = true
                    onConfirmed(value)
                    dialog.dismiss()
                }
            }
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (input.error != null) input.error = null
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
            field.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    true
                } else false
            }
            field.requestFocus()
            field.post {
                (context.getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        return dialog
    }

    /** A single choice commits immediately when tapped and dismisses the sheet. */
    @JvmStatic
    fun singleChoice(
        context: Context,
        title: String,
        options: List<CharSequence>,
        selectedIndex: Int = -1,
        onSelected: (Int) -> Unit
    ): BottomSheetDialog {
        require(options.isNotEmpty())
        require(selectedIndex == -1 || selectedIndex in options.indices)
        return choiceSheet(context, title, options, setOf(selectedIndex), multiple = false) { selected ->
            onSelected(selected.single())
        }
    }

    /** Multi-choice edits a draft; only the confirm action returns the selected indexes. */
    @JvmStatic
    fun multiChoice(
        context: Context,
        title: String,
        options: List<CharSequence>,
        initiallySelected: Set<Int> = emptySet(),
        confirmLabel: String,
        onConfirmed: (Set<Int>) -> Unit
    ): BottomSheetDialog {
        require(options.isNotEmpty())
        require(initiallySelected.all { it in options.indices })
        return choiceSheet(
            context, title, options, initiallySelected, multiple = true,
            confirmLabel = confirmLabel, onCommitted = onConfirmed
        )
    }

    private fun choiceSheet(
        context: Context,
        title: String,
        options: List<CharSequence>,
        initial: Set<Int>,
        multiple: Boolean,
        confirmLabel: String? = null,
        onCommitted: (Set<Int>) -> Unit
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val content = CategorySheetUi.content(context, title) { dialog.dismiss() }
        val draft = initial.toMutableSet()
        options.forEachIndexed { index, label ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = CategorySheetUi.dp(context, 48)
                isClickable = true
                isFocusable = true
                isSelected = index in draft
                setPadding(CategorySheetUi.dp(context, 4), 0, CategorySheetUi.dp(context, 8), 0)
            }
            val mark: android.widget.CompoundButton = if (multiple) CheckBox(context) else RadioButton(context)
            mark.isChecked = index in draft
            mark.isClickable = false
            mark.isFocusable = false
            row.addView(mark, LinearLayout.LayoutParams(CategorySheetUi.dp(context, 48), CategorySheetUi.dp(context, 48)))
            row.addView(CategorySheetUi.text(context, label.toString()), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.contentDescription = label
            row.setOnClickListener {
                if (multiple) {
                    if (!draft.add(index)) draft.remove(index)
                    mark.isChecked = index in draft
                    row.isSelected = index in draft
                } else {
                    onCommitted(setOf(index))
                    dialog.dismiss()
                }
            }
            content.body.addView(row)
        }
        if (multiple && confirmLabel != null) {
            content.footer.addView(CategorySheetUi.button(context, confirmLabel, primary = true) {
                onCommitted(draft.toSet())
                dialog.dismiss()
            })
        }
        dialog.setContentView(content.root)
        dialog.setOnShowListener { CategorySheetUi.configure(dialog, content.root) }
        return dialog
    }
}
