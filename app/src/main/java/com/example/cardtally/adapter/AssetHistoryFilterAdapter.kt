package com.example.cardtally.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.R

internal class AssetHistoryFilterAdapter(
    private val onSelected: (Int) -> Unit
) : RecyclerView.Adapter<AssetHistoryFilterAdapter.Holder>() {

    data class Option(
        val label: String,
        val iconRes: Int,
        val selected: Boolean = false
    )

    private var options: List<Option> = emptyList()

    fun submit(items: List<Option>) {
        options = items
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = options.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context)
            .inflate(R.layout.item_asset_history_filter_option, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(options[position])
    }

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon = view.findViewById<ImageView>(R.id.image_asset_history_filter_icon)
        private val label = view.findViewById<TextView>(R.id.text_asset_history_filter_option)
        private val check = view.findViewById<View>(R.id.image_asset_history_filter_check)

        fun bind(option: Option) {
            icon.setImageResource(option.iconRes)
            label.text = option.label
            check.visibility = if (option.selected) View.VISIBLE else View.INVISIBLE
            itemView.isSelected = option.selected
            itemView.contentDescription = option.label
            ViewCompat.setAccessibilityDelegate(itemView, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = option.selected
                }
            })
            itemView.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onSelected(position)
            }
        }
    }
}
