package com.example.cardtally.adapter

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Paint
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.example.cardtally.R
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiRecordChangeFields
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.util.AiReplyMarkdown
import com.example.cardtally.util.IncomeExpenseColorScheme
import com.example.cardtally.util.Money
import com.example.cardtally.util.TablerIconCatalog
import com.example.cardtally.util.ThemeColorHelper
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.roundToInt

/** Shared compact result binder for chat receipts and the native bottom-sheet preview. */
private fun metaSeparator(context: Context): String =
    // Resource whitespace is trimmed by aapt; glue non-breaking spaces to both sides of the
    // separator so a wrapped line can never start or end with a lone middle dot.
    "\u00A0" + context.getString(R.string.ai_card_meta_separator).trim() + "\u00A0"

internal object AiRecordCardBinder {
    private val fallbackCategoryIcons = mapOf(
        "餐饮" to R.drawable.ic_category_food,
        "交通" to R.drawable.ic_category_transport,
        "购物" to R.drawable.ic_category_shopping,
        "娱乐" to R.drawable.ic_category_entertainment,
        "医疗" to R.drawable.ic_category_medical,
        "教育" to R.drawable.ic_category_education,
        "住房" to R.drawable.ic_category_housing,
        "工资" to R.drawable.ic_category_salary,
        "奖金" to R.drawable.ic_category_bonus,
        "其他" to R.drawable.ic_category_other
    )

    fun isZero(amount: String): Boolean =
        Money.parseYuan(amount)?.let { it == 0L } ?: (amount.toDoubleOrNull() == 0.0)

    fun transferRoute(context: Context, snapshot: AiRecordSnapshot): String {
        val from = snapshot.assetName.orEmpty()
        val to = snapshot.destinationAssetName.orEmpty()
        return when {
            from.isNotBlank() && to.isNotBlank() -> context.getString(R.string.ai_card_transfer_route_arrow, from, to)
            else -> listOf(from, to).filter { it.isNotBlank() }.joinToString(" → ")
        }
    }

    fun displayTitle(context: Context, snapshot: AiRecordSnapshot): String =
        if (snapshot.type == 2) {
            transferRoute(context, snapshot).ifBlank { context.getString(R.string.record_type_transfer) }
        } else {
            snapshot.categoryPath.takeIf { it.isNotBlank() }
                ?: snapshot.categoryName.takeIf { it.isNotBlank() }
                ?: snapshot.categoryName
        }

    fun typeLabel(context: Context, type: Int): String = context.getString(when (type) {
        1 -> R.string.record_type_income
        2 -> R.string.record_type_transfer
        else -> R.string.record_type_expense
    })

    fun amountText(context: Context, snapshot: AiRecordSnapshot): String =
        when (snapshot.type) {
            0 -> "-¥${snapshot.amount}"
            1 -> "+¥${snapshot.amount}"
            else -> "¥${snapshot.amount}"
        }

    fun amountColor(context: Context, type: Int): Int = when (type) {
        1 -> IncomeExpenseColorScheme.incomePrimary(context)
        0 -> IncomeExpenseColorScheme.expensePrimary(context)
        else -> ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface)
    }

    fun categoryIconResource(context: Context, snapshot: AiRecordSnapshot): Int {
        if (snapshot.type == 2) return R.drawable.tabler_transfer
        val stored = snapshot.categoryIcon?.takeIf { it.isNotBlank() }
        if (stored != null && stored != "tabler_category" && stored != "ic_category_other") {
            val resource = TablerIconCatalog.resourceId(context, stored)
            if (resource != 0) return resource
        }
        val leafName = snapshot.categoryName.takeIf { it.isNotBlank() }
            ?: snapshot.categoryPath.substringAfterLast(" / ").trim()
        return fallbackCategoryIcons[leafName] ?: R.drawable.ic_category_other
    }

    fun iconContainerColor(context: Context, type: Int): Int = when (type) {
        1 -> IncomeExpenseColorScheme.incomeContainer(context)
        0 -> IncomeExpenseColorScheme.expenseContainer(context)
        else -> ThemeColorHelper.resolveThemeAwareResource(context, R.color.warning_container)
    }

    private fun fieldLabelRes(key: String): Int? = when (key) {
        AiRecordChangeFields.DATE -> R.string.record_detail_date
        AiRecordChangeFields.AMOUNT -> R.string.ai_card_field_amount
        AiRecordChangeFields.TYPE -> R.string.record_detail_type
        AiRecordChangeFields.CATEGORY -> R.string.ai_card_field_category
        AiRecordChangeFields.ASSET -> R.string.ai_card_field_payment_account
        AiRecordChangeFields.DESTINATION_ASSET -> R.string.ai_card_field_destination_asset
        AiRecordChangeFields.FEE -> R.string.record_fee_label
        AiRecordChangeFields.DESCRIPTION -> R.string.record_detail_note
        else -> null
    }

    fun fieldLabel(context: Context, key: String): String =
        fieldLabelRes(key)?.let { context.getString(it) } ?: key

    fun updateSummary(context: Context, changedFields: List<String>): String = when (changedFields.size) {
        0 -> context.getString(R.string.ai_result_modified_generic)
        1 -> context.getString(R.string.ai_result_modified_one, fieldLabel(context, changedFields.single()))
        else -> context.getString(R.string.ai_result_modified_count, changedFields.size)
    }

    private fun diffValue(context: Context, snapshot: AiRecordSnapshot, key: String): String {
        val value = when (key) {
            AiRecordChangeFields.DATE -> snapshot.date
            AiRecordChangeFields.AMOUNT -> amountText(context, snapshot)
            AiRecordChangeFields.TYPE -> typeLabel(context, snapshot.type)
            AiRecordChangeFields.CATEGORY -> displayTitle(context, snapshot)
            AiRecordChangeFields.ASSET -> snapshot.assetName.orEmpty()
            AiRecordChangeFields.DESTINATION_ASSET -> snapshot.destinationAssetName.orEmpty()
            AiRecordChangeFields.FEE -> "¥${snapshot.fee}"
            AiRecordChangeFields.DESCRIPTION -> snapshot.description.orEmpty()
            else -> key
        }
        return value.ifBlank { context.getString(R.string.record_detail_empty) }
    }

    fun bindCompactRecord(
        root: View,
        snapshot: AiRecordSnapshot,
        caption: String = "",
        before: AiRecordSnapshot? = null,
        after: AiRecordSnapshot? = null,
        changedFields: List<String> = emptyList(),
        showCaption: Boolean = true,
        showLedger: Boolean = true,
        assetOnOwnLine: Boolean = false,
        muted: Boolean = false,
        deleted: Boolean = false,
        pendingDelete: Boolean = false,
        detailAction: (() -> Unit)? = null
    ) {
        val context = root.context
        val onSurface = ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariant = ThemeColorHelper.resolveColor(
            context, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        root.setBackgroundResource(
            if (muted || deleted) R.drawable.bg_ai_record_card_muted else R.drawable.bg_ai_record_card
        )
        val captionView = root.findViewById<TextView>(R.id.text_ai_compact_caption)
        if (!showCaption || caption.isBlank()) {
            captionView.visibility = View.GONE
            captionView.text = null
        } else {
            captionView.visibility = View.VISIBLE
            captionView.text = caption
            captionView.setTextColor(
                if (deleted || pendingDelete) ContextCompat.getColor(context, R.color.error_primary)
                else onSurface
            )
        }

        val iconContainer = root.findViewById<FrameLayout>(R.id.view_ai_compact_icon_container)
        iconContainer.backgroundTintList = ColorStateList.valueOf(iconContainerColor(context, snapshot.type))
        val icon = root.findViewById<ImageView>(R.id.image_ai_compact_icon)
        icon.setImageResource(categoryIconResource(context, snapshot))
        icon.setColorFilter(onSurface)

        val categoryView = root.findViewById<TextView>(R.id.text_ai_compact_category)
        categoryView.text = displayTitle(context, snapshot)
        categoryView.setTextColor(if (muted || deleted) onSurfaceVariant else onSurface)

        val noteView = root.findViewById<TextView>(R.id.text_ai_compact_note)
        val note = snapshot.description?.takeIf { it.isNotBlank() }
        if (note == null) {
            noteView.visibility = View.GONE
            noteView.text = null
        } else {
            noteView.visibility = View.VISIBLE
            noteView.text = note
            noteView.maxLines = Int.MAX_VALUE
            noteView.ellipsize = null
            noteView.setTextColor(if (muted || deleted) onSurfaceVariant else onSurface)
        }

        val metaParts = buildList {
            if (showLedger && snapshot.ledgerName.isNotBlank()) {
                add(context.getString(R.string.ai_card_ledger, snapshot.ledgerName))
            }
            if (snapshot.date.isNotBlank()) add(snapshot.date)
            add(typeLabel(context, snapshot.type))
            if (snapshot.type == 2) {
                if (!isZero(snapshot.fee)) {
                    add(context.getString(R.string.record_fee_included, "¥${snapshot.fee}"))
                }
            } else if (!assetOnOwnLine) {
                snapshot.assetName?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
        val meta = metaParts.joinToString(metaSeparator(context))
        val previewAsset = snapshot.assetName
            ?.takeIf { assetOnOwnLine && snapshot.type != 2 && it.isNotBlank() }
        root.findViewById<TextView>(R.id.text_ai_compact_meta).text =
            when {
                previewAsset == null -> meta
                meta.isBlank() -> previewAsset
                else -> "$meta\n$previewAsset"
            }

        val amountView = root.findViewById<TextView>(R.id.text_ai_compact_amount)
        amountView.text = amountText(context, snapshot)
        amountView.setTextColor(if (deleted) onSurface else amountColor(context, snapshot.type))
        if (deleted) {
            amountView.paintFlags = amountView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        } else {
            amountView.paintFlags = amountView.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }

        val diffs = root.findViewById<LinearLayout>(R.id.layout_ai_compact_diffs)
        bindDiffs(diffs, before, after, changedFields)

        val detail = root.findViewById<TextView>(R.id.text_ai_compact_detail_action)
        if (detailAction != null) {
            detail.visibility = View.VISIBLE
            detail.setOnClickListener { detailAction() }
        } else {
            detail.visibility = View.GONE
            detail.setOnClickListener(null)
        }
    }

    /** Chat-only success receipt card; the native preview keeps its existing compact layout. */
    fun bindReceiptCard(
        root: View,
        snapshot: AiRecordSnapshot,
        statusLabel: String,
        before: AiRecordSnapshot? = null,
        after: AiRecordSnapshot? = null,
        changedFields: List<String> = emptyList(),
        deleted: Boolean = false,
        detailAction: (() -> Unit)? = null
    ) {
        val context = root.context
        val onSurface = ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariant = ThemeColorHelper.resolveColor(
            context, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        root.setBackgroundResource(
            if (deleted) R.drawable.bg_ai_receipt_card_muted else R.drawable.bg_ai_receipt_card
        )
        root.findViewById<ImageView>(R.id.image_ai_receipt_status_icon).setColorFilter(onSurfaceVariant)
        root.findViewById<TextView>(R.id.text_ai_compact_caption).apply {
            text = statusLabel
            setTextColor(onSurfaceVariant)
        }
        val detailView = root.findViewById<TextView>(R.id.text_ai_receipt_detail)
        val clickable = !deleted && detailAction != null
        if (clickable) {
            detailView.visibility = View.VISIBLE
            detailView.text = context.getString(R.string.ai_receipt_detail)
        } else {
            detailView.visibility = View.GONE
            detailView.text = null
        }

        val iconContainer = root.findViewById<FrameLayout>(R.id.view_ai_compact_icon_container)
        iconContainer.backgroundTintList = ColorStateList.valueOf(
            if (deleted) ContextCompat.getColor(context, R.color.surface_container_low)
            else iconContainerColor(context, snapshot.type)
        )
        val icon = root.findViewById<ImageView>(R.id.image_ai_compact_icon)
        icon.setImageResource(categoryIconResource(context, snapshot))
        icon.setColorFilter(if (deleted) onSurfaceVariant else onSurface)

        val note = snapshot.description?.takeIf { it.isNotBlank() }
        val typeLabel = typeLabel(context, snapshot.type)
        val primary: String
        val secondary: String?
        if (snapshot.type == 2) {
            primary = note ?: typeLabel
            secondary = if (note != null) typeLabel else null
        } else {
            val categoryTitle = displayTitle(context, snapshot).ifBlank { typeLabel }
            primary = note ?: categoryTitle
            secondary = if (note != null) categoryTitle.takeIf { it != primary } else null
        }
        val titleView = root.findViewById<TextView>(R.id.text_ai_receipt_title)
        titleView.text = primary
        titleView.setTextColor(if (deleted) onSurfaceVariant else onSurface)
        val subtitleText = secondary?.takeIf { it.isNotBlank() && it != primary }
        val subtitleView = root.findViewById<TextView>(R.id.text_ai_receipt_subtitle)
        if (subtitleText == null) {
            subtitleView.visibility = View.GONE
            subtitleView.text = null
        } else {
            subtitleView.visibility = View.VISIBLE
            subtitleView.text = subtitleText
            subtitleView.setTextColor(onSurfaceVariant)
        }

        val amountText = amountText(context, snapshot)
        val amountView = root.findViewById<TextView>(R.id.text_ai_compact_amount)
        amountView.text = amountText
        // Keep deleted amounts high-contrast so the strike-through stays readable.
        amountView.setTextColor(if (deleted) onSurface else amountColor(context, snapshot.type))
        amountView.paintFlags = if (deleted) {
            amountView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        } else {
            amountView.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }

        val diffs = root.findViewById<LinearLayout>(R.id.layout_ai_compact_diffs)
        bindDiffs(diffs, before, after, changedFields)

        val accountText = receiptAccountText(context, snapshot)
        val contextText = receiptContextText(context, snapshot)
        val contextDescription = listOf(snapshot.ledgerName, snapshot.date)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        bindReceiptFooter(root, accountText, contextText, snapshot)

        if (clickable) {
            root.foreground = ContextCompat.getDrawable(context, R.drawable.bg_ai_receipt_touch)
            root.setOnClickListener { detailAction?.invoke() }
        } else {
            root.foreground = null
            root.setOnClickListener(null)
        }
        // Clearing a listener does not reliably clear clickability on an already-bound view.
        root.isClickable = clickable
        root.isFocusable = clickable
        val description = buildList {
            add(statusLabel)
            add(primary)
            if (subtitleText != null) add(subtitleText)
            add(context.getString(R.string.ai_card_field_amount) + " " + amountText)
            add(typeLabel)
            add(accountText.replace("\n", " "))
            if (contextDescription.isNotBlank()) add(contextDescription)
            if (before != null && after != null && changedFields.isNotEmpty()) {
                changedFields.forEach { key ->
                    add(
                        fieldLabel(context, key) + " " +
                            context.getString(R.string.ai_card_label_before) + " " +
                            diffValue(context, before, key) + " " +
                            context.getString(R.string.ai_card_label_after) + " " +
                            diffValue(context, after, key)
                    )
                }
            }
            if (clickable) add(context.getString(R.string.ai_card_view_detail))
        }
        root.contentDescription = description.joinToString(context.getString(R.string.ai_card_list_separator))
    }

    private fun bindReceiptFooter(
        root: View,
        accountText: String,
        contextText: String,
        snapshot: AiRecordSnapshot
    ) {
        val footer = root.findViewById<LinearLayout>(R.id.row_ai_receipt_footer)
        val account = root.findViewById<TextView>(R.id.text_ai_receipt_account)
        val context = root.findViewById<TextView>(R.id.text_ai_receipt_context)
        val onSurfaceVariant = ThemeColorHelper.resolveColor(
            root.context, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        account.text = accountText
        account.setTextColor(onSurfaceVariant)
        account.maxLines = Int.MAX_VALUE
        account.ellipsize = null
        context.text = contextText
        context.setTextColor(onSurfaceVariant)
        context.maxLines = Int.MAX_VALUE
        context.ellipsize = null

        val stackedContext = listOf(snapshot.ledgerName, snapshot.date)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        val density = root.resources.displayMetrics.density
        val minAccountWidth = if (accountText.isBlank()) 0 else (72f * density).roundToInt()
        val footerGap = if (accountText.isBlank()) 0 else (12f * density).roundToInt()
        val minimumUsefulRow = minAccountWidth + footerGap
        val singleLineContextWidth = context.paint.measureText(contextText)

        footer.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val availableWidth = right - left - footer.paddingLeft - footer.paddingRight
            if (availableWidth <= 0) return@addOnLayoutChangeListener
            val horizontal = singleLineContextWidth + minimumUsefulRow <= availableWidth
            val contextNeedsOwnLine = singleLineContextWidth > availableWidth
            val targetOrientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (footer.orientation != targetOrientation) {
                footer.orientation = targetOrientation
            }
            val accountParams = account.layoutParams as LinearLayout.LayoutParams
            val targetAccountWidth = if (horizontal) 0 else LinearLayout.LayoutParams.MATCH_PARENT
            val targetAccountWeight = if (horizontal && accountText.isNotBlank()) 1f else 0f
            if (accountParams.width != targetAccountWidth ||
                accountParams.weight != targetAccountWeight ||
                accountParams.marginEnd != 0
            ) {
                accountParams.width = targetAccountWidth
                accountParams.weight = targetAccountWeight
                accountParams.marginEnd = 0
                account.layoutParams = accountParams
            }
            val contextParams = context.layoutParams as LinearLayout.LayoutParams
            val targetContextWidth = if (horizontal) {
                LinearLayout.LayoutParams.WRAP_CONTENT
            } else {
                LinearLayout.LayoutParams.MATCH_PARENT
            }
            val targetContextMarginStart = if (horizontal) footerGap else 0
            val targetContextMarginTop = if (horizontal || accountText.isBlank()) 0 else (4f * density).roundToInt()
            if (contextParams.width != targetContextWidth ||
                contextParams.marginStart != targetContextMarginStart ||
                contextParams.topMargin != targetContextMarginTop
            ) {
                contextParams.width = targetContextWidth
                contextParams.marginStart = targetContextMarginStart
                contextParams.topMargin = targetContextMarginTop
                context.layoutParams = contextParams
            }
            val targetContextText = if (contextNeedsOwnLine) stackedContext else contextText
            if (context.text.toString() != targetContextText) {
                context.text = targetContextText
            }
        }
    }

    private fun bindDiffs(
        container: LinearLayout,
        before: AiRecordSnapshot?,
        after: AiRecordSnapshot?,
        changedFields: List<String>
    ) {
        container.removeAllViews()
        if (before == null || after == null || changedFields.isEmpty()) {
            container.visibility = View.GONE
            return
        }
        val context = container.context
        container.visibility = View.VISIBLE
        val inflater = LayoutInflater.from(context)
        changedFields.forEach { key ->
            val fieldView = inflater.inflate(R.layout.view_ai_diff_field, container, false)
            val label = fieldLabel(context, key)
            val beforeValue = diffValue(context, before, key)
            val afterValue = diffValue(context, after, key)
            fieldView.findViewById<TextView>(R.id.text_ai_diff_label).text = label
            val beforeView = fieldView.findViewById<TextView>(R.id.text_ai_diff_before)
            val afterView = fieldView.findViewById<TextView>(R.id.text_ai_diff_after)
            beforeView.text = beforeValue
            afterView.text = afterValue
            beforeView.contentDescription = context.getString(R.string.ai_card_label_before) + " " + beforeValue
            afterView.contentDescription = context.getString(R.string.ai_card_label_after) + " " + afterValue
            container.addView(fieldView)
        }
    }

    private fun receiptTransferRoute(snapshot: AiRecordSnapshot): String {
        val from = snapshot.assetName.orEmpty()
        val to = snapshot.destinationAssetName.orEmpty()
        return when {
            from.isNotBlank() && to.isNotBlank() -> "$from\u00A0→\u00A0$to"
            else -> listOf(from, to).filter { it.isNotBlank() }.joinToString("\u00A0→\u00A0")
        }
    }

    private fun receiptAccountText(context: Context, snapshot: AiRecordSnapshot): String {
        if (snapshot.type == 2) {
            val route = receiptTransferRoute(snapshot).ifBlank { typeLabel(context, 2) }
            val fee = if (!isZero(snapshot.fee)) {
                context.getString(R.string.record_fee_included, "¥${snapshot.fee}")
            } else null
            return listOfNotNull(route, fee).joinToString("\n")
        }
        return snapshot.assetName?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.record_asset_no_selection)
    }

    private fun receiptContextText(context: Context, snapshot: AiRecordSnapshot): String = buildList {
        if (snapshot.ledgerName.isNotBlank()) add(snapshot.ledgerName)
        if (snapshot.date.isNotBlank()) add(snapshot.date)
    }.joinToString(metaSeparator(context))

    fun bindQueryRow(root: View, snapshot: AiRecordSnapshot) {
        val context = root.context
        val onSurface = ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface)
        root.findViewById<FrameLayout>(R.id.view_ai_query_row_icon_container).backgroundTintList =
            ColorStateList.valueOf(iconContainerColor(context, snapshot.type))
        val icon = root.findViewById<ImageView>(R.id.image_ai_query_row_icon)
        icon.setImageResource(categoryIconResource(context, snapshot))
        icon.setColorFilter(onSurface)
        root.findViewById<TextView>(R.id.text_ai_query_row_title).text = displayTitle(context, snapshot)
        val meta = buildList {
            if (snapshot.date.isNotBlank()) add(snapshot.date)
            if (snapshot.type != 2) {
                snapshot.assetName?.takeIf { it.isNotBlank() }?.let { add(it) }
            } else if (!isZero(snapshot.fee)) {
                add(context.getString(R.string.record_fee_included, "¥${snapshot.fee}"))
            }
            snapshot.description?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString(metaSeparator(context))
        root.findViewById<TextView>(R.id.text_ai_query_row_meta).text = meta
        val amount = root.findViewById<TextView>(R.id.text_ai_query_row_amount)
        amount.text = amountText(context, snapshot)
        amount.setTextColor(amountColor(context, snapshot.type))
    }
}

internal object AiToolCardRenderer {
    fun render(
        container: LinearLayout,
        message: AiChatMessage,
        onOpenRecord: ((AiRecordSnapshot) -> Unit)? = null,
        processExpanded: Boolean = false,
        onToggleProcess: (() -> Unit)? = null,
        replyFoldable: Boolean = false,
        replyExpanded: Boolean = false,
        onToggleReply: (() -> Unit)? = null,
        display: AiReplyPresentation.ReplyDisplay = AiReplyPresentation.display(container.context, message),
        unconfirmedWriteNotice: Boolean = false,
        clarificationActive: Boolean = false,
        onClarificationAction: ((com.example.cardtally.model.AiClarificationAction) -> Unit)? = null,
        nowMillis: Long = System.currentTimeMillis(),
        queryGroupExpanded: Set<Int> = emptySet(),
        onToggleQueryGroup: ((Int) -> Unit)? = null
    ) {
        container.removeAllViews()
        val context = container.context
        val inflater = LayoutInflater.from(context)
        if (unconfirmedWriteNotice) {
            val notice = inflater.inflate(R.layout.view_ai_tool_status_card, container, false)
            bindStatusCard(
                notice,
                context.getString(R.string.ai_unconfirmed_write_title),
                context.getString(R.string.ai_unconfirmed_write_detail),
                R.drawable.tabler_alert_triangle,
                R.color.warning_container
            )
            container.addView(notice)
        }
        val writeCards = message.toolCards.filter { it.type.isWrite }
        val clarification = message.clarification
        if (AiReplyPresentation.foldsProcessCards(message)) {
            if (clarification != null) {
                AiClarificationCardRenderer.render(
                    container, clarification, clarificationActive, onClarificationAction, nowMillis
                )
            }
            writeCards.forEach { card ->
                renderCard(container, card, message, onOpenRecord, display)
            }
            message.toolCards.filter { it.type == AiToolCardType.AGGREGATE }.forEach { card ->
                renderCard(container, card, message, onOpenRecord, display)
            }
            val intermediate = message.toolCards.filter {
                it.type == AiToolCardType.OPTIONS ||
                    it.type == AiToolCardType.QUERY ||
                    it.type == AiToolCardType.RECORD_READ
            }
            if (intermediate.isNotEmpty()) {
                val stepCount = intermediate.size
                val toggle = inflater.inflate(R.layout.view_ai_process_toggle, container, false)
                val toggleText = toggle.findViewById<TextView>(R.id.text_ai_process_toggle)
                val chevron = toggle.findViewById<ImageView>(R.id.image_ai_process_chevron)
                toggleText.text = context.resources.getQuantityString(
                    if (processExpanded) R.plurals.ai_process_hide_count else R.plurals.ai_process_view_count,
                    stepCount, stepCount
                )
                chevron.setImageResource(
                    if (processExpanded) R.drawable.tabler_chevron_down else R.drawable.tabler_chevron_right
                )
                toggle.contentDescription = context.resources.getQuantityString(
                    if (processExpanded) R.plurals.ai_process_collapse_count else R.plurals.ai_process_expand_count,
                    stepCount, stepCount
                )
                ViewCompat.setStateDescription(
                    toggle,
                    context.getString(if (processExpanded) R.string.ai_disclosure_expanded else R.string.ai_disclosure_collapsed)
                )
                toggle.setOnClickListener { onToggleProcess?.invoke() }
                container.addView(toggle)
                val processContainer = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = if (processExpanded) View.VISIBLE else View.GONE
                }
                container.addView(processContainer, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                intermediate.forEach { card ->
                    renderCard(processContainer, card, message, onOpenRecord, display)
                }
            }
            message.toolCards.filter { it.type == AiToolCardType.STATUS }.forEach { card ->
                renderCard(container, card, message, onOpenRecord, display)
            }
        } else {
            renderQueryAwareCards(
                container, message, onOpenRecord, display,
                queryGroupExpanded, onToggleQueryGroup
            )
        }
        val notice = display.notice
        if (notice != null && !noticeConsumedByStatus(message, notice)) {
            val noticeView = inflater.inflate(R.layout.view_ai_tool_status_card, container, false)
            bindStatusCard(
                noticeView,
                noticeTitle(context, notice),
                noticeDetail(context, notice),
                R.drawable.tabler_alert_triangle,
                R.color.warning_container
            )
            container.addView(noticeView)
        }
        if (replyFoldable) {
            val toggle = inflater.inflate(R.layout.view_ai_reply_toggle, container, false)
            toggle.findViewById<TextView>(R.id.text_ai_reply_toggle).setText(
                if (replyExpanded) R.string.ai_reply_hide else R.string.ai_reply_view
            )
            toggle.findViewById<ImageView>(R.id.image_ai_reply_chevron).setImageResource(
                if (replyExpanded) R.drawable.tabler_chevron_down else R.drawable.tabler_chevron_right
            )
            toggle.contentDescription = context.getString(
                if (replyExpanded) R.string.ai_reply_collapse else R.string.ai_reply_expand
            )
            ViewCompat.setStateDescription(
                toggle,
                context.getString(if (replyExpanded) R.string.ai_disclosure_expanded else R.string.ai_disclosure_collapsed)
            )
            toggle.setOnClickListener { onToggleReply?.invoke() }
            container.addView(toggle)
        }
    }

    private fun isFoldableQuery(card: AiToolCard): Boolean =
        card.type == AiToolCardType.QUERY &&
            card.status == AiToolStatus.SUCCESS &&
            card.query != null &&
            card.query.returnedCount > 0

    /**
     * Read-only query results stay collapsed by default and consecutive query cards from the
     * same message share one compact disclosure. Other cards, statuses and prose remain direct.
     */
    private fun renderQueryAwareCards(
        container: LinearLayout,
        message: AiChatMessage,
        onOpenRecord: ((AiRecordSnapshot) -> Unit)?,
        display: AiReplyPresentation.ReplyDisplay,
        queryGroupExpanded: Set<Int>,
        onToggleQueryGroup: ((Int) -> Unit)?
    ) {
        val context = container.context
        val inflater = LayoutInflater.from(context)
        val cards = message.toolCards
        var index = 0
        var groupIndex = 0
        while (index < cards.size) {
            if (!isFoldableQuery(cards[index])) {
                renderCard(container, cards[index], message, onOpenRecord, display)
                index++
                continue
            }
            var end = index + 1
            while (end < cards.size && isFoldableQuery(cards[end])) end++
            val expanded = groupIndex in queryGroupExpanded
            val toggle = inflater.inflate(R.layout.view_ai_query_toggle, container, false)
            toggle.findViewById<TextView>(R.id.text_ai_query_toggle).setText(
                if (expanded) R.string.ai_query_hide else R.string.ai_query_view
            )
            toggle.findViewById<ImageView>(R.id.image_ai_query_chevron).setImageResource(
                if (expanded) R.drawable.tabler_chevron_down else R.drawable.tabler_chevron_right
            )
            toggle.contentDescription = context.getString(
                if (expanded) R.string.ai_query_collapse else R.string.ai_query_expand
            )
            ViewCompat.setStateDescription(
                toggle,
                context.getString(
                    if (expanded) R.string.ai_disclosure_expanded else R.string.ai_disclosure_collapsed
                )
            )
            val currentGroup = groupIndex
            toggle.setOnClickListener { onToggleQueryGroup?.invoke(currentGroup) }
            container.addView(toggle)
            if (expanded) {
                val details = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                container.addView(details, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                for (cardIndex in index until end) {
                    renderCard(details, cards[cardIndex], message, onOpenRecord, display)
                }
            }
            groupIndex++
            index = end
        }
    }

    private fun renderCard(
        container: LinearLayout,
        card: AiToolCard,
        message: AiChatMessage,
        onOpenRecord: ((AiRecordSnapshot) -> Unit)?,
        display: AiReplyPresentation.ReplyDisplay
    ) {
        val context = container.context
        val inflater = LayoutInflater.from(context)
        when (card.type) {
            AiToolCardType.RECORD_CREATE -> {
                val snapshot = card.after ?: return
                if (card.status == AiToolStatus.SUCCESS) {
                    val view = inflater.inflate(R.layout.view_ai_receipt_card, container, false)
                    AiRecordCardBinder.bindReceiptCard(
                        view, snapshot,
                        statusLabel = context.getString(R.string.ai_receipt_recorded),
                        detailAction = onOpenRecord?.let { callback -> { callback(snapshot) } }
                    )
                    container.addView(view)
                } else {
                    val view = inflater.inflate(R.layout.view_ai_compact_record, container, false)
                    AiRecordCardBinder.bindCompactRecord(
                        view, snapshot, context.getString(R.string.ai_record_create),
                        detailAction = onOpenRecord?.let { callback -> { callback(snapshot) } }
                    )
                    container.addView(view)
                }
            }
            AiToolCardType.RECORD_UPDATE -> {
                val before = card.before
                val after = card.after
                val target = after ?: before ?: return
                if (card.status == AiToolStatus.SUCCESS) {
                    val view = inflater.inflate(R.layout.view_ai_receipt_card, container, false)
                    AiRecordCardBinder.bindReceiptCard(
                        view, target,
                        statusLabel = AiRecordCardBinder.updateSummary(context, card.changedFields),
                        before = before, after = after, changedFields = card.changedFields,
                        detailAction = onOpenRecord?.let { callback -> { callback(target) } }
                    )
                    container.addView(view)
                } else {
                    val view = inflater.inflate(R.layout.view_ai_compact_record, container, false)
                    AiRecordCardBinder.bindCompactRecord(
                        view, target,
                        caption = AiRecordCardBinder.updateSummary(context, card.changedFields),
                        before = before, after = after, changedFields = card.changedFields,
                        detailAction = onOpenRecord?.let { callback -> { callback(target) } }
                    )
                    container.addView(view)
                }
            }
            AiToolCardType.RECORD_DELETE -> {
                val snapshot = card.before ?: return
                if (card.status == AiToolStatus.SUCCESS) {
                    val view = inflater.inflate(R.layout.view_ai_receipt_card, container, false)
                    AiRecordCardBinder.bindReceiptCard(
                        view, snapshot,
                        statusLabel = context.getString(R.string.ai_card_label_deleted),
                        deleted = true
                    )
                    container.addView(view)
                } else {
                    val view = inflater.inflate(R.layout.view_ai_compact_record, container, false)
                    AiRecordCardBinder.bindCompactRecord(
                        view, snapshot, context.getString(R.string.ai_card_label_deleted),
                        muted = true, deleted = true
                    )
                    container.addView(view)
                }
            }
            AiToolCardType.RECORD_READ -> {
                val snapshot = card.after ?: return
                val view = inflater.inflate(R.layout.view_ai_compact_record, container, false)
                AiRecordCardBinder.bindCompactRecord(
                    view, snapshot, context.getString(R.string.ai_card_label_read)
                )
                container.addView(view)
            }
            AiToolCardType.QUERY -> {
                val query = card.query ?: return
                val view = inflater.inflate(R.layout.view_ai_query_card, container, false)
                bindQueryCard(view, card, query)
                container.addView(view)
            }
            AiToolCardType.AGGREGATE -> {
                val aggregate = card.aggregate ?: return
                val view = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
                    background = ContextCompat.getDrawable(context, R.drawable.bg_card_surface)
                }
                val title = TextView(context).apply {
                    text = context.getString(R.string.ai_aggregate_title)
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                view.addView(title)
                fun line(value: String, emphasis: Boolean = false): TextView {
                    val text = TextView(context).apply {
                        this.text = value
                        textSize = if (emphasis) 18f else 14f
                        if (emphasis) setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(ThemeColorHelper.resolveColor(
                            context, com.google.android.material.R.attr.colorOnSurface
                        ))
                        setPadding(0, dp(context, 4), 0, 0)
                    }
                    if (value.isNotBlank()) view.addView(text)
                    return text
                }
                val operationLabel = when (aggregate.operation) {
                    "highest" -> R.string.ai_aggregate_highest
                    "lowest" -> R.string.ai_aggregate_lowest
                    "top_n" -> R.string.ai_aggregate_top_n
                    "sum" -> R.string.ai_aggregate_sum
                    "average_per_record" -> R.string.ai_aggregate_average_per_record
                    "average_per_calendar_day" -> R.string.ai_aggregate_average_per_day
                    "count" -> R.string.ai_aggregate_count
                    "category_ranking" -> R.string.ai_aggregate_category_ranking
                    else -> R.string.ai_aggregate_compare_periods
                }
                line(if (aggregate.operation == "top_n") {
                    context.getString(operationLabel, aggregate.requestedLimit)
                } else context.getString(operationLabel))
                line(context.getString(when (aggregate.measure) {
                    "amount" -> R.string.ai_aggregate_measure_amount
                    "transfer_fee" -> R.string.ai_aggregate_measure_transfer_fee
                    else -> R.string.ai_aggregate_measure_spending
                }))
                line(context.getString(R.string.ai_aggregate_scope, aggregate.startDate, aggregate.endDate))
                if (aggregate.categoryPaths.isNotEmpty()) {
                    line(context.getString(R.string.ai_aggregate_category_filter, aggregate.categoryPaths.joinToString()))
                    line(context.getString(R.string.ai_aggregate_category_scope_note))
                }
                if (aggregate.accountNames.isNotEmpty()) {
                    line(context.getString(R.string.ai_aggregate_account_filter, aggregate.accountNames.joinToString()))
                }
                aggregate.keyword?.let { line(context.getString(R.string.ai_aggregate_keyword_filter, it)) }
                if (aggregate.minAmount != null || aggregate.maxAmount != null) {
                    line(context.getString(
                        R.string.ai_aggregate_amount_filter,
                        listOfNotNull(
                            aggregate.minAmount?.let { "≥ ¥$it" },
                            aggregate.maxAmount?.let { "≤ ¥$it" }
                        ).joinToString(" · ")
                    ))
                }
                if (aggregate.compareStartDate != null && aggregate.compareEndDate != null) {
                    line(context.getString(
                        R.string.ai_aggregate_scope, aggregate.compareStartDate, aggregate.compareEndDate
                    ))
                }
                when {
                    !aggregate.complete -> line(context.getString(R.string.ai_aggregate_incomplete))
                    aggregate.matchedCount == 0 -> line(context.getString(R.string.ai_aggregate_empty))
                }
                if (aggregate.operation !in setOf("count", "compare_periods")) {
                    line(context.getString(R.string.ai_aggregate_match_count, aggregate.matchedCount))
                }
                aggregate.totalYuan?.let { line("¥$it", emphasis = true) }
                aggregate.averageYuan?.let { value ->
                    val formatted = if (aggregate.operation == "average_per_calendar_day") {
                        context.getString(R.string.ai_aggregate_average_day_value, value, aggregate.calendarDayCount ?: 0)
                    } else {
                        context.getString(R.string.ai_aggregate_average_record_value, value, aggregate.denominatorCount ?: 0)
                    }
                    line(formatted)
                }
                if (aggregate.operation == "count") {
                    line(context.getString(R.string.ai_aggregate_count_value, aggregate.matchedCount), emphasis = true)
                }
                aggregate.rankedRecords.forEach { row ->
                    val label = when (row.snapshot.type) {
                        2 -> context.getString(R.string.ai_aggregate_result_row_transfer_fee, row.valueYuan)
                        else -> context.getString(R.string.ai_aggregate_result_row_amount, row.valueYuan)
                    }
                    val detail = listOf(
                        label, row.snapshot.date, row.snapshot.categoryPath,
                        row.snapshot.description.orEmpty()
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    val rowView = line(
                        detail,
                        emphasis = aggregate.operation in setOf("highest", "lowest") &&
                            aggregate.rankedRecords.size == 1
                    )
                    onOpenRecord?.let { callback ->
                        rowView.isFocusable = true
                        rowView.minHeight = dp(context, 48)
                        rowView.gravity = Gravity.CENTER_VERTICAL
                        rowView.setOnClickListener { callback(row.snapshot) }
                        rowView.contentDescription = detail
                    }
                }
                aggregate.rankedCategories.forEach { row ->
                    line(context.getString(
                        R.string.ai_aggregate_category_row, row.categoryPath, row.recordCount, row.totalYuan
                    ))
                }
                aggregate.comparedPeriods.forEach { period ->
                    line(context.getString(
                        R.string.ai_aggregate_period_value,
                        period.startDate, period.endDate, period.recordCount, period.totalYuan
                    ))
                }
                aggregate.differenceYuan?.let { line(context.getString(R.string.ai_aggregate_difference, it)) }
                aggregate.percentChange?.let { line(context.getString(R.string.ai_aggregate_percent_change, it)) }
                if (aggregate.baseWasZero) line(context.getString(R.string.ai_aggregate_percent_undefined))
                if (aggregate.tiesTruncated) line(context.getString(R.string.ai_aggregate_ties_truncated))
                container.addView(view, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(context, 8) })
            }
            AiToolCardType.OPTIONS -> {
                val options = card.options
                val detail = buildList {
                    if (!options?.ledgerName.isNullOrBlank()) {
                        add(context.getString(R.string.ai_card_ledger, options?.ledgerName.orEmpty()))
                    }
                    if (options != null) {
                        add(
                            context.resources.getQuantityString(
                                R.plurals.ai_options_assets, options.assetCount, options.assetCount
                            ) + " · " + context.resources.getQuantityString(
                                R.plurals.ai_options_categories, options.categoryCount, options.categoryCount
                            )
                        )
                    }
                }.joinToString(metaSeparator(context))
                val view = inflater.inflate(R.layout.view_ai_tool_status_card, container, false)
                bindStatusCard(
                    view,
                    context.getString(R.string.ai_card_options_title),
                    detail.takeIf { it.isNotBlank() },
                    R.drawable.tabler_list_details,
                    R.color.primaryContainer_light
                )
                container.addView(view)
            }
            AiToolCardType.STATUS -> {
                val statusOnly = message.toolCards.size == 1 &&
                    message.transcriptPrefixLength == null && message.analysis == null &&
                    message.clarification == null && !message.foldProcessCards
                val notice = display.notice
                val statusOverride = when {
                    notice == AiLocalNotice.FOLLOWUP_FAILED &&
                        (card.status == AiToolStatus.FAILED || card.status == AiToolStatus.CANCELLED) -> Triple(
                        context.getString(R.string.ai_status_followup_failed),
                        context.getString(R.string.ai_status_followup_failed_detail),
                        R.color.warning_container
                    )
                    notice == AiLocalNotice.ANALYSIS_INCOMPLETE -> Triple(
                        context.getString(R.string.ai_status_analysis_incomplete),
                        context.getString(R.string.ai_status_analysis_incomplete_detail),
                        R.color.warning_container
                    )
                    notice == AiLocalNotice.WRITE_ALREADY_COMPLETED -> Triple(
                        context.getString(R.string.ai_status_write_already_completed),
                        context.getString(R.string.ai_status_write_already_completed_detail),
                        R.color.warning_container
                    )
                    else -> null
                }
                val title = statusOverride?.first ?: statusTitle(context, card.status)
                val detail = when {
                    statusOverride != null -> if (statusOnly && display.text.isNotBlank()) {
                        statusOverride.second + "\n\n" + display.text
                    } else statusOverride.second
                    statusOnly -> display.text.takeIf { it.isNotBlank() }
                    else -> null
                }
                val view = inflater.inflate(R.layout.view_ai_tool_status_card, container, false)
                bindStatusCard(
                    view,
                    title,
                    detail,
                    if (statusOverride == null) statusIcon(card.status) else R.drawable.tabler_alert_triangle,
                    statusOverride?.third ?: statusContainerColor(card.status)
                )
                container.addView(view)
            }
        }
    }

    private fun bindQueryCard(
        root: View,
        card: AiToolCard,
        query: com.example.cardtally.model.AiQueryCard
    ) {
        val context = root.context
        val onSurface = ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariant = ThemeColorHelper.resolveColor(
            context, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        val empty = card.status == AiToolStatus.EMPTY
        root.findViewById<FrameLayout>(R.id.view_ai_query_card_icon_container).backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(
                context,
                if (empty) R.color.surface_container_low else R.color.primaryContainer_light
            ))
        val icon = root.findViewById<ImageView>(R.id.image_ai_query_card_icon)
        icon.setColorFilter(if (empty) onSurfaceVariant else onSurface)
        val ledgerView = root.findViewById<TextView>(R.id.text_ai_query_card_ledger)
        if (query.ledgerName.isBlank()) {
            ledgerView.visibility = View.GONE
            ledgerView.text = null
        } else {
            ledgerView.visibility = View.VISIBLE
            ledgerView.text = context.getString(R.string.ai_card_ledger, query.ledgerName)
        }
        val scopeParts = buildList {
            add(when {
                query.startDate == null && query.endDate == null -> context.getString(R.string.ai_query_all_dates)
                else -> context.getString(
                    R.string.ai_query_date_range,
                    query.startDate ?: context.getString(R.string.ai_record_no_date_limit),
                    query.endDate ?: context.getString(R.string.ai_record_no_date_limit)
                )
            })
            query.keyword?.takeIf { it.isNotBlank() }?.let {
                add(context.getString(R.string.ai_record_keyword, it))
            }
            query.categoryId?.let { id ->
                val label = query.categoryPath?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.ai_query_category_fallback, id)
                add(context.getString(R.string.ai_query_category_filter, label))
            }
        }.joinToString(metaSeparator(context))
        root.findViewById<TextView>(R.id.text_ai_query_card_scope).text =
            context.getString(R.string.ai_query_scope_prefix, scopeParts)
        root.findViewById<TextView>(R.id.text_ai_query_card_count).text =
            context.resources.getQuantityString(
                R.plurals.ai_query_returned_count, query.returnedCount, query.returnedCount
            )
        root.findViewById<TextView>(R.id.text_ai_query_card_partial).text = when {
            query.returnedCount == 0 && !query.hasMore -> context.getString(R.string.ai_query_empty)
            query.hasMore -> context.getString(R.string.ai_query_has_more)
            else -> context.getString(R.string.ai_query_complete)
        }
        val rows = root.findViewById<LinearLayout>(R.id.layout_ai_query_card_rows)
        rows.removeAllViews()
        if (query.explicitDetails && query.rows.isNotEmpty()) {
            rows.visibility = View.VISIBLE
            val inflater = LayoutInflater.from(context)
            query.rows.forEach { snapshot ->
                val row = inflater.inflate(R.layout.view_ai_query_row, rows, false)
                AiRecordCardBinder.bindQueryRow(row, snapshot)
                rows.addView(row)
            }
        } else {
            rows.visibility = View.GONE
        }
    }

    private fun noticeConsumedByStatus(message: AiChatMessage, notice: AiLocalNotice): Boolean =
        when (notice) {
            AiLocalNotice.FOLLOWUP_FAILED -> message.toolCards.any {
                it.type == AiToolCardType.STATUS &&
                    (it.status == AiToolStatus.FAILED || it.status == AiToolStatus.CANCELLED)
            }
            AiLocalNotice.ANALYSIS_INCOMPLETE,
            AiLocalNotice.WRITE_ALREADY_COMPLETED -> message.toolCards.any {
                it.type == AiToolCardType.STATUS
            }
        }

    private fun noticeTitle(context: Context, notice: AiLocalNotice): String = context.getString(when (notice) {
        AiLocalNotice.FOLLOWUP_FAILED -> R.string.ai_status_followup_failed
        AiLocalNotice.ANALYSIS_INCOMPLETE -> R.string.ai_status_analysis_incomplete
        AiLocalNotice.WRITE_ALREADY_COMPLETED -> R.string.ai_status_write_already_completed
    })

    private fun noticeDetail(context: Context, notice: AiLocalNotice): String = context.getString(when (notice) {
        AiLocalNotice.FOLLOWUP_FAILED -> R.string.ai_status_followup_failed_detail
        AiLocalNotice.ANALYSIS_INCOMPLETE -> R.string.ai_status_analysis_incomplete_detail
        AiLocalNotice.WRITE_ALREADY_COMPLETED -> R.string.ai_status_write_already_completed_detail
    })

    private fun bindStatusCard(
        root: View,
        title: String,
        detail: String?,
        iconRes: Int,
        containerColorRes: Int
    ) {
        val context = root.context
        root.findViewById<FrameLayout>(R.id.view_ai_tool_card_icon_container).backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(context, containerColorRes))
        val icon = root.findViewById<ImageView>(R.id.image_ai_tool_card_icon)
        icon.setImageResource(iconRes)
        icon.setColorFilter(ThemeColorHelper.resolveColor(
            context, com.google.android.material.R.attr.colorOnSurface
        ))
        root.findViewById<TextView>(R.id.text_ai_tool_card_title).text = title
        val detailView = root.findViewById<TextView>(R.id.text_ai_tool_card_detail)
        if (detail.isNullOrBlank()) {
            detailView.visibility = View.GONE
            detailView.text = null
        } else {
            detailView.visibility = View.VISIBLE
            detailView.text = AiReplyMarkdown.format(context, detail)
        }
    }

    fun statusTitle(context: Context, status: AiToolStatus): String = context.getString(when (status) {
        AiToolStatus.CANCELLED -> R.string.ai_status_cancelled
        AiToolStatus.REJECTED -> R.string.ai_status_rejected
        AiToolStatus.EXPIRED -> R.string.ai_status_expired
        AiToolStatus.FAILED -> R.string.ai_status_failed
        AiToolStatus.INFO, AiToolStatus.PENDING -> R.string.ai_status_info
        AiToolStatus.EMPTY -> R.string.ai_status_empty
        AiToolStatus.SUCCESS -> R.string.ai_status_success
    })

    private fun statusIcon(status: AiToolStatus): Int = when (status) {
        AiToolStatus.CANCELLED -> R.drawable.tabler_x
        AiToolStatus.REJECTED -> R.drawable.tabler_ban
        AiToolStatus.EXPIRED -> R.drawable.tabler_clock
        AiToolStatus.FAILED -> R.drawable.tabler_alert_triangle
        AiToolStatus.SUCCESS -> R.drawable.tabler_check
        AiToolStatus.EMPTY -> R.drawable.tabler_search
        AiToolStatus.INFO, AiToolStatus.PENDING -> R.drawable.tabler_info_circle
    }

    private fun statusContainerColor(status: AiToolStatus): Int = when (status) {
        AiToolStatus.CANCELLED, AiToolStatus.EMPTY -> R.color.surface_container_low
        AiToolStatus.REJECTED, AiToolStatus.FAILED -> R.color.error_container
        AiToolStatus.EXPIRED -> R.color.warning_container
        AiToolStatus.SUCCESS, AiToolStatus.INFO, AiToolStatus.PENDING -> R.color.primaryContainer_light
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}

/** Binds the single-layer native Material bottom-sheet confirmation from structured local values. */
internal object AiRecordPreviewRenderer {
    fun bind(
        root: View,
        plan: com.example.cardtally.ai.AiRecordEngine.Plan,
        origin: String,
        model: String,
        sendResultToModel: Boolean = true,
        locallyEditedProposal: Boolean = false
    ) {
        val preview = plan.preview ?: return
        val context = root.context
        val inflater = LayoutInflater.from(context)
        root.findViewById<TextView>(R.id.text_ai_preview_sheet_title).text = plan.title
        root.findViewById<TextView>(R.id.text_ai_preview_ledger).text =
            preview.recordId?.let { recordId ->
                context.getString(R.string.ai_preview_ledger_target, preview.ledgerName, recordId)
            } ?: context.getString(R.string.ai_card_ledger, preview.ledgerName)
        root.findViewById<View>(R.id.button_ai_record_edit).apply {
            visibility = if (preview.action == AiToolCardType.RECORD_CREATE) View.VISIBLE else View.GONE
            contentDescription = context.getString(R.string.ai_preview_edit)
        }
        val confirmButton = root.findViewById<TextView>(R.id.button_ai_record_confirm)
        confirmButton.setText(when (preview.action) {
            AiToolCardType.RECORD_UPDATE -> R.string.ai_preview_confirm_update
            AiToolCardType.RECORD_DELETE -> R.string.ai_preview_confirm_delete
            else -> R.string.ai_preview_confirm_create
        })
        root.findViewById<TextView>(R.id.button_ai_record_cancel).setText(R.string.dialog_cancel)

        val cards = root.findViewById<LinearLayout>(R.id.layout_ai_preview_record_cards)
        cards.removeAllViews()
        when (preview.action) {
            AiToolCardType.RECORD_CREATE -> preview.after?.let { snapshot ->
                val view = inflater.inflate(R.layout.view_ai_compact_record, cards, false)
                AiRecordCardBinder.bindCompactRecord(
                    view, snapshot,
                    showCaption = false, showLedger = false, assetOnOwnLine = true
                )
                cards.addView(view)
            }
            AiToolCardType.RECORD_UPDATE -> {
                val before = preview.before
                val after = preview.after
                val target = after ?: before
                if (target != null) {
                    val view = inflater.inflate(R.layout.view_ai_compact_record, cards, false)
                    AiRecordCardBinder.bindCompactRecord(
                        view, target,
                        caption = AiRecordCardBinder.updateSummary(context, preview.changedFields),
                        before = before, after = after, changedFields = preview.changedFields,
                        showLedger = false, assetOnOwnLine = true
                    )
                    cards.addView(view)
                }
            }
            AiToolCardType.RECORD_DELETE -> preview.before?.let { snapshot ->
                val view = inflater.inflate(R.layout.view_ai_compact_record, cards, false)
                AiRecordCardBinder.bindCompactRecord(
                    view, snapshot, context.getString(R.string.ai_card_label_pending_delete),
                    pendingDelete = true, showLedger = false
                )
                cards.addView(view)
            }
            else -> Unit
        }

        val balances = root.findViewById<LinearLayout>(R.id.layout_ai_preview_balances)
        balances.removeAllViews()
        val noBalance = root.findViewById<TextView>(R.id.text_ai_preview_no_balance)
        if (preview.balanceChanges.isEmpty()) {
            noBalance.visibility = View.VISIBLE
        } else {
            noBalance.visibility = View.GONE
            preview.balanceChanges.forEach { change ->
                val row = inflater.inflate(R.layout.view_ai_preview_balance_row, balances, false)
                row.findViewById<TextView>(R.id.text_ai_preview_balance_name).text = change.assetName
                row.findViewById<TextView>(R.id.text_ai_preview_balance_amount).text =
                    context.getString(R.string.ai_preview_balance_amount, change.beforeYuan, change.afterYuan)
                balances.addView(row)
            }
        }
        val shared = root.findViewById<TextView>(R.id.text_ai_preview_shared)
        if (preview.sharedLedgerNames.isEmpty()) {
            shared.visibility = View.GONE
            shared.text = null
        } else {
            shared.visibility = View.VISIBLE
            shared.text = context.getString(
                R.string.ai_record_shared_effect,
                preview.sharedLedgerNames.joinToString(context.getString(R.string.ai_card_list_separator))
            )
        }
        val deleteNote = root.findViewById<TextView>(R.id.text_ai_preview_delete_note)
        if (preview.action == AiToolCardType.RECORD_DELETE) {
            deleteNote.visibility = View.VISIBLE
            deleteNote.text = buildString {
                append(context.getString(R.string.ai_preview_delete_irreversible))
                if (preview.attachmentCount > 0) {
                    append('\n')
                    append(context.resources.getQuantityString(
                        R.plurals.ai_preview_delete_attachments,
                        preview.attachmentCount,
                        preview.attachmentCount
                    ))
                }
            }
        } else {
            deleteNote.visibility = View.GONE
            deleteNote.text = null
        }
        val destinationLabel = if (sendResultToModel) shortDestination(context, origin) else
            context.getString(R.string.ai_clarification_preview_local_destination)
        root.findViewById<TextView>(R.id.text_ai_preview_disclosure_summary).text =
            context.getString(
                when {
                    sendResultToModel -> R.string.ai_preview_share_summary
                    locallyEditedProposal -> R.string.ai_preview_local_edit_summary
                    else -> R.string.ai_clarification_preview_local_summary
                }
            )
        root.findViewById<TextView>(R.id.text_ai_preview_share_destination).text =
            if (sendResultToModel) {
                context.getString(R.string.ai_preview_share_destination, destinationLabel)
            } else destinationLabel
        root.findViewById<TextView>(R.id.text_ai_preview_disclosure).text =
            if (sendResultToModel) {
                context.getString(R.string.ai_preview_disclosure_short, origin, model)
            } else context.getString(
                if (locallyEditedProposal) R.string.ai_preview_local_edit_disclosure
                else R.string.ai_clarification_preview_local_disclosure
            )
        root.findViewById<TextView>(R.id.text_ai_preview_expiry).text =
            context.getString(R.string.ai_preview_expiry_short)

        val shareHeader = root.findViewById<View>(R.id.row_ai_preview_share)
        val shareBody = root.findViewById<TextView>(R.id.text_ai_preview_disclosure)
        val shareChevron = root.findViewById<ImageView>(R.id.image_ai_preview_share_chevron)
        var shareExpanded = false
        fun applyShareExpanded() {
            shareBody.visibility = if (shareExpanded) View.VISIBLE else View.GONE
            shareChevron.setImageResource(
                if (shareExpanded) R.drawable.tabler_chevron_down else R.drawable.tabler_chevron_right
            )
            shareHeader.contentDescription = if (sendResultToModel) {
                context.getString(
                    if (shareExpanded) R.string.ai_preview_share_collapse_destination
                    else R.string.ai_preview_share_expand_destination,
                    destinationLabel
                )
            } else {
                context.getString(
                    if (shareExpanded) R.string.ai_preview_share_collapse_local
                    else R.string.ai_preview_share_expand_local
                )
            }
            ViewCompat.setStateDescription(
                shareHeader,
                context.getString(if (shareExpanded) R.string.ai_disclosure_expanded else R.string.ai_disclosure_collapsed)
            )
        }
        applyShareExpanded()
        shareHeader.setOnClickListener {
            shareExpanded = !shareExpanded
            applyShareExpanded()
        }

        val detailsHeader = root.findViewById<View>(R.id.row_ai_preview_details)
        val detailsBody = root.findViewById<TextView>(R.id.text_ai_preview_details_body)
        val detailsChevron = root.findViewById<ImageView>(R.id.image_ai_preview_details_chevron)
        detailsBody.text = plan.details
        var detailsExpanded = false
        fun applyDetailsExpanded() {
            detailsBody.visibility = if (detailsExpanded) View.VISIBLE else View.GONE
            detailsChevron.setImageResource(
                if (detailsExpanded) R.drawable.tabler_chevron_down else R.drawable.tabler_chevron_right
            )
            detailsHeader.contentDescription = context.getString(
                if (detailsExpanded) R.string.ai_preview_details_collapse else R.string.ai_preview_details_expand
            )
            ViewCompat.setStateDescription(
                detailsHeader,
                context.getString(if (detailsExpanded) R.string.ai_disclosure_expanded else R.string.ai_disclosure_collapsed)
            )
        }
        applyDetailsExpanded()
        detailsHeader.setOnClickListener {
            detailsExpanded = !detailsExpanded
            applyDetailsExpanded()
        }
    }

    private fun shortDestination(context: Context, origin: String): String {
        val url = origin.trim().toHttpUrlOrNull()
        val host = url?.host?.takeIf { it.isNotBlank() }
        if (url != null && host != null) {
            val standardHttps443 = url.scheme.equals("https", ignoreCase = true) && url.port == 443
            if (standardHttps443 && host.equals("api.deepseek.com", ignoreCase = true)) {
                return context.getString(R.string.ai_preview_provider_deepseek)
            }
            // Only the standard HTTPS 443 official endpoint gets the provider short name;
            // non-standard schemes/ports always preserve the real port.
            return if (standardHttps443) host else "$host:${url.port}"
        }
        return origin.trim().ifBlank { context.getString(R.string.ai_preview_destination_unknown) }
    }
}
