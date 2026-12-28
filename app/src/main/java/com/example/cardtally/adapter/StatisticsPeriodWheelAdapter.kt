package com.example.cardtally.adapter

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearSnapHelper
import com.example.cardtally.util.ThemeColorHelper

internal class StatisticsPeriodWheelAdapter(
    private val minValue: Int,
    private val maxValue: Int,
    initialValue: Int,
    private val labelForValue: (Int) -> String,
    private val accessibilityLabelForValue: (Int) -> String,
    private val cyclic: Boolean = false,
    private val onItemClicked: (Int) -> Unit
) : RecyclerView.Adapter<StatisticsPeriodWheelAdapter.WheelValueHolder>() {

    private val valueCount = maxValue - minValue + 1
    private val cycleCount = if (cyclic) 3 else 1
    private val valueSlotCount = valueCount * cycleCount
    private val initialValuePosition = (initialValue - minValue).coerceIn(0, maxValue - minValue)
    var centeredPosition: Int = if (cyclic) valueCount + initialValuePosition else initialValuePosition
        private set

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): WheelValueHolder {
        val itemHeight = parent.resources.getDimensionPixelSize(
            com.example.cardtally.R.dimen.period_wheel_item_height
        )
        val edgePadding = parent.resources.getDimensionPixelSize(
            com.example.cardtally.R.dimen.period_wheel_edge_padding
        )
        val item = if (viewType == VIEW_TYPE_EDGE_SPACE) {
            View(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    edgePadding
                )
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        } else {
            TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    itemHeight
                )
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                includeFontPadding = false
            }
        }
        return WheelValueHolder(item)
    }

    override fun onBindViewHolder(holder: WheelValueHolder, position: Int) {
        if (getItemViewType(position) == VIEW_TYPE_EDGE_SPACE) return
        val valuePosition = position - 1
        val value = valueAtPosition(valuePosition)
        holder.bind(
            label = labelForValue(value),
            accessibilityLabel = accessibilityLabelForValue(value),
            selected = valuePosition == centeredPosition,
            onClick = { onItemClicked(valuePosition) }
        )
    }

    override fun getItemViewType(position: Int): Int =
        if (position == 0 || position == itemCount - 1) VIEW_TYPE_EDGE_SPACE else VIEW_TYPE_VALUE

    override fun getItemCount(): Int = valueSlotCount + 2

    fun setCenteredPosition(position: Int) {
        val next = position.coerceIn(0, valueSlotCount - 1)
        if (centeredPosition == next) return
        val previous = centeredPosition
        centeredPosition = next
        notifyItemChanged(previous + 1)
        notifyItemChanged(next + 1)
    }

    fun valueAtPosition(position: Int): Int = minValue + position % valueCount

    fun shouldRecenter(position: Int): Boolean =
        cyclic && (position < valueCount || position >= valueCount * (cycleCount - 1))

    fun middleCyclePosition(position: Int): Int =
        valueCount + position % valueCount

    class WheelValueHolder(item: View) : RecyclerView.ViewHolder(item) {
        fun bind(
            label: String,
            accessibilityLabel: String,
            selected: Boolean,
            onClick: () -> Unit
        ) {
            val value = itemView as TextView
            value.text = label
            value.contentDescription = accessibilityLabel
            value.isSelected = selected
            value.textSize = if (selected) 20f else 16f
            value.typeface = if (selected) {
                Typeface.create("sans-serif-medium", Typeface.NORMAL)
            } else {
                Typeface.create("sans-serif", Typeface.NORMAL)
            }
            value.setTextColor(
                ThemeColorHelper.resolveColor(
                    value.context,
                    if (selected) {
                        com.google.android.material.R.attr.colorOnSurface
                    } else {
                        com.google.android.material.R.attr.colorOnSurfaceVariant
                    }
                )
            )
            value.setOnClickListener { onClick() }
        }
    }

    private companion object {
        const val VIEW_TYPE_EDGE_SPACE = 0
        const val VIEW_TYPE_VALUE = 1
    }
}

internal class StatisticsPeriodSnapHelper : LinearSnapHelper() {
    override fun findSnapView(layoutManager: RecyclerView.LayoutManager): View? {
        val center = layoutManager.height / 2
        var closest: View? = null
        var closestDistance = Int.MAX_VALUE
        for (index in 0 until layoutManager.childCount) {
            val child = layoutManager.getChildAt(index) ?: continue
            val position = layoutManager.getPosition(child)
            if (position <= 0 || position >= layoutManager.itemCount - 1) continue
            val childCenter = (layoutManager.getDecoratedTop(child) + layoutManager.getDecoratedBottom(child)) / 2
            val distance = kotlin.math.abs(childCenter - center)
            if (distance < closestDistance) {
                closest = child
                closestDistance = distance
            }
        }
        return closest
    }

    override fun findTargetSnapPosition(
        layoutManager: RecyclerView.LayoutManager,
        velocityX: Int,
        velocityY: Int
    ): Int {
        val itemCount = layoutManager.itemCount
        if (itemCount <= 2) return RecyclerView.NO_POSITION
        val snapView = findSnapView(layoutManager) ?: return RecyclerView.NO_POSITION
        val snapPosition = layoutManager.getPosition(snapView)
        if (snapPosition == RecyclerView.NO_POSITION) return RecyclerView.NO_POSITION
        val target = if (kotlin.math.abs(velocityY) >=
            snapView.height * MIN_FLING_ROWS_PER_SECOND
        ) {
            super.findTargetSnapPosition(layoutManager, velocityX, velocityY)
        } else {
            snapPosition
        }
        if (target == RecyclerView.NO_POSITION) return RecyclerView.NO_POSITION
        return target.coerceIn(1, itemCount - 2)
    }

    private companion object {
        const val MIN_FLING_ROWS_PER_SECOND = 4f
    }
}
