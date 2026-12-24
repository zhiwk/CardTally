package com.example.cardtally.adapter

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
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
        val onSurface = ThemeColorHelper.resolveColor(
            context, com.google.android.material.R.attr.colorOnSurface
        )
        val iconContainer = root.findViewById<FrameLayout>(R.id.view_ai_clarification_icon_container)
        iconContainer.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(context, R.color.warning_container)
        )
        val icon = root.findViewById<ImageView>(R.id.image_ai_clarification_icon)
        icon.setImageResource(R.drawable.tabler_clock)
        icon.setColorFilter(onSurface)

        val title = card.description?.takeIf { it.isNotBlank() }
            ?: card.categoryPath?.takeIf { it.isNotBlank() }
            ?: card.type?.let { typeLabel(context, it) }
            ?: context.getString(R.string.ai_clarification_default_title)
        root.findViewById<TextView>(R.id.text_ai_clarification_title).text = title
        val summaryParts = buildList {
            card.date?.takeIf { it.isNotBlank() }?.let(::add)
            card.type?.let { add(typeLabel(context, it)) }
            if (card.type != 2) card.categoryPath?.takeIf { it.isNotBlank() }?.let(::add)
            card.amount?.takeIf { it.isNotBlank() }?.let { add("¥$it") }
        }
        root.findViewById<TextView>(R.id.text_ai_clarification_summary).apply {
            text = if (summaryParts.isEmpty()) {
                context.getString(R.string.ai_clarification_summary_empty)
            } else {
                summaryParts.joinToString("\u00A0·\u00A0")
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
        val preview = root.findViewById<MaterialButton>(R.id.button_ai_clarification_preview)
        if (!active) {
            remaining.visibility = View.GONE
            fields.visibility = View.GONE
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
        fields.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        missing.forEach { field ->
            bindField(context, inflater, fields, card, field, onAction)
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
        onAction: ((AiClarificationAction) -> Unit)?
    ) {
        val row = inflater.inflate(R.layout.view_ai_clarification_field, container, false)
        val label = row.findViewById<TextView>(R.id.text_ai_clarification_field_label)
        val primary = row.findViewById<TextView>(R.id.text_ai_clarification_field_primary)
        val secondary = row.findViewById<TextView>(R.id.text_ai_clarification_field_secondary)
        val labelText: String
        val primaryText: String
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
                labelText = context.getString(R.string.ai_clarification_field_category)
                primaryText = context.getString(R.string.ai_clarification_action_choose_category)
                primaryAction = AiClarificationAction.CHOOSE_CATEGORY
            }
            AiClarificationField.ASSET -> {
                val hint = card.paymentHint?.takeIf { it.isNotBlank() }
                labelText = when {
                    card.type == 2 -> context.getString(R.string.ai_clarification_field_asset_transfer)
                    card.type == 1 -> context.getString(R.string.ai_clarification_field_asset_income)
                    hint != null -> context.getString(R.string.ai_clarification_payment_source, hint)
                    else -> context.getString(R.string.ai_clarification_field_asset)
                }
                primaryText = context.getString(R.string.ai_clarification_action_choose_asset)
                primaryAction = AiClarificationAction.CHOOSE_ASSET
                if (card.type == 0 || card.type == 1) {
                    secondaryText = context.getString(R.string.ai_clarification_action_no_asset)
                    secondaryAction = AiClarificationAction.CHOOSE_NO_ASSET
                }
            }
            AiClarificationField.DESTINATION_ASSET -> {
                labelText = context.getString(R.string.ai_clarification_field_destination)
                primaryText = context.getString(R.string.ai_clarification_action_choose_destination)
                primaryAction = AiClarificationAction.CHOOSE_DESTINATION_ASSET
            }
        }
        label.text = labelText
        primary.text = primaryText
        primary.contentDescription = "$labelText $primaryText"
        primary.setOnClickListener { onAction?.invoke(primaryAction) }
        val secondText = secondaryText
        val secondAction = secondaryAction
        if (secondText != null && secondAction != null) {
            secondary.visibility = View.VISIBLE
            secondary.text = secondText
            secondary.contentDescription = "$labelText $secondText"
            secondary.setOnClickListener { onAction?.invoke(secondAction) }
        } else {
            secondary.visibility = View.GONE
            secondary.setOnClickListener(null)
        }
        container.addView(row)
    }

    private fun typeLabel(context: Context, type: Int): String = context.getString(when (type) {
        1 -> R.string.record_type_income
        2 -> R.string.record_type_transfer
        else -> R.string.record_type_expense
    })
}
