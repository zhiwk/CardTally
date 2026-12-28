package com.example.cardtally.adapter

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.R
import com.example.cardtally.util.LedgerCalendarDay
import com.example.cardtally.util.ThemeColorHelper
import com.example.cardtally.util.IncomeExpenseColorScheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LedgerCalendarAdapter(
    private val singleSelection: Boolean = false,
    private val compact: Boolean = false,
    private val showAmounts: Boolean = true,
    private val rangeSelectionStyle: Boolean = false,
    private val onDayClicked: (LedgerCalendarDay) -> Unit
) : RecyclerView.Adapter<LedgerCalendarAdapter.CalendarDayViewHolder>() {

    private val items = mutableListOf<LedgerCalendarDay>()

    fun submitList(days: List<LedgerCalendarDay>) {
        items.clear()
        items.addAll(days)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CalendarDayViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_ledger_calendar_day, parent, false)
        if (compact) {
            val cellHeight = 36.dp(parent.context)
            view.layoutParams = view.layoutParams.apply { height = cellHeight }

            view.findViewById<View>(R.id.day_selected_background).layoutParams =
                (view.findViewById<View>(R.id.day_selected_background).layoutParams as FrameLayout.LayoutParams).apply {
                    height = cellHeight
                    gravity = Gravity.CENTER
                }
            view.findViewById<View>(R.id.day_fill_left).layoutParams.height = 28.dp(parent.context)
            view.findViewById<View>(R.id.day_fill_right).layoutParams.height = 28.dp(parent.context)
            view.findViewById<TextView>(R.id.text_day_value).layoutParams =
                (view.findViewById<TextView>(R.id.text_day_value).layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = Gravity.CENTER
                }
        } else if (rangeSelectionStyle) {
            val cellHeight = 58.dp(parent.context)
            view.layoutParams = (view.layoutParams as ViewGroup.MarginLayoutParams).apply {
                height = cellHeight
                topMargin = 3.dp(parent.context)
                bottomMargin = 3.dp(parent.context)
            }
            view.findViewById<View>(R.id.day_fill_left).layoutParams =
                (view.findViewById<View>(R.id.day_fill_left).layoutParams as FrameLayout.LayoutParams).apply {
                    height = cellHeight
                }
            view.findViewById<View>(R.id.day_selected_background).layoutParams =
                (view.findViewById<View>(R.id.day_selected_background).layoutParams as FrameLayout.LayoutParams).apply {
                    height = cellHeight
                    gravity = Gravity.CENTER
                    setMargins(0, topMargin, 0, bottomMargin)
                }
        }
        return CalendarDayViewHolder(view)
    }

    override fun onBindViewHolder(holder: CalendarDayViewHolder, position: Int) {
            holder.bind(items[position], position, items, onDayClicked, singleSelection, showAmounts, rangeSelectionStyle)
    }

    override fun getItemCount(): Int = items.size

    private fun Int.dp(context: android.content.Context): Int =
        (this * context.resources.displayMetrics.density).toInt()

    class CalendarDayViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val container: View = itemView.findViewById(R.id.day_container)
        private val fillLeft: View = itemView.findViewById(R.id.day_fill_left)
        private val fillRight: View = itemView.findViewById(R.id.day_fill_right)
        private val selectedBackground: View = itemView.findViewById(R.id.day_selected_background)
        private val value: TextView = itemView.findViewById(R.id.text_day_value)
        private val income: TextView = itemView.findViewById(R.id.text_day_income)
        private val expense: TextView = itemView.findViewById(R.id.text_day_expense)
        private val todayDot: View = itemView.findViewById(R.id.view_today_dot)

        fun bind(
            day: LedgerCalendarDay,
            position: Int,
            items: List<LedgerCalendarDay>,
            onDayClicked: (LedgerCalendarDay) -> Unit,
            singleSelection: Boolean,
            showAmounts: Boolean,
            rangeSelectionStyle: Boolean
        ) {
            val context = itemView.context
            if (day.isoDate == null || day.dayOfMonth == null) {
                value.text = ""
                value.background = null
                container.isClickable = false
                value.isSelected = false
                fillLeft.isVisible = false
                fillRight.isVisible = false
                if (rangeSelectionStyle) fillLeft.background = null
                selectedBackground.isVisible = false
                todayDot.isVisible = false
                income.isVisible = false
                expense.isVisible = false
                value.setTextColor(ThemeColorHelper.resolveThemeAwareResource(context, android.R.color.transparent))
                return
            }

            value.text = day.dayOfMonth.toString()
            if (!rangeSelectionStyle) {
                val vertical = (value.layoutParams as FrameLayout.LayoutParams).gravity and Gravity.VERTICAL_GRAVITY_MASK
                positionRangeFill(fillLeft, Gravity.END or vertical)
                positionRangeFill(fillRight, Gravity.START or vertical)
            }
            // Show a complete zero-based daily accounting row for today and
            // earlier dates. Future dates remain visually empty because they
            // do not have a settled daily result yet.
            val todayIsoDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val hasSettledDailyTotal = day.isoDate <= todayIsoDate
            income.isVisible = showAmounts && hasSettledDailyTotal
            expense.isVisible = showAmounts && hasSettledDailyTotal
            if (showAmounts) {
                income.text = String.format(java.util.Locale.US, "+%.2f", day.income)
                expense.text = String.format(java.util.Locale.US, "-%.2f", day.expense)
            }
            val selected = day.isInSelectedRange
            value.isSelected = selected
            val previousInSameRow = position % 7 != 0 &&
                items.getOrNull(position - 1)?.isInSelectedRange == true
            val nextInSameRow = position % 7 != 6 &&
                items.getOrNull(position + 1)?.isInSelectedRange == true
            val multiDayRange = rangeSelectionStyle && selected &&
                !(day.isRangeStart && day.isRangeEnd)
            fillLeft.isVisible = multiDayRange
            fillRight.isVisible = false
            if (multiDayRange) {
                val radius = 10.dp(context).toFloat()
                fillLeft.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.surface_container_highest))
                    setCornerRadii(floatArrayOf(
                        if (previousInSameRow) 0f else radius,
                        if (previousInSameRow) 0f else radius,
                        if (nextInSameRow) 0f else radius,
                        if (nextInSameRow) 0f else radius,
                        if (nextInSameRow) 0f else radius,
                        if (nextInSameRow) 0f else radius,
                        if (previousInSameRow) 0f else radius,
                        if (previousInSameRow) 0f else radius
                    ))
                }
            } else if (rangeSelectionStyle) {
                fillLeft.background = null
            }
            selectedBackground.isVisible = selected &&
                (!rangeSelectionStyle || !multiDayRange || day.isRangeBoundary)
            if (rangeSelectionStyle && selectedBackground.isVisible) {
                val radius = 10.dp(context).toFloat()
                selectedBackground.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(ThemeColorHelper.resolveThemeAwareResource(context, R.color.buttonPrimary_light))
                    cornerRadius = radius
                }
            }
            value.background = if (singleSelection || selected) {
                null
            } else {
                androidx.appcompat.content.res.AppCompatResources.getDrawable(
                    context,
                    R.drawable.bg_ledger_calendar_day_bubble
                )
            }
            todayDot.isVisible = false
            val isInvertedSelection = selected && (!rangeSelectionStyle || day.isRangeBoundary)
            val selectedColor = if (isInvertedSelection) {
                ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnPrimary)
            } else if (!day.isCurrentMonth) {
                ThemeColorHelper.resolveThemeAwareResource(context, R.color.calendar_adjacent_day)
            } else {
                ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface)
            }
            val mutedAmountColor = ThemeColorHelper.resolveColor(
                context,
                com.google.android.material.R.attr.colorOnSurfaceVariant
            )
            income.setTextColor(
                when {
                    isInvertedSelection -> selectedColor
                    rangeSelectionStyle && day.income == 0.0 -> mutedAmountColor
                    else -> IncomeExpenseColorScheme.incomePrimary(context)
                }
            )
            expense.setTextColor(
                when {
                    isInvertedSelection -> selectedColor
                    rangeSelectionStyle && day.expense == 0.0 -> mutedAmountColor
                    else -> IncomeExpenseColorScheme.expensePrimary(context)
                }
            )
            value.setTextColor(selectedColor)
            container.isClickable = true
            container.setOnClickListener { onDayClicked(day) }
        }

        private fun positionRangeFill(fill: View, gravity: Int) {
            val applyPosition = {
                val params = fill.layoutParams as FrameLayout.LayoutParams
                params.width = itemView.width / 2
                params.gravity = gravity
                fill.layoutParams = params
            }
            if (itemView.width > 0) applyPosition() else itemView.post { applyPosition() }
        }

        private fun Int.dp(context: android.content.Context): Int =
            (this * context.resources.displayMetrics.density).toInt()
    }
}
