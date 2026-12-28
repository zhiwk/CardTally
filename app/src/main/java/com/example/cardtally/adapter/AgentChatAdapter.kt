package com.example.cardtally.adapter

import android.graphics.Bitmap
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.R
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiClarificationAction
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.util.AiChatThumbnailCoordinator
import com.example.cardtally.util.AiChatThumbnailLoader
import com.example.cardtally.util.AiChatThumbnailStore
import com.example.cardtally.util.AiReplyMarkdown
import com.example.cardtally.util.ThemeColorHelper
import kotlin.math.roundToInt

class AgentChatAdapter(
    private val onClarificationAction: ((String, AiClarificationAction) -> Unit)? = null,
    private val isClarificationActive: (AiClarificationCard) -> Boolean = { false },
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val onOpenRecord: ((AiRecordSnapshot) -> Unit)? = null,
    private val onOpenImage: ((String) -> Unit)? = null,
    private val onOpenPendingImage: ((Bitmap) -> Unit)? = null
) : RecyclerView.Adapter<AgentChatAdapter.AgentChatViewHolder>() {

    private val messages = mutableListOf<AiChatMessage>()
    private val pendingUserThumbnails = mutableMapOf<Long, Bitmap>()
    private var streamingMessageIndex: Int = -1
    // This list only appends and removes its last draft. Positions survive streaming replacements,
    // while new sessions (including their unsaved, id=0 rows) always start with fresh state.
    private val expandedProcesses = mutableMapOf<Int, Boolean>()
    private val expandedToolProcesses = mutableMapOf<Int, Boolean>()
    private val expandedReplies = mutableMapOf<Int, Boolean>()
    private val expandedQueryGroups = mutableMapOf<Int, MutableSet<Int>>()

    /**
     * Replaces all messages (used for initial load or complete refresh).
     */
    fun submitMessages(newMessages: List<AiChatMessage>) {
        messages.clear()
        messages.addAll(newMessages)
        val retainedPendingIds = newMessages.asSequence()
            .filter { it.role == AiChatRole.USER && it.id > 0L }
            .map { it.id }
            .toSet()
        pendingUserThumbnails.keys.retainAll(retainedPendingIds)
        streamingMessageIndex = -1
        expandedProcesses.clear()
        expandedToolProcesses.clear()
        expandedReplies.clear()
        expandedQueryGroups.clear()
        notifyDataSetChanged()
    }

    /**
     * Appends a new message to the list.
     */
    fun appendMessage(message: AiChatMessage) {
        messages.add(message)
        notifyItemInserted(messages.size - 1)
    }

    /** Shows an already-sent user image from memory until its private thumbnail file is bound. */
    fun setPendingUserThumbnail(messageId: Long, bitmap: Bitmap?) {
        if (messageId <= 0L) return
        if (bitmap == null || bitmap.isRecycled) pendingUserThumbnails.remove(messageId)
        else pendingUserThumbnails[messageId] = bitmap
        val index = messages.indexOfFirst { it.id == messageId }
        if (index >= 0) notifyItemChanged(index, Unit)
    }

    fun clearPendingThumbnails() {
        pendingUserThumbnails.clear()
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
        expandedQueryGroups.remove(streamingMessageIndex)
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
            notifyItemChanged(streamingMessageIndex, Unit)
        }
    }

    /** Replaces the streaming draft with a structured local update (cards, prefix, body). */
    fun updateStreamingMessage(message: AiChatMessage) {
        if (streamingMessageIndex in messages.indices) {
            messages[streamingMessageIndex] = message
            expandedQueryGroups.remove(streamingMessageIndex)
            notifyItemChanged(streamingMessageIndex, Unit)
        }
    }

    /**
     * Finalizes the streaming message with final content and reasoning.
     * If isError is true, marks it as an error message.
     */
    fun finalizeStreamingMessage(
        finalContent: String,
        reasoning: String = "",
        isError: Boolean = false,
        analysis: AiChatAnalysis? = null,
        toolCards: List<AiToolCard> = emptyList(),
        transcriptPrefixLength: Int? = null,
        localNotice: AiLocalNotice? = null,
        clarification: AiClarificationCard? = null,
        foldProcessCards: Boolean = false,
        explicitReplyRequest: Boolean = false
    ) {
        if (streamingMessageIndex >= 0 && streamingMessageIndex < messages.size) {
            val finalMessage = messages[streamingMessageIndex].copy(
                content = finalContent,
                reasoning = reasoning.takeIf { it.isNotBlank() },
                isError = isError,
                analysis = analysis,
                toolCards = toolCards,
                transcriptPrefixLength = transcriptPrefixLength,
                localNotice = localNotice,
                localStatus = null,
                clarification = clarification,
                foldProcessCards = foldProcessCards,
                explicitReplyRequest = explicitReplyRequest
            )
            messages[streamingMessageIndex] = finalMessage
            if (analysis != null || toolCards.isNotEmpty()) {
                expandedProcesses.remove(streamingMessageIndex)
                expandedToolProcesses.remove(streamingMessageIndex)
            }
            expandedReplies.remove(streamingMessageIndex)
            expandedQueryGroups.remove(streamingMessageIndex)
            notifyItemChanged(streamingMessageIndex, Unit)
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
            expandedToolProcesses.remove(streamingMessageIndex)
            expandedReplies.remove(streamingMessageIndex)
            expandedQueryGroups.remove(streamingMessageIndex)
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
        val thumbnailLayoutParams =
            holder.layoutUserThumbnail.layoutParams as LinearLayout.LayoutParams
        val roleLayoutParams = holder.textRole.layoutParams as LinearLayout.LayoutParams
        val roleOffset = 12.dp(context)
        val display = AiReplyPresentation.display(context, message)
        val visibleText = display.text
        val clarification = message.clarification
        val clarificationProse = if (clarification != null) {
            AiReplyPresentation.clarificationProse(visibleText, clarification)
        } else null
        val displayText = clarificationProse?.text ?: visibleText
        val now = nowMillis()
        val clarificationActive = message.role == AiChatRole.ASSISTANT &&
            clarification != null && !clarification.isExpiredAt(now) &&
            isClarificationActive(clarification)
        val foldsProcessCards = message.role == AiChatRole.ASSISTANT &&
            AiReplyPresentation.foldsProcessCards(message)
        val hiddenPartialQuery = foldsProcessCards &&
            message.toolCards.any {
                it.type == AiToolCardType.QUERY && it.query?.hasMore == true
            }
        val partialNotice = when {
            message.analysis?.partial == true -> message.analysis.partialScope?.takeIf { it.isNotBlank() }?.let { scope ->
                context.getString(R.string.ai_record_analysis_partial_scope, scope)
            } ?: context.getString(R.string.ai_record_analysis_partial)
            hiddenPartialQuery -> context.getString(R.string.ai_query_has_more)
            else -> null
        }
        val unconfirmedWriteNotice = AiReplyPresentation.needsUnconfirmedWriteNotice(message, visibleText)
        val standaloneNotice = display.notice != null &&
            message.toolCards.none { it.type == AiToolCardType.STATUS }
        val showCards = message.role == AiChatRole.ASSISTANT &&
            (message.toolCards.isNotEmpty() || clarification != null ||
                unconfirmedWriteNotice || standaloneNotice)
        val statusOnly = message.role == AiChatRole.ASSISTANT &&
            message.toolCards.size == 1 &&
            message.toolCards.single().type == AiToolCardType.STATUS &&
            message.transcriptPrefixLength == null &&
            message.analysis == null && clarification == null && !message.foldProcessCards
        val replyPlan = if (message.role == AiChatRole.ASSISTANT && clarification == null) {
            AiReplyPresentation.planReply(message, visibleText, partialNotice, display.notice != null)
        } else null
        val foldableReply = showCards && position != streamingMessageIndex && if (clarification != null) {
            clarificationProse?.mode == AiReplyPresentation.ProseMode.FOLDABLE
        } else {
            replyPlan != null && replyPlan.mode != AiReplyPresentation.ReplyMode.DIRECT
        }
        val replyExpanded = foldableReply && (expandedReplies[position] ?: false)
        val renderedReplyText = when {
            message.role != AiChatRole.ASSISTANT -> displayText
            clarification != null -> displayText
            replyPlan == null -> displayText
            replyPlan.mode == AiReplyPresentation.ReplyMode.MIXED -> {
                if (replyExpanded) replyPlan.fullText else replyPlan.collapsedText
            }
            replyPlan.mode == AiReplyPresentation.ReplyMode.FOLDED -> {
                // Keep the folded reply available in the bound view for stable inspection and
                // rebinding; GONE below keeps it out of the collapsed layout.
                replyPlan.fullText
            }
            else -> replyPlan.fullText
        }
        holder.textRole.visibility = View.GONE
        holder.textMessage.text = if (message.role == AiChatRole.ASSISTANT) {
            AiReplyMarkdown.format(context, renderedReplyText)
        } else {
            renderedReplyText
        }
        holder.textMessage.visibility = when {
            message.role != AiChatRole.ASSISTANT -> View.VISIBLE
            clarification != null -> when (clarificationProse?.mode) {
                AiReplyPresentation.ProseMode.DIRECT -> View.VISIBLE
                AiReplyPresentation.ProseMode.FOLDABLE -> if (replyExpanded) View.VISIBLE else View.GONE
                else -> View.GONE
            }
            replyPlan?.mode == AiReplyPresentation.ReplyMode.MIXED -> View.VISIBLE
            statusOnly || (showCards && renderedReplyText.isBlank()) -> View.GONE
            message.localStatus?.isNotBlank() == true && renderedReplyText.isBlank() -> View.GONE
            foldableReply && !replyExpanded -> View.GONE
            else -> View.VISIBLE
        }
        if (message.role == AiChatRole.ASSISTANT && !partialNotice.isNullOrBlank()) {
            holder.textCoverageNotice.visibility = View.VISIBLE
            holder.textCoverageNotice.text = partialNotice
        } else {
            holder.textCoverageNotice.visibility = View.GONE
            holder.textCoverageNotice.text = null
        }
        val localStatus = message.localStatus.orEmpty()
        if (message.role == AiChatRole.ASSISTANT && localStatus.isNotBlank()) {
            holder.textLocalStatus.visibility = View.VISIBLE
            holder.textLocalStatus.text = localStatus
        } else {
            holder.textLocalStatus.visibility = View.GONE
            holder.textLocalStatus.text = null
        }

        if (message.role == AiChatRole.USER) {
            holder.container.gravity = Gravity.END
            holder.textRole.text = context.getString(R.string.agent_role_you)
            roleLayoutParams.marginStart = 0
            roleLayoutParams.marginEnd = roleOffset
            bubbleLayoutParams.marginStart = 72.dp(context)
            bubbleLayoutParams.marginEnd = 0
            thumbnailLayoutParams.marginStart = 16.dp(context)
            thumbnailLayoutParams.marginEnd = 0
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
            thumbnailLayoutParams.marginStart = 0
            thumbnailLayoutParams.marginEnd = 44.dp(context)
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
        holder.layoutUserThumbnail.layoutParams = thumbnailLayoutParams
        bindUserThumbnail(holder, message, context)

        holder.layoutRecordCards.visibility = if (showCards) View.VISIBLE else View.GONE
        if (showCards) {
            val processExpanded = expandedToolProcesses[position] ?: false
            val toggleProcess: () -> Unit = toggle@{
                val currentPosition = holder.bindingAdapterPosition
                    .takeIf { it != RecyclerView.NO_POSITION }
                    ?: position.takeIf { holder.itemView.parent == null }
                    ?: return@toggle
                if (messages.getOrNull(currentPosition) !== message) return@toggle
                expandedToolProcesses[currentPosition] =
                    !(expandedToolProcesses[currentPosition] ?: processExpanded)
                notifyItemChanged(currentPosition, Unit)
            }
            val toggleReply: (() -> Unit)? = if (foldableReply) {
                toggle@{
                    val currentPosition = holder.bindingAdapterPosition
                        .takeIf { it != RecyclerView.NO_POSITION }
                        ?: position.takeIf { holder.itemView.parent == null }
                        ?: return@toggle
                    if (messages.getOrNull(currentPosition) !== message) return@toggle
                    expandedReplies[currentPosition] =
                        !(expandedReplies[currentPosition] ?: replyExpanded)
                    notifyItemChanged(currentPosition, Unit)
                }
            } else null
            val toggleQueryGroup: (Int) -> Unit = toggleQuery@{ groupIndex ->
                val currentPosition = holder.bindingAdapterPosition
                    .takeIf { it != RecyclerView.NO_POSITION }
                    ?: position.takeIf { holder.itemView.parent == null }
                    ?: return@toggleQuery
                if (messages.getOrNull(currentPosition) !== message) return@toggleQuery
                val expandedGroups = expandedQueryGroups.getOrPut(currentPosition) { mutableSetOf() }
                if (!expandedGroups.add(groupIndex)) expandedGroups.remove(groupIndex)
                notifyItemChanged(currentPosition, Unit)
            }
            val clarificationCallback: ((AiClarificationAction) -> Unit)? =
                if (clarification != null && clarificationActive) {
                    { action ->
                        if (!clarification.isExpiredAt(nowMillis()) &&
                            isClarificationActive(clarification)
                        ) {
                            onClarificationAction?.invoke(clarification.id, action)
                        }
                    }
                } else null
            AiToolCardRenderer.render(
                holder.layoutRecordCards, message, onOpenRecord,
                processExpanded, toggleProcess,
                foldableReply, replyExpanded, toggleReply,
                display = display,
                unconfirmedWriteNotice = unconfirmedWriteNotice,
                clarificationActive = clarificationActive,
                onClarificationAction = clarificationCallback,
                nowMillis = now,
                queryGroupExpanded = expandedQueryGroups[position].orEmpty(),
                onToggleQueryGroup = toggleQueryGroup
            )
        } else {
            holder.layoutRecordCards.removeAllViews()
        }
        val mixedCollapsed = clarification == null &&
            replyPlan?.mode == AiReplyPresentation.ReplyMode.MIXED && !replyExpanded
        val desiredOrder = if (message.role == AiChatRole.ASSISTANT && message.analysis != null) {
            listOf(
                holder.textRole, holder.textMessage, holder.textCoverageNotice,
                holder.layoutRecordCards, holder.layoutReasoning, holder.layoutUserThumbnail,
                holder.textLocalStatus
            )
        } else if (mixedCollapsed) {
            listOf(
                holder.textRole, holder.layoutReasoning, holder.textCoverageNotice,
                holder.textMessage, holder.layoutRecordCards, holder.layoutUserThumbnail,
                holder.textLocalStatus
            )
        } else {
            listOf(
                holder.textRole, holder.layoutReasoning, holder.textCoverageNotice,
                holder.layoutRecordCards, holder.layoutUserThumbnail,
                holder.textMessage, holder.textLocalStatus
            )
        }
        ensureChildOrder(holder.container, desiredOrder)
        bindProcess(holder, message, position)
    }

    private fun bindUserThumbnail(
        holder: AgentChatViewHolder,
        message: AiChatMessage,
        context: android.content.Context
    ) {
        val container = holder.layoutUserThumbnail
        val card = holder.cardUserThumbnail
        val image = holder.imageUserThumbnail
        val token = message.localThumbnail?.takeIf {
            message.role == AiChatRole.USER && AiChatThumbnailStore.file(context, it) != null
        }
        val pending = if (message.role == AiChatRole.USER) {
            pendingUserThumbnails[message.id]?.takeIf { !it.isRecycled }
                ?: AiChatThumbnailCoordinator.pendingBitmap(
                    message.sessionId, message.id, token
                )
        } else null
        if (token == null && pending == null) {
            container.visibility = View.GONE
            image.tag = null
            image.setImageDrawable(null)
            card.setOnClickListener(null)
            card.contentDescription = null
            card.isEnabled = false
            return
        }
        val metrics = context.resources.displayMetrics
        val maxWidth = minOf(
            300.dp(context),
            (metrics.widthPixels - 32.dp(context) - 16.dp(context))
                .coerceAtLeast(144.dp(context))
        )
        val maxHeight = minOf(
            520.dp(context),
            (metrics.heightPixels * 0.72f).toInt().coerceAtLeast(240.dp(context))
        )
        fun applySize(bitmap: Bitmap, tag: String) {
            if (image.tag != tag) return
            val scale = minOf(
                maxWidth.toFloat() / bitmap.width.coerceAtLeast(1),
                maxHeight.toFloat() / bitmap.height.coerceAtLeast(1)
            )
            val params = image.layoutParams
            params.width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            params.height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            image.layoutParams = params
        }
        container.visibility = View.VISIBLE
        card.isEnabled = true
        card.isClickable = true
        card.isFocusable = true
        card.contentDescription = context.getString(R.string.agent_image_sent_description)
        val activeToken = token
        if (activeToken != null) {
            card.setOnClickListener { onOpenImage?.invoke(activeToken) }
            if (pending != null) {
                image.tag = activeToken
                image.setImageBitmap(pending)
                applySize(pending, activeToken)
            } else if (image.tag != activeToken) {
                image.setImageDrawable(null)
                image.layoutParams?.let { params ->
                    params.width = ViewGroup.LayoutParams.WRAP_CONTENT
                    params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    image.layoutParams = params
                }
            }
            AiChatThumbnailLoader.loadInto(
                context, activeToken, image,
                onUnavailable = {
                    if (image.tag == activeToken) {
                        pendingUserThumbnails.remove(message.id)
                        AiChatThumbnailCoordinator.releasePending(
                            message.sessionId, message.id, activeToken
                        )
                        container.visibility = View.GONE
                        image.setImageDrawable(null)
                    }
                },
                onLoaded = { bitmap ->
                    pendingUserThumbnails.remove(message.id)
                    AiChatThumbnailCoordinator.releasePending(
                        message.sessionId, message.id, activeToken
                    )
                    applySize(bitmap, activeToken)
                }
            )
            return
        }
        val pendingBitmap = pending ?: return
        val pendingTag = "pending:${message.id}"
        image.tag = pendingTag
        if (image.layoutParams?.width != ViewGroup.LayoutParams.WRAP_CONTENT) {
            image.layoutParams?.let { params ->
                params.width = ViewGroup.LayoutParams.WRAP_CONTENT
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                image.layoutParams = params
            }
        }
        image.setImageBitmap(pendingBitmap)
        applySize(pendingBitmap, pendingTag)
        card.setOnClickListener { onOpenPendingImage?.invoke(pendingBitmap) }
    }

    private fun ensureChildOrder(container: LinearLayout, desired: List<View>) {
        if (container.childCount == desired.size &&
            desired.indices.all { container.getChildAt(it) === desired[it] }
        ) return
        // bringToFront requests layout every call; only reorder when the recycled row differs.
        desired.forEach { it.bringToFront() }
    }

    private fun bindProcess(holder: AgentChatViewHolder, message: AiChatMessage, position: Int) {
        val context = holder.itemView.context
        val analysis = message.analysis
        val reasoning = message.reasoning
            ?.takeUnless { it.startsWith("CardTally/chat-analysis/v1:") }
            .orEmpty()
        val hasProcess = message.role == AiChatRole.ASSISTANT && (analysis != null || reasoning.isNotBlank())
        holder.layoutReasoning.visibility = if (hasProcess) View.VISIBLE else View.GONE
        if (!hasProcess) {
            holder.textReasoningBody.text = null
            holder.rowReasoningHeader.setOnClickListener(null)
            return
        }

        // The visual order is applied in bindMessage so cards, advice, reasoning and answer stay deterministic.
        val processLayout = holder.layoutReasoning.layoutParams as LinearLayout.LayoutParams
        processLayout.topMargin = if (analysis != null) 8.dp(context) else 0
        processLayout.bottomMargin = if (analysis == null) 8.dp(context) else 0
        holder.layoutReasoning.layoutParams = processLayout
        holder.rowReasoningHeader.minimumHeight = 48.dp(context)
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
        ViewCompat.setStateDescription(
            holder.rowReasoningHeader,
            context.getString(if (expanded) R.string.ai_disclosure_expanded else R.string.ai_disclosure_collapsed)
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
            if (expanded) R.drawable.tabler_chevron_down else R.drawable.tabler_chevron_right
        )
    }

    override fun getItemCount(): Int = messages.size

    /**
     * Read-only snapshot of the rendered rows, used by instrumentation tests to
     * assert which assistant text actually reached the adapter.
     */
    internal fun messageSnapshot(): List<Pair<AiChatRole, String>> =
        messages.map { it.role to it.visibleContent }

    internal fun displayedTextSnapshot(context: android.content.Context): List<Pair<AiChatRole, String>> =
        messages.map { it.role to AiReplyPresentation.display(context, it).text }

    internal fun reasoningSnapshot(): List<String?> =
        messages.map { it.reasoning }

    internal fun toolCardsSnapshot(): List<List<AiToolCard>> =
        messages.map { it.toolCards }

    internal fun localNoticeSnapshot(): List<AiLocalNotice?> =
        messages.map { it.localNotice }

    internal fun clarificationSnapshot(): AiClarificationCard? =
        messages.lastOrNull()?.clarification

    internal fun replaceMessageAt(position: Int, message: AiChatMessage) {
        if (position !in messages.indices) return
        messages[position] = message
        notifyItemChanged(position, Unit)
    }

    class AgentChatViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val container: LinearLayout = itemView.findViewById(R.id.layout_agent_message_container)
        val textRole: TextView = itemView.findViewById(R.id.text_agent_message_role)
        val layoutReasoning: LinearLayout = itemView.findViewById(R.id.layout_agent_reasoning)
        val rowReasoningHeader: LinearLayout = itemView.findViewById(R.id.row_agent_reasoning_header)
        val textReasoningTitle: TextView = itemView.findViewById(R.id.text_agent_reasoning_title)
        val textReasoningBody: TextView = itemView.findViewById(R.id.text_agent_reasoning_body)
        val imageReasoningChevron: ImageView = itemView.findViewById(R.id.image_agent_reasoning_chevron)
        val layoutRecordCards: LinearLayout = itemView.findViewById(R.id.layout_agent_record_cards)
        val layoutUserThumbnail: View = itemView.findViewById(R.id.layout_agent_user_thumbnail_container)
        val cardUserThumbnail: View = itemView.findViewById(R.id.card_agent_user_thumbnail)
        val imageUserThumbnail: ImageView = itemView.findViewById(R.id.image_agent_user_thumbnail)
        val textMessage: TextView = itemView.findViewById(R.id.text_agent_message_body)
        val textCoverageNotice: TextView = itemView.findViewById(R.id.text_agent_coverage_notice)
        val textLocalStatus: TextView = itemView.findViewById(R.id.text_agent_local_status)
    }

    private fun Int.dp(viewContext: android.content.Context): Int {
        return (this * viewContext.resources.displayMetrics.density).roundToInt()
    }
}
