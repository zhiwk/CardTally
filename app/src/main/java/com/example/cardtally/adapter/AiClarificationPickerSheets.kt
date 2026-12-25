package com.example.cardtally.adapter

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.R
import com.example.cardtally.model.Category
import com.example.cardtally.model.AiClarificationAction
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.util.CategorySheetUi
import com.example.cardtally.util.RecordCategoryDisplay
import com.example.cardtally.util.TablerIconCatalog
import com.example.cardtally.util.ThemeColorHelper
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView

/** Local clarification pickers reuse the category sheet shell and record-entry category groups. */
internal object AiClarificationPickerSheets {
    fun showCategories(
        context: Context,
        categories: List<Category>,
        type: Int,
        selectedCategoryId: Long?,
        recommendedCategoryIds: List<Long> = emptyList(),
        preferredSearchText: String? = null,
        onSelected: (Category) -> Unit
    ): BottomSheetDialog {
        lateinit var dialog: BottomSheetDialog
        val content = CategorySheetUi.listContent(context, context.getString(R.string.ai_clarification_category_title)) {
            dialog.cancel()
        }
        val searchRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        val search = EditText(context).apply {
            id = R.id.edit_ai_clarification_category_search
            hint = context.getString(R.string.ai_clarification_category_search_hint)
            textSize = 14f
            minHeight = CategorySheetUi.dp(context, 48)
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setTextColor(CategorySheetUi.color(context, com.google.android.material.R.attr.colorOnSurface))
            setHintTextColor(CategorySheetUi.color(context, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setBackgroundResource(R.drawable.bg_input_surface)
            backgroundTintList = null
            setPadding(CategorySheetUi.dp(context, 12), 0, CategorySheetUi.dp(context, 12), 0)
            contentDescription = context.getString(R.string.ai_clarification_category_search_hint)
        }
        searchRow.addView(search, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val clear = androidx.appcompat.widget.AppCompatImageButton(context).apply {
            id = R.id.button_ai_clarification_category_clear_search
            setImageResource(R.drawable.ic_close)
            imageTintList = android.content.res.ColorStateList.valueOf(
                CategorySheetUi.color(context, com.google.android.material.R.attr.colorOnSurfaceVariant)
            )
            background = selectableBackground(context)
            contentDescription = context.getString(R.string.ai_clarification_category_clear_search)
            visibility = View.GONE
        }
        searchRow.addView(clear, LinearLayout.LayoutParams(
            CategorySheetUi.dp(context, 48), CategorySheetUi.dp(context, 48)
        ))
        content.body.addView(searchRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = CategorySheetUi.dp(context, 8) })

        val empty = CategorySheetUi.text(
            context, context.getString(R.string.ai_clarification_category_empty), 14f
        ).apply {
            id = R.id.text_ai_clarification_category_empty
            gravity = Gravity.CENTER
            visibility = View.GONE
            ViewCompat.setAccessibilityLiveRegion(
                this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE
            )
            setPadding(
                CategorySheetUi.dp(context, 16), CategorySheetUi.dp(context, 24),
                CategorySheetUi.dp(context, 16), CategorySheetUi.dp(context, 24)
            )
        }
        val recycler = RecyclerView(context).apply {
            id = R.id.recycler_ai_clarification_categories
            layoutManager = LinearLayoutManager(context)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isNestedScrollingEnabled = true
        }
        val typed = categories.filter { it.type == type }
        val adapter = RecordCategoryGroupAdapter(typed, selectedCategoryId) { category ->
            onSelected(category)
            dialog.dismiss()
        }.apply {
            showAddCategory = false
        }
        recycler.adapter = adapter
        content.body.addView(empty, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        content.body.addView(recycler, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        fun applyQuery(raw: CharSequence?) {
            val query = raw?.toString()?.trim().orEmpty()
            clear.visibility = if (query.isBlank()) View.GONE else View.VISIBLE
            val filtered = filterCategoryHierarchy(
                typed, query, recommendedCategoryIds, preferredSearchText
            )
            adapter.updateCategories(filtered)
            val hasItems = adapter.itemCount > 0
            empty.visibility = if (hasItems) View.GONE else View.VISIBLE
            recycler.visibility = if (hasItems) View.VISIBLE else View.GONE
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = applyQuery(s)
            override fun afterTextChanged(s: Editable?) = Unit
        })
        clear.setOnClickListener {
            search.text?.clear()
            search.clearFocus()
        }

        dialog = BottomSheetDialog(context)
        dialog.setContentView(content.root)
        dialog.setOnShowListener { CategorySheetUi.configure(dialog, content.root) }
        dialog.show()
        CategorySheetUi.configure(dialog, content.root)
        applyQuery("")
        return dialog
    }

    fun showTypes(
        context: Context,
        selectedType: Int?,
        allowTransfer: Boolean = true,
        onSelected: (Int) -> Unit
    ): BottomSheetDialog {
        lateinit var dialog: BottomSheetDialog
        val content = CategorySheetUi.listContent(context, context.getString(R.string.ai_clarification_type_title)) {
            dialog.cancel()
        }
        val choices = listOf(
            Triple(0, R.string.record_type_expense, "tabler_receipt"),
            Triple(1, R.string.record_type_income, "tabler_coin"),
            Triple(2, R.string.record_type_transfer, "tabler_transfer")
        ).filterNot { (type, _, _) -> type == 2 && !allowTransfer }
        choices.forEach { (type, labelRes, iconName) ->
            val label = context.getString(labelRes)
            val selected = type == selectedType
            val row = MaterialCardView(context).apply {
                id = when (type) {
                    1 -> R.id.ai_clarification_type_income
                    2 -> R.id.ai_clarification_type_transfer
                    else -> R.id.ai_clarification_type_expense
                }
                radius = CategorySheetUi.dp(context, 12).toFloat()
                cardElevation = 0f
                strokeWidth = 0
                setCardBackgroundColor(CategorySheetUi.color(
                    context,
                    if (selected) com.google.android.material.R.attr.colorSecondaryContainer
                    else com.google.android.material.R.attr.colorSurfaceContainerLowest
                ))
                isClickable = true
                isFocusable = true
                minimumHeight = CategorySheetUi.dp(context, 56)
                contentDescription = context.getString(
                    if (selected) R.string.ai_clarification_type_selected
                    else R.string.ai_clarification_type_select, label
                )
                setOnClickListener {
                    onSelected(type)
                    dialog.dismiss()
                }
            }
            val line = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                setPadding(
                    CategorySheetUi.dp(context, 12), CategorySheetUi.dp(context, 8),
                    CategorySheetUi.dp(context, 12), CategorySheetUi.dp(context, 8)
                )
            }
            val icon = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(CategorySheetUi.color(
                        context,
                        if (selected) com.google.android.material.R.attr.colorPrimaryContainer
                        else com.google.android.material.R.attr.colorSurfaceContainerHigh
                    ))
                }
            }
            val iconView = ImageView(context).apply {
                val resource = TablerIconCatalog.resourceId(context, iconName)
                setImageResource(resource.takeIf { it != 0 } ?: R.drawable.tabler_category)
                setColorFilter(CategorySheetUi.color(
                    context,
                    if (selected) com.google.android.material.R.attr.colorOnPrimaryContainer
                    else com.google.android.material.R.attr.colorOnSurfaceVariant
                ))
            }
            icon.addView(iconView, FrameLayout.LayoutParams(
                CategorySheetUi.dp(context, 20), CategorySheetUi.dp(context, 20), Gravity.CENTER
            ))
            line.addView(icon, LinearLayout.LayoutParams(
                CategorySheetUi.dp(context, 40), CategorySheetUi.dp(context, 40)
            ))
            line.addView(CategorySheetUi.text(context, label, 16f).apply {
                setPadding(CategorySheetUi.dp(context, 12), 0, 0, 0)
                setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                line.addView(ImageView(context).apply {
                    setImageResource(R.drawable.tabler_check)
                    setColorFilter(CategorySheetUi.color(context, com.google.android.material.R.attr.colorPrimary))
                    contentDescription = context.getString(R.string.ai_clarification_type_selected, label)
                }, LinearLayout.LayoutParams(
                    CategorySheetUi.dp(context, 20), CategorySheetUi.dp(context, 20)
                ))
            }
            row.addView(line)
            content.body.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = CategorySheetUi.dp(context, 8) })
        }
        dialog = BottomSheetDialog(context)
        dialog.setContentView(content.root)
        dialog.setOnShowListener { CategorySheetUi.configure(dialog, content.root) }
        dialog.show()
        CategorySheetUi.configure(dialog, content.root)
        return dialog
    }

    fun showVisionEditFields(
        context: Context,
        card: AiClarificationCard,
        onSelected: (AiClarificationAction) -> Unit
    ): BottomSheetDialog {
        lateinit var dialog: BottomSheetDialog
        val content = CategorySheetUi.content(
            context, context.getString(R.string.ai_clarification_edit_fields_title)
        ) { dialog.cancel() }
        val unset = context.getString(R.string.ai_clarification_edit_unset)
        val rows = listOf(
            Triple(
                R.id.ai_clarification_edit_amount,
                context.getString(R.string.ai_clarification_field_amount),
                card.amount?.let { "¥$it" } ?: card.amountHint?.let {
                    context.getString(R.string.ai_clarification_edit_amount_candidate, it)
                } ?: unset
            ) to AiClarificationAction.EDIT_AMOUNT,
            Triple(
                R.id.ai_clarification_edit_date,
                context.getString(R.string.ai_clarification_field_date),
                card.date ?: unset
            ) to AiClarificationAction.CHOOSE_DATE,
            Triple(
                R.id.ai_clarification_edit_type,
                context.getString(R.string.ai_clarification_field_type),
                card.type?.let { AiRecordCardBinder.typeLabel(context, it) } ?: unset
            ) to AiClarificationAction.CHOOSE_TYPE,
            Triple(
                R.id.ai_clarification_edit_description,
                context.getString(R.string.ai_clarification_edit_description),
                card.description?.takeIf { it.isNotBlank() } ?: unset
            ) to AiClarificationAction.EDIT_DESCRIPTION,
            Triple(
                R.id.ai_clarification_edit_category,
                context.getString(R.string.ai_clarification_field_category),
                card.categoryPath?.takeIf { it.isNotBlank() }
                    ?: card.categoryHint?.takeIf { it.isNotBlank() }
                        ?.let { context.getString(R.string.ai_clarification_category_hint_value, it) }
                    ?: unset
            ) to AiClarificationAction.CHOOSE_CATEGORY,
            Triple(
                R.id.ai_clarification_edit_asset,
                context.getString(
                    if (card.type == 1) R.string.ai_clarification_field_asset_income
                    else R.string.ai_clarification_field_asset
                ),
                when {
                    card.assetId != null -> card.assetName ?: unset
                    card.assetResolved -> context.getString(R.string.ai_clarification_action_no_asset)
                    !card.paymentHint.isNullOrBlank() ->
                        context.getString(R.string.ai_clarification_edit_asset_hint, card.paymentHint)
                    else -> unset
                }
            ) to AiClarificationAction.CHOOSE_ASSET
        )
        rows.forEachIndexed { index, (entry, action) ->
            val (id, label, value) = entry
            val row = LinearLayout(context).apply {
                this.id = id
                gravity = Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                background = selectableBackground(context)
                setPadding(
                    CategorySheetUi.dp(context, 12), CategorySheetUi.dp(context, 8),
                    CategorySheetUi.dp(context, 12), CategorySheetUi.dp(context, 8)
                )
                isClickable = true
                isFocusable = true
                minimumHeight = CategorySheetUi.dp(context, 56)
                contentDescription = "$label · $value"
                setOnClickListener {
                    onSelected(action)
                    dialog.dismiss()
                }
            }
            row.addView(CategorySheetUi.text(context, label, 14f), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            row.addView(CategorySheetUi.text(context, value, 14f).apply {
                setTextColor(CategorySheetUi.color(
                    context, com.google.android.material.R.attr.colorOnSurfaceVariant
                ))
                gravity = Gravity.END
                maxLines = 2
            }, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = CategorySheetUi.dp(context, 12) })
            row.addView(ImageView(context).apply {
                setImageResource(R.drawable.tabler_chevron_right)
                setColorFilter(CategorySheetUi.color(
                    context, com.google.android.material.R.attr.colorOnSurfaceVariant
                ))
                contentDescription = null
            }, LinearLayout.LayoutParams(
                CategorySheetUi.dp(context, 20), CategorySheetUi.dp(context, 20)
            ).apply { marginStart = CategorySheetUi.dp(context, 8) })
            content.body.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            if (index < rows.lastIndex) {
                val divider = View(context).apply {
                    setBackgroundColor(CategorySheetUi.color(
                        context, com.google.android.material.R.attr.colorOutlineVariant
                    ))
                }
                content.body.addView(divider, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, CategorySheetUi.dp(context, 1)
                ).apply {
                    marginStart = CategorySheetUi.dp(context, 12)
                    marginEnd = CategorySheetUi.dp(context, 12)
                })
            }
        }
        dialog = BottomSheetDialog(context)
        dialog.setContentView(content.root)
        dialog.setOnShowListener { CategorySheetUi.configure(dialog, content.root) }
        dialog.show()
        CategorySheetUi.configure(dialog, content.root)
        return dialog
    }

    private fun filterCategoryHierarchy(
        categories: List<Category>,
        query: String,
        recommendedCategoryIds: List<Long>,
        preferredSearchText: String? = null
    ): List<Category> {
        val paths = RecordCategoryDisplay.paths(categories)
        val parentIds = categories.mapNotNull { it.parentId }.toSet()
        val leaves = categories.filter { it.id !in parentIds }
        val matches = if (query.isBlank()) leaves else leaves.filter { leaf ->
            val path = paths[leaf.id].orEmpty()
            path.contains(query, ignoreCase = true) || leaf.name.contains(query, ignoreCase = true)
        }
        if (matches.isEmpty()) return emptyList()
        val byId = categories.associateBy { it.id }
        val keep = mutableSetOf<Long>()
        val rankByNode = mutableMapOf<Long, Int>()
        val rank = recommendedCategoryIds.withIndex().associate { it.value to it.index }
        // Explicit local candidates outrank any model/platform hint; the hint is only a fallback.
        val preference = preferredSearchText?.trim().orEmpty()
            .takeIf { recommendedCategoryIds.isEmpty() }.orEmpty()
        val preferenceTokens = preference.replace(
            Regex("""账单分类|分类|类别|类型|美食|账单|category|type""", RegexOption.IGNORE_CASE),
            " "
        ).split(Regex("""\s+""")).filter { it.length >= 2 }
        fun preferenceMatch(leaf: Category, path: String): Boolean =
            preference.isNotBlank() && (
                path.contains(preference, ignoreCase = true) ||
                    leaf.name.contains(preference, ignoreCase = true) ||
                    preferenceTokens.any {
                        path.contains(it, ignoreCase = true) ||
                            leaf.name.contains(it, ignoreCase = true)
                    }
                )
        matches.forEach { leaf ->
            val path = paths[leaf.id].orEmpty()
            val priority = rank[leaf.id]
                ?: if (preferenceMatch(leaf, path)) 1000 else Int.MAX_VALUE
            var current: Category? = leaf
            while (current != null) {
                keep.add(current.id)
                rankByNode[current.id] = minOf(rankByNode[current.id] ?: Int.MAX_VALUE, priority)
                current = current.parentId?.let(byId::get)
            }
        }
        val ordered = mutableListOf<Category>()
        fun appendChildren(parentId: Long?) {
            categories.asSequence()
                .filter { it.parentId == parentId && it.id in keep }
                .sortedWith(
                    compareBy<Category> { rankByNode[it.id] ?: Int.MAX_VALUE }
                        .thenBy { it.sortOrder }
                        .thenBy { it.name.lowercase(java.util.Locale.ROOT) }
                        .thenBy { it.id }
                )
                .forEach { category ->
                    ordered += category
                    appendChildren(category.id)
                }
        }
        appendChildren(null)
        return ordered
    }

    private fun selectableBackground(context: Context) =
        context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).let { attrs ->
            attrs.getDrawable(0).also { attrs.recycle() }
        }
}
