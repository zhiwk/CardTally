package com.example.cardtally.adapter

import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.R
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.util.ThemeColorHelper
import kotlin.math.roundToInt

class AgentChatAdapter : RecyclerView.Adapter<AgentChatAdapter.AgentChatViewHolder>() {

    private val messages = mutableListOf<AiChatMessage>()
    private var streamingMessageIndex: Int = -1
    // This list only appends and removes its last draft. Positions survive streaming replacements,
    // while new sessions (including their unsaved, id=0 rows) always start with fresh state.
    private val expandedProcesses = mutableMapOf<Int, Boolean>()

    /**
     * Replaces all messages (used for initial load or complete refresh).
     */
    fun submitMessages(newMessages: List<AiChatMessage>) {
        messages.clear()
        messages.addAll(newMessages)
        streamingMessageIndex = -1
        expandedProcesses.clear()
        notifyDataSetChanged()
    }

    /**
     * Appends a new message to the list.
     */
    fun appendMessage(message: AiChatMessage) {
        messages.add(message)
        notifyItemInserted(messages.size - 1)
    }

    /**
     * Sets up a streaming message placeholder. Returns the index of the streaming message.
     */
    fun startStreamingMessage(): Int {
        val message = AiChatMessage(
            role = AiChatRole.ASSISTANT,
            content = ""
        )
        messages.add(message)
        streamingMessageIndex = messages.size - 1
        notifyItemInserted(streamingMessageIndex)
        return streamingMessageIndex
    }

    /**
     * Updates the content of the currently streaming message.
     */
    fun updateStreamingContent(content: String, reasoning: String = "") {
        if (streamingMessageIndex >= 0 && streamingMessageIndex < messages.size) {
            val updatedMessage = messages[streamingMessageIndex].copy(
                content = content,
                reasoning = reasoning.takeIf { it.isNotBlank() }
            )
            messages[streamingMessageIndex] = updatedMessage
            notifyItemChanged(streamingMessageIndex)
        }
    }

    /**
     * Finalizes the streaming message with final content and reasoning.
     * If isError is true, marks it as an error message.
     */
    fun finalizeStreamingMessage(
        finalContent: String, reasoning: String = "", isError: Boolean = false, analysis: AiChatAnalysis? = null
    ) {
        if (streamingMessageIndex >= 0 && streamingMessageIndex < messages.size) {
            val finalMessage = messages[streamingMessageIndex].copy(
                content = finalContent,
                reasoning = reasoning.takeIf { it.isNotBlank() },
                isError = isError,
                analysis = analysis
            )
            messages[streamingMessageIndex] = finalMessage
            if (analysis != null) expandedProcesses.remove(streamingMessageIndex)
            notifyItemChanged(streamingMessageIndex)
            streamingMessageIndex = -1
        }
    }

    /**
     * Removes the streaming placeholder entirely without persisting it. Used when
     * a request is stopped before any assistant content arrived, so the empty
     * bubble does not linger in the list.
     */
    fun discardStreamingPlaceholder() {
        if (streamingMessageIndex in 0 until messages.size) {
            messages.removeAt(streamingMessageIndex)
            expandedProcesses.remove(streamingMessageIndex)
            notifyItemRemoved(streamingMessageIndex)
            streamingMessageIndex = -1
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AgentChatViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_agent_message, parent, false)
        return AgentChatViewHolder(view)
    }

    override fun onBindViewHolder(holder: AgentChatViewHolder, position: Int) {
        bindMessage(holder, position)
    }

    override fun onBindViewHolder(
        holder: AgentChatViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        bindMessage(holder, position)
    }

    private fun bindMessage(holder: AgentChatViewHolder, position: Int) {
        val message = messages[position]
        val context = holder.itemView.context
        val bubbleLayoutParams = holder.textMessage.layoutParams as LinearLayout.LayoutParams
        val roleLayoutParams = holder.textRole.layoutParams as LinearLayout.LayoutParams
        val roleOffset = 12.dp(context)

        holder.textMessage.text = if (message.analysis?.partial == true) {
            val notice = message.analysis.partialScope?.takeIf { it.isNotBlank() }?.let { scope ->
                context.getString(R.string.ai_record_analysis_partial_scope, scope)
            } ?: context.getString(R.string.ai_record_analysis_partial)
            message.visibleContent + "\n\n" + notice
        } else {
            message.visibleContent
        }

        if (message.role == AiChatRole.USER) {
            holder.container.gravity = Gravity.END
            holder.textRole.text = context.getString(R.string.agent_role_you)
            roleLayoutParams.marginStart = 0
            roleLayoutParams.marginEnd = roleOffset
            bubbleLayoutParams.marginStart = 72.dp(context)
            bubbleLayoutParams.marginEnd = 0
            holder.textMessage.setBackgroundResource(R.drawable.bg_agent_bubble_user)
            holder.textMessage.backgroundTintList = null
            holder.textMessage.setTextColor(
                ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer)
            )
        } else {
            holder.container.gravity = Gravity.START
            holder.textRole.text = context.getString(R.string.agent_role_assistant)
            roleLayoutParams.marginStart = roleOffset
            roleLayoutParams.marginEnd = 0
            bubbleLayoutParams.marginStart = 0
            bubbleLayoutParams.marginEnd = 44.dp(context)
            holder.textMessage.setBackgroundResource(R.drawable.bg_agent_bubble_assistant)
            holder.textMessage.backgroundTintList = null
            holder.textMessage.setTextColor(
                if (message.isError) {
                    ThemeColorHelper.resolveThemeAwareResource(context, R.color.error_primary)
                } else {
                    ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurface)
                }
            )
        }

        holder.textRole.layoutParams = roleLayoutParams
        holder.textMessage.layoutParams = bubbleLayoutParams

        bindProcess(holder, message, position)
    }

    private fun bindProcess(holder: AgentChatViewHolder, message: AiChatMessage, position: Int) {
        val context = holder.itemView.context
        val analysis = message.analysis
        val reasoning = message.reasoning.orEmpty()
        val hasProcess = message.role == AiChatRole.ASSISTANT && (analysis != null || reasoning.isNotBlank())
        holder.layoutReasoning.visibility = if (hasProcess) View.VISIBLE else View.GONE
        if (!hasProcess) {
            holder.textReasoningBody.text = null
            holder.rowReasoningHeader.setOnClickListener(null)
            return
        }

        // An advisory answer comes first. Ordinary model reasoning keeps its existing position and preview.
        if (analysis != null) holder.layoutReasoning.bringToFront() else holder.textMessage.bringToFront()
        val processLayout = holder.layoutReasoning.layoutParams as LinearLayout.LayoutParams
        processLayout.topMargin = if (analysis != null) 8.dp(context) else 0
        processLayout.bottomMargin = if (analysis == null) 8.dp(context) else 0
        holder.layoutReasoning.layoutParams = processLayout
        holder.rowReasoningHeader.minimumHeight = if (analysis != null) 48.dp(context) else 32.dp(context)
        holder.textReasoningTitle.setText(
            if (analysis != null) R.string.ai_record_analysis_title else R.string.agent_reasoning_title
        )

        val expanded = expandedProcesses[position] ?: (
            analysis == null && position == streamingMessageIndex && message.content.isBlank()
        )
        holder.textReasoningBody.visibility = if (analysis != null && !expanded) View.GONE else View.VISIBLE
        holder.textReasoningBody.text = when {
            analysis == null -> reasoning
            !expanded -> null
            else -> buildString {
                appendLine(context.getString(R.string.ai_record_analysis_receipt))
                append(analysis.scope)
                append("\n\n")
                append(message.content, 0, analysis.receiptLength)
                if (reasoning.isNotBlank()) {
                    append("\n\n")
                    appendLine(context.getString(R.string.agent_reasoning_title))
                    append(reasoning)
                }
            }
        }
        applyReasoningExpanded(holder, expanded)
        holder.rowReasoningHeader.contentDescription = context.getString(
            when {
                analysis != null && expanded -> R.string.ai_record_analysis_collapse
                analysis != null -> R.string.ai_record_analysis_expand
                expanded -> R.string.agent_reasoning_collapse
                else -> R.string.agent_reasoning_expand
            }
        )
        holder.rowReasoningHeader.setOnClickListener {
            val currentPosition = holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }
                ?: position.takeIf { holder.itemView.parent == null }
                ?: return@setOnClickListener
            if (messages.getOrNull(currentPosition) !== message) return@setOnClickListener
            expandedProcesses[currentPosition] = !(expandedProcesses[currentPosition] ?: expanded)
            notifyItemChanged(currentPosition, Unit)
        }
    }

    private fun applyReasoningExpanded(holder: AgentChatViewHolder, expanded: Boolean) {
        holder.textReasoningBody.maxLines = if (expanded) Int.MAX_VALUE else 2
        holder.textReasoningBody.ellipsize = if (expanded) null else TextUtils.TruncateAt.END
        holder.imageReasoningChevron.setImageResource(
            if (expanded) R.drawable.tabler_chevron_up else R.drawable.tabler_chevron_down
        )
    }

    override fun getItemCount(): Int = messages.size

    /**
     * Read-only snapshot of the rendered rows, used by instrumentation tests to
     * assert which assistant text actually reached the adapter.
     */
    internal fun messageSnapshot(): List<Pair<AiChatRole, String>> =
        messages.map { it.role to it.visibleContent }

    internal fun reasoningSnapshot(): List<String?> =
        messages.map { it.reasoning }

    class AgentChatViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val container: LinearLayout = itemView.findViewById(R.id.layout_agent_message_container)
        val textRole: TextView = itemView.findViewById(R.id.text_agent_message_role)
        val layoutReasoning: LinearLayout = itemView.findViewById(R.id.layout_agent_reasoning)
        val rowReasoningHeader: LinearLayout = itemView.findViewById(R.id.row_agent_reasoning_header)
        val textReasoningTitle: TextView = itemView.findViewById(R.id.text_agent_reasoning_title)
        val textReasoningBody: TextView = itemView.findViewById(R.id.text_agent_reasoning_body)
        val imageReasoningChevron: ImageView = itemView.findViewById(R.id.image_agent_reasoning_chevron)
        val textMessage: TextView = itemView.findViewById(R.id.text_agent_message_body)
    }

    private fun Int.dp(viewContext: android.content.Context): Int {
        return (this * viewContext.resources.displayMetrics.density).roundToInt()
    }
}
