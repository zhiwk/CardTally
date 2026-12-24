package com.example.cardtally

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.ai.AiRecordAssistant
import com.example.cardtally.ai.AiRecordAuditStore
import com.example.cardtally.ai.AiRecordClarificationFactory
import com.example.cardtally.ai.AiRecordEngine
import com.example.cardtally.ai.OkHttpRecordToolTransport
import com.example.cardtally.ai.RecordClarificationProtocol
import com.example.cardtally.ai.RecordToolTransport
import com.example.cardtally.adapter.AgentChatAdapter
import com.example.cardtally.adapter.AiRecordPreviewRenderer
import com.example.cardtally.adapter.AiReplyPresentation
import com.example.cardtally.adapter.AiToolCardRenderer
import com.example.cardtally.adapter.AgentSessionAdapter
import com.example.cardtally.adapter.AgentSessionListItem
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiClarificationAction
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.network.AiChatSender
import com.example.cardtally.network.MiniMaxChatResult
import com.example.cardtally.network.MiniMaxClient
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import com.example.cardtally.state.AgentScreenState
import com.example.cardtally.state.AiRequestIdentity
import com.example.cardtally.state.InFlightAiLifecycle
import com.example.cardtally.util.AgentSessionTitleHelper
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiRecordAnchor
import com.example.cardtally.util.CategorySheetUi
import com.example.cardtally.util.RecordCategoryDisplay
import com.example.cardtally.util.recordDeletionBlockedMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

class AgentFragment : Fragment() {

    private lateinit var recyclerMessages: RecyclerView
    private lateinit var recyclerSessions: RecyclerView
    private lateinit var layoutConfigMissing: View
    private lateinit var layoutSessionDrawer: View
    private lateinit var textStatus: TextView
    private lateinit var editMessage: EditText
    private lateinit var buttonSend: View
    private lateinit var buttonBack: View
    private lateinit var buttonHistory: View
    private lateinit var buttonNewSession: View
    private lateinit var textTitle: TextView
    private lateinit var buttonOpenSettings: View
    private lateinit var progressSending: ProgressBar
    private lateinit var overlaySessionDrawer: View
    private lateinit var imageSend: ImageView
    private lateinit var layoutComposerContainer: View
    private lateinit var imageStop: ImageView

    private lateinit var databaseHelper: DatabaseHelper
    private var miniMaxClient: AiChatSender = createDefaultSender()
    private val requestLifecycle = InFlightAiLifecycle()
    private val chatMessages = mutableListOf<AiChatMessage>()
    private lateinit var chatAdapter: AgentChatAdapter
    private lateinit var sessionAdapter: AgentSessionAdapter
    private lateinit var closeDrawerCallback: OnBackPressedCallback
    internal var isSending = false
        private set
    internal var hasActiveStream = false
        private set
    private var recordTurn = false
    private var recordAssistant: AiRecordAssistant? = null
    private var recordTurnReceiptText: String = ""
    private var recordTurnCards: List<AiToolCard> = emptyList()
    private var recordTurnBody: String = ""
    private var persistedAssistantMessageId: Long = 0L
    private var persistedAssistantSessionId: Long = 0L
    private var persistedAssistantCreatedAt: Long = 0L
    private lateinit var recordActionPanel: View
    private lateinit var recordActionText: TextView
    private var currentSessionId = 0L
    private var pageLedgerId = 0L
    private var legacySessionDialog: AlertDialog? = null
    private var isSessionDrawerOpen = false
    // Monotonically increasing request identity. A callback is only applied when
    // its captured requestId matches this value, so a stopped request A cannot
    // overwrite or finish a later request B. Stale ids are simply ignored.
    private val requestIdentity = AiRequestIdentity()
    private var skipNextResumeReload = false
    private var activeClarificationId: String? = null
    /** Live-only config check; never persisted in cards or backups. */
    private var activeClarificationFingerprint: String? = null
    private var pendingClarificationAssetCardId: String? = null
    private var clarificationDialog: AlertDialog? = null
    private var clarificationDateDialog: DatePickerDialog? = null
    private var localClarificationDialog: LocalClarificationDialog? = null
    internal var clarificationNowForTest: (() -> Long)? = null
    internal var localClarificationUiRefreshForTest: (() -> Unit)? = null

    private fun clarificationNow(): Long =
        clarificationNowForTest?.invoke() ?: System.currentTimeMillis()

    private data class LocalClarificationDialog(
        val plan: AiRecordEngine.Plan,
        val operationId: String,
        val cardId: String,
        val messagePosition: Int,
        val sessionId: Long,
        val ledgerId: Long,
        val config: MiniMaxConfig,
        val dialog: BottomSheetDialog,
        var resolved: Boolean = false
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_agent, container, false)

        pageLedgerId = DatabaseHelper(requireContext()).use { requireNotNull(it.getCurrentLedger()).id }
        databaseHelper = DatabaseHelper(requireContext(), pageLedgerId)
        recyclerMessages = view.findViewById(R.id.recycler_agent_messages)
        recyclerSessions = view.findViewById(R.id.recycler_agent_sessions)
        layoutConfigMissing = view.findViewById(R.id.layout_agent_config_missing)
        layoutSessionDrawer = view.findViewById(R.id.layout_agent_session_drawer)
        textStatus = view.findViewById(R.id.text_agent_status)
        editMessage = view.findViewById(R.id.edit_agent_message)
        buttonSend = view.findViewById(R.id.button_agent_send)
        buttonBack = view.findViewById(R.id.button_agent_back)
        buttonHistory = view.findViewById(R.id.button_agent_history)
        buttonNewSession = view.findViewById(R.id.button_agent_new_session)
        textTitle = view.findViewById(R.id.text_agent_title)
        buttonOpenSettings = view.findViewById(R.id.button_open_ai_settings)
        progressSending = view.findViewById(R.id.progress_agent_sending)
        overlaySessionDrawer = view.findViewById(R.id.view_agent_session_overlay)
        imageSend = view.findViewById(R.id.image_agent_send)
        imageStop = view.findViewById(R.id.image_agent_stop)
        layoutComposerContainer = view.findViewById(R.id.layout_agent_composer_container)

        recordActionPanel = view.findViewById(R.id.layout_ai_record_action)
        recordActionText = view.findViewById(R.id.text_ai_record_action)
        view.findViewById<View>(R.id.button_ai_record_review).setOnClickListener { recordAssistant?.review() }
        view.findViewById<View>(R.id.button_ai_record_reject).setOnClickListener { recordAssistant?.reject() }

        chatAdapter = AgentChatAdapter(
            onOpenRecord = { snapshot -> openReceiptRecordFromUi(snapshot) },
            onClarificationAction = { cardId, action -> handleClarificationAction(cardId, action) },
            isClarificationActive = { card -> isClarificationActive(card) },
            nowMillis = { clarificationNow() }
        )
        recyclerMessages.layoutManager = LinearLayoutManager(requireContext())
        recyclerMessages.adapter = chatAdapter
        childFragmentManager.setFragmentResultListener(
            RecordAssetPickerBottomSheetFragment.RESULT_KEY, viewLifecycleOwner
        ) { _, result ->
            handleClarificationAssetResult(result)
        }

        sessionAdapter = AgentSessionAdapter(object : AgentSessionAdapter.SessionActionListener {
            override fun onSessionSelected(item: AgentSessionListItem) {
                if (item.sessionId == currentSessionId) {
                    closeSessionDrawer()
                    return
                }
                switchToSession(item.sessionId)
                // switchToSession updates the title once the session actually changes.
            }

            override fun onSessionLongPressed(item: AgentSessionListItem) {
                showRenameSessionDialog(item)
            }
        })
        recyclerSessions.layoutManager = LinearLayoutManager(requireContext())
        recyclerSessions.adapter = sessionAdapter

        closeDrawerCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                closeSessionDrawer()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, closeDrawerCallback)

        ViewCompat.setAccessibilityHeading(textTitle, true)

        buttonBack.setOnClickListener {
            // Same dispatcher path as system Back: close a drawer/dialog first, then leave AI.
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        buttonHistory.setOnClickListener {
            if (isSending) return@setOnClickListener
            if (isSessionDrawerOpen) closeSessionDrawer() else openSessionDrawer()
        }

        buttonNewSession.setOnClickListener {
            if (isSending) return@setOnClickListener
            showCreateSessionDialog()
        }

        overlaySessionDrawer.setOnClickListener {
            closeSessionDrawer()
        }

        buttonOpenSettings.setOnClickListener {
            openAiSettings()
        }

        buttonSend.setOnClickListener {
            sendCurrentMessage()
        }

        editMessage.setOnEditorActionListener { _, actionId, event ->
            if (
                actionId == EditorInfo.IME_ACTION_SEND ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                sendCurrentMessage()
                true
            } else {
                false
            }
        }

        configureSessionDrawerWidth()
        configureSystemAndImeInsets(view)
        // Keep focus off the composer on entry so a cold AI start never opens the IME.
        view.isFocusableInTouchMode = true
        view.requestFocus()
        editMessage.clearFocus()
        val restoredState = AgentScreenState.readFrom(savedInstanceState)
        initializeChatState(restoredState)
        editMessage.setText(restoredState.composerText.takeIf {
            restoredState.activeSessionId == currentSessionId
        }.orEmpty())
        updateHeaderTitle()
        refreshChatUi()
        // The first entry is already fully loaded by initializeChatState; never post a
        // default position-0 restore over the real conversation. Restore saved scroll
        // synchronously before the first layout, and let the following onResume skip
        // a duplicate reload that would otherwise re-anchor the list.
        skipNextResumeReload = true
        if (savedInstanceState != null && restoredState.activeSessionId == currentSessionId) {
            restoreAgentScrollState(restoredState)
            view.post { restoreSessionDrawerState(restoredState) }
        } else {
            scrollMessagesToBottomImmediately()
            if (savedInstanceState != null) {
                view.post { restoreSessionDrawerState(restoredState) }
            }
        }
        return view
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentAgentState().writeTo(outState)
    }

    override fun onResume() {
        super.onResume()
        val skipInitialReload = skipNextResumeReload
        skipNextResumeReload = false

        var ledgerChanged = false
        val ledgerId = com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) ?: pageLedgerId
        if (ledgerId != pageLedgerId) {
            forceStopStreamingIfNeeded()
            clearActiveClarification()
            recordAssistant = null
            legacySessionDialog?.dismiss()
            databaseHelper.close()
            pageLedgerId = ledgerId
            databaseHelper = DatabaseHelper(requireContext(), ledgerId)
            initializeChatState(AgentScreenState.readFrom(null))
            editMessage.setText("")
            scrollMessagesToBottomImmediately()
            ledgerChanged = true
        }
        if (!AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext()) ||
            !AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())) {
            forceStopStreamingIfNeeded()
            // Keep the user on the assistant page and show the configuration
            // state instead of replacing the Fragment from onResume().
            refreshChatUi()
            return
        }
        if (skipInitialReload || ledgerChanged) {
            updateHeaderTitle()
            refreshChatUi()
            return
        }

        // A later resume (for example returning from background) refreshes persisted
        // messages without overriding the position the user was already viewing.
        val previousScroll = recyclerScrollState(recyclerMessages)
        ensureGreetingMessageIfNeeded(currentSessionId)
        loadCurrentSessionMessages(
            preserveScroll = previousScroll,
            scrollToBottomImmediately = previousScroll == null
        )
        refreshSessionList()
        updateHeaderTitle()
        refreshChatUi()
    }

    override fun onPause() {
        // Leaving the page invalidates every pending approval, including theme/config/session changes.
        if (recordTurn && isSending) stopActiveStreamByUser()
        clearActiveClarification()
        recordAssistant = null // Provider-private tool context never survives leaving the page.
        super.onPause()
    }

    override fun onDestroyView() {
        legacySessionDialog?.dismiss()
        legacySessionDialog = null
        clearActiveClarification()
        if (isSending) {
            stopActiveStreamByUser()
        }
        super.onDestroyView()
    }

    private fun refreshChatUi() {
        updateHeaderTitle()
        val configComplete = AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())
        layoutConfigMissing.visibility = if (configComplete) View.GONE else View.VISIBLE
        recyclerMessages.visibility = View.VISIBLE

        textStatus.text = if (configComplete) {
            getString(
                if (AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext())) R.string.ai_record_ready else R.string.agent_status_ready
            )
        } else {
            getString(R.string.agent_status_configuration_required)
        }

        updateSendingState(isSending, hasActiveStream)
    }

    private fun configureSystemAndImeInsets(root: View) {
        val header = root.findViewById<View>(R.id.appbar)
        val drawer = layoutSessionDrawer
        val headerTop = header.paddingTop
        val composerBottom = layoutComposerContainer.paddingBottom
        val drawerTop = drawer.paddingTop
        val drawerBottom = drawer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val safeHeaderTop = maxOf(headerTop, systemBars.top)
            val safeComposerBottom = maxOf(composerBottom, systemBars.bottom, ime.bottom)
            if (header.paddingTop != safeHeaderTop) {
                header.setPaddingRelative(
                    header.paddingStart, safeHeaderTop, header.paddingEnd, header.paddingBottom
                )
            }
            if (layoutComposerContainer.paddingBottom != safeComposerBottom) {
                layoutComposerContainer.setPaddingRelative(
                    layoutComposerContainer.paddingStart,
                    layoutComposerContainer.paddingTop,
                    layoutComposerContainer.paddingEnd,
                    safeComposerBottom
                )
            }
            val safeDrawerTop = maxOf(drawerTop, systemBars.top)
            val safeDrawerBottom = maxOf(drawerBottom, systemBars.bottom)
            if (drawer.paddingTop != safeDrawerTop || drawer.paddingBottom != safeDrawerBottom) {
                drawer.setPaddingRelative(
                    drawer.paddingStart, safeDrawerTop, drawer.paddingEnd, safeDrawerBottom
                )
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun updateHeaderTitle() {
        val session = if (currentSessionId > 0L) {
            databaseHelper.getAiChatSessionById(currentSessionId)
        } else {
            null
        }
        val customTitle = session?.title?.trim().orEmpty()
        textTitle.text = if (customTitle.isNotBlank() &&
            !AgentSessionTitleHelper.isDefaultTitle(customTitle)) {
            customTitle
        } else {
            getString(R.string.agent_title)
        }
    }

    /**
     * Drives the composer from an instrumentation test without depending on the
     * real IME. Only text is written; no persistence or network side effect.
     */
    internal fun setComposerTextForTest(text: String) {
        editMessage.setText(text)
    }

    /** Rendered chat rows, for instrumentation assertions on the send lifecycle. */
    internal fun messageSnapshotForTest(): List<Pair<AiChatRole, String>> =
        chatAdapter.displayedTextSnapshot(requireContext())

    internal fun toolCardSnapshotForTest(): List<List<AiToolCard>> =
        chatAdapter.toolCardsSnapshot()

    internal fun localNoticeSnapshotForTest(): List<AiLocalNotice?> =
        chatAdapter.localNoticeSnapshot()

    internal fun clarificationSnapshotForTest(): AiClarificationCard? =
        chatAdapter.clarificationSnapshot()

    /** Cancels and clears any in-flight request without touching the user draft. */
    internal fun forceStopForTest() {
        if (isSending) stopActiveStreamByUser()
    }

    internal fun sendCurrentMessage() {
        if (com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) != pageLedgerId ||
            databaseHelper.getAiChatSessionById(currentSessionId)?.ledgerId != pageLedgerId) return
        if (isSending) {
            stopActiveStreamByUser()
            return
        }

        closeSessionDrawer()

        if (!AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())) {
            refreshChatUi()
            openAiSettings()
            return
        }

        val content = editMessage.text.toString().trim()
        if (content.isBlank()) {
            editMessage.error = getString(R.string.agent_error_empty_message)
            return
        }
        if (content.length > com.example.cardtally.ai.AiSessionContext.MAX_CHARACTERS) {
            editMessage.error = getString(R.string.agent_message_too_long)
            return
        }

        // Reject an unusable request URL before the request is registered as in
        // flight: the client would otherwise report that failure synchronously.
        if (!AiAssistantSettingsHelper.getMiniMaxConfig(requireContext()).hasValidRequestUrl()) {
            editMessage.error = getString(R.string.agent_error_invalid_url)
            openAiSettings()
            return
        }

        val clarificationFollowUp =
            !RecordClarificationProtocol.isSingleCreateIntent(content) &&
                RecordClarificationProtocol.isClearClarificationSupplement(content) &&
                chatMessages.lastOrNull()?.clarification?.let { card ->
                    isClarificationActive(card)
                } == true

        editMessage.error = null
        editMessage.setText("")
        clearActiveClarification()

        recordTurnReceiptText = ""
        recordTurnCards = emptyList()
        recordTurnBody = ""
        persistedAssistantMessageId = 0L
        persistedAssistantSessionId = 0L
        persistedAssistantCreatedAt = 0L
        recordTurn = AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext())
        val createdAt = System.currentTimeMillis()
        val userMessage = AiChatMessage(
            sessionId = currentSessionId,
            role = AiChatRole.USER,
            content = content,
            createdAt = createdAt,
            isLocalOnly = recordTurn
        )
        databaseHelper.addAiChatMessage(userMessage)
        chatMessages.add(userMessage)
        chatAdapter.appendMessage(userMessage)
        refreshSessionList()
        scrollToBottom()

        val placeholderMessage = AiChatMessage(role = AiChatRole.ASSISTANT, content = "")
        chatMessages.add(placeholderMessage)
        chatAdapter.startStreamingMessage()

        val requestId = requestIdentity.begin(currentSessionId)
        val requestSessionId = currentSessionId

        isSending = true
        hasActiveStream = false
        updateSendingState(isSending, hasActiveStream)

        // Register the request as in flight before the sender runs. A sender may
        // report a failure synchronously (which has already been ruled out for the
        // predictable cases above), and the terminal handler must then be able to
        // clear the busy state instead of being overwritten by a late markStarted.
        requestLifecycle.registerPending()

        val handle = if (recordTurn) {
            val ledgerId = requireNotNull(databaseHelper.getCurrentLedger()).id
            val config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
            recordAssistant = AiRecordAssistant(
                requireContext(), config,
                ledgerId, requestSessionId,
                onPending = { plan ->
                    if (isAdded && isCurrentRequest(requestId, requestSessionId)) showRecordAction(plan)
                },
                onLocalResult = { text ->
                    updateRecordTurnDraft(requestId, requestSessionId, body = text)
                },
                onCardsChanged = { receiptText, cards ->
                    updateRecordTurnDraft(
                        requestId, requestSessionId,
                        receiptText = receiptText, cards = cards, persist = true
                    )
                },
                errorText = ::getErrorMessage,
                onComplete = { result ->
                    // AiRecordAssistant delivers on main, including synchronous startup failures.
                    if (isAdded && isCurrentRequest(requestId, requestSessionId)) {
                        completeCurrentRequest(requestId, requestSessionId)
                        recordAssistant = null
                        persistRecordCompletion(requestSessionId, result)
                        updateSendingState(isSending, hasActiveStream)
                    }
                },
                transport = recordTransportFactory.invoke(),
                clarificationFollowUp = clarificationFollowUp && recordTurn
            )
            recordAssistant!!.start(content, history = chatMessages.filter { it !== userMessage })
        } else {
            miniMaxClient.sendChat(
                config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext()),
                messages = com.example.cardtally.ai.AiSessionContext.history(chatMessages, currentSessionId)
            ) { result -> deliverAiResult(requestId, requestSessionId, result) }
        }
        requestLifecycle.markStarted(handle)
    }

    private fun updateRecordTurnDraft(
        requestId: Long,
        requestSessionId: Long,
        receiptText: String? = null,
        cards: List<AiToolCard>? = null,
        body: String? = null,
        persist: Boolean = false
    ) {
        if (!isAdded || !isCurrentRequest(requestId, requestSessionId)) return
        if (isSending && !hasActiveStream) {
            hasActiveStream = true
            updateSendingState(isSending, hasActiveStream)
        }
        if (receiptText != null) recordTurnReceiptText = receiptText
        if (cards != null) recordTurnCards = cards
        if (body != null) recordTurnBody = body
        val lastIndex = chatMessages.lastIndex
        if (lastIndex < 0 || chatMessages[lastIndex].role != AiChatRole.ASSISTANT) return
        val prefix = recordTurnReceiptText.takeIf { it.isNotEmpty() }?.length
        val content = recordTurnReceiptText
        val existingId = if (persistedAssistantSessionId == requestSessionId) persistedAssistantMessageId else 0L
        val createdAt = if (existingId > 0L) persistedAssistantCreatedAt else System.currentTimeMillis()
        var message = chatMessages[lastIndex].copy(
            id = existingId,
            sessionId = requestSessionId,
            content = content,
            reasoning = null,
            isError = false,
            createdAt = createdAt,
            isLocalOnly = true,
            analysis = null,
            toolCards = recordTurnCards,
            transcriptPrefixLength = prefix,
            localNotice = null,
            localStatus = recordTurnBody.takeIf { it.isNotBlank() }
        )
        if (persist) {
            val storedContent = recordTurnReceiptText
            val stored = message.copy(
                content = storedContent,
                analysis = null,
                isError = false,
                isLocalOnly = true,
                transcriptPrefixLength = prefix,
                toolCards = recordTurnCards,
                localNotice = null,
                localStatus = null
            )
            try {
                if (existingId > 0L) {
                    databaseHelper.updateAiChatMessage(stored)
                } else {
                    val newId = databaseHelper.addAiChatMessage(stored.copy(id = 0L, createdAt = createdAt))
                    if (newId > 0L) {
                        persistedAssistantMessageId = newId
                        persistedAssistantSessionId = requestSessionId
                        persistedAssistantCreatedAt = createdAt
                        message = message.copy(id = newId)
                    }
                }
            } catch (_: Exception) {
                // Persistence or rendering failure must never re-trigger the confirmed financial write.
            }
        }
        chatMessages[lastIndex] = message
        chatAdapter.updateStreamingMessage(message)
        scrollToBottom()
    }

    private fun persistRecordCompletion(sessionId: Long, result: AiRecordAssistant.Completion) {
        val existingId = if (persistedAssistantSessionId == sessionId) persistedAssistantMessageId else 0L
        val createdAt = if (existingId > 0L) persistedAssistantCreatedAt else System.currentTimeMillis()
        var message = AiChatMessage(
            id = existingId,
            sessionId = sessionId,
            role = AiChatRole.ASSISTANT,
            content = result.content,
            isError = result.isError,
            createdAt = createdAt,
            isLocalOnly = true,
            analysis = result.analysis,
            toolCards = result.toolCards,
            transcriptPrefixLength = result.transcriptPrefixLength,
            localNotice = result.localNotice,
            clarification = result.clarification,
            foldProcessCards = result.collapseProcess,
            explicitReplyRequest = result.explicitReplyRequest
        )
        try {
            if (existingId > 0L) {
                val updated = databaseHelper.updateAiChatMessage(message)
                if (updated <= 0) {
                    val newId = databaseHelper.addAiChatMessage(message.copy(id = 0L))
                    if (newId > 0L) message = message.copy(id = newId)
                }
            } else {
                val newId = databaseHelper.addAiChatMessage(message)
                if (newId > 0L) message = message.copy(id = newId)
            }
        } catch (_: Exception) {
            // Keep the in-memory card; a save failure is never a reason to execute a write again.
        }
        persistedAssistantMessageId = 0L
        persistedAssistantSessionId = 0L
        persistedAssistantCreatedAt = 0L
        if (chatMessages.isNotEmpty() && chatMessages.last().role == AiChatRole.ASSISTANT) {
            chatMessages[chatMessages.lastIndex] = message
        } else {
            chatMessages.add(message)
        }
        activeClarificationId = result.clarification?.id
        activeClarificationFingerprint = result.clarification?.let {
            AiRecordClarificationFactory.configFingerprint(
                AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
            )
        }
        chatAdapter.finalizeStreamingMessage(
            message.content,
            isError = message.isError,
            analysis = message.analysis,
            toolCards = message.toolCards,
            transcriptPrefixLength = message.transcriptPrefixLength,
            localNotice = message.localNotice,
            clarification = message.clarification,
            foldProcessCards = message.foldProcessCards,
            explicitReplyRequest = message.explicitReplyRequest
        )
        refreshSessionList()
    }

    private fun isClarificationActive(card: AiClarificationCard): Boolean {
        if (activeClarificationId != card.id || !isAdded || isSending) return false
        if (com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) != pageLedgerId) {
            return false
        }
        if (card.ledgerId != pageLedgerId || card.sessionId != currentSessionId) return false
        if (databaseHelper.getAiChatSessionById(currentSessionId)?.ledgerId != pageLedgerId) return false
        if (!AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext())) return false
        val config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
        if (!config.isComplete()) return false
        val expected = activeClarificationFingerprint ?: return false
        if (expected != AiRecordClarificationFactory.configFingerprint(config)) return false
        val last = chatMessages.lastOrNull() ?: return false
        if (last.role != AiChatRole.ASSISTANT || last.clarification?.id != card.id) return false
        return !card.isExpiredAt(clarificationNow())
    }

    private fun isClarificationActiveById(cardId: String): Boolean {
        val last = chatMessages.lastOrNull() ?: return false
        val card = last.clarification ?: return false
        return card.id == cardId && isClarificationActive(card)
    }

    private fun refreshClarificationCard(cardId: String) {
        val index = chatMessages.indexOfLast { it.clarification?.id == cardId }
        if (index >= 0) chatAdapter.replaceMessageAt(index, chatMessages[index])
    }

    private fun clearActiveClarification() {
        val previousId = activeClarificationId
        activeClarificationId = null
        activeClarificationFingerprint = null
        pendingClarificationAssetCardId = null
        clarificationDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            if (dialog.isShowing) dialog.dismiss()
        }
        clarificationDialog = null
        clarificationDateDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            if (dialog.isShowing) dialog.dismiss()
        }
        clarificationDateDialog = null
        cancelLocalClarification("cancelled")
        if (isAdded) {
            (childFragmentManager.findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG) as? DialogFragment)
                ?.let { if (it.dialog?.isShowing == true) it.dismissAllowingStateLoss() }
        }
        if (previousId != null && isAdded && ::chatAdapter.isInitialized) {
            refreshClarificationCard(previousId)
        }
    }

    private fun updateClarificationCard(
        cardId: String,
        transform: (AiClarificationCard) -> AiClarificationCard
    ) {
        val index = chatMessages.indexOfLast { it.clarification?.id == cardId }
        if (index < 0) return
        val message = chatMessages[index]
        val current = message.clarification ?: return
        if (!isClarificationActive(current)) {
            chatAdapter.replaceMessageAt(index, message)
            return
        }
        val updated = transform(current).copy(
            id = current.id,
            ledgerId = current.ledgerId,
            sessionId = current.sessionId,
            createdAtMillis = current.createdAtMillis
        )
        if (updated == current) return
        val nextMessage = message.copy(clarification = updated)
        chatMessages[index] = nextMessage
        try {
            databaseHelper.updateAiChatMessage(nextMessage)
        } catch (_: Exception) {
            // Keep the in-memory card; a persistence failure never triggers a write.
        }
        chatAdapter.replaceMessageAt(index, nextMessage)
    }

    private fun handleClarificationAction(cardId: String, action: AiClarificationAction) {
        val lastIndex = chatMessages.lastIndex
        if (lastIndex < 0) return
        val message = chatMessages[lastIndex]
        val card = message.clarification ?: return
        if (card.id != cardId || !isClarificationActive(card)) {
            refreshClarificationCard(cardId)
            return
        }
        when (action) {
            AiClarificationAction.CONFIRM_AMOUNT_HINT -> {
                val normalized = RecordClarificationProtocol.normalizeMoney(card.amountHint) ?: return
                updateClarificationCard(cardId) {
                    it.copy(amount = normalized, amountHint = null)
                }
            }
            AiClarificationAction.EDIT_AMOUNT -> showClarificationAmountDialog(cardId)
            AiClarificationAction.CHOOSE_ASSET -> showClarificationAssetPicker(cardId, destination = false)
            AiClarificationAction.CHOOSE_NO_ASSET -> updateClarificationCard(cardId) {
                if (it.type == 0 || it.type == 1) {
                    it.copy(assetId = null, assetName = null, assetResolved = true)
                } else it
            }
            AiClarificationAction.CHOOSE_DESTINATION_ASSET ->
                showClarificationAssetPicker(cardId, destination = true)
            AiClarificationAction.CHOOSE_CATEGORY -> showClarificationCategoryPicker(cardId)
            AiClarificationAction.CHOOSE_DATE -> showClarificationDatePicker(cardId)
            AiClarificationAction.CHOOSE_TYPE -> showClarificationTypePicker(cardId)
            AiClarificationAction.PREVIEW -> previewClarification(cardId)
        }
    }

    private fun showClarificationTypePicker(cardId: String) {
        if (!isClarificationActiveById(cardId)) return
        val values = listOf(0, 1, 2)
        val labels = values.map { type ->
            getString(when (type) {
                1 -> R.string.record_type_income
                2 -> R.string.record_type_transfer
                else -> R.string.record_type_expense
            })
        }.toTypedArray()
        showTrackedClarificationDialog(
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.ai_clarification_type_title)
                .setItems(labels) { _, which ->
                    val type = values[which]
                    updateClarificationCard(cardId) { card ->
                        if (card.type == type) card else card.copy(
                            type = type,
                            categoryId = null,
                            categoryPath = null,
                            categoryIcon = null,
                            destinationAssetId = null,
                            destinationAssetName = null,
                            fee = "0.00",
                            assetResolved = if (type == 2) card.assetId != null else
                                (card.assetId != null || card.assetResolved)
                        )
                    }
                }
                .setNegativeButton(R.string.dialog_cancel, null)
                .show()
        )
    }

    private fun showClarificationDatePicker(cardId: String) {
        if (!isClarificationActiveById(cardId)) return
        val card = chatMessages.lastOrNull()?.clarification ?: return
        val calendar = Calendar.getInstance()
        card.date?.let { date ->
            runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(date)?.let { calendar.time = it }
            }
        }
        clarificationDateDialog?.setOnDismissListener(null)
        if (clarificationDateDialog?.isShowing == true) clarificationDateDialog?.dismiss()
        val dialog = DatePickerDialog(
            requireContext(),
            { _, year, month, day ->
                val date = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, day)
                if (AiRecordEngine.validDate(date)) {
                    updateClarificationCard(cardId) { it.copy(date = date) }
                }
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )
        clarificationDateDialog = dialog
        dialog.setOnDismissListener {
            if (clarificationDateDialog === dialog) clarificationDateDialog = null
        }
        dialog.show()
    }

    private fun showClarificationCategoryPicker(cardId: String) {
        val card = chatMessages.lastOrNull()?.clarification ?: return
        if (card.id != cardId || !isClarificationActive(card)) return
        val type = card.type
        if (type == null || type !in 0..2 || type == 2) return
        val categories = databaseHelper.getLeafCategoriesByType(type)
        if (categories.isEmpty()) {
            Toast.makeText(requireContext(), R.string.ai_clarification_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val all = databaseHelper.getCategoriesByType(0) + databaseHelper.getCategoriesByType(1)
        val paths = RecordCategoryDisplay.paths(all)
        val entries = categories
            .map { it to (paths[it.id]?.takeIf { path -> path.isNotBlank() } ?: it.name) }
            .sortedBy { it.second }
        showTrackedClarificationDialog(
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.ai_clarification_category_title)
                .setItems(entries.map { it.second }.toTypedArray()) { _, which ->
                    val (category, path) = entries[which]
                    updateClarificationCard(cardId) {
                        it.copy(
                            categoryId = category.id,
                            categoryPath = path,
                            categoryIcon = category.icon
                        )
                    }
                }
                .setNegativeButton(R.string.dialog_cancel, null)
                .show()
        )
    }

    private fun showClarificationAmountDialog(cardId: String) {
        if (!isClarificationActiveById(cardId)) return
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = getString(R.string.ai_clarification_amount_hint)
            setSingleLine(true)
            setText("")
        }
        val horizontal = resources.getDimensionPixelSize(R.dimen.spacing_xl)
        val vertical = resources.getDimensionPixelSize(R.dimen.spacing_m)
        val container = FrameLayout(requireContext()).apply {
            setPadding(horizontal, vertical, horizontal, 0)
            addView(input, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.ai_clarification_amount_title)
            .setView(container)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val normalized = RecordClarificationProtocol.normalizeMoney(input.text.toString())
                if (normalized == null) {
                    input.error = getString(R.string.ai_clarification_invalid_amount)
                } else {
                    updateClarificationCard(cardId) {
                        it.copy(amount = normalized, amountHint = null)
                    }
                    dialog.dismiss()
                }
            }
        }
        showTrackedClarificationDialog(dialog)
    }

    private fun showTrackedClarificationDialog(dialog: AlertDialog) {
        clarificationDialog?.setOnDismissListener(null)
        if (clarificationDialog?.isShowing == true) clarificationDialog?.dismiss()
        clarificationDialog = dialog
        dialog.setOnDismissListener {
            if (clarificationDialog === dialog) clarificationDialog = null
        }
        dialog.show()
    }

    private fun showClarificationAssetPicker(cardId: String, destination: Boolean) {
        val card = chatMessages.lastOrNull()?.clarification ?: return
        if (card.id != cardId || !isClarificationActive(card)) return
        if (destination && (card.type != 2 || card.assetId == null)) return
        if (childFragmentManager.isStateSaved) return
        if (childFragmentManager.findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG) != null) {
            return
        }
        pendingClarificationAssetCardId = card.id
        val picker = RecordAssetPickerBottomSheetFragment.newInstance(
            selectDestination = destination,
            excludedAssetId = if (destination) card.assetId else card.destinationAssetId,
            selectedAssetId = if (destination) card.destinationAssetId else card.assetId,
            ledgerId = pageLedgerId,
            allowNoAsset = !destination && (card.type == 0 || card.type == 1)
        )
        try {
            picker.showNow(childFragmentManager, RecordAssetPickerBottomSheetFragment.TAG)
        } catch (_: Exception) {
            pendingClarificationAssetCardId = null
        }
    }

    private fun handleClarificationAssetResult(result: Bundle) {
        val cardId = pendingClarificationAssetCardId ?: return
        pendingClarificationAssetCardId = null
        if (!isClarificationActiveById(cardId)) return
        val destination = result.getBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION)
        val assetId = result.getLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID)
        if (destination) {
            if (assetId <= 0L || assetId == RecordAssetPickerBottomSheetFragment.NO_ASSET_ID) return
            val asset = findSelectableAsset(assetId) ?: return
            updateClarificationCard(cardId) { card ->
                if (card.assetId == asset.id) card else card.copy(
                    destinationAssetId = asset.id,
                    destinationAssetName = asset.name
                )
            }
        } else if (assetId == RecordAssetPickerBottomSheetFragment.NO_ASSET_ID) {
            updateClarificationCard(cardId) { card ->
                if (card.type == 0 || card.type == 1) {
                    card.copy(assetId = null, assetName = null, assetResolved = true)
                } else card
            }
        } else {
            val asset = findSelectableAsset(assetId) ?: return
            updateClarificationCard(cardId) { card ->
                if (card.destinationAssetId == asset.id) card else card.copy(
                    assetId = asset.id,
                    assetName = asset.name,
                    assetResolved = true
                )
            }
        }
    }

    private fun findSelectableAsset(assetId: Long) =
        databaseHelper.getAllAssets().firstOrNull { it.id == assetId }
            ?: databaseHelper.getAllAssets(pageLedgerId).firstOrNull { it.id == assetId }

    private fun previewClarification(cardId: String) {
        if (localClarificationDialog != null) return
        val lastIndex = chatMessages.lastIndex
        val message = chatMessages.getOrNull(lastIndex) ?: return
        val card = message.clarification ?: return
        if (card.id != cardId || !isClarificationActive(card)) {
            chatAdapter.replaceMessageAt(lastIndex, message)
            return
        }
        val call = AiRecordClarificationFactory.buildCreateCall(card)
        if (call == null) {
            Toast.makeText(requireContext(), R.string.ai_clarification_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext()).normalized()
        val expectedFingerprint = activeClarificationFingerprint
        if (!config.isComplete() || expectedFingerprint == null ||
            expectedFingerprint != AiRecordClarificationFactory.configFingerprint(config)
        ) {
            Toast.makeText(requireContext(), R.string.ai_clarification_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val engine = AiRecordEngine(requireContext(), databaseHelper)
        val plan = try {
            engine.prepare(call)
        } catch (_: Exception) {
            Toast.makeText(requireContext(), R.string.ai_clarification_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (plan.preview == null) {
            Toast.makeText(requireContext(), R.string.ai_clarification_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val origin = config.requestUrl.toHttpUrlOrNull()
            ?.let { "${it.scheme}://${it.host}:${it.port}" }.orEmpty()
        val opId = UUID.randomUUID().toString()
        try {
            AiRecordAuditStore(databaseHelper.writableDatabase).propose(
                opId, currentSessionId, pageLedgerId, origin, config.model,
                call.name, plan.targetId, plan.fingerprint
            )
        } catch (_: Exception) {
            Toast.makeText(requireContext(), R.string.ai_clarification_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        showLocalClarificationSheet(
            plan, opId, card.id, lastIndex, currentSessionId, pageLedgerId,
            config, origin, engine
        )
    }

    private fun showLocalClarificationSheet(
        plan: AiRecordEngine.Plan,
        operationId: String,
        cardId: String,
        messagePosition: Int,
        sessionId: Long,
        ledgerId: Long,
        config: MiniMaxConfig,
        origin: String,
        engine: AiRecordEngine
    ) {
        val sheet = BottomSheetDialog(requireContext())
        val sheetView = LayoutInflater.from(requireContext())
            .inflate(R.layout.bottom_sheet_ai_record_preview, null, false)
        AiRecordPreviewRenderer.bind(
            sheetView, plan, origin, config.model, sendResultToModel = false
        )
        sheet.setContentView(sheetView)
        val confirmation = LocalClarificationDialog(
            plan, operationId, cardId, messagePosition, sessionId, ledgerId, config, sheet
        )
        localClarificationDialog = confirmation
        sheet.setOnCancelListener {
            if (localClarificationDialog === confirmation) cancelLocalClarification("rejected")
        }
        sheet.setOnDismissListener {
            if (localClarificationDialog === confirmation) cancelLocalClarification("rejected")
        }
        sheetView.findViewById<View>(R.id.button_ai_record_cancel).setOnClickListener {
            sheet.cancel()
        }
        sheetView.findViewById<View>(R.id.button_ai_record_confirm).setOnClickListener {
            confirmLocalClarification(confirmation, engine)
        }
        sheet.show()
        CategorySheetUi.configure(sheet, sheetView)
        val baseBottom = sheetView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(sheetView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()
            )
            val bottom = baseBottom + bars.bottom
            if (view.paddingBottom != bottom) {
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom)
            }
            insets
        }
        ViewCompat.requestApplyInsets(sheetView)
    }

    private fun cancelLocalClarification(state: String) {
        val pending = localClarificationDialog ?: return
        if (pending.resolved) return
        pending.resolved = true
        localClarificationDialog = null
        pending.dialog.setOnCancelListener(null)
        pending.dialog.setOnDismissListener(null)
        if (pending.dialog.isShowing) pending.dialog.dismiss()
        if (::databaseHelper.isInitialized) {
            runCatching {
                AiRecordAuditStore(databaseHelper.writableDatabase).finish(pending.operationId, state)
            }
        }
    }

    private fun confirmLocalClarification(
        confirmation: LocalClarificationDialog,
        engine: AiRecordEngine
    ) {
        if (confirmation.resolved) return
        val lastIndex = chatMessages.lastIndex
        val message = chatMessages.getOrNull(lastIndex)
        val card = message?.clarification
        val ledgerCurrent =
            com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) == pageLedgerId &&
                databaseHelper.getAiChatSessionById(currentSessionId)?.ledgerId == pageLedgerId &&
                confirmation.sessionId == currentSessionId && confirmation.ledgerId == pageLedgerId
        if (!ledgerCurrent) {
            cancelLocalClarification("cancelled")
            refreshClarificationCard(confirmation.cardId)
            return
        }
        if (card != null && card.id == confirmation.cardId &&
            (card.isExpiredAt(clarificationNow()) || engine.isExpired(confirmation.plan))
        ) {
            cancelLocalClarification("expired")
            if (activeClarificationId == confirmation.cardId) {
                activeClarificationId = null
                activeClarificationFingerprint = null
            }
            Toast.makeText(requireContext(), R.string.ai_record_expired, Toast.LENGTH_SHORT).show()
            refreshClarificationCard(confirmation.cardId)
            return
        }
        val stillActive = card != null && card.id == confirmation.cardId &&
            isClarificationActive(card)
        if (!stillActive) {
            cancelLocalClarification("cancelled")
            refreshClarificationCard(confirmation.cardId)
            return
        }
        confirmation.resolved = true
        localClarificationDialog = null
        confirmation.dialog.setOnCancelListener(null)
        confirmation.dialog.setOnDismissListener(null)
        if (confirmation.dialog.isShowing) confirmation.dialog.dismiss()
        val audit = AiRecordAuditStore(databaseHelper.writableDatabase)
        val sourceMessage = requireNotNull(message)
        var committedMessage: AiChatMessage? = null
        try {
            check(audit.recordConfirmation(confirmation.operationId))
            engine.executeWithReceipt(confirmation.plan, confirmation.operationId) { execution ->
                val snapshot = execution.card?.after
                    ?: confirmation.plan.preview?.after
                    ?: error("missing local clarification receipt snapshot")
                val updated = sourceMessage.copy(
                    toolCards = sourceMessage.toolCards + AiToolCard(
                        AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                    ),
                    clarification = null,
                    localStatus = null,
                    isError = false
                )
                val rows = databaseHelper.updateAiChatMessageInTransaction(
                    databaseHelper.writableDatabase, updated
                )
                check(rows == 1) { "local clarification receipt persistence failed" }
                committedMessage = updated
            }
        } catch (error: Exception) {
            runCatching { audit.finish(confirmation.operationId, "failed") }
            val reason = when (error) {
                is AiRecordEngine.ArchivedEditAssetException -> getString(R.string.record_edit_archived_asset)
                is AiRecordEngine.RecordDeleteBlockedException ->
                    requireContext().recordDeletionBlockedMessage(error.reason)
                else -> getString(R.string.ai_record_changed_or_failed)
            }
            Toast.makeText(requireContext(), reason, Toast.LENGTH_SHORT).show()
            refreshClarificationCard(confirmation.cardId)
            return
        }
        // The write and success receipt are committed atomically; consume the card immediately.
        // UI refresh failures below must never turn a committed write into a failure or retry.
        activeClarificationId = null
        activeClarificationFingerprint = null
        val updated = committedMessage
        val index = chatMessages.indexOfLast { it.clarification?.id == confirmation.cardId }
        if (updated != null && index >= 0) {
            chatMessages[index] = updated
            runCatching { chatAdapter.replaceMessageAt(index, updated) }
        }
        runCatching { localClarificationUiRefreshForTest?.invoke() }
        runCatching { refreshSessionList() }
    }

    private fun openReceiptRecordFromUi(snapshot: AiRecordSnapshot) {
        if (!openReceiptRecordDetail(snapshot, navigate = true)) {
            Toast.makeText(requireContext(), R.string.ai_receipt_detail_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Local safety gate for receipt detail navigation: same ledger, same session scope,
     * current row still present and raw-row anchor identical (deleted/edited/ID reuse stay blocked).
     */
    internal fun openReceiptRecordDetail(snapshot: AiRecordSnapshot, navigate: Boolean = true): Boolean {
        if (!isAdded) return false
        if (com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) != pageLedgerId) return false
        if (snapshot.ledgerId != pageLedgerId || snapshot.recordId <= 0L) return false
        if (databaseHelper.getAiChatSessionById(currentSessionId)?.ledgerId != pageLedgerId) return false
        val record = databaseHelper.getRecordById(snapshot.recordId) ?: return false
        if (record.ledgerId != null && record.ledgerId != pageLedgerId) return false
        if (AiRecordAnchor.of(record) != snapshot.anchor) return false
        if (!navigate) return true
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, RecordDetailFragment.newInstance(record.id))
            .addToBackStack(null)
            .commit()
        return true
    }

    private fun showRecordAction(plan: AiRecordEngine.Plan?) {
        if (plan == null) {
            recordActionPanel.visibility = View.GONE
            if (isSending) updateSendingState(isSending, hasActiveStream)
            return
        }
        recordActionPanel.visibility = View.VISIBLE
        if (isSending) {
            recordActionText.text = getString(R.string.ai_record_pending, plan.title)
            updateSendingState(isSending, hasActiveStream)
            textStatus.setText(R.string.ai_record_waiting)
        }
    }

    /**
     * Applies an AI callback only while it still belongs to the active request and
     * session. Kept separate from the sender lambda so the ordering contract (a
     * synchronous failure can arrive before [requestLifecycle.markStarted]) is
     * explicit and testable.
     */
    internal fun deliverAiResult(
        requestId: Long,
        requestSessionId: Long,
        result: MiniMaxChatResult
    ) {
        activity?.runOnUiThread {
            if (!isAdded) {
                return@runOnUiThread
            }

            if (!isCurrentRequest(requestId, requestSessionId)) {
                return@runOnUiThread
            }

            when (result) {
                is MiniMaxChatResult.StreamingChunk -> {
                    if (!isSending) return@runOnUiThread
                    if (!hasActiveStream) {
                        hasActiveStream = true
                        updateSendingState(isSending, hasActiveStream)
                    }
                    // Update both adapter and chatMessages with partial content
                    val partialContent = result.partialContent
                    chatAdapter.updateStreamingContent(partialContent, result.reasoning.orEmpty())
                    // Update chatMessages to keep it in sync
                    val lastIndex = chatMessages.size - 1
                    if (lastIndex >= 0 && chatMessages[lastIndex].role == AiChatRole.ASSISTANT) {
                        chatMessages[lastIndex] = AiChatMessage(
                            role = AiChatRole.ASSISTANT,
                            content = partialContent,
                            reasoning = result.reasoning?.takeIf { it.isNotBlank() },
                            isLocalOnly = recordTurn
                        )
                    }
                    scrollToBottom()
                }

                is MiniMaxChatResult.StreamingDone -> {
                    completeCurrentRequest(requestId, requestSessionId)
                    val finalMessage = AiChatMessage(
                        sessionId = requestSessionId,
                        role = AiChatRole.ASSISTANT,
                        content = result.finalContent,
                        reasoning = result.reasoning?.takeIf { it.isNotBlank() },
                        createdAt = System.currentTimeMillis(),
                        isLocalOnly = recordTurn
                    )
                    chatMessages[chatMessages.size - 1] = finalMessage
                    chatAdapter.finalizeStreamingMessage(result.finalContent, result.reasoning.orEmpty(), isError = false)
                    databaseHelper.addAiChatMessage(finalMessage)
                    refreshSessionList()
                    updateSendingState(isSending, hasActiveStream)
                }

                is MiniMaxChatResult.Success -> {
                    completeCurrentRequest(requestId, requestSessionId)
                    val finalMessage = AiChatMessage(
                        sessionId = requestSessionId,
                        role = AiChatRole.ASSISTANT,
                        content = result.reply,
                        reasoning = result.reasoning?.takeIf { it.isNotBlank() },
                        createdAt = System.currentTimeMillis(),
                        isLocalOnly = recordTurn
                    )
                    chatMessages[chatMessages.size - 1] = finalMessage
                    chatAdapter.finalizeStreamingMessage(result.reply, result.reasoning.orEmpty(), isError = false)
                    databaseHelper.addAiChatMessage(finalMessage)
                    refreshSessionList()
                    updateSendingState(isSending, hasActiveStream)
                }

                is MiniMaxChatResult.Failure -> {
                    completeCurrentRequest(requestId, requestSessionId)
                    val finalMessage = handleErrorResult(result, requestSessionId)
                    databaseHelper.addAiChatMessage(finalMessage)
                    refreshSessionList()
                    updateSendingState(isSending, hasActiveStream)
                }
            }
        }
    }

    /** Guards against stale callbacks: a request is only applied while it is current. */
    private fun isCurrentRequest(requestId: Long, requestSessionId: Long): Boolean {
        return requestIdentity.isCurrent(requestId, requestSessionId) &&
            com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) == pageLedgerId &&
            databaseHelper.getAiChatSessionById(requestSessionId)?.ledgerId == pageLedgerId
    }

    /** Marks the active request finished / expected to no longer receive callbacks. */
    private fun completeCurrentRequest(requestId: Long, requestSessionId: Long) {
        if (requestIdentity.isCurrent(requestId, requestSessionId)) {
            requestLifecycle.markFinished()
            hasActiveStream = false
            isSending = false
            requestIdentity.complete(requestId)
        }
    }

    /** Invalidates the current request so its remaining callbacks are dropped. */
    private fun invalidateCurrentRequest() {
        requestIdentity.invalidate()
    }

    private fun handleErrorResult(result: MiniMaxChatResult.Failure, requestSessionId: Long): AiChatMessage {
        val partialContent = result.detail?.takeIf {
            (result.type == MiniMaxErrorType.CANCELLED ||
             result.type == MiniMaxErrorType.INTERRUPTED ||
             result.type == MiniMaxErrorType.TIMEOUT) &&
            it.isNotBlank() &&
            !it.contains("java.net") &&
            !it.contains("IOException")
        }

        if (partialContent != null) {
            val errorTypeString = when (result.type) {
                MiniMaxErrorType.CANCELLED -> getString(R.string.agent_error_cancelled)
                MiniMaxErrorType.INTERRUPTED -> getString(R.string.agent_error_interrupted)
                MiniMaxErrorType.TIMEOUT -> getString(R.string.agent_error_timeout)
                else -> ""
            }
            val contentWithContext = getString(
                R.string.agent_error_with_partial_content,
                partialContent,
                errorTypeString
            )
            val finalMessage = AiChatMessage(
                sessionId = requestSessionId,
                role = AiChatRole.ASSISTANT,
                content = contentWithContext,
                isError = true,
                createdAt = System.currentTimeMillis(),
                isLocalOnly = recordTurn
            )
            chatMessages[chatMessages.size - 1] = finalMessage
            chatAdapter.finalizeStreamingMessage(contentWithContext, isError = true)
            scrollToBottom()
            return finalMessage
        } else {
            val errorContent = getErrorMessage(result)
            val errorMessage = AiChatMessage(
                sessionId = requestSessionId,
                role = AiChatRole.ASSISTANT,
                content = errorContent,
                isError = true,
                createdAt = System.currentTimeMillis(),
                isLocalOnly = recordTurn
            )
            chatMessages[chatMessages.size - 1] = errorMessage
            chatAdapter.finalizeStreamingMessage(errorContent, isError = true)
            scrollToBottom()
            return errorMessage
        }
    }

    private fun updateSendingState(sending: Boolean, streaming: Boolean) {
        isSending = sending
        val configComplete = AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())
        val idle = !sending
        val establishing = sending && !streaming
        val streamingActive = sending && streaming

        editMessage.isEnabled = configComplete && idle
        buttonHistory.isEnabled = idle
        buttonNewSession.isEnabled = idle
        sessionAdapter.interactionsEnabled = idle
        buttonHistory.alpha = if (idle) 1f else 0.4f
        buttonNewSession.alpha = if (idle) 1f else 0.4f

        val sendEnabled = sending || (configComplete && idle)
        buttonSend.isEnabled = sendEnabled
        buttonSend.alpha = if (sendEnabled) 1f else 0.4f
        progressSending.visibility = if (establishing) View.VISIBLE else View.GONE
        imageSend.visibility = if (idle) View.VISIBLE else View.INVISIBLE
        imageStop.visibility = if (sending) View.VISIBLE else View.GONE
        buttonSend.contentDescription = when {
            streamingActive -> getString(R.string.agent_stop_content_description)
            establishing -> getString(R.string.agent_stop_waiting_content_description)
            else -> getString(R.string.agent_send_content_description)
        }

        textStatus.text = when {
            !configComplete -> getString(R.string.agent_status_configuration_required)
            streaming -> getString(R.string.agent_status_receiving)
            sending -> getString(R.string.agent_status_sending)
            else -> getString(
                if (AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext())) R.string.ai_record_ready else R.string.agent_status_ready
            )
        }
    }

    private fun scrollToBottom() {
        recyclerMessages.post {
            if (chatAdapter.itemCount > 0) {
                recyclerMessages.scrollToPosition(chatAdapter.itemCount - 1)
            }
        }
    }

    private fun scrollMessagesToBottomImmediately() {
        if (chatAdapter.itemCount > 0) {
            recyclerMessages.scrollToPosition(chatAdapter.itemCount - 1)
        }
    }

    private fun initializeChatState(restoredState: AgentScreenState) {
        val sessions = databaseHelper.getAiChatSessions().filter { it.ledgerId == pageLedgerId }
        val savedSessionId = AiAssistantSettingsHelper.getActiveSessionId(requireContext())
        currentSessionId = sessions.firstOrNull { it.id == restoredState.activeSessionId }?.id
            ?: sessions.firstOrNull { it.id == savedSessionId }?.id
            ?: sessions.firstOrNull()?.id
            ?: createSessionInternal(AgentSessionTitleHelper.createDefaultTitle())

        AiAssistantSettingsHelper.saveActiveSessionId(requireContext(), currentSessionId)
        databaseHelper.touchAiChatSession(currentSessionId)
        ensureGreetingMessageIfNeeded(currentSessionId)
        loadCurrentSessionMessages()
        refreshSessionList()
        closeSessionDrawer(immediate = true)
    }

    private fun loadCurrentSessionMessages(
        preserveScroll: Pair<Int, Int>? = null,
        scrollToBottomImmediately: Boolean = false
    ) {
        chatMessages.clear()
        if (currentSessionId > 0L) {
            chatMessages.addAll(getSessionMessagesWithCurrentGreeting(currentSessionId))
        }
        renderMessages()
        if (chatMessages.isEmpty()) return
        if (preserveScroll != null) {
            val position = preserveScroll.first.coerceIn(0, chatMessages.lastIndex)
            (recyclerMessages.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(position, preserveScroll.second)
        } else if (scrollToBottomImmediately) {
            scrollMessagesToBottomImmediately()
        }
    }

    private fun getSessionMessagesWithCurrentGreeting(sessionId: Long): List<AiChatMessage> {
        val messages = databaseHelper.getAiChatMessages(sessionId)
        val first = messages.firstOrNull() ?: return messages
        // Older app-generated greetings were persisted as assistant messages.
        // Refresh only the exact opening greeting, without rewriting chat history.
        if (first.role != AiChatRole.ASSISTANT || first.isError || first.isLocalOnly ||
            !first.reasoning.isNullOrBlank() || first.content !in legacyGreetings) {
            return messages
        }
        return messages.toMutableList().apply {
            this[0] = first.copy(content = getString(R.string.agent_greeting))
        }
    }

    private fun ensureGreetingMessageIfNeeded(sessionId: Long) {
        if (sessionId <= 0L || !AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())) {
            return
        }

        val existingMessages = databaseHelper.getAiChatMessages(sessionId)
        if (existingMessages.isNotEmpty()) {
            return
        }

        databaseHelper.addAiChatMessage(
            AiChatMessage(
                sessionId = sessionId,
                role = AiChatRole.ASSISTANT,
                content = getString(R.string.agent_greeting),
                createdAt = System.currentTimeMillis()
            )
        )
    }

    private fun refreshSessionList() {
        val items = databaseHelper.getAiChatSessions().map { session ->
            val sessionMessages = getSessionMessagesWithCurrentGreeting(session.id)
            AgentSessionListItem(
                sessionId = session.id,
                title = if (session.ledgerId == null) getString(R.string.agent_session_unassigned, session.title) else session.title,
                preview = sessionMessages.lastOrNull()?.let { last ->
                    if (last.clarification != null) {
                        getString(R.string.ai_clarification_caption)
                    } else {
                        AiReplyPresentation.display(requireContext(), last).text
                            .takeIf { it.isNotBlank() } ?: receiptPreviewText(last)
                    }
                }?.replace("\n", " ")
                    ?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.agent_session_empty_state),
                timestamp = formatSessionTimestamp(session.updatedAt),
                isCurrent = session.id == currentSessionId
            )
        }
        sessionAdapter.submitItems(items)
    }

    private fun switchToSession(sessionId: Long) {
        val session = databaseHelper.getAiChatSessionById(sessionId) ?: return
        if (session.ledgerId == null) {
            val ledgers = databaseHelper.getLedgers()
            legacySessionDialog?.dismiss()
            legacySessionDialog = AlertDialog.Builder(requireContext())
                .setTitle(R.string.agent_session_assign_title)
                .setItems(ledgers.map { it.name }.toTypedArray()) { _, index ->
                    if (databaseHelper.bindAiChatSession(sessionId, ledgers[index].id)) {
                        refreshSessionList()
                        if (ledgers[index].id == pageLedgerId) switchToSession(sessionId)
                    }
                }
                .setNegativeButton(R.string.dialog_cancel, null)
                .show()
            return
        }
        if (session.ledgerId != pageLedgerId) return
        if (sessionId <= 0L || sessionId == currentSessionId) {
            closeSessionDrawer()
            return
        }

        forceStopStreamingIfNeeded()
        clearActiveClarification()
        currentSessionId = sessionId
        databaseHelper.touchAiChatSession(sessionId)
        AiAssistantSettingsHelper.saveActiveSessionId(requireContext(), currentSessionId)
        ensureGreetingMessageIfNeeded(currentSessionId)
        loadCurrentSessionMessages(scrollToBottomImmediately = true)
        refreshSessionList()
        updateHeaderTitle()
        refreshChatUi()
        closeSessionDrawer()
    }

    private fun showCreateSessionDialog() {
        showSessionNameDialog(
            title = getString(R.string.agent_session_create_title),
            positiveButtonText = getString(R.string.agent_session_create_confirm),
            initialValue = AgentSessionTitleHelper.createDefaultTitle(),
            onConfirm = { sessionTitle ->
                forceStopStreamingIfNeeded()
                clearActiveClarification()
                currentSessionId = createSessionInternal(sessionTitle)
                AiAssistantSettingsHelper.saveActiveSessionId(requireContext(), currentSessionId)
                ensureGreetingMessageIfNeeded(currentSessionId)
                loadCurrentSessionMessages(scrollToBottomImmediately = true)
                refreshSessionList()
                updateHeaderTitle()
                refreshChatUi()
                closeSessionDrawer()
            }
        )
    }

    private fun showRenameSessionDialog(item: AgentSessionListItem) {
        showSessionNameDialog(
            title = getString(R.string.agent_session_rename_title),
            positiveButtonText = getString(R.string.agent_session_rename_confirm),
            initialValue = databaseHelper.getAiChatSessionById(item.sessionId)?.title ?: return,
            onConfirm = { newTitle ->
                databaseHelper.updateAiChatSessionTitle(item.sessionId, newTitle)
                refreshSessionList()
                updateHeaderTitle()
            }
        )
    }

    private fun showSessionNameDialog(
        title: String,
        positiveButtonText: String,
        initialValue: String,
        onConfirm: (String) -> Unit
    ) {
        val input = EditText(requireContext()).apply {
            setText(initialValue)
            setSelection(text.length)
            hint = getString(R.string.agent_session_name_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 1
        }

        val horizontalPadding = resources.getDimensionPixelSize(R.dimen.spacing_xl)
        val verticalPadding = resources.getDimensionPixelSize(R.dimen.spacing_m)
        val container = FrameLayout(requireContext()).apply {
            setPadding(horizontalPadding, verticalPadding, horizontalPadding, 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setView(container)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(positiveButtonText, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val trimmedTitle = input.text.toString().trim()
                if (trimmedTitle.isBlank()) {
                    input.error = getString(R.string.agent_session_name_empty)
                } else {
                    onConfirm(trimmedTitle)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun createSessionInternal(title: String): Long {
        val sessionTitle = title.trim()
        val fallbackTitle = AgentSessionTitleHelper.createDefaultTitle()
        return databaseHelper.addAiChatSession(
            title = sessionTitle.ifBlank { fallbackTitle },
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun forceStopStreamingIfNeeded() {
        if (!isSending) {
            return
        }
        stopActiveStreamByUser()
    }

    private fun stopActiveStreamByUser() {
        if (!isSending) {
            return
        }
        if (recordTurn) {
            val result = recordAssistant?.stoppedResult()
            if (result != null && databaseHelper.getAiChatSessionById(currentSessionId)?.ledgerId == pageLedgerId) {
                persistRecordCompletion(currentSessionId, result)
            } else {
                // No receipt to save here: drop the status bubble without creating a history message.
                if (chatMessages.isNotEmpty() && chatMessages.last().role == AiChatRole.ASSISTANT) {
                    chatMessages.removeAt(chatMessages.lastIndex)
                }
                chatAdapter.discardStreamingPlaceholder()
            }
            recordActionPanel.visibility = View.GONE
            persistedAssistantMessageId = 0L
            persistedAssistantSessionId = 0L
            persistedAssistantCreatedAt = 0L
        } else {
            persistCurrentAssistantDraftBeforeForcedStop()
        }
        invalidateCurrentRequest()
        hasActiveStream = false
        isSending = false
        requestLifecycle.cancelAndReset()
        recordAssistant = null
        updateSendingState(sending = false, streaming = false)
    }

    private fun persistCurrentAssistantDraftBeforeForcedStop() {
        if (currentSessionId <= 0L || chatMessages.isEmpty()) {
            return
        }

        val lastMessage = chatMessages.last()
        if (lastMessage.role != AiChatRole.ASSISTANT) {
            return
        }

        val partialContent = lastMessage.content
        val partialReasoning = lastMessage.reasoning.orEmpty()
        if (partialContent.isBlank() && partialReasoning.isBlank()) {
            // Still only an empty placeholder: drop it from the adapter and the
            // in-memory draft rather than persisting a blank error message.
            chatMessages.removeAt(chatMessages.size - 1)
            chatAdapter.discardStreamingPlaceholder()
            return
        }

        val persistedContent = if (partialContent.isBlank()) {
            getString(R.string.agent_error_cancelled)
        } else {
            getString(
                R.string.agent_error_with_partial_content,
                partialContent,
                getString(R.string.agent_error_cancelled)
            )
        }
        val finalMessage = lastMessage.copy(
            sessionId = currentSessionId,
            content = persistedContent,
            isError = true,
            createdAt = System.currentTimeMillis(),
            isLocalOnly = recordTurn
        )
        chatMessages[chatMessages.size - 1] = finalMessage
        // Keep the adapter bubble and the persisted message in sync so the stop
        // state is visible immediately and consistent after a re-entry.
        chatAdapter.finalizeStreamingMessage(persistedContent, partialReasoning, isError = true)
        databaseHelper.addAiChatMessage(finalMessage)
        refreshSessionList()
    }

    private fun configureSessionDrawerWidth() {
        layoutSessionDrawer.post {
            val targetWidth = (resources.displayMetrics.widthPixels * 0.68f).toInt()
            layoutSessionDrawer.layoutParams = layoutSessionDrawer.layoutParams.apply {
                width = targetWidth
            }
            layoutSessionDrawer.translationX = -targetWidth.toFloat()
        }
    }

    private fun openSessionDrawer() {
        if (isSessionDrawerOpen) {
            return
        }

        isSessionDrawerOpen = true
        closeDrawerCallback.isEnabled = true
        overlaySessionDrawer.alpha = 0f
        overlaySessionDrawer.visibility = View.VISIBLE
        overlaySessionDrawer.animate().alpha(1f).setDuration(180L).start()

        layoutSessionDrawer.visibility = View.VISIBLE
        layoutSessionDrawer.animate()
            .translationX(0f)
            .setDuration(220L)
            .start()
    }

    private fun closeSessionDrawer(immediate: Boolean = false) {
        if (!isSessionDrawerOpen && !immediate) {
            return
        }

        isSessionDrawerOpen = false
        closeDrawerCallback.isEnabled = false
        val closedTranslation = -layoutSessionDrawer.width.toFloat()

        if (immediate) {
            overlaySessionDrawer.visibility = View.GONE
            overlaySessionDrawer.alpha = 0f
            layoutSessionDrawer.translationX = closedTranslation
            layoutSessionDrawer.visibility = View.GONE
            return
        }

        overlaySessionDrawer.animate()
            .alpha(0f)
            .setDuration(180L)
            .withEndAction {
                overlaySessionDrawer.visibility = View.GONE
            }
            .start()

        layoutSessionDrawer.animate()
            .translationX(closedTranslation)
            .setDuration(220L)
            .withEndAction {
                layoutSessionDrawer.visibility = View.GONE
            }
            .start()
    }

    private fun receiptPreviewText(message: AiChatMessage): String {
        val card = message.toolCards.lastOrNull { it.type.isWrite }
            ?: message.toolCards.lastOrNull()
            ?: return ""
        return when (card.type) {
            AiToolCardType.RECORD_CREATE -> getString(R.string.ai_record_create)
            AiToolCardType.RECORD_UPDATE -> getString(R.string.ai_record_update)
            AiToolCardType.RECORD_DELETE -> getString(R.string.ai_record_delete)
            AiToolCardType.QUERY, AiToolCardType.RECORD_READ, AiToolCardType.OPTIONS ->
                getString(R.string.ai_record_query)
            AiToolCardType.STATUS -> card.status.let {
                AiToolCardRenderer.statusTitle(requireContext(), it)
            }
        }
    }

    private fun formatSessionTimestamp(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val sameDayFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())
        val monthDayFormatter = SimpleDateFormat("MM-dd", Locale.getDefault())
        val fullDateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return when {
            now - timestamp < 24 * 60 * 60 * 1000L && fullDateFormatter.format(Date(now)) == fullDateFormatter.format(Date(timestamp)) -> {
                sameDayFormatter.format(Date(timestamp))
            }
            else -> monthDayFormatter.format(Date(timestamp))
        }
    }

    private fun renderMessages() {
        chatAdapter.submitMessages(chatMessages)
    }

    private fun currentAgentState(): AgentScreenState {
        val messageScroll = recyclerScrollState(recyclerMessages)
        val sessionScroll = recyclerScrollState(recyclerSessions)
        return AgentScreenState(
            activeSessionId = currentSessionId,
            composerText = editMessage.text.toString(),
            isSessionDrawerOpen = isSessionDrawerOpen,
            messageScrollPosition = messageScroll?.first ?: 0,
            messageScrollOffset = messageScroll?.second ?: 0,
            sessionScrollPosition = sessionScroll?.first ?: 0,
            sessionScrollOffset = sessionScroll?.second ?: 0
        )
    }

    private fun restoreAgentScrollState(state: AgentScreenState) {
        if (chatMessages.isNotEmpty()) {
            val position = state.messageScrollPosition.coerceIn(0, chatMessages.lastIndex)
            (recyclerMessages.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(position, state.messageScrollOffset)
        }
        if (sessionAdapter.itemCount > 0) {
            val sessionPosition = state.sessionScrollPosition.coerceIn(0, sessionAdapter.itemCount - 1)
            (recyclerSessions.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(sessionPosition, state.sessionScrollOffset)
        }
    }

    private fun restoreSessionDrawerState(state: AgentScreenState) {
        if (state.isSessionDrawerOpen &&
            AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext()) &&
            AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())) {
            openSessionDrawer()
        }
    }

    private fun recyclerScrollState(recyclerView: RecyclerView): Pair<Int, Int>? {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return null
        val position = layoutManager.findFirstVisibleItemPosition()
        if (position == RecyclerView.NO_POSITION) return null
        return position to (layoutManager.findViewByPosition(position)?.top ?: 0)
    }

    private fun getErrorMessage(result: MiniMaxChatResult.Failure): String {
        return when (result.type) {
            MiniMaxErrorType.INVALID_CONFIG -> getString(R.string.agent_error_config_missing)
            MiniMaxErrorType.INVALID_URL -> getString(R.string.agent_error_invalid_url)
            MiniMaxErrorType.NETWORK -> getString(R.string.agent_error_network)
            MiniMaxErrorType.AUTH -> getString(R.string.agent_error_auth)
            MiniMaxErrorType.RATE_LIMIT -> getString(R.string.agent_error_rate_limit)
            MiniMaxErrorType.INSUFFICIENT_BALANCE -> getString(R.string.agent_error_insufficient_balance)
            MiniMaxErrorType.INVALID_REQUEST -> getString(R.string.agent_error_invalid_request)
            MiniMaxErrorType.HTTP -> {
                if (result.detail.isNullOrBlank()) {
                    getString(R.string.agent_error_http)
                } else {
                    getString(R.string.agent_error_http_with_detail, result.detail)
                }
            }
            MiniMaxErrorType.PARSE -> getString(R.string.agent_error_parse)
            MiniMaxErrorType.EMPTY_REPLY -> getString(R.string.agent_error_empty_reply)
            MiniMaxErrorType.TIMEOUT -> getString(R.string.agent_error_timeout)
            MiniMaxErrorType.CANCELLED -> getString(R.string.agent_error_cancelled)
            MiniMaxErrorType.INTERRUPTED -> getString(R.string.agent_error_interrupted)
        }
    }

    private fun openAiSettings() {
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, AiAssistantSettingsFragment())
            .addToBackStack(null)
            .commit()
    }

    companion object {
        private val legacyGreetings = setOf(
            "你好，我已接入 MiniMax 文本对话。你可以先问我预算思路、消费复盘，或让我们一起梳理一段财务想法。",
            "Hello. MiniMax text chat is ready here. Ask for budget thinking, spending reflections, or help structuring a financial thought."
        )

        // Injectable seam so a fake AiChatSender can drive stop/restart/late-callback
        // orchestration deterministically in tests. Production uses MiniMaxClient.
        @Volatile
        internal var senderFactory: () -> AiChatSender = { MiniMaxClient() }

        @Volatile
        internal var recordTransportFactory: () -> RecordToolTransport = { OkHttpRecordToolTransport() }

        internal fun createDefaultSender(): AiChatSender = senderFactory.invoke()
    }
}
