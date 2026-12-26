package com.example.cardtally.adapter

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.example.cardtally.R
import com.example.cardtally.model.AiClarificationAction
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiClarificationField
import com.example.cardtally.util.AiReplyMarkdown
import com.example.cardtally.util.ThemeColorHelper
import com.google.android.material.button.MaterialButton

/** Renders one compact local "needs details / not recorded" card; it never executes a write. */
internal object AiClarificationCardRenderer {
    fun render(
        container: LinearLayout,
        card: AiClarificationCard,
        active: Boolean,
        onAction: ((AiClarificationAction) -> Unit)?,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val context = container.context
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.view_ai_clarification_card, container, false)
        container.addView(root)

        val title = card.description?.takeIf { it.isNotBlank() }
            ?: card.categoryPath?.takeIf { it.isNotBlank() }
            ?: card.type?.let { typeLabel(context, it) }
            ?: context.getString(R.string.ai_clarification_default_title)
        val titleView = root.findViewById<TextView>(R.id.text_ai_clarification_title)
        titleView.text = title
        ViewCompat.setAccessibilityHeading(titleView, true)

        val amountView = root.findViewById<TextView>(R.id.text_ai_clarification_amount)
        val exactAmount = card.amount?.takeIf { it.isNotBlank() }
        val amountHint = card.amountHint?.takeIf { it.isNotBlank() }
        when {
            exactAmount != null -> {
                amountView.visibility = View.VISIBLE
                amountView.text = "¥$exactAmount"
            }
            amountHint != null -> {
                amountView.visibility = View.VISIBLE
                amountView.text = context.getString(R.string.ai_clarification_amount_approx, amountHint)
                amountView.setTextColor(
                    ThemeColorHelper.resolveColor(
                        context, com.google.android.material.R.attr.colorOnSurfaceVariant
                    )
                )
            }
            else -> {
                amountView.visibility = View.GONE
                amountView.text = null
            }
        }

        val summaryParts = buildList {
            card.date?.takeIf { it.isNotBlank() }?.let(::add)
            card.type?.let { add(typeLabel(context, it)) }
            if (card.type != 2) {
                card.categoryPath?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        root.findViewById<TextView>(R.id.text_ai_clarification_summary).apply {
            if (summaryParts.isEmpty()) {
                visibility = View.GONE
                text = null
            } else {
                visibility = View.VISIBLE
                text = summaryParts.joinToString("\u00A0·\u00A0")
            }
        }
        val questionView = root.findViewById<TextView>(R.id.text_ai_clarification_question)
        val question = card.question?.takeIf { it.isNotBlank() }
        if (question == null) {
            questionView.visibility = View.GONE
            questionView.text = null
        } else {
            questionView.visibility = View.VISIBLE
            questionView.text = AiReplyMarkdown.format(context, question)
        }

        val fields = root.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
        fields.removeAllViews()
        val remaining = root.findViewById<TextView>(R.id.text_ai_clarification_remaining)
        val inactive = root.findViewById<TextView>(R.id.text_ai_clarification_inactive)
        val editRecognized = root.findViewById<MaterialButton>(
            R.id.button_ai_clarification_edit_recognized
        )
        val preview = root.findViewById<MaterialButton>(R.id.button_ai_clarification_preview)
        if (!active) {
            remaining.visibility = View.GONE
            fields.visibility = View.GONE
            editRecognized.visibility = View.GONE
            preview.visibility = View.GONE
            inactive.visibility = View.VISIBLE
            inactive.setText(
                if (card.isExpiredAt(nowMillis)) R.string.ai_clarification_expired
                else R.string.ai_clarification_inactive
            )
            return
        }
        inactive.visibility = View.GONE
        val missing = card.missingFields()
        if (missing.isEmpty()) {
            remaining.text = context.getString(R.string.ai_clarification_ready)
        } else {
            remaining.text = context.resources.getQuantityString(
                R.plurals.ai_clarification_remaining_count, missing.size, missing.size
            )
        }
        val optionalAssetResolved = (card.type == 0 || card.type == 1) &&
            AiClarificationField.ASSET !in missing
        val displayFields = if (optionalAssetResolved) {
            listOf(AiClarificationField.ASSET) + missing
        } else missing
        fields.visibility = if (displayFields.isEmpty()) View.GONE else View.VISIBLE
        displayFields.forEach { field ->
            bindField(context, inflater, fields, card, field, onAction)
        }
        if (card.categorySuggested && card.categoryId != null && card.type != 2) {
            fields.visibility = View.VISIBLE
            bindField(
                context, inflater, fields, card, AiClarificationField.CATEGORY, onAction,
                selectedCategoryPath = card.categoryPath,
                isLocalSuggestion = true
            )
        }
        editRecognized.visibility = if (card.isVisionCandidate) View.VISIBLE else View.GONE
        if (card.isVisionCandidate) {
            editRecognized.setOnClickListener {
                onAction?.invoke(AiClarificationAction.EDIT_RECOGNIZED_FIELDS)
            }
        } else {
            editRecognized.setOnClickListener(null)
        }
        preview.visibility = View.VISIBLE
        val ready = missing.isEmpty()
        preview.isEnabled = ready
        preview.alpha = if (ready) 1f else 0.4f
        if (ready) {
            preview.setOnClickListener { onAction?.invoke(AiClarificationAction.PREVIEW) }
        } else {
            preview.setOnClickListener(null)
        }
    }

    private fun bindField(
        context: Context,
        inflater: LayoutInflater,
        container: LinearLayout,
        card: AiClarificationCard,
        field: AiClarificationField,
        onAction: ((AiClarificationAction) -> Unit)?,
        selectedCategoryPath: String? = null,
        isLocalSuggestion: Boolean = false
    ) {
        val row = inflater.inflate(R.layout.view_ai_clarification_field, container, false)
        val label = row.findViewById<TextView>(R.id.text_ai_clarification_field_label)
        val primary = row.findViewById<TextView>(R.id.text_ai_clarification_field_primary)
        val secondary = row.findViewById<TextView>(R.id.text_ai_clarification_field_secondary)
        val labelText: String
        var primaryText: String
        val primaryAction: AiClarificationAction
        var secondaryText: String? = null
        var secondaryAction: AiClarificationAction? = null
        when (field) {
            AiClarificationField.AMOUNT -> {
                labelText = context.getString(R.string.ai_clarification_field_amount)
                val hint = card.amountHint
                if (hint != null) {
                    primaryText = context.getString(R.string.ai_clarification_action_amount_confirm, hint)
                    primaryAction = AiClarificationAction.CONFIRM_AMOUNT_HINT
                    secondaryText = context.getString(R.string.ai_clarification_action_amount_edit)
                    secondaryAction = AiClarificationAction.EDIT_AMOUNT
                } else {
                    primaryText = context.getString(R.string.ai_clarification_action_amount_input)
                    primaryAction = AiClarificationAction.EDIT_AMOUNT
                }
            }
            AiClarificationField.TYPE -> {
                labelText = context.getString(R.string.ai_clarification_field_type)
                primaryText = context.getString(R.string.ai_clarification_action_choose_type)
                primaryAction = AiClarificationAction.CHOOSE_TYPE
            }
            AiClarificationField.DATE -> {
                labelText = context.getString(R.string.ai_clarification_field_date)
                primaryText = context.getString(R.string.ai_clarification_action_choose_date)
                primaryAction = AiClarificationAction.CHOOSE_DATE
            }
            AiClarificationField.CATEGORY -> {
                labelText = context.getString(
                    if (isLocalSuggestion) R.string.ai_clarification_category_suggested_label
                    else R.string.ai_clarification_field_category
                )
                primaryText = selectedCategoryPath?.takeIf { it.isNotBlank() }
                    ?: card.categoryHint?.takeIf { it.isNotBlank() }?.let {
                        context.getString(R.string.ai_clarification_category_hint_action, it)
                    }
                    ?: context.getString(R.string.ai_clarification_action_choose_category)
                primaryAction = AiClarificationAction.CHOOSE_CATEGORY
                if (selectedCategoryPath?.isNotBlank() == true) {
                    secondaryText = context.getString(R.string.ai_clarification_category_change)
                    secondaryAction = AiClarificationAction.CHOOSE_CATEGORY
                }
            }
            AiClarificationField.ASSET -> {
                val hint = card.paymentHint?.takeIf { it.isNotBlank() }
                labelText = when {
                    card.type == 2 -> context.getString(R.string.ai_clarification_field_asset_transfer)
                    card.type == 1 -> context.getString(R.string.ai_clarification_field_asset_income)
                    hint != null -> context.getString(R.string.ai_clarification_payment_source, hint)
                    else -> context.getString(R.string.ai_clarification_field_asset)
                }
                primaryText = when {
                    card.assetId != null -> card.assetName?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.ai_clarification_action_choose_asset)
                    (card.type == 0 || card.type == 1) && card.assetResolved ->
                        context.getString(R.string.ai_preview_edit_unlinked)
                    else -> context.getString(R.string.ai_clarification_action_choose_asset)
                }
                primaryAction = AiClarificationAction.CHOOSE_ASSET
            }
            AiClarificationField.DESTINATION_ASSET -> {
                labelText = context.getString(R.string.ai_clarification_field_destination)
                primaryText = context.getString(R.string.ai_clarification_action_choose_destination)
                primaryAction = AiClarificationAction.CHOOSE_DESTINATION_ASSET
            }
        }
        val blockedReason = when {
            field == AiClarificationField.CATEGORY && card.type == null ->
                context.getString(R.string.ai_clarification_choose_type_first)
            field == AiClarificationField.DESTINATION_ASSET && card.assetId == null ->
                context.getString(R.string.ai_clarification_choose_source_first)
            else -> null
        }
        if (blockedReason != null) primaryText = blockedReason
        val actionable = onAction != null && blockedReason == null
        val actionHint = if (blockedReason != null) {
            blockedReason
        } else {
            context.getString(R.string.ai_clarification_field_action_hint)
        }
        label.text = labelText
        primary.text = primaryText
        primary.isEnabled = actionable
        // The row owns the primary accessible node; the primary value itself is not a separate
        // touch/accessibility target, but keeps its listener so performClick callers still work.
        val primaryClickListener = View.OnClickListener { onAction?.invoke(primaryAction) }
        primary.setOnClickListener(if (actionable) primaryClickListener else null)
        primary.isClickable = false
        primary.isFocusable = false
        row.contentDescription = "$labelText $primaryText $actionHint"
        row.setOnClickListener(if (actionable) primaryClickListener else null)
        row.isEnabled = actionable
        row.isClickable = actionable
        row.isFocusable = actionable
        row.findViewById<View>(R.id.image_ai_clarification_field_chevron).apply {
            setOnClickListener(if (actionable) primaryClickListener else null)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val secondText = secondaryText
        val secondAction = secondaryAction
        if (secondText != null && secondAction != null) {
            secondary.visibility = View.VISIBLE
            secondary.text = secondText
            secondary.contentDescription = "$labelText $secondText"
            secondary.setOnClickListener(
                if (actionable) View.OnClickListener { onAction?.invoke(secondAction) } else null
            )
            secondary.isEnabled = actionable
            secondary.isClickable = actionable
            secondary.isFocusable = actionable
        } else {
            secondary.visibility = View.GONE
            secondary.setOnClickListener(null)
            secondary.isClickable = false
            secondary.isFocusable = false
        }
        container.addView(row)
    }

    private fun typeLabel(context: Context, type: Int): String = context.getString(when (type) {
        1 -> R.string.record_type_income
        2 -> R.string.record_type_transfer
        else -> R.string.record_type_expense
    })
}
