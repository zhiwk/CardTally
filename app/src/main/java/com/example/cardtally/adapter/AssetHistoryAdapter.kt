package com.example.cardtally.adapter

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.R
import com.example.cardtally.model.AssetBalanceEvent
import com.example.cardtally.model.AssetHistoryEntry
import com.example.cardtally.model.DateGroup
import com.example.cardtally.model.Record
import com.example.cardtally.util.AssetFlowChange
import com.example.cardtally.util.AssetFlowDisplay
import com.example.cardtally.util.AssetHistoryRefresh
import com.example.cardtally.util.IncomeExpenseColorScheme
import com.example.cardtally.util.Money
import com.example.cardtally.util.ThemeColorHelper
import java.math.BigDecimal

/** Only the asset-detail screen combines bills with non-editable balance history. */
class AssetHistoryAdapter(
    private val listener: DateGroupAdapter.OnRecordActionListener,
    private val headerProvider: HeaderProvider? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface HeaderProvider {
        fun onCreateHeaderViewHolder(parent: ViewGroup): RecyclerView.ViewHolder
        fun onBindHeaderViewHolder(holder: RecyclerView.ViewHolder)
        fun onHeaderViewAttached(holder: RecyclerView.ViewHolder) {}
        fun onHeaderViewDetached(holder: RecyclerView.ViewHolder) {}
    }

    private sealed class Row {
        data class Header(val group: DateGroup) : Row()
        data class Item(val entry: AssetHistoryEntry, val first: Boolean, val last: Boolean) : Row()
    }

    private var rows: List<Row> = emptyList()
    private var categoryIcons: Map<Long, String> = emptyMap()
    private var categoryPaths: Map<Long, String> = emptyMap()
    private var assetNames: Map<Long, String> = emptyMap()
    private var currentAssetId: Long? = null
    private var balancesVisible = true
    private val headerCount: Int
        get() = if (headerProvider == null) 0 else 1

    fun submit(
        entries: List<AssetHistoryEntry>, categoryIcons: Map<Long, String>,
        categoryPaths: Map<Long, String>, assetNames: Map<Long, String>,
        currentAssetId: Long? = null,
        balancesVisible: Boolean = true
    ) {
        this.categoryIcons = categoryIcons
        this.categoryPaths = categoryPaths
        this.assetNames = assetNames
        this.currentAssetId = currentAssetId?.takeIf { it > 0L }
        this.balancesVisible = balancesVisible
        rows = buildList {
            entries.groupBy { it.date }.toSortedMap(compareByDescending { it }).forEach { (date, items) ->
                // Initializations/adjustments never contribute to the date's income/expense totals.
                add(Row.Header(DateGroup(date, items.filterIsInstance<AssetHistoryEntry.Bill>().map { it.record })))
                items.forEachIndexed { index, entry -> add(Row.Item(entry, index == 0, index == items.lastIndex)) }
            }
        }
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size + headerCount

    private fun contentRowAt(position: Int): Row? = rows.getOrNull(position - headerCount)

    fun entryKeyAtRow(position: Int): String? =
        (contentRowAt(position) as? Row.Item)?.let { AssetHistoryRefresh.entryKey(it.entry) }

    fun rowEntryKeys(): List<String?> = buildList {
        repeat(headerCount) { add(null) }
        rows.forEach { row ->
            add((row as? Row.Item)?.let { AssetHistoryRefresh.entryKey(it.entry) })
        }
    }

    private fun requireContentRowAt(position: Int): Row =
        contentRowAt(position) ?: error("No history row at $position")

    override fun getItemViewType(position: Int): Int {
        if (position < headerCount) return VIEW_TYPE_HEADER
        return when (val row = requireContentRowAt(position)) {
            is Row.Header -> 0
            is Row.Item -> if (row.entry is AssetHistoryEntry.Bill) 1 else 2
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == VIEW_TYPE_HEADER) {
            return requireNotNull(headerProvider).onCreateHeaderViewHolder(parent)
        }
        val view = LayoutInflater.from(parent.context).inflate(
            if (viewType == 0) R.layout.item_date_header else R.layout.item_record, parent, false)
        return when (viewType) {
            0 -> DateGroupAdapter.DateHeaderViewHolder(view)
            1 -> DateGroupAdapter.RecordViewHolder(view)
            else -> BalanceViewHolder(view)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (position < headerCount) {
            headerProvider?.onBindHeaderViewHolder(holder)
            return
        }
        when (val row = requireContentRowAt(position)) {
            is Row.Header -> (holder as DateGroupAdapter.DateHeaderViewHolder).bind(row.group, showTotals = true)
            is Row.Item -> when (val entry = row.entry) {
                is AssetHistoryEntry.Bill -> {
                    val recordHolder = holder as DateGroupAdapter.RecordViewHolder
                    recordHolder.bind(
                        entry.record, listener, false, false, categoryIconsById = categoryIcons,
                        showAssetRoute = false, roundTopCorners = row.first, roundBottomCorners = row.last,
                        categoryPathsById = categoryPaths, assetNamesById = assetNames)
                    bindAssetFlow(recordHolder.itemView, entry.record)
                }
                is AssetHistoryEntry.Balance -> (holder as BalanceViewHolder).bind(
                    entry.event, row.first, row.last, balancesVisible
                )
            }
        }
    }

    private fun bindAssetFlow(itemView: View, record: Record) {
        val context = itemView.context
        val amountView = itemView.findViewById<TextView>(R.id.text_amount)
        val feeView = itemView.findViewById<TextView>(R.id.text_fee)
        val neutralColor = ThemeColorHelper.resolveThemeAwareResource(context, R.color.onSurface_light)
        fun yuan(minor: Long) = "¥${Money.formatYuan(minor)}"
        feeView.maxLines = 2
        when (val change = AssetFlowDisplay.resolve(record, currentAssetId)) {
            is AssetFlowChange.Expense -> {
                amountView.text = "-${yuan(change.principalMinor)}"
                amountView.setTextColor(IncomeExpenseColorScheme.expensePrimary(context))
                feeView.visibility = View.GONE
            }
            is AssetFlowChange.Income -> {
                amountView.text = "+${yuan(change.principalMinor)}"
                amountView.setTextColor(IncomeExpenseColorScheme.incomePrimary(context))
                feeView.visibility = View.GONE
            }
            is AssetFlowChange.TransferOut -> {
                amountView.text = "-${yuan(change.totalDebitMinor)}"
                amountView.setTextColor(neutralColor)
                feeView.text = if (change.feeMinor > 0L) {
                    context.getString(
                        R.string.asset_flow_transfer_out_breakdown,
                        yuan(change.principalMinor),
                        yuan(change.feeMinor)
                    )
                } else {
                    context.getString(R.string.asset_flow_transfer_out_principal, yuan(change.principalMinor))
                }
                feeView.visibility = View.VISIBLE
            }
            is AssetFlowChange.TransferIn -> {
                amountView.text = "+${yuan(change.principalMinor)}"
                amountView.setTextColor(neutralColor)
                if (change.feeMinor > 0L) {
                    feeView.text = context.getString(
                        R.string.asset_flow_transfer_in_fee_note,
                        yuan(change.feeMinor)
                    )
                    feeView.visibility = View.VISIBLE
                } else {
                    feeView.visibility = View.GONE
                }
            }
            is AssetFlowChange.Unknown -> {
                amountView.text = yuan(change.principalMinor)
                if (record.type == 2) {
                    amountView.setTextColor(neutralColor)
                    if (change.feeMinor > 0L) {
                        feeView.text = context.getString(R.string.record_fee_included, yuan(change.feeMinor))
                        feeView.visibility = View.VISIBLE
                    } else {
                        feeView.visibility = View.GONE
                    }
                } else {
                    amountView.setTextColor(
                        ThemeColorHelper.resolveColor(
                            context,
                            com.google.android.material.R.attr.colorOnSurface
                        )
                    )
                    feeView.visibility = View.GONE
                }
            }
        }
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder.itemViewType == VIEW_TYPE_HEADER) headerProvider?.onHeaderViewAttached(holder)
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder.itemViewType == VIEW_TYPE_HEADER) headerProvider?.onHeaderViewDetached(holder)
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder.itemViewType == VIEW_TYPE_HEADER) headerProvider?.onHeaderViewDetached(holder)
        if (holder is BalanceViewHolder) holder.recycle()
        super.onViewRecycled(holder)
    }

    private class BalanceViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val layoutController = RecordRowLayoutController(view)

        fun bind(event: AssetBalanceEvent, first: Boolean, last: Boolean, balancesVisible: Boolean) {
            val context = itemView.context
            val title = context.getString(if (event.kind == AssetBalanceEvent.INITIAL)
                R.string.asset_balance_initial else R.string.asset_balance_adjustment)
            val delta = if (balancesVisible) {
                (if (event.deltaMinor < 0) "-" else if (event.deltaMinor > 0) "+" else "") +
                    "¥" + BigDecimal.valueOf(event.deltaMinor, 2).abs().toPlainString()
            } else "***"
            val change = if (balancesVisible) context.getString(R.string.asset_balance_change,
                BigDecimal.valueOf(event.balanceBeforeMinor, 2).toPlainString(),
                BigDecimal.valueOf(event.balanceAfterMinor, 2).toPlainString()) else ""
            itemView.findViewById<TextView>(R.id.text_category).text = title
            itemView.findViewById<TextView>(R.id.text_time).apply { text = event.date; visibility = View.VISIBLE }
            itemView.findViewById<TextView>(R.id.text_description).apply {
                text = change
                visibility = if (balancesVisible) View.VISIBLE else View.GONE
            }
            itemView.findViewById<TextView>(R.id.text_amount).apply {
                text = delta
                setTextColor(ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface))
            }
            listOf(R.id.text_asset, R.id.text_fee, R.id.text_ledger, R.id.layout_actions,
                R.id.view_record_divider).forEach { itemView.findViewById<View>(it).visibility = View.GONE }
            itemView.findViewById<ImageView>(R.id.image_icon).apply {
                setImageResource(R.drawable.ic_edit)
                imageTintList = ColorStateList.valueOf(ThemeColorHelper.resolveThemeAwareResource(context, R.color.warning_primary))
            }
            itemView.findViewById<View>(R.id.view_icon).backgroundTintList = ColorStateList.valueOf(
                ThemeColorHelper.resolveThemeAwareResource(context, R.color.warning_container))
            itemView.findViewById<View>(R.id.card_content).apply {
                isClickable = false
                isFocusable = false
                contentDescription = if (balancesVisible) "$title，${event.date}，$delta，$change"
                    else context.getString(R.string.asset_balance_event_hidden, title, event.date)
                val radius = 12f * resources.displayMetrics.density
                val top = if (first) radius else 0f
                val bottom = if (last) radius else 0f
                background = GradientDrawable().apply {
                    setColor(ThemeColorHelper.resolveCardSurface(context))
                    cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
                }
            }
            layoutController.attach()
            layoutController.applyLayout()
        }

        fun recycle() = layoutController.detach()
    }

    private companion object {
        const val VIEW_TYPE_HEADER = 3
    }
}
