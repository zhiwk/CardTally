package com.example.cardtally.adapter

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.R
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors

data class AgentSessionListItem(
    val sessionId: Long,
    val title: String,
    val preview: String,
    val timestamp: String,
    val isCurrent: Boolean,
    val ledgerName: String,
    val ledgerArchived: Boolean = false
)

class AgentSessionAdapter(
    private val listener: SessionActionListener
) : RecyclerView.Adapter<AgentSessionAdapter.AgentSessionViewHolder>() {

    interface SessionActionListener {
        fun onSessionSelected(item: AgentSessionListItem)
        fun onSessionLongPressed(item: AgentSessionListItem)
        fun onSessionActionsRequested(item: AgentSessionListItem)
    }

    private val items = mutableListOf<AgentSessionListItem>()
    var interactionsEnabled: Boolean = true

    fun submitItems(newItems: List<AgentSessionListItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AgentSessionViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_agent_session, parent, false)
        return AgentSessionViewHolder(view)
    }

    override fun onBindViewHolder(holder: AgentSessionViewHolder, position: Int) {
        val item = items[position]

        holder.textTitle.text = item.title
        holder.textTitle.setPaddingRelative(
            holder.textTitle.paddingStart,
            holder.textTitle.paddingTop,
            if (item.ledgerArchived) 0
            else (48f * holder.itemView.resources.displayMetrics.density).toInt(),
            holder.textTitle.paddingBottom
        )
        holder.textPreview.text = item.preview
        holder.textLedger.text = item.ledgerName
        holder.textTimestamp.text = item.timestamp
        holder.textTimestamp.visibility = if (item.timestamp.isBlank()) View.INVISIBLE else View.VISIBLE
        holder.viewIndicator.visibility = if (item.isCurrent) View.VISIBLE else View.GONE
        val context = holder.itemView.context
        val selectionLabel = context.getString(
            if (item.isCurrent) R.string.agent_session_ux_current
            else R.string.agent_session_ux_not_current
        )
        val rowDescription = if (item.timestamp.isBlank()) {
            context.getString(
                R.string.agent_session_ux_row_description_without_time,
                item.title,
                item.preview,
                selectionLabel
            )
        } else {
            context.getString(
                R.string.agent_session_ux_row_description_with_time,
                item.title,
                item.preview,
                item.timestamp,
                selectionLabel
            )
        }
        holder.cardView.contentDescription = context.getString(
            R.string.agent_session_ux_row_with_ledger,
            rowDescription,
            item.ledgerName
        )

        val backgroundColor = MaterialColors.getColor(
            holder.cardView,
            if (item.isCurrent) com.google.android.material.R.attr.colorSurfaceVariant
            else com.google.android.material.R.attr.colorSurface
        )
        val titleColor = MaterialColors.getColor(
            holder.textTitle,
            if (item.isCurrent) com.google.android.material.R.attr.colorPrimary
            else com.google.android.material.R.attr.colorOnSurface
        )

        holder.cardView.setCardBackgroundColor(backgroundColor)
        holder.cardView.strokeWidth = 0
        holder.cardView.isSelected = item.isCurrent
        holder.textTitle.setTextColor(titleColor)

        holder.cardView.isEnabled = interactionsEnabled
        holder.cardView.alpha = if (interactionsEnabled) 1f else 0.72f
        holder.cardView.setOnClickListener {
            if (interactionsEnabled) {
                listener.onSessionSelected(item)
            }
        }
        holder.cardView.setOnLongClickListener {
            if (interactionsEnabled && item.sessionId > 0L) {
                listener.onSessionLongPressed(item)
                true
            } else {
                false
            }
        }
        holder.actionButton.setOnClickListener {
            if (interactionsEnabled && item.sessionId > 0L) listener.onSessionActionsRequested(item)
        }
        holder.actionButton.isEnabled = interactionsEnabled && item.sessionId > 0L
        holder.actionButton.alpha = if (interactionsEnabled) 1f else 0.72f
        holder.actionButton.visibility =
            if (item.ledgerArchived || item.sessionId <= 0L) View.GONE else View.VISIBLE
        ViewCompat.setAccessibilityDelegate(holder.cardView, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfoCompat
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
                info.isSelected = item.isCurrent
                info.isEnabled = interactionsEnabled
                if (item.sessionId > 0L) {
                    info.addAction(
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                            R.id.action_agent_session_actions,
                            host.context.getString(R.string.agent_session_action_more)
                        )
                    )
                }
            }

            override fun performAccessibilityAction(
                host: View,
                action: Int,
                args: Bundle?
            ): Boolean {
                if (action == R.id.action_agent_session_actions) {
                    if (!interactionsEnabled || item.sessionId <= 0L) return false
                    listener.onSessionLongPressed(item)
                    return true
                }
                return super.performAccessibilityAction(host, action, args)
            }
        })
    }

    override fun getItemCount(): Int = items.size

    class AgentSessionViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val cardView: MaterialCardView = itemView.findViewById(R.id.card_agent_session)
        val viewIndicator: View = itemView.findViewById(R.id.view_agent_session_indicator)
        val textTitle: TextView = itemView.findViewById(R.id.text_agent_session_title)
        val textTimestamp: TextView = itemView.findViewById(R.id.text_agent_session_timestamp)
        val textPreview: TextView = itemView.findViewById(R.id.text_agent_session_preview)
        val textLedger: TextView = itemView.findViewById(R.id.text_agent_session_ledger)
        val actionButton: View = itemView.findViewById(R.id.button_agent_session_actions)
    }

}
