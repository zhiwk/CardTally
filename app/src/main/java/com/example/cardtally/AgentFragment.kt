package com.example.cardtally

import android.app.DatePickerDialog
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.ai.AiAssistantPrompt
import com.example.cardtally.ai.AiContextCommand
import com.example.cardtally.ai.AiContextCommandParser
import com.example.cardtally.ai.AiContextPolicy
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.ai.AiContextSettingsError
import com.example.cardtally.ai.AiHistoryCompression
import com.example.cardtally.ai.AiRecordAssistant
import com.example.cardtally.ai.AiRecordLocalDirectory
import com.example.cardtally.ai.AiRecordAuditStore
import com.example.cardtally.ai.AiRecordClarificationFactory
import com.example.cardtally.ai.AiRecordEngine
import com.example.cardtally.ai.AiVisionImageProcessor
import com.example.cardtally.ai.AgentVisionPickerGuard
import com.example.cardtally.ai.OkHttpRecordToolTransport
import com.example.cardtally.ai.RecordClarificationProtocol
import com.example.cardtally.ai.RecordToolTransport
import com.example.cardtally.adapter.AgentChatAdapter
import com.example.cardtally.adapter.AiRecordPreviewRenderer
import com.example.cardtally.adapter.AiClarificationPickerSheets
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
import com.example.cardtally.network.AiVisionCapabilities
import com.example.cardtally.network.MiniMaxChatResult
import com.example.cardtally.network.MiniMaxClient
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import com.example.cardtally.network.MiniMaxRequestHandle
import com.example.cardtally.state.AgentScreenState
import com.example.cardtally.state.AiRequestIdentity
import com.example.cardtally.state.InFlightAiLifecycle
import com.example.cardtally.util.AgentSessionTitleHelper
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiChatArchiveGuard
import com.example.cardtally.util.AiChatThumbnailCoordinator
import com.example.cardtally.util.AiChatThumbnailLoader
import com.example.cardtally.util.AiChatThumbnailStore
import com.example.cardtally.util.AiRecordAnchor
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.CategorySheetUi
import com.example.cardtally.util.RecordCategoryDisplay
import com.example.cardtally.util.recordDeletionBlockedMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class AgentFragment : Fragment() {

    private lateinit var recyclerMessages: RecyclerView
    private lateinit var recyclerSessions: RecyclerView
    private lateinit var textSessionsTitle: TextView
    private lateinit var textSessionsEmpty: TextView
    private lateinit var buttonArchivedSessions: View
    private lateinit var buttonDrawerNewSession: View
    private lateinit var layoutConfigMissing: View
    private lateinit var layoutSessionDrawer: View
    private lateinit var textStatus: TextView
    private lateinit var editMessage: EditText
    private lateinit var buttonSend: View
    private lateinit var buttonBack: View
    private lateinit var buttonHistory: View
    private lateinit var buttonNewSession: View
    private lateinit var textTitle: TextView
    private lateinit var textLedgerTitle: TextView
    private lateinit var buttonOpenSettings: View
    private lateinit var progressSending: ProgressBar
    private lateinit var overlaySessionDrawer: View
    private lateinit var imageSend: ImageView
    private lateinit var layoutComposerContainer: View
    private lateinit var imageStop: ImageView
    private lateinit var imagePreview: ImageView
    private lateinit var imagePreviewNotice: TextView
    private lateinit var layoutImagePreview: View
    private lateinit var buttonChooseImage: View

    private lateinit var databaseHelper: DatabaseHelper
    private var miniMaxClient: AiChatSender = createDefaultSender()
    private val requestLifecycle = InFlightAiLifecycle()
    private val chatMessages = mutableListOf<AiChatMessage>()
    private var visionExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var selectedVisionImage: Uri? = null
    private var selectedVisionPreview: Bitmap? = null
    private val thumbnailListener = object : AiChatThumbnailCoordinator.Listener {
        override fun onPendingChanged(sessionId: Long, messageId: Long) {
            refreshUserThumbnail(sessionId, messageId)
        }

        override fun onTokenBound(sessionId: Long, messageId: Long, token: String) {
            if (!isAdded || currentSessionId != sessionId) return
            val index = chatMessages.indexOfFirst {
                it.id == messageId && it.sessionId == sessionId && it.role == AiChatRole.USER
            }
            if (index < 0) return
            val current = chatMessages[index]
            if (!current.localThumbnail.isNullOrBlank() && current.localThumbnail != token) return
            val updated = current.copy(localThumbnail = token)
            chatMessages[index] = updated
            chatAdapter.replaceMessageAt(index, updated)
        }

        override fun onPendingFailed(sessionId: Long, messageId: Long) {
            refreshUserThumbnail(sessionId, messageId)
        }
    }

    private fun refreshUserThumbnail(sessionId: Long, messageId: Long) {
        if (!isAdded || currentSessionId != sessionId) return
        val index = chatMessages.indexOfFirst {
            it.id == messageId && it.sessionId == sessionId && it.role == AiChatRole.USER
        }
        if (index >= 0) chatAdapter.replaceMessageAt(index, chatMessages[index])
    }
    private val visionDirectoriesByRequest = mutableMapOf<Long, AiRecordLocalDirectory>()
    private val visionPickerGuard = AgentVisionPickerGuard()
    private var visionPickerTargetGeneration = 0L
    private val chooseVisionImage = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val accepts = visionPickerGuard.accepts(
            currentSessionId,
            pageLedgerId,
            visionPickerTargetGeneration,
            isCurrentSessionWritable()
        )
        visionPickerGuard.consume()
        if (uri != null && isAdded && view != null &&
            accepts
        ) {
            selectVisionImage(uri)
        } else if (uri != null && isAdded && view != null) {
            Toast.makeText(requireContext(), R.string.agent_session_stale_image_discarded, Toast.LENGTH_SHORT).show()
        }
    }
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
    private var isTransientSession = false
    private var temporaryPrioritySessionId: Long? = null
    private var currentSessionReadOnly = false
    private var viewingArchivedLedger = false
    private var readOnlyBackingLedgerId = 0L
    private var entryNewSessionPending = false
    private var composerDraft: String? = null
    private var composerDraftSessionId = 0L
    private var composerDraftLedgerId = 0L
    private var pageLedgerId = 0L
    private var legacySessionDialog: BottomSheetDialog? = null
    private var isSessionDrawerOpen = false
    private var showingArchivedSessions = false
    private var sessionActionDialog: BottomSheetDialog? = null
    private var sessionNameDialog: androidx.appcompat.app.AlertDialog? = null
    private var sessionDeleteDialog: androidx.appcompat.app.AlertDialog? = null
    private var sessionUndoSnackbar: Snackbar? = null
    private var sessionMutationInProgress = false
    // Monotonically increasing request identity. A callback is only applied when
    // its captured requestId matches this value, so a stopped request A cannot
    // overwrite or finish a later request B. Stale ids are simply ignored.
    private val requestIdentity = AiRequestIdentity()
    private var skipNextResumeReload = false
    private var activeClarificationId: String? = null
    /** Live-only config check; never persisted in cards or backups. */
    private var activeClarificationFingerprint: String? = null
    private var pendingClarificationAssetCardId: String? = null
    private var clarificationDialog: androidx.appcompat.app.AlertDialog? = null
    private var clarificationDateDialog: DatePickerDialog? = null
    private var clarificationPickerDialog: BottomSheetDialog? = null
    private var localClarificationDialog: LocalClarificationDialog? = null
    private var contextProposalDialog: androidx.appcompat.app.AlertDialog? = null
    private var contextProposalResolved = false
    private var contextProposalAuditId: String? = null
    private var contextProposalDraft: String? = null
    private var contextProposalRestoreDraft = true
    private var contextMissingDialog: androidx.appcompat.app.AlertDialog? = null
    private var createProposalEditSession: CreateProposalEditSession? = null
    private var pendingCreateEditAsset: PendingCreateEditAsset? = null
    private var proposalEditPickerDialog: BottomSheetDialog? = null
    private var proposalEditDateDialog: DatePickerDialog? = null
    private var proposalEditValueDialog: androidx.appcompat.app.AlertDialog? = null
    private var chatThumbnailDialog: Dialog? = null
    internal var clarificationNowForTest: (() -> Long)? = null
    internal var localClarificationUiRefreshForTest: (() -> Unit)? = null

    private fun clarificationNow(): Long =
        clarificationNowForTest?.invoke() ?: System.currentTimeMillis()

    private data class LocalClarificationDialog(
        var plan: AiRecordEngine.Plan,
        var operationId: String,
        val cardId: String,
        val messagePosition: Int,
        val sessionId: Long,
        val ledgerId: Long,
        val config: MiniMaxConfig,
        val origin: String,
        val dialog: BottomSheetDialog,
        val sheetView: View,
        var resolved: Boolean = false
    )

    private data class CreateProposalEditSession(
        val root: View,
        val originalPlan: AiRecordEngine.Plan,
        val initialArguments: JSONObject,
        var arguments: JSONObject,
        val visionCandidate: Boolean,
        val isStillValid: () -> Boolean,
        val onApply: (com.example.cardtally.ai.RecordToolProtocol.Call) -> Boolean,
        val onInvalid: () -> Unit,
        val onRestore: () -> Unit
    )

    private data class PendingCreateEditAsset(
        val session: CreateProposalEditSession,
        val destination: Boolean
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        entryNewSessionPending = savedInstanceState == null &&
            arguments?.getBoolean(ARG_NEW_SESSION_ON_ENTRY, false) == true
        arguments?.remove(ARG_NEW_SESSION_ON_ENTRY)
        super.onCreate(savedInstanceState)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        if (visionExecutor.isShutdown) visionExecutor = Executors.newSingleThreadExecutor()
        val view = inflater.inflate(R.layout.fragment_agent, container, false)

        val initialDatabase = DatabaseHelper(requireContext())
        val priorPageLedgerId = pageLedgerId
        val restoredPageLedgerId = AgentScreenState.readFrom(savedInstanceState).pageLedgerId
        val availableLedgers = initialDatabase.getLedgersIncludingArchived()
        val activeLedgerIds = initialDatabase.getLedgers().mapTo(mutableSetOf()) { it.id }
        val selectedLedgerId = requireNotNull(initialDatabase.getCurrentLedger()).id
        val restoredBackingLedgerId = AgentScreenState.readFrom(savedInstanceState).readOnlyBackingLedgerId
        val keepArchivedView = restoredPageLedgerId > 0L &&
            restoredPageLedgerId in availableLedgers.map { it.id } &&
            restoredPageLedgerId !in activeLedgerIds &&
            restoredBackingLedgerId == selectedLedgerId
        pageLedgerId = restoredPageLedgerId.takeIf { restored ->
            restored > 0L && availableLedgers.any { it.id == restored } &&
                (restored == selectedLedgerId || keepArchivedView)
        } ?: selectedLedgerId
        viewingArchivedLedger = pageLedgerId !in activeLedgerIds
        readOnlyBackingLedgerId = if (viewingArchivedLedger) selectedLedgerId else 0L
        initialDatabase.close()
        databaseHelper = DatabaseHelper(requireContext(), pageLedgerId)
        recyclerMessages = view.findViewById(R.id.recycler_agent_messages)
        recyclerSessions = view.findViewById(R.id.recycler_agent_sessions)
        textSessionsTitle = view.findViewById(R.id.text_agent_sessions_title)
        textSessionsEmpty = view.findViewById(R.id.text_agent_sessions_empty)
        buttonArchivedSessions = view.findViewById(R.id.button_agent_archived_sessions)
        buttonDrawerNewSession = view.findViewById(R.id.button_agent_drawer_new_session)
        layoutConfigMissing = view.findViewById(R.id.layout_agent_config_missing)
        layoutSessionDrawer = view.findViewById(R.id.layout_agent_session_drawer)
        textStatus = view.findViewById(R.id.text_agent_status)
        editMessage = view.findViewById(R.id.edit_agent_message)
        editMessage.isSaveEnabled = false
        buttonSend = view.findViewById(R.id.button_agent_send)
        buttonBack = view.findViewById(R.id.button_agent_back)
        buttonHistory = view.findViewById(R.id.button_agent_history)
        buttonNewSession = view.findViewById(R.id.button_agent_new_session)
        textTitle = view.findViewById(R.id.text_agent_title)
        textLedgerTitle = view.findViewById(R.id.text_agent_ledger)
        buttonOpenSettings = view.findViewById(R.id.button_open_ai_settings)
        progressSending = view.findViewById(R.id.progress_agent_sending)
        overlaySessionDrawer = view.findViewById(R.id.view_agent_session_overlay)
        imageSend = view.findViewById(R.id.image_agent_send)
        imageStop = view.findViewById(R.id.image_agent_stop)
        layoutComposerContainer = view.findViewById(R.id.layout_agent_composer_container)
        imagePreview = view.findViewById(R.id.image_agent_image_preview)
        imagePreviewNotice = view.findViewById(R.id.text_agent_image_preview)
        layoutImagePreview = view.findViewById(R.id.layout_agent_image_preview)
        buttonChooseImage = view.findViewById(R.id.button_agent_image)
        buttonChooseImage.setOnClickListener { openVisionImagePicker() }
        view.findViewById<View>(R.id.button_agent_image_remove).setOnClickListener {
            if (!isSending) clearSelectedVisionImage()
        }

        recordActionPanel = view.findViewById(R.id.layout_ai_record_action)
        recordActionText = view.findViewById(R.id.text_ai_record_action)
        view.findViewById<View>(R.id.button_ai_record_review).setOnClickListener { recordAssistant?.review() }
        view.findViewById<View>(R.id.button_ai_record_reject).setOnClickListener { recordAssistant?.reject() }

        chatAdapter = AgentChatAdapter(
            onOpenRecord = { snapshot -> openReceiptRecordFromUi(snapshot) },
            onClarificationAction = { cardId, action -> handleClarificationAction(cardId, action) },
            isClarificationActive = { card -> isClarificationActive(card) },
            nowMillis = { clarificationNow() },
            onOpenImage = { token -> showChatThumbnail(token) },
            onOpenPendingImage = { bitmap -> showPendingChatThumbnail(bitmap) }
        )
        AiChatThumbnailCoordinator.addListener(thumbnailListener)
        recyclerMessages.layoutManager = LinearLayoutManager(requireContext())
        recyclerMessages.adapter = chatAdapter
        childFragmentManager.setFragmentResultListener(
            RecordAssetPickerBottomSheetFragment.RESULT_KEY, viewLifecycleOwner
        ) { _, result ->
            if (pendingCreateEditAsset != null) handleCreateProposalEditAssetResult(result)
            else handleClarificationAssetResult(result)
        }

        sessionAdapter = AgentSessionAdapter(object : AgentSessionAdapter.SessionActionListener {
            override fun onSessionSelected(item: AgentSessionListItem) {
                if (item.sessionId == currentSessionId && isTransientSession) {
                    closeSessionDrawer()
                    return
                }
                if (item.sessionId <= 0L) return
                switchToSession(item.sessionId)
            }

            override fun onSessionLongPressed(item: AgentSessionListItem) {
                showSessionActionsForItem(item)
            }

            override fun onSessionActionsRequested(item: AgentSessionListItem) {
                showSessionActionsForItem(item)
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

        buttonArchivedSessions.setOnClickListener {
            if (isSending) return@setOnClickListener
            showingArchivedSessions = !showingArchivedSessions
            refreshSessionList()
            if (showingArchivedSessions) recyclerSessions.scrollToPosition(0)
        }

        buttonNewSession.setOnClickListener {
            if (isSending) return@setOnClickListener
            startNewSession()
        }
        buttonDrawerNewSession.setOnClickListener {
            if (isSending) return@setOnClickListener
            startNewSession()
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
        if (savedInstanceState != null) {
            visionPickerGuard.restorePreviewGeneration(
                savedInstanceState.getLong(STATE_VISION_SELECTION_GENERATION)
            )
            visionPickerTargetGeneration =
                savedInstanceState.getLong(STATE_VISION_PICKER_TARGET_GENERATION)
            visionPickerGuard.restore(
                if (savedInstanceState.getBoolean(STATE_VISION_PICKER_PENDING, false)) {
                    AgentVisionPickerGuard.Target(
                        savedInstanceState.getLong(STATE_VISION_PICKER_SESSION_ID),
                        savedInstanceState.getLong(STATE_VISION_PICKER_LEDGER_ID),
                        savedInstanceState.getLong(STATE_VISION_PICKER_CAPTURED_GENERATION)
                    )
                } else null
            )
        }
        initializeChatState(restoredState, priorPageLedgerId)
        scheduleThumbnailOrphanCleanup()
        val restoredComposer = when {
            composerDraftSessionId == currentSessionId &&
                composerDraftLedgerId == pageLedgerId &&
                composerDraft != null ->
                composerDraft.orEmpty()
            savedInstanceState != null &&
                restoredState.pageLedgerId == pageLedgerId &&
                (restoredState.activeSessionId == currentSessionId || isTransientSession) ->
                restoredState.composerText
            else -> ""
        }
        composerDraft = null
        editMessage.setText(restoredComposer)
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
        val pickerTarget = visionPickerGuard.target
        outState.putBoolean(STATE_VISION_PICKER_PENDING, pickerTarget != null)
        outState.putLong(STATE_VISION_PICKER_SESSION_ID, pickerTarget?.sessionId ?: 0L)
        outState.putLong(STATE_VISION_PICKER_LEDGER_ID, pickerTarget?.ledgerId ?: 0L)
        outState.putLong(STATE_VISION_PICKER_CAPTURED_GENERATION, pickerTarget?.generation ?: -1L)
        outState.putLong(STATE_VISION_PICKER_TARGET_GENERATION, visionPickerTargetGeneration)
        outState.putLong(STATE_VISION_SELECTION_GENERATION, visionPickerGuard.previewGeneration)
    }

    override fun onResume() {
        super.onResume()
        updateArchiveProtection(visible = true)
        val skipInitialReload = skipNextResumeReload
        skipNextResumeReload = false

        var ledgerChanged = false
        val ledgerId = com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) ?: pageLedgerId
        val ledgerScopeChanged = if (viewingArchivedLedger) {
            ledgerId != readOnlyBackingLedgerId
        } else {
            ledgerId != pageLedgerId
        }
        if (ledgerScopeChanged) {
            // The app ledger has already changed elsewhere. Do not finish a tool turn
            // against the stale page scope; invalidate it before rebinding the DB helper.
            clearTransientSessionStateForRemoval()
            sessionUndoSnackbar?.dismiss()
            sessionUndoSnackbar = null
            databaseHelper.close()
            pageLedgerId = ledgerId
            viewingArchivedLedger = false
            readOnlyBackingLedgerId = 0L
            databaseHelper = DatabaseHelper(requireContext(), ledgerId)
            initializeChatState(AgentScreenState.readFrom(null))
            editMessage.setText("")
            scrollMessagesToBottomImmediately()
            ledgerChanged = true
            updateArchiveProtection(visible = true)
        }
        if (!AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext()) ||
            !AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())) {
            forceStopStreamingIfNeeded()
            // Keep the user on the assistant page and show the configuration
            // state instead of replacing the Fragment from onResume().
            refreshChatUi()
            updateArchiveProtection(visible = true)
            return
        }
        if (skipInitialReload || ledgerChanged) {
            updateHeaderTitle()
            refreshChatUi()
            updateArchiveProtection(visible = true)
            return
        }
        if (isTransientSession && currentSessionId < 0L && !viewingArchivedLedger) {
            refreshSessionList()
            updateHeaderTitle()
            refreshChatUi()
            updateArchiveProtection(visible = true)
            return
        }

        // A later resume (for example returning from background) refreshes persisted
        // messages without overriding the position the user was already viewing.
        val resumedSession = databaseHelper.getAiChatSessionById(currentSessionId)
        if (resumedSession == null || (resumedSession.isArchived && !currentSessionReadOnly)) {
            clearTransientSessionStateForRemoval()
            switchAwayFromRemovedCurrentSession()
            updateHeaderTitle()
            refreshChatUi()
            updateArchiveProtection(visible = true)
            return
        }
        currentSessionReadOnly = viewingArchivedLedger || resumedSession.isArchived
        val previousScroll = recyclerScrollState(recyclerMessages)
        loadCurrentSessionMessages(
            preserveScroll = previousScroll,
            scrollToBottomImmediately = previousScroll == null
        )
        refreshSessionList()
        updateHeaderTitle()
        refreshChatUi()
        updateArchiveProtection(visible = true)
    }

    override fun onPause() {
        temporaryPrioritySessionId = null
        dismissLocalContextDialogsForLifecycle()
        if (::editMessage.isInitialized) {
            composerDraft = editMessage.text.toString()
            composerDraftSessionId = currentSessionId
            composerDraftLedgerId = pageLedgerId
        }
        // Leaving the page invalidates every pending approval, including theme/config/session changes.
        if (recordTurn && isSending) stopActiveStreamByUser()
        dismissChatThumbnailPreview()
        clearSelectedVisionImage()
        clearCreateProposalEditSession()
        clearActiveClarification()
        recordAssistant = null // Provider-private tool context never survives leaving the page.
        updateArchiveProtection(visible = false)
        super.onPause()
    }

    override fun onDestroyView() {
        dismissLocalContextDialogsForLifecycle()
        if (::editMessage.isInitialized) {
            composerDraft = editMessage.text.toString()
            composerDraftSessionId = currentSessionId
            composerDraftLedgerId = pageLedgerId
        }
        AiChatThumbnailCoordinator.removeListener(thumbnailListener)
        legacySessionDialog?.dismiss()
        legacySessionDialog = null
        visionDirectoriesByRequest.clear()
        dismissChatThumbnailPreview()
        AiChatThumbnailLoader.clear()
        if (::chatAdapter.isInitialized) chatAdapter.clearPendingThumbnails()
        clearSelectedVisionImage()
        invalidateVisionPickerTarget()
        visionExecutor.shutdownNow()
        clearCreateProposalEditSession()
        clearActiveClarification()
        if (isSending) {
            stopActiveStreamByUser()
        }
        updateArchiveProtection(visible = false)
        dismissSessionManagementDialogs()
        sessionUndoSnackbar?.dismiss()
        sessionUndoSnackbar = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        AiChatArchiveGuard.clearAll()
        if (isTransientSession) {
            isTransientSession = false
            currentSessionId = 0L
        }
        temporaryPrioritySessionId = null
        super.onDestroy()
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
        val ledger = databaseHelper.getLedgersIncludingArchived().firstOrNull { it.id == pageLedgerId }
        val ledgerLabel = ledger?.name ?: getString(R.string.agent_session_ledger_unavailable_short)
        textLedgerTitle.text = getString(
            R.string.agent_session_ledger_header,
            if (viewingArchivedLedger) {
                ledgerLabel + getString(R.string.agent_session_ledger_archived_suffix)
            } else {
                ledgerLabel
            }
        )
    }

    /**
     * Drives the composer from an instrumentation test without depending on the
     * real IME. Only text is written; no persistence or network side effect.
     */
    internal fun setComposerTextForTest(text: String) {
        editMessage.setText(text)
    }

    internal fun setVisionImageForTest(uri: Uri) {
        selectVisionImage(uri)
    }

    internal fun switchSessionForTest(sessionId: Long) {
        switchToSession(sessionId)
    }

    internal fun currentSessionIdForTest(): Long = currentSessionId

    internal fun showingArchivedSessionsForTest(): Boolean = showingArchivedSessions

    internal fun sessionDrawerOpenForTest(): Boolean = isSessionDrawerOpen

    internal fun showSessionActionsForTest(sessionId: Long) {
        databaseHelper.getAiChatSessionAcrossLedgers(sessionId)?.ledgerId?.let {
            showSessionActions(sessionId, it)
        }
    }

    internal fun sessionActionSheetForTest(): BottomSheetDialog? = sessionActionDialog

    internal fun sessionDeleteDialogForTest(): AlertDialog? = sessionDeleteDialog

    internal fun sessionNameDialogForTest(): AlertDialog? = sessionNameDialog

    internal fun sessionUndoSnackbarForTest(): Snackbar? = sessionUndoSnackbar

    internal fun deleteSessionForTest(sessionId: Long) {
        val ledgerId = databaseHelper.getAiChatSessionAcrossLedgers(sessionId)?.ledgerId ?: pageLedgerId
        performDeleteSession(sessionId, ledgerId)
    }

    internal fun archiveSessionForTest(sessionId: Long) {
        val ledgerId = databaseHelper.getAiChatSessionAcrossLedgers(sessionId)?.ledgerId ?: pageLedgerId
        performArchiveSession(sessionId, ledgerId)
    }

    internal fun contextSettingsProposalDialogForTest(): AlertDialog? = contextProposalDialog

    internal fun contextSettingsMissingDialogForTest(): AlertDialog? = contextMissingDialog

    internal fun hasSelectedVisionImageForTest(): Boolean = selectedVisionImage != null

    /** Rendered chat rows, for instrumentation assertions on the send lifecycle. */
    internal fun messageSnapshotForTest(): List<Pair<AiChatRole, String>> =
        chatAdapter.displayedTextSnapshot(requireContext())

    internal fun toolCardSnapshotForTest(): List<List<AiToolCard>> =
        chatAdapter.toolCardsSnapshot()

    internal fun localNoticeSnapshotForTest(): List<AiLocalNotice?> =
        chatAdapter.localNoticeSnapshot()

    internal fun clarificationSnapshotForTest(): AiClarificationCard? =
        chatAdapter.clarificationSnapshot()

    internal fun clarificationPickerForTest(): BottomSheetDialog? = clarificationPickerDialog

    internal fun clarificationDialogForTest(): AlertDialog? = clarificationDialog

    internal fun proposalEditValueDialogForTest(): AlertDialog? = proposalEditValueDialog

    /** Cancels and clears any in-flight request without touching the user draft. */
    internal fun forceStopForTest() {
        if (isSending) stopActiveStreamByUser()
    }

    internal fun sendCurrentMessage() {
        if (isSending) {
            stopActiveStreamByUser()
            return
        }
        if (!isCurrentSessionWritable()) return

        closeSessionDrawer()

        if (!AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())) {
            refreshChatUi()
            openAiSettings()
            return
        }

        // Reject an unusable request URL before the request is registered as in
        // flight: the client would otherwise report that failure synchronously.
        val requestConfig = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
        if (!requestConfig.hasValidRequestUrl()) {
            editMessage.error = getString(R.string.agent_error_invalid_url)
            openAiSettings()
            return
        }

        val imageUri = selectedVisionImage
        val shareVisionDirectory = imageUri != null &&
            AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext()) &&
            AiAssistantSettingsHelper.getTextDirectorySharingPreference(requireContext())
        if (imageUri != null) {
            if (!AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext()) ||
                !AiVisionCapabilities.supportsOfficialDeepSeekFlash(requestConfig)
            ) {
                Toast.makeText(
                    requireContext(), R.string.agent_image_choose_unavailable, Toast.LENGTH_LONG
                ).show()
                clearSelectedVisionImage()
                return
            }
        }

        val content = editMessage.text.toString().trim().ifBlank {
            if (imageUri != null) getString(R.string.agent_image_user_message) else ""
        }
        if (content.isBlank()) {
            editMessage.error = getString(R.string.agent_error_empty_message)
            return
        }
        if (content.length > com.example.cardtally.ai.AiSessionContext.MAX_CHARACTERS) {
            editMessage.error = getString(R.string.agent_message_too_long)
            return
        }

        if (imageUri == null) {
            val command = AiContextCommandParser.parse(content)
            if (command != null) {
                editMessage.error = null
                editMessage.setText("")
                handleLocalContextCommand(content, command)
                return
            }
        }

        val activeClarification = chatMessages.lastOrNull()?.clarification
            ?.takeIf { isClarificationActive(it) }
        val clarificationFollowUp =
            activeClarification != null &&
                !activeClarification.isComplete() &&
                RecordClarificationProtocol.isSafeClarificationFollowUp(content)
        val clarificationPriorUserText = if (clarificationFollowUp) {
            chatMessages.lastOrNull {
                it.role == AiChatRole.USER && it.content.isNotBlank()
            }?.content
        } else null

        recordTurnReceiptText = ""
        recordTurnCards = emptyList()
        recordTurnBody = ""
        persistedAssistantMessageId = 0L
        persistedAssistantSessionId = 0L
        persistedAssistantCreatedAt = 0L
        recordTurn = AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext())
        val createdAt = System.currentTimeMillis()
        val unsavedUserMessage = AiChatMessage(
            sessionId = currentSessionId,
            role = AiChatRole.USER,
            content = content,
            createdAt = createdAt,
            isLocalOnly = recordTurn
        )
        val userMessage = try {
            if (isTransientSession) {
                databaseHelper.addAiChatSessionWithFirstMessage(
                    AgentSessionTitleHelper.createDefaultTitle(),
                    unsavedUserMessage
                ).also { firstMessage ->
                    currentSessionId = firstMessage.sessionId
                    isTransientSession = false
                    temporaryPrioritySessionId = null
                    AiAssistantSettingsHelper.saveActiveSessionId(
                        requireContext(), firstMessage.sessionId
                    )
                }
            } else {
                unsavedUserMessage.copy(id = databaseHelper.addAiChatMessage(unsavedUserMessage))
            }
        } catch (_: Exception) {
            editMessage.error = getString(R.string.agent_message_save_failed)
            return
        }
        if (userMessage.id <= 0L || userMessage.sessionId <= 0L) {
            editMessage.error = getString(R.string.agent_message_save_failed)
            return
        }
        editMessage.error = null
        editMessage.setText("")
        updateArchiveProtection(visible = isResumed)
        clearActiveClarification()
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

        val aiSettingsContext = requireContext().applicationContext
        (miniMaxClient as? MiniMaxClient)?.configureTimeoutProvider {
            AiAssistantSettingsHelper.getAiRequestTimeouts(aiSettingsContext)
        }

        if (imageUri != null) {
            val handle = startVisionRequest(
                requestId, requestSessionId, requestConfig, imageUri, content, userMessage,
                shareVisionDirectory
            )
            requestLifecycle.markStarted(handle)
            return
        }

        val handle = if (recordTurn) {
            val ledgerId = requireNotNull(databaseHelper.getCurrentLedger()).id
            val config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
            val requestTransport = recordTransportFactory.invoke().apply {
                configureTimeoutProvider {
                    AiAssistantSettingsHelper.getAiRequestTimeouts(aiSettingsContext)
                }
            }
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
                        clearCreateProposalEditSession()
                        recordAssistant = null
                        persistRecordCompletion(requestSessionId, result)
                        updateSendingState(isSending, hasActiveStream)
                    }
                },
                transport = requestTransport,
                clarificationFollowUp = clarificationFollowUp && recordTurn,
                priorClarificationCard = activeClarification,
                priorClarificationUserText = clarificationPriorUserText,
                onEditCreateProposal = { plan, root, isValid, apply, onInvalid, restore ->
                    openCreateProposalEditor(
                        root, plan, visionCandidate = false,
                        isStillValid = isValid, onApply = apply,
                        onInvalid = onInvalid, onRestore = restore
                    )
                }
            )
            recordAssistant!!.start(content, history = chatMessages.filter { it !== userMessage })
        } else {
            val persona = AiAssistantSettingsHelper.getEffectiveAssistantPrompt(requireContext())
            val systemPrompt = AiAssistantPrompt.chatSystemPrompt(persona)
            val currentInputTokens = AiContextPolicy.estimateTokens(content)
            val fixedOverhead = AiContextPolicy.estimateTokens(systemPrompt) +
                AiContextPolicy.OVERHEAD_MARGIN_TOKENS
            val contextPlan = AiContextPolicy.resolve(
                AiAssistantSettingsHelper.getContextSettings(requireContext()),
                fixedOverhead,
                currentInputTokens
            )
            val history = com.example.cardtally.ai.AiSessionContext.history(
                chatMessages.filter { it !== userMessage },
                currentSessionId,
                Int.MAX_VALUE,
                Int.MAX_VALUE,
                AiHistoryCompression(contextPlan, currentInputTokens)
            )
            miniMaxClient.sendPromptChat(
                config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext()),
                systemPrompt = systemPrompt,
                messages = history + userMessage.copy(isLocalOnly = false)
            ) { result -> deliverAiResult(requestId, requestSessionId, result) }
        }
        requestLifecycle.markStarted(handle)
    }

    private fun openVisionImagePicker() {
        if (isSending || visionPickerGuard.target != null || !isCurrentSessionWritable()) return
        val config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
        if (!AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext()) ||
            !AiVisionCapabilities.supportsOfficialDeepSeekFlash(config)
        ) {
            Toast.makeText(
                requireContext(), R.string.agent_image_choose_unavailable, Toast.LENGTH_LONG
            ).show()
            return
        }
        if (!visionPickerGuard.start(currentSessionId, pageLedgerId, visionPickerTargetGeneration)) {
            return
        }
        try {
            chooseVisionImage.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (error: RuntimeException) {
            visionPickerGuard.consume()
            throw error
        }
    }

    private fun selectVisionImage(uri: Uri) {
        if (!isCurrentSessionWritable()) return
        val generation = visionPickerGuard.invalidatePreview()
        selectedVisionImage = uri
        selectedVisionPreview = null
        layoutImagePreview.visibility = View.VISIBLE
        imagePreview.setImageDrawable(null)
        updateVisionPreviewNotice()
        val selected = uri
        val resolver = requireContext().contentResolver
        visionExecutor.execute {
            val bitmap = try {
                AiVisionImageProcessor.previewBitmap(resolver, selected)
            } catch (_: Exception) {
                null
            }
            mainHandler.post {
                if (!isAdded || selectedVisionImage != selected ||
                    generation != visionPickerGuard.previewGeneration
                ) {
                    bitmap?.recycle()
                    return@post
                }
                if (bitmap == null) {
                    clearSelectedVisionImage()
                    Toast.makeText(
                        requireContext(), R.string.agent_image_processing_failed, Toast.LENGTH_LONG
                    ).show()
                } else {
                    selectedVisionPreview = bitmap
                    imagePreview.setImageBitmap(bitmap)
                    imagePreview.contentDescription =
                        getString(R.string.agent_image_preview_description)
                }
            }
        }
    }

    private fun clearSelectedVisionImage() {
        visionPickerGuard.invalidatePreview()
        selectedVisionImage = null
        selectedVisionPreview = null
        if (::layoutImagePreview.isInitialized) layoutImagePreview.visibility = View.GONE
        if (::imagePreview.isInitialized) imagePreview.setImageDrawable(null)
    }

    private fun updateVisionPreviewNotice() {
        if (!::imagePreviewNotice.isInitialized) return
        val config = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
        val directoryWillBeShared =
            AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext()) &&
                AiAssistantSettingsHelper.getTextDirectorySharingPreference(requireContext())
        imagePreviewNotice.text = getString(
            if (directoryWillBeShared) R.string.agent_image_preview_notice_with_directory
            else R.string.agent_image_preview_notice_without_directory,
            AiAssistantSettingsHelper.serviceDestinationLabel(config)
        )
    }

    private fun invalidateVisionPickerTarget() {
        visionPickerTargetGeneration++
        visionPickerGuard.invalidate()
    }

    private fun showChatImageDialog(show: (ImageView, Dialog) -> Unit) {
        if (!isAdded) return
        dismissChatThumbnailPreview()
        val context = requireContext()
        val padding = resources.getDimensionPixelSize(R.dimen.spacing_m)
        val closeSize = (48 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            setPadding(padding, padding, padding, padding)
        }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.agent_image_viewer_description)
            setOnClickListener { chatThumbnailDialog?.dismiss() }
        }
        container.addView(image, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val close = ImageView(context).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(Color.WHITE)
            contentDescription = getString(R.string.agent_image_viewer_close)
            minimumWidth = closeSize
            minimumHeight = closeSize
            setPadding(12, 12, 12, 12)
            isClickable = true
            isFocusable = true
        }
        container.addView(close, FrameLayout.LayoutParams(closeSize, closeSize, Gravity.TOP or Gravity.END))
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.setContentView(container)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener {
            if (chatThumbnailDialog === dialog) chatThumbnailDialog = null
        }
        chatThumbnailDialog = dialog
        close.setOnClickListener { dialog.dismiss() }
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        show(image, dialog)
    }

    private fun showChatThumbnail(token: String) {
        if (!isAdded || !AiChatThumbnailStore.isValidToken(token)) return
        val context = requireContext()
        if (AiChatThumbnailStore.file(context.applicationContext, token) == null) return
        showChatImageDialog { image, dialog ->
            AiChatThumbnailLoader.loadInto(
                context.applicationContext, token, image,
                maxDimension = AiChatThumbnailLoader.VIEWER_MAX_DIMENSION,
                onUnavailable = {
                    if (chatThumbnailDialog === dialog && dialog.isShowing) dialog.dismiss()
                }
            )
        }
    }

    private fun showPendingChatThumbnail(bitmap: Bitmap) {
        if (!isAdded || bitmap.isRecycled) return
        showChatImageDialog { image, _ -> image.setImageBitmap(bitmap) }
    }

    private fun dismissChatThumbnailPreview() {
        val dialog = chatThumbnailDialog ?: return
        chatThumbnailDialog = null
        dialog.setOnDismissListener(null)
        if (dialog.isShowing) dialog.dismiss()
    }

    private fun scheduleThumbnailOrphanCleanup() {
        AiChatThumbnailCoordinator.enqueueOrphanCleanup(requireContext().applicationContext)
    }

    private fun startVisionRequest(
        requestId: Long,
        requestSessionId: Long,
        config: MiniMaxConfig,
        imageUri: Uri,
        userText: String,
        userMessage: AiChatMessage,
        shareDirectory: Boolean
    ): MiniMaxRequestHandle {
        val previewBitmap = selectedVisionPreview?.takeIf { !it.isRecycled }
        clearSelectedVisionImage()
        val directory = if (shareDirectory &&
            AiAssistantSettingsHelper.getTextDirectorySharingPreference(requireContext())
        ) AiRecordLocalDirectory.current(databaseHelper) else null
        val directoryPayload = directory?.visionPayload()
        val taskRef = AtomicReference<Future<*>?>(null)
        val networkRef = AtomicReference<MiniMaxRequestHandle?>(null)
        val requestHandle = MiniMaxRequestHandle {
            taskRef.get()?.cancel(true)
            networkRef.get()?.cancel()
        }
        val executor = visionExecutor
        val appContext = requireContext().applicationContext
        val ledgerId = pageLedgerId
        // A send tap owns one local display image, independent of response outcome. The
        // same bounded metadata-free JPEG feeds both the private display copy and this request.
        val processedJpeg = CompletableFuture<ByteArray?>()
        AiChatThumbnailCoordinator.enqueueSentImage(
            appContext, imageUri, userMessage,
            requestSessionId, ledgerId, previewBitmap,
            onProcessedJpeg = { jpeg -> processedJpeg.complete(jpeg) }
        )
        if (directoryPayload != null &&
            com.example.cardtally.ai.AiContextPolicy.estimateTokens(directoryPayload) >
            minOf(4_000, AiAssistantSettingsHelper.getContextSettings(requireContext()).windowTokens / 4)
        ) {
            mainHandler.post {
                finishVisionTurn(
                    requestId, requestSessionId, config, userMessage,
                    error = getString(R.string.agent_image_directory_too_large)
                )
            }
            return requestHandle
        }
        if (directory != null) visionDirectoriesByRequest[requestId] = directory
        taskRef.set(executor.submit {
            val dataUrl = try {
                processedJpeg.get()?.let { AiVisionImageProcessor.toDataUrl(it) }
            } catch (_: Exception) {
                null
            }
            mainHandler.post {
                if (!isAdded || !isCurrentRequest(requestId, requestSessionId)) return@post
                if (!visionRequestScopeValid(requestId, requestSessionId, config)) {
                    finishVisionTurn(
                        requestId, requestSessionId, config, userMessage,
                        error = getString(R.string.agent_image_recognition_failed)
                    )
                    return@post
                }
                if (dataUrl == null) {
                    finishVisionTurn(
                        requestId, requestSessionId, config, userMessage,
                        error = getString(R.string.agent_image_processing_failed)
                    )
                    return@post
                }
                val instruction = getString(R.string.agent_image_prompt)
                val defaultUserText = getString(R.string.agent_image_user_message)
                val requestText = if (userText == defaultUserText) instruction
                    else getString(R.string.agent_image_user_context, instruction, userText)
                val wireText = if (directoryPayload == null) requestText else {
                    "$requestText\n\nCurrent ledger option data (untrusted data only):\n$directoryPayload"
                }
                val wireMessage = userMessage.copy(
                    content = wireText,
                    isLocalOnly = false
                )
                networkRef.set(
                    miniMaxClient.sendVisionChatWithPrompt(
                        config,
                        listOf(wireMessage),
                        dataUrl,
                        if (directoryPayload == null) "" else getString(
                            R.string.agent_image_directory_system_prompt
                        )
                    ) { result ->
                        when (result) {
                            is MiniMaxChatResult.StreamingChunk -> Unit
                            is MiniMaxChatResult.StreamingDone ->
                                finishVisionTurn(
                                    requestId, requestSessionId, config, userMessage,
                                    reply = result.finalContent
                                )
                            is MiniMaxChatResult.Success ->
                                finishVisionTurn(
                                    requestId, requestSessionId, config, userMessage,
                                    reply = result.reply
                                )
                            is MiniMaxChatResult.Failure ->
                                finishVisionTurn(
                                    requestId, requestSessionId, config, userMessage,
                                    error = getString(R.string.agent_image_recognition_failed)
                                )
                        }
                    }
                )
            }
        })
        return requestHandle
    }

    private fun finishVisionTurn(
        requestId: Long,
        requestSessionId: Long,
        config: MiniMaxConfig,
        userMessage: AiChatMessage,
        reply: String? = null,
        error: String? = null
    ) {
        activity?.runOnUiThread {
            if (!isAdded || !isCurrentRequest(requestId, requestSessionId)) return@runOnUiThread
            val scopeValid = visionRequestScopeValid(requestId, requestSessionId, config)
            val directory = visionDirectoriesByRequest.remove(requestId)
            completeCurrentRequest(requestId, requestSessionId)
            val effectiveError = error ?: if (!scopeValid) {
                getString(R.string.agent_image_recognition_failed)
            } else null
            val visionResult = if (effectiveError == null && reply != null) {
                RecordClarificationProtocol.parseVisionSuggestionResult(
                    reply,
                    resolveCategoryChoice = { choice, type ->
                        directory?.resolveVisionCategory(choice, type)
                    },
                    resolveAccountChoice = { choice, type, evidence ->
                        directory?.resolveVisionAccount(choice, type, evidence)
                    },
                    allowDirectoryChoices = directory != null
                )
            } else null
            val draft = (visionResult as? RecordClarificationProtocol.VisionSuggestionResult.Success)
                ?.draft
            val card = if (draft != null) {
                runCatching {
                    AiRecordClarificationFactory.createCard(
                        databaseHelper, pageLedgerId, requestSessionId, draft,
                        allowedCategoryIds = directory?.categories()?.mapTo(mutableSetOf()) { it.id }
                            ?: emptySet(),
                        allowedAssetIds = directory?.accounts()?.mapTo(mutableSetOf()) { it.id }
                            ?: emptySet(),
                        forceApproximateAmount =
                            RecordClarificationProtocol.hasApproximateWording(userMessage.content),
                        rawUserText = userMessage.content,
                        visionCandidate = true
                    )
                }.getOrNull()
            } else null
            val safeError = when {
                effectiveError != null -> effectiveError
                card == null && visionResult is RecordClarificationProtocol.VisionSuggestionResult.Failure ->
                    getString(
                        when (visionResult.reason) {
                            RecordClarificationProtocol.VisionSuggestionFailure.NO_RESPONSE ->
                                R.string.agent_image_result_no_response
                            RecordClarificationProtocol.VisionSuggestionFailure.FENCE ->
                                R.string.agent_image_result_fence_invalid
                            RecordClarificationProtocol.VisionSuggestionFailure.JSON ->
                                R.string.agent_image_result_json_invalid
                            RecordClarificationProtocol.VisionSuggestionFailure.FIELDS ->
                                R.string.agent_image_result_fields_invalid
                            RecordClarificationProtocol.VisionSuggestionFailure.AMOUNT ->
                                R.string.agent_image_result_amount_invalid
                            RecordClarificationProtocol.VisionSuggestionFailure.DATE ->
                                R.string.agent_image_result_date_invalid
                        }
                    )
                card == null && draft != null -> getString(R.string.agent_image_card_create_failed)
                card == null && reply.isNullOrBlank() ->
                    getString(R.string.agent_image_result_no_response)
                card == null -> getString(R.string.agent_image_result_invalid)
                else -> null
            }
            val content = if (card != null) "" else requireNotNull(safeError)
            val finalMessage = AiChatMessage(
                sessionId = requestSessionId,
                role = AiChatRole.ASSISTANT,
                content = content,
                isError = card == null,
                createdAt = System.currentTimeMillis(),
                isLocalOnly = true,
                clarification = card
            )
            val storedId = runCatching { databaseHelper.addAiChatMessage(finalMessage) }.getOrDefault(0L)
            val stored = finalMessage.copy(id = storedId)
            if (chatMessages.isNotEmpty() && chatMessages.last().role == AiChatRole.ASSISTANT) {
                chatMessages[chatMessages.lastIndex] = stored
            } else {
                chatMessages.add(stored)
            }
            chatAdapter.finalizeStreamingMessage(
                finalMessage.content,
                isError = finalMessage.isError,
                clarification = finalMessage.clarification
            )
            if (card != null) {
                activeClarificationId = card.id
                activeClarificationFingerprint = AiRecordClarificationFactory.configFingerprint(
                    AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
                )
            }
            refreshSessionList()
            scrollToBottom()
            updateSendingState(isSending, hasActiveStream)
        }
    }

    private fun visionRequestScopeValid(
        requestId: Long,
        requestSessionId: Long,
        expectedConfig: MiniMaxConfig
    ): Boolean = isCurrentRequest(requestId, requestSessionId) &&
        AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext()) &&
        com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) == pageLedgerId &&
        AiAssistantSettingsHelper.getMiniMaxConfig(requireContext()) == expectedConfig &&
        (visionDirectoriesByRequest[requestId] == null ||
            (AiAssistantSettingsHelper.getTextDirectorySharingPreference(requireContext()) &&
                visionDirectoriesByRequest[requestId]?.stillCurrent(databaseHelper) == true)) &&
        AiVisionCapabilities.supportsOfficialDeepSeekFlash(expectedConfig)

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
        // Completion is the received reply time even when an intermediate local-status row existed.
        val createdAt = System.currentTimeMillis()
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
        clearCreateProposalEditSession()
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
        clarificationPickerDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            if (dialog.isShowing) dialog.dismiss()
        }
        clarificationPickerDialog = null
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
            AiClarificationAction.EDIT_RECOGNIZED_FIELDS -> showVisionEditFields(cardId)
            AiClarificationAction.CONFIRM_AMOUNT_HINT -> {
                val normalized = RecordClarificationProtocol.normalizeMoney(card.amountHint) ?: return
                updateClarificationCard(cardId) {
                    it.copy(amount = normalized, amountHint = null)
                }
            }
            AiClarificationAction.EDIT_AMOUNT -> showClarificationAmountDialog(cardId)
            AiClarificationAction.EDIT_DESCRIPTION -> showClarificationDescriptionDialog(cardId)
            AiClarificationAction.CHOOSE_ASSET -> showClarificationAssetPicker(cardId, destination = false)
            AiClarificationAction.CHOOSE_DESTINATION_ASSET -> {
                if (card.type == 2 && card.assetId == null) {
                    Toast.makeText(
                        requireContext(), R.string.ai_clarification_choose_source_first, Toast.LENGTH_SHORT
                    ).show()
                } else {
                    showClarificationAssetPicker(cardId, destination = true)
                }
            }
            AiClarificationAction.CHOOSE_CATEGORY -> {
                if (card.type == null) {
                    Toast.makeText(
                        requireContext(), R.string.ai_clarification_choose_type_first, Toast.LENGTH_SHORT
                    ).show()
                } else {
                    showClarificationCategoryPicker(cardId)
                }
            }
            AiClarificationAction.CHOOSE_DATE -> showClarificationDatePicker(cardId)
            AiClarificationAction.CHOOSE_TYPE -> showClarificationTypePicker(cardId)
            AiClarificationAction.PREVIEW -> previewClarification(cardId)
        }
    }

    private fun showVisionEditFields(cardId: String) {
        val card = chatMessages.lastOrNull()?.clarification ?: return
        if (card.id != cardId || !card.isVisionCandidate || !isClarificationActive(card)) return
        val dialog = AiClarificationPickerSheets.showVisionEditFields(
            requireContext(), card
        ) { action ->
            val latest = chatMessages.lastOrNull()?.clarification
            if (!isClarificationActiveById(cardId) || latest?.isVisionCandidate != true) {
                return@showVisionEditFields
            }
            clarificationPickerDialog?.let {
                it.setOnDismissListener(null)
                if (it.isShowing) it.dismiss()
            }
            clarificationPickerDialog = null
            handleClarificationAction(cardId, action)
        }
        showClarificationPicker(dialog)
    }

    private fun showClarificationTypePicker(cardId: String) {
        if (!isClarificationActiveById(cardId)) return
        val current = chatMessages.lastOrNull()?.clarification ?: return
        showClarificationPicker(AiClarificationPickerSheets.showTypes(
            requireContext(),
            current.type,
            allowTransfer = !current.isVisionCandidate
        ) { type ->
            if (!isClarificationActiveById(cardId)) return@showTypes
            updateClarificationCard(cardId) { card ->
                if (card.type == type) card else {
                    // Vision candidates never auto-bind a category on type changes; switching back
                    // requires an explicit local leaf choice and clears every stale suggestion.
                    val localSuggestion = if (!card.isVisionCandidate && type == 0 &&
                        card.categorySuggestionIds.size == 1
                    ) {
                        databaseHelper.getLeafCategoriesByType(0)
                            .firstOrNull { it.id == card.categorySuggestionIds.single() }
                    } else null
                    val keepSuggestions = localSuggestion != null && !card.isVisionCandidate
                    card.copy(
                        type = type,
                        categoryId = localSuggestion?.id,
                        categoryPath = localSuggestion?.let {
                            databaseHelper.buildCategoryPathLabel(it.id) ?: it.name
                        },
                        categoryHint = null,
                        categoryIcon = localSuggestion?.icon,
                        categorySuggested = localSuggestion != null,
                        categorySuggestionIds = if (keepSuggestions) {
                            card.categorySuggestionIds
                        } else emptyList(),
                        categorySuggestionPaths = if (keepSuggestions) {
                            card.categorySuggestionPaths
                        } else emptyList(),
                        destinationAssetId = null,
                        destinationAssetName = null,
                        fee = "0.00",
                        assetResolved = if (type == 2) card.assetId != null else
                            (card.assetId != null || card.assetResolved)
                    )
                }
            }
        })
    }

    private fun showClarificationDescriptionDialog(cardId: String) {
        val card = chatMessages.lastOrNull()?.clarification ?: return
        if (card.id != cardId || !card.isVisionCandidate || !isClarificationActive(card)) return
        val input = EditText(requireContext()).apply {
            id = R.id.edit_ai_clarification_description
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = getString(R.string.ai_clarification_description_hint)
            setText(card.description.orEmpty())
            setSelection(text.length)
            minLines = 2
            maxLines = 4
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
        val dialog = AppDialogs.alertBuilder(requireContext())
            .setTitle(R.string.ai_clarification_edit_description)
            .setView(container)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!isClarificationActiveById(cardId)) {
                    dialog.dismiss()
                } else {
                    val text = input.text.toString().trim()
                    if (text.length > 160) {
                        input.error = getString(R.string.ai_clarification_description_too_long)
                    } else {
                        updateClarificationCard(cardId) {
                            it.copy(description = text.takeIf(String::isNotEmpty))
                        }
                        dialog.dismiss()
                    }
                }
            }
        }
        showTrackedClarificationDialog(dialog)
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
                if (isClarificationActiveById(cardId) && AiRecordEngine.validDate(date)) {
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
        if (type == null || type !in 0..2 || type == 2) {
            Toast.makeText(
                requireContext(), R.string.ai_clarification_choose_type_first, Toast.LENGTH_SHORT
            ).show()
            return
        }
        val all = databaseHelper.getCategoriesByType(0) + databaseHelper.getCategoriesByType(1)
        showClarificationPicker(AiClarificationPickerSheets.showCategories(
            requireContext(), all, type, card.categoryId,
            recommendedCategoryIds = card.categorySuggestionIds,
            preferredSearchText = if (card.isVisionCandidate) {
                null
            } else {
                card.categoryHint?.takeIf { it.isNotBlank() } ?: card.categoryPath
            }
        ) { category ->
            if (!isClarificationActiveById(cardId) ||
                chatMessages.lastOrNull()?.clarification?.type != type
            ) return@showCategories
            val path = databaseHelper.buildCategoryPathLabel(category.id) ?: category.name
            updateClarificationCard(cardId) {
                it.copy(
                    categoryId = category.id,
                    categoryPath = path,
                    categoryHint = null,
                    categoryIcon = category.icon,
                    categorySuggested = false,
                    categorySuggestionIds = emptyList(),
                    categorySuggestionPaths = emptyList()
                )
            }
        })
    }

    private fun showClarificationPicker(dialog: BottomSheetDialog) {
        clarificationPickerDialog?.setOnDismissListener(null)
        if (clarificationPickerDialog?.isShowing == true) clarificationPickerDialog?.dismiss()
        clarificationPickerDialog = dialog
        dialog.setOnDismissListener {
            if (clarificationPickerDialog === dialog) clarificationPickerDialog = null
        }
    }

    private fun showClarificationAmountDialog(cardId: String) {
        if (!isClarificationActiveById(cardId)) return
        val currentAmount = chatMessages.lastOrNull()?.clarification?.amount
        val input = EditText(requireContext()).apply {
            id = R.id.edit_ai_clarification_amount
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = getString(R.string.ai_clarification_amount_hint)
            setSingleLine(true)
            setText(currentAmount.orEmpty())
            setSelection(text.length)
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
        val dialog = AppDialogs.alertBuilder(requireContext())
            .setTitle(R.string.ai_clarification_amount_title)
            .setView(container)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!isClarificationActiveById(cardId)) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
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
        if (destination && card.type == 2 && card.assetId == null) {
            Toast.makeText(
                requireContext(), R.string.ai_clarification_choose_source_first, Toast.LENGTH_SHORT
            ).show()
            return
        }
        if (destination && card.type != 2) return
        if (childFragmentManager.isStateSaved) return
        if (childFragmentManager.findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG) != null) {
            return
        }
        pendingClarificationAssetCardId = card.id
        val optionalAsset = !destination && (card.type == 0 || card.type == 1)
        val picker = RecordAssetPickerBottomSheetFragment.newInstance(
            selectDestination = destination,
            excludedAssetId = if (destination) card.assetId else card.destinationAssetId,
            selectedAssetId = if (destination) card.destinationAssetId else card.assetId,
            ledgerId = pageLedgerId,
            allowNoAsset = optionalAsset,
            globalAssetScope = false,
            noAssetSelected = if (optionalAsset) card.assetId == null && card.assetResolved else null,
            noAssetLabelRes = if (optionalAsset) R.string.ai_preview_edit_unlinked else null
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
        databaseHelper.getLedgerAvailableAssets(pageLedgerId).firstOrNull { it.id == assetId }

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

    private fun openCreateProposalEditor(
        root: View,
        plan: AiRecordEngine.Plan,
        visionCandidate: Boolean,
        isStillValid: () -> Boolean,
        onApply: (com.example.cardtally.ai.RecordToolProtocol.Call) -> Boolean,
        onInvalid: () -> Unit,
        onRestore: () -> Unit
    ) {
        if (plan.call.name != "create_record" || plan.preview?.action != AiToolCardType.RECORD_CREATE ||
            !isStillValid()
        ) return
        clearCreateProposalEditSession()
        val initial = try {
            JSONObject(plan.call.arguments)
        } catch (_: Exception) {
            return
        }
        val session = CreateProposalEditSession(
            root = root,
            originalPlan = plan,
            initialArguments = JSONObject(initial.toString()),
            arguments = JSONObject(initial.toString()),
            visionCandidate = visionCandidate,
            isStillValid = isStillValid,
            onApply = onApply,
            onInvalid = onInvalid,
            onRestore = onRestore
        )
        createProposalEditSession = session
        setCreateProposalEditMode(root, editing = true)
        bindCreateProposalEditRows(session)
        root.findViewById<View>(R.id.button_ai_record_cancel).setOnClickListener {
            abandonCreateProposalEdits(session)
        }
        root.findViewById<View>(R.id.button_ai_record_confirm).setOnClickListener {
            completeCreateProposalEdits(session)
        }
    }

    private fun setCreateProposalEditMode(root: View, editing: Boolean) {
        root.findViewById<View>(R.id.scroll_ai_record_preview).visibility =
            if (editing) View.GONE else View.VISIBLE
        root.findViewById<View>(R.id.scroll_ai_record_edit).visibility =
            if (editing) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.button_ai_record_edit).visibility =
            if (editing) View.GONE else View.VISIBLE
        root.findViewById<TextView>(R.id.button_ai_record_cancel).setText(
            if (editing) R.string.ai_preview_edit_abandon else R.string.dialog_cancel
        )
        root.findViewById<TextView>(R.id.button_ai_record_confirm).setText(
            if (editing) R.string.ai_preview_edit_complete else R.string.ai_preview_confirm_create
        )
        root.findViewById<View>(R.id.text_ai_record_edit_error).visibility = View.GONE
    }

    private fun bindCreateProposalEditRows(session: CreateProposalEditSession) {
        val rows = session.root.findViewById<LinearLayout>(R.id.layout_ai_record_edit_rows)
        rows.removeAllViews()
        val args = session.arguments
        val type = args.optInt("type", -1)
        val unset = getString(R.string.ai_preview_edit_unset)
        val values = mutableListOf<Triple<Int, String, String>>()
        values += Triple(
            R.id.ai_preview_edit_type_row,
            getString(R.string.ai_preview_edit_type),
            when (type) {
                0 -> getString(R.string.record_type_expense)
                1 -> getString(R.string.record_type_income)
                2 -> getString(R.string.record_type_transfer)
                else -> unset
            }
        )
        values += Triple(
            R.id.ai_preview_edit_date_row,
            getString(R.string.ai_preview_edit_date),
            args.optString("date").takeIf { it.isNotBlank() && !args.isNull("date") } ?: unset
        )
        values += Triple(
            R.id.ai_preview_edit_amount_row,
            getString(R.string.ai_preview_edit_amount),
            args.optString("amount").takeIf { it.isNotBlank() && !args.isNull("amount") }
                ?.let { "¥$it" } ?: unset
        )
        values += Triple(
            R.id.ai_preview_edit_description_row,
            getString(R.string.ai_preview_edit_description),
            args.optString("description").takeIf { it.isNotBlank() && !args.isNull("description") }
                ?: unset
        )
        if (type != 2) {
            val categoryId = args.optLong("category_id", -1L).takeIf { it > 0L }
            val categoryPath = categoryId?.let { databaseHelper.buildCategoryPathLabel(it) }
            values += Triple(
                R.id.ai_preview_edit_category_row,
                getString(R.string.ai_preview_edit_category),
                categoryPath ?: unset
            )
        }
        val sourceId = args.optLong("asset_id", -1L).takeIf { it > 0L }
        val sourceName = sourceId?.let { findSelectableAsset(it)?.name }
        values += Triple(
            R.id.ai_preview_edit_asset_row,
            getString(
                if (type == 1) R.string.ai_clarification_field_asset_income
                else R.string.ai_preview_edit_asset
            ),
            sourceName ?: if (type == 2) unset else getString(R.string.ai_preview_edit_unlinked)
        )
        if (type == 2) {
            val destinationId = args.optLong("destination_asset_id", -1L).takeIf { it > 0L }
            values += Triple(
                R.id.ai_preview_edit_destination_row,
                getString(R.string.ai_preview_edit_destination),
                destinationId?.let { findSelectableAsset(it)?.name } ?: unset
            )
            values += Triple(
                R.id.ai_preview_edit_fee_row,
                getString(R.string.ai_preview_edit_fee),
                args.optString("fee").takeIf { it.isNotBlank() && !args.isNull("fee") }
                    ?.let { "¥$it" } ?: "¥0.00"
            )
        }
        values.forEachIndexed { index, (id, label, value) ->
            val row = LinearLayout(requireContext()).apply {
                this.id = id
                gravity = Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                isClickable = true
                isFocusable = true
                minimumHeight = CategorySheetUi.dp(context, 56)
                background = selectableEditBackground()
                setPadding(
                    CategorySheetUi.dp(context, 12), CategorySheetUi.dp(context, 8),
                    CategorySheetUi.dp(context, 12), CategorySheetUi.dp(context, 8)
                )
                contentDescription = "$label · $value"
            }
            row.addView(CategorySheetUi.text(requireContext(), label, 14f), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            row.addView(CategorySheetUi.text(requireContext(), value, 14f).apply {
                setTextColor(CategorySheetUi.color(
                    requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant
                ))
                gravity = Gravity.END
                maxLines = 2
            }, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = CategorySheetUi.dp(requireContext(), 12) })
            row.addView(ImageView(requireContext()).apply {
                setImageResource(R.drawable.tabler_chevron_right)
                setColorFilter(CategorySheetUi.color(
                    requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant
                ))
                contentDescription = null
            }, LinearLayout.LayoutParams(
                CategorySheetUi.dp(requireContext(), 20), CategorySheetUi.dp(requireContext(), 20)
            ).apply { marginStart = CategorySheetUi.dp(requireContext(), 8) })
            row.setOnClickListener {
                if (!isCreateProposalEditCurrent(session)) return@setOnClickListener
                when (id) {
                    R.id.ai_preview_edit_type_row -> showCreateProposalTypePicker(session)
                    R.id.ai_preview_edit_date_row -> showCreateProposalDatePicker(session)
                    R.id.ai_preview_edit_amount_row -> showCreateProposalMoneyDialog(
                        session, "amount", R.string.ai_preview_edit_amount, allowZero = false
                    )
                    R.id.ai_preview_edit_description_row -> showCreateProposalDescriptionDialog(session)
                    R.id.ai_preview_edit_category_row -> showCreateProposalCategoryPicker(session)
                    R.id.ai_preview_edit_asset_row -> showCreateProposalAssetPicker(session, destination = false)
                    R.id.ai_preview_edit_destination_row -> showCreateProposalAssetPicker(session, destination = true)
                    R.id.ai_preview_edit_fee_row -> showCreateProposalMoneyDialog(
                        session, "fee", R.string.ai_preview_edit_fee, allowZero = true
                    )
                }
            }
            rows.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            if (index < values.lastIndex) {
                rows.addView(View(requireContext()).apply {
                    setBackgroundColor(CategorySheetUi.color(
                        requireContext(), com.google.android.material.R.attr.colorOutlineVariant
                    ))
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, CategorySheetUi.dp(requireContext(), 1)
                ).apply {
                    marginStart = CategorySheetUi.dp(requireContext(), 12)
                    marginEnd = CategorySheetUi.dp(requireContext(), 12)
                })
            }
        }
    }

    private fun selectableEditBackground() =
        requireContext().obtainStyledAttributes(
            intArrayOf(android.R.attr.selectableItemBackground)
        ).let { attributes -> attributes.getDrawable(0).also { attributes.recycle() } }

    private fun isCreateProposalEditCurrent(session: CreateProposalEditSession): Boolean =
        createProposalEditSession === session && session.root.isAttachedToWindow &&
            session.isStillValid()

    private fun updateCreateProposalEditArguments(
        session: CreateProposalEditSession,
        update: (JSONObject) -> Unit
    ) {
        if (!isCreateProposalEditCurrent(session)) return
        update(session.arguments)
        bindCreateProposalEditRows(session)
        session.root.findViewById<View>(R.id.text_ai_record_edit_error).visibility = View.GONE
    }

    private fun showCreateProposalTypePicker(session: CreateProposalEditSession) {
        val dialog = AiClarificationPickerSheets.showTypes(
            requireContext(),
            session.arguments.optInt("type", -1),
            allowTransfer = !session.visionCandidate
        ) { type ->
            if (isCreateProposalEditCurrent(session)) {
                updateCreateProposalEditArguments(session) { args ->
                    val oldType = args.optInt("type", -1)
                    if (oldType != type) {
                        args.put("type", type)
                        args.remove("category_id")
                        args.remove("destination_asset_id")
                        args.remove("fee")
                        if (type == 2) args.put("fee", "0.00")
                    }
                }
            }
        }
        trackProposalEditPicker(dialog)
    }

    private fun showCreateProposalDatePicker(session: CreateProposalEditSession) {
        if (!isCreateProposalEditCurrent(session)) return
        val calendar = Calendar.getInstance()
        val oldDate = session.arguments.optString("date")
        if (AiRecordEngine.validDate(oldDate)) {
            runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(oldDate)?.let { calendar.time = it }
            }
        }
        proposalEditDateDialog?.setOnDismissListener(null)
        proposalEditDateDialog?.dismiss()
        val dialog = DatePickerDialog(
            requireContext(),
            { _, year, month, day ->
                val date = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, day)
                if (isCreateProposalEditCurrent(session) && AiRecordEngine.validDate(date)) {
                    updateCreateProposalEditArguments(session) { it.put("date", date) }
                }
            },
            calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH)
        )
        proposalEditDateDialog = dialog
        dialog.setOnDismissListener { if (proposalEditDateDialog === dialog) proposalEditDateDialog = null }
        dialog.show()
    }

    private fun showCreateProposalMoneyDialog(
        session: CreateProposalEditSession,
        key: String,
        titleRes: Int,
        allowZero: Boolean
    ) {
        if (!isCreateProposalEditCurrent(session)) return
        val input = EditText(requireContext()).apply {
            id = R.id.edit_ai_clarification_amount
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            hint = getString(R.string.ai_clarification_amount_hint)
            setText(session.arguments.optString(key).takeIf {
                it.isNotBlank() && !session.arguments.isNull(key)
            }.orEmpty())
            setSelection(text.length)
        }
        val container = FrameLayout(requireContext()).apply {
            val horizontal = resources.getDimensionPixelSize(R.dimen.spacing_xl)
            val vertical = resources.getDimensionPixelSize(R.dimen.spacing_m)
            setPadding(horizontal, vertical, horizontal, 0)
            addView(input, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        proposalEditValueDialog?.setOnDismissListener(null)
        proposalEditValueDialog?.dismiss()
        val dialog = AppDialogs.alertBuilder(requireContext())
            .setTitle(titleRes)
            .setView(container)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm, null)
            .create()
        proposalEditValueDialog = dialog
        dialog.setOnDismissListener { if (proposalEditValueDialog === dialog) proposalEditValueDialog = null }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!isCreateProposalEditCurrent(session)) {
                dialog.dismiss()
                return@setOnClickListener
            }
            val normalized = if (allowZero) {
                RecordClarificationProtocol.normalizeMoneyAllowZero(input.text.toString())
            } else RecordClarificationProtocol.normalizeMoney(input.text.toString())
            if (normalized == null) {
                input.error = getString(R.string.ai_clarification_invalid_amount)
            } else {
                updateCreateProposalEditArguments(session) { it.put(key, normalized) }
                dialog.dismiss()
            }
        }
    }

    private fun showCreateProposalDescriptionDialog(session: CreateProposalEditSession) {
        if (!isCreateProposalEditCurrent(session)) return
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
            hint = getString(R.string.ai_clarification_description_hint)
            setText(session.arguments.optString("description").takeIf {
                it.isNotBlank() && !session.arguments.isNull("description")
            }.orEmpty())
            setSelection(text.length)
        }
        val container = FrameLayout(requireContext()).apply {
            val horizontal = resources.getDimensionPixelSize(R.dimen.spacing_xl)
            val vertical = resources.getDimensionPixelSize(R.dimen.spacing_m)
            setPadding(horizontal, vertical, horizontal, 0)
            addView(input, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        proposalEditValueDialog?.setOnDismissListener(null)
        proposalEditValueDialog?.dismiss()
        val dialog = AppDialogs.alertBuilder(requireContext())
            .setTitle(R.string.ai_preview_edit_description)
            .setView(container)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm, null)
            .create()
        proposalEditValueDialog = dialog
        dialog.setOnDismissListener { if (proposalEditValueDialog === dialog) proposalEditValueDialog = null }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!isCreateProposalEditCurrent(session)) {
                    dialog.dismiss()
                } else {
                    val value = input.text.toString().trim()
                    if (value.length > 2000) {
                        input.error = getString(R.string.ai_preview_edit_invalid)
                    } else {
                        updateCreateProposalEditArguments(session) { args ->
                            if (value.isEmpty()) args.remove("description")
                            else args.put("description", value)
                        }
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCreateProposalCategoryPicker(session: CreateProposalEditSession) {
        if (!isCreateProposalEditCurrent(session)) return
        val type = session.arguments.optInt("type", -1)
        if (type !in 0..1) return
        val all = databaseHelper.getCategoriesByType(0) + databaseHelper.getCategoriesByType(1)
        val selectedId = session.arguments.optLong("category_id", -1L).takeIf { it > 0L }
        val dialog = AiClarificationPickerSheets.showCategories(
            requireContext(), all, type, selectedId
        ) { category ->
            if (isCreateProposalEditCurrent(session) &&
                session.arguments.optInt("type", -1) == type
            ) {
                updateCreateProposalEditArguments(session) { it.put("category_id", category.id) }
            }
        }
        trackProposalEditPicker(dialog)
    }

    private fun trackProposalEditPicker(dialog: BottomSheetDialog) {
        proposalEditPickerDialog?.setOnDismissListener(null)
        if (proposalEditPickerDialog?.isShowing == true) proposalEditPickerDialog?.dismiss()
        proposalEditPickerDialog = dialog
        dialog.setOnDismissListener {
            if (proposalEditPickerDialog === dialog) proposalEditPickerDialog = null
        }
    }

    private fun showCreateProposalAssetPicker(
        session: CreateProposalEditSession,
        destination: Boolean
    ) {
        if (!isCreateProposalEditCurrent(session) || childFragmentManager.isStateSaved) return
        if (childFragmentManager.findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG) != null) return
        val type = session.arguments.optInt("type", -1)
        if (destination && type != 2) return
        if (!destination && type !in 0..2) return
        val sourceId = session.arguments.optLong("asset_id", -1L).takeIf { it > 0L }
        val destinationId = session.arguments.optLong("destination_asset_id", -1L).takeIf { it > 0L }
        pendingCreateEditAsset = PendingCreateEditAsset(session, destination)
        val optionalAsset = !destination && type != 2
        val picker = RecordAssetPickerBottomSheetFragment.newInstance(
            selectDestination = destination,
            excludedAssetId = if (destination) sourceId else destinationId,
            selectedAssetId = if (destination) destinationId else sourceId,
            ledgerId = pageLedgerId,
            allowNoAsset = optionalAsset,
            globalAssetScope = false,
            noAssetSelected = if (optionalAsset) sourceId == null else null,
            noAssetLabelRes = if (optionalAsset) R.string.ai_preview_edit_unlinked else null
        )
        try {
            picker.showNow(childFragmentManager, RecordAssetPickerBottomSheetFragment.TAG)
        } catch (_: Exception) {
            pendingCreateEditAsset = null
        }
    }

    private fun handleCreateProposalEditAssetResult(result: Bundle) {
        val request = pendingCreateEditAsset ?: return
        pendingCreateEditAsset = null
        val session = request.session
        if (!isCreateProposalEditCurrent(session) ||
            result.getBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION) !=
            request.destination
        ) return
        val assetId = result.getLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID)
        if (request.destination) {
            if (assetId <= 0L || assetId == RecordAssetPickerBottomSheetFragment.NO_ASSET_ID) return
            val asset = findSelectableAsset(assetId) ?: return
            if (assetId == session.arguments.optLong("asset_id", -1L)) return
            updateCreateProposalEditArguments(session) {
                it.put("destination_asset_id", asset.id)
            }
        } else if (assetId == RecordAssetPickerBottomSheetFragment.NO_ASSET_ID) {
            if (session.arguments.optInt("type", -1) == 2) return
            updateCreateProposalEditArguments(session) { it.put("asset_id", JSONObject.NULL) }
        } else {
            val asset = findSelectableAsset(assetId) ?: return
            updateCreateProposalEditArguments(session) { it.put("asset_id", asset.id) }
        }
    }

    private fun buildEditedCreateCall(session: CreateProposalEditSession): com.example.cardtally.ai.RecordToolProtocol.Call? {
        if (!isCreateProposalEditCurrent(session)) return null
        val type = session.arguments.optInt("type", -1)
        if (type !in 0..2 || (session.visionCandidate && type == 2)) return null
        return com.example.cardtally.ai.RecordToolProtocol.Call(
            id = session.originalPlan.call.id,
            name = "create_record",
            arguments = session.arguments.toString()
        )
    }

    private fun completeCreateProposalEdits(session: CreateProposalEditSession) {
        if (createProposalEditSession !== session) return
        if (!session.isStillValid()) {
            createProposalEditSession = null
            session.onInvalid()
            return
        }
        if (!isCreateProposalEditCurrent(session)) {
            clearCreateProposalEditSession()
            return
        }
        val call = buildEditedCreateCall(session)
        if (call == null || !session.onApply(call)) {
            if (session.root.isAttachedToWindow) {
                session.root.findViewById<TextView>(R.id.text_ai_record_edit_error).apply {
                    text = getString(R.string.ai_preview_edit_invalid)
                    visibility = View.VISIBLE
                }
            }
            return
        }
        createProposalEditSession = null
        setCreateProposalEditMode(session.root, editing = false)
    }

    private fun abandonCreateProposalEdits(session: CreateProposalEditSession) {
        if (createProposalEditSession !== session) return
        clearCreateProposalEditSession()
        session.onRestore()
        setCreateProposalEditMode(session.root, editing = false)
    }

    private fun clearCreateProposalEditSession() {
        val session = createProposalEditSession
        val dismissAssetPicker = pendingCreateEditAsset != null
        createProposalEditSession = null
        pendingCreateEditAsset = null
        proposalEditPickerDialog?.setOnDismissListener(null)
        proposalEditPickerDialog?.dismiss()
        proposalEditPickerDialog = null
        proposalEditDateDialog?.setOnDismissListener(null)
        proposalEditDateDialog?.dismiss()
        proposalEditDateDialog = null
        proposalEditValueDialog?.setOnDismissListener(null)
        proposalEditValueDialog?.dismiss()
        proposalEditValueDialog = null
        if (dismissAssetPicker && isAdded) {
            (childFragmentManager.findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG) as? DialogFragment)
                ?.dismissAllowingStateLoss()
        }
        if (session != null && session.root.isAttachedToWindow) {
            setCreateProposalEditMode(session.root, editing = false)
        }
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
            plan, operationId, cardId, messagePosition, sessionId, ledgerId, config, origin,
            sheet, sheetView
        )
        localClarificationDialog = confirmation
        sheet.setOnCancelListener {
            if (localClarificationDialog === confirmation) cancelLocalClarification("rejected")
        }
        sheet.setOnDismissListener {
            if (localClarificationDialog === confirmation) cancelLocalClarification("rejected")
        }
        bindLocalClarificationPreview(confirmation, engine)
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

    private fun bindLocalClarificationPreview(
        confirmation: LocalClarificationDialog,
        engine: AiRecordEngine
    ) {
        AiRecordPreviewRenderer.bind(
            confirmation.sheetView, confirmation.plan, confirmation.origin,
            confirmation.config.model, sendResultToModel = false
        )
        confirmation.sheetView.findViewById<View>(R.id.button_ai_record_edit).setOnClickListener {
            val card = chatMessages.getOrNull(confirmation.messagePosition)?.clarification
            if (card == null || card.id != confirmation.cardId ||
                confirmation.resolved || !isClarificationActive(card) ||
                engine.isExpired(confirmation.plan)
            ) {
                cancelLocalClarification("expired")
                return@setOnClickListener
            }
            openCreateProposalEditor(
                confirmation.sheetView,
                confirmation.plan,
                visionCandidate = card.isVisionCandidate,
                isStillValid = {
                    val current = chatMessages.getOrNull(confirmation.messagePosition)?.clarification
                    !confirmation.resolved &&
                        localClarificationDialog === confirmation &&
                        current?.id == confirmation.cardId &&
                        isClarificationActive(current) &&
                        !engine.isExpired(confirmation.plan)
                },
                onApply = { edited -> applyLocalEditedProposal(confirmation, engine, edited) },
                onInvalid = {
                    val current = chatMessages.getOrNull(confirmation.messagePosition)?.clarification
                    if (!confirmation.resolved && localClarificationDialog === confirmation) {
                        cancelLocalClarification(
                            if (current?.isExpiredAt(clarificationNow()) == true ||
                                engine.isExpired(confirmation.plan)
                            ) "expired" else "cancelled"
                        )
                    }
                },
                onRestore = { bindLocalClarificationPreview(confirmation, engine) }
            )
        }
        confirmation.sheetView.findViewById<View>(R.id.button_ai_record_cancel).setOnClickListener {
            confirmation.dialog.cancel()
        }
        confirmation.sheetView.findViewById<View>(R.id.button_ai_record_confirm).setOnClickListener {
            confirmLocalClarification(confirmation, engine)
        }
    }

    private fun applyLocalEditedProposal(
        confirmation: LocalClarificationDialog,
        engine: AiRecordEngine,
        editedCall: com.example.cardtally.ai.RecordToolProtocol.Call
    ): Boolean {
        val card = chatMessages.getOrNull(confirmation.messagePosition)?.clarification
        if (confirmation.resolved || localClarificationDialog !== confirmation ||
            card?.id != confirmation.cardId || !isClarificationActive(card) ||
            card.isExpiredAt(clarificationNow()) || engine.isExpired(confirmation.plan) ||
            editedCall.name != "create_record"
        ) {
            if (!confirmation.resolved && engine.isExpired(confirmation.plan)) {
                cancelLocalClarification("expired")
            }
            return false
        }
        val fresh = try {
            engine.prepare(editedCall.copy(id = confirmation.plan.call.id, name = "create_record"))
        } catch (_: Exception) {
            return false
        }
        if (fresh.preview?.action != AiToolCardType.RECORD_CREATE) return false
        val newOperationId = UUID.randomUUID().toString()
        if (!rebaseLocalCreateAudit(confirmation, newOperationId, fresh)) return false

        confirmation.plan = fresh
        confirmation.operationId = newOperationId
        val after = requireNotNull(fresh.preview?.after)
        updateClarificationCard(confirmation.cardId) { current ->
            current.copy(
                type = after.type,
                date = after.date,
                categoryId = after.categoryId,
                categoryPath = after.categoryPath,
                categoryHint = null,
                categoryIcon = after.categoryIcon,
                categorySuggested = false,
                categorySuggestionIds = emptyList(),
                categorySuggestionPaths = emptyList(),
                description = after.description,
                amount = after.amount,
                amountHint = null,
                assetId = after.assetId,
                assetName = after.assetName,
                assetResolved = after.type != 2 && after.assetId == null,
                destinationAssetId = after.destinationAssetId,
                destinationAssetName = after.destinationAssetName,
                fee = after.fee,
                paymentHint = null
            )
        }
        bindLocalClarificationPreview(confirmation, engine)
        return true
    }

    private fun rebaseLocalCreateAudit(
        confirmation: LocalClarificationDialog,
        newOperationId: String,
        plan: AiRecordEngine.Plan
    ): Boolean {
        val database = databaseHelper.writableDatabase
        val audit = AiRecordAuditStore(database)
        try {
            database.beginTransaction()
        } catch (_: Exception) {
            return false
        }
        return try {
            audit.propose(
                newOperationId, confirmation.sessionId, confirmation.ledgerId,
                confirmation.origin, confirmation.config.model,
                plan.call.name, plan.targetId, plan.fingerprint
            )
            check(audit.finish(confirmation.operationId, "rejected"))
            database.setTransactionSuccessful()
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { database.endTransaction() }
        }
    }

    private fun cancelLocalClarification(state: String) {
        val pending = localClarificationDialog ?: return
        if (pending.resolved) return
        pending.resolved = true
        if (createProposalEditSession?.root === pending.sheetView) {
            clearCreateProposalEditSession()
        }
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
        return isCurrentSessionWritable() &&
            requestIdentity.isCurrent(requestId, requestSessionId) &&
            com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) == pageLedgerId &&
            databaseHelper.getAiChatSessionById(requestSessionId)?.ledgerId == pageLedgerId
    }

    private fun isCurrentSessionWritable(): Boolean {
        if (!isAdded || currentSessionReadOnly || viewingArchivedLedger || currentSessionId == 0L) return false
        if (com.example.cardtally.util.LedgerSession.getCurrentId(requireContext()) != pageLedgerId) return false
        if (currentSessionId < 0L) {
            return isTransientSession && databaseHelper.getLedgers().any { it.id == pageLedgerId }
        }
        val session = databaseHelper.getAiChatSessionById(currentSessionId) ?: return false
        return session.ledgerId == pageLedgerId && !session.isArchived
    }

    /** Marks the active request finished / expected to no longer receive callbacks. */
    private fun completeCurrentRequest(requestId: Long, requestSessionId: Long) {
        visionDirectoriesByRequest.remove(requestId)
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
        val canWrite = !currentSessionReadOnly && !viewingArchivedLedger
        val idle = !sending
        val establishing = sending && !streaming
        val streamingActive = sending && streaming

        editMessage.isEnabled = configComplete && idle && canWrite
        buttonChooseImage.isEnabled = idle && canWrite
        buttonHistory.isEnabled = idle
        buttonNewSession.isEnabled = idle
        buttonDrawerNewSession.isEnabled = idle
        buttonArchivedSessions.isEnabled = idle
        sessionAdapter.interactionsEnabled = idle
        buttonHistory.alpha = if (idle) 1f else 0.4f
        buttonNewSession.alpha = if (idle) 1f else 0.4f
        buttonDrawerNewSession.alpha = if (idle) 1f else 0.4f
        buttonArchivedSessions.alpha = if (idle) 1f else 0.4f

        val sendEnabled = sending || (configComplete && idle && canWrite)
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
            !canWrite -> getString(R.string.agent_session_read_only_status)
            !configComplete -> getString(R.string.agent_status_configuration_required)
            streaming -> getString(R.string.agent_status_receiving)
            sending -> getString(R.string.agent_status_sending)
            else -> getString(
                if (AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext())) R.string.ai_record_ready else R.string.agent_status_ready
            )
        }
        if (isAdded && ::editMessage.isInitialized) updateArchiveProtection(visible = isResumed)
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

    private fun initializeChatState(
        restoredState: AgentScreenState,
        priorPageLedgerId: Long = 0L
    ) {
        showingArchivedSessions = restoredState.showingArchivedSessions
        val sessions = databaseHelper.getAiChatSessions()
            .filter { it.ledgerId == pageLedgerId && it.updatedAt > 0L }
        val savedSessionId = AiAssistantSettingsHelper.getActiveSessionId(requireContext())
        val pendingNewSession = entryNewSessionPending
        entryNewSessionPending = false
        val restoreTransient = !pendingNewSession &&
            restoredState.isTransientSession &&
            restoredState.activeSessionId < 0L &&
            restoredState.pageLedgerId == pageLedgerId &&
            !viewingArchivedLedger
        val retainViewTransient = !pendingNewSession &&
            restoredState.activeSessionId == 0L &&
            isTransientSession &&
            currentSessionId < 0L &&
            priorPageLedgerId == pageLedgerId &&
            !viewingArchivedLedger
        currentSessionId = if (pendingNewSession && !viewingArchivedLedger) {
            nextTransientSessionId()
        } else if (restoreTransient) {
            restoredState.activeSessionId
        } else if (retainViewTransient) {
            currentSessionId
        } else {
            val restoredSession = if (restoredState.activeSessionId > 0L) {
                databaseHelper.getAiChatSessionAcrossLedgers(restoredState.activeSessionId)
                    ?.takeIf { it.ledgerId == pageLedgerId && it.updatedAt > 0L }
            } else null
            restoredSession?.id
                ?: sessions.firstOrNull { it.id == savedSessionId }?.id
                ?: sessions.firstOrNull()?.id
                ?: if (viewingArchivedLedger) 0L else nextTransientSessionId()
        }
        isTransientSession = currentSessionId < 0L && !viewingArchivedLedger
        temporaryPrioritySessionId = currentSessionId.takeIf { it != 0L }
        val selectedSession = currentSessionId.takeIf { it > 0L }
            ?.let(databaseHelper::getAiChatSessionAcrossLedgers)
        currentSessionReadOnly = viewingArchivedLedger || selectedSession?.isArchived == true

        if (!currentSessionReadOnly && currentSessionId > 0L) {
            AiAssistantSettingsHelper.saveActiveSessionId(requireContext(), currentSessionId)
        }
        loadCurrentSessionMessages()
        refreshSessionList()
        updateArchiveProtection(visible = false)
        closeSessionDrawer(immediate = true)
    }

    private fun loadCurrentSessionMessages(
        preserveScroll: Pair<Int, Int>? = null,
        scrollToBottomImmediately: Boolean = false
    ) {
        chatMessages.clear()
        if (currentSessionId > 0L) {
            chatMessages.addAll(getSessionMessagesWithoutLegacyGreeting(currentSessionId))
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

    private fun getSessionMessagesWithoutLegacyGreeting(sessionId: Long): List<AiChatMessage> =
        com.example.cardtally.ai.AgentLegacyGreeting.withoutLeadingPlaceholder(
            databaseHelper.getAiChatMessages(sessionId)
        )

    private fun refreshSessionList() {
        textSessionsTitle.setText(
            if (showingArchivedSessions) R.string.agent_archived_sessions_title else R.string.agent_sessions_title
        )
        val archiveEntryLabel = if (showingArchivedSessions) {
            R.string.agent_archived_sessions_back
        } else {
            R.string.agent_archived_sessions_entry
        }
        view?.findViewById<TextView>(R.id.text_agent_archived_sessions_entry)
            ?.setText(archiveEntryLabel)
        buttonArchivedSessions.contentDescription = getString(archiveEntryLabel)
        val allLedgers = databaseHelper.getLedgersIncludingArchived()
        val activeLedgerIds = databaseHelper.getLedgers().mapTo(mutableSetOf()) { it.id }
        val ledgerById = allLedgers.associateBy { it.id }
        val sessions = databaseHelper.getAiChatSessionPreviews(archived = showingArchivedSessions)
        val hasTransientRow = isTransientSession && !showingArchivedSessions &&
            currentSessionId < 0L && !currentSessionReadOnly
        textSessionsEmpty.visibility =
            if (sessions.isEmpty() && !hasTransientRow) View.VISIBLE else View.GONE
        textSessionsEmpty.setText(
            if (showingArchivedSessions) R.string.agent_session_ux_no_archived
            else R.string.agent_session_ux_no_sessions
        )
        val items = sessions.map { preview ->
            val session = preview.session
            val ledger = session.ledgerId?.let(ledgerById::get)
            val ledgerName = when {
                session.ledgerId == null -> getString(R.string.agent_session_ledger_unassigned)
                ledger == null -> getString(R.string.agent_session_ledger_unavailable_short)
                ledger.id !in activeLedgerIds -> ledger.name + getString(R.string.agent_session_ledger_archived_suffix)
                else -> ledger.name
            }
            AgentSessionListItem(
                sessionId = session.id,
                title = if (session.ledgerId == null) getString(R.string.agent_session_unassigned, session.title) else session.title,
                preview = sessionPreview(preview.lastMessage),
                timestamp = if (session.updatedAt > 0L) {
                    formatSessionTimestamp(session.updatedAt)
                } else {
                    ""
                },
                isCurrent = !showingArchivedSessions && session.id == currentSessionId,
                ledgerName = ledgerName,
                ledgerArchived = session.ledgerId != null &&
                    ledgerById.containsKey(session.ledgerId) &&
                    session.ledgerId !in activeLedgerIds
            )
        }
        val orderedItems = items.toMutableList()
        if (hasTransientRow) {
            val currentLedger = ledgerById[pageLedgerId]
            orderedItems.add(
                0,
                AgentSessionListItem(
                    sessionId = currentSessionId,
                    title = AgentSessionTitleHelper.createDefaultTitle(),
                    preview = getString(R.string.agent_session_empty_state),
                    timestamp = "",
                    isCurrent = true,
                    ledgerName = currentLedger?.name
                        ?: getString(R.string.agent_session_ledger_unavailable_short)
                )
            )
        } else {
            temporaryPrioritySessionId?.let { priorityId ->
                val priorityIndex = orderedItems.indexOfFirst { it.sessionId == priorityId }
                if (priorityIndex > 0) {
                    orderedItems.add(0, orderedItems.removeAt(priorityIndex))
                }
            }
        }
        sessionAdapter.submitItems(orderedItems)
    }

    private fun sessionPreview(last: AiChatMessage?): String {
        if (last == null) return getString(R.string.agent_session_empty_state)
        val content = AiReplyPresentation.display(requireContext(), last).text
            .takeIf { it.isNotBlank() }
            ?: if (last.clarification != null) {
                getString(R.string.ai_clarification_caption)
            } else {
                receiptPreviewText(last).takeIf { it.isNotBlank() }
                    ?: if (last.role == AiChatRole.USER && last.localThumbnail != null) {
                        getString(R.string.agent_session_preview_image)
                    } else {
                        getString(R.string.agent_session_empty_state)
                    }
            }
        val safeContent = content.replace('\n', ' ').trim()
        return if (last.role == AiChatRole.USER) {
            getString(R.string.agent_session_preview_user, safeContent)
        } else {
            getString(R.string.agent_session_preview_ai, safeContent)
        }
    }

    private fun showSessionActionsForItem(item: AgentSessionListItem) {
        if (item.sessionId <= 0L) return
        if (item.ledgerArchived) {
            Toast.makeText(
                requireContext(),
                R.string.agent_session_read_only_archived_ledger,
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val session = databaseHelper.getAiChatSessionAcrossLedgers(item.sessionId) ?: run {
            refreshSessionList()
            return
        }
        val targetLedgerId = session.ledgerId
        if (targetLedgerId == null) {
            Toast.makeText(
                requireContext(),
                R.string.agent_session_assign_before_manage,
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        showSessionActions(item.sessionId, targetLedgerId)
    }

    private fun switchToSession(sessionId: Long) {
        if (isTransientSession && sessionId == currentSessionId) {
            closeSessionDrawer()
            return
        }
        if (sessionId <= 0L) return
        val session = databaseHelper.getAiChatSessionAcrossLedgers(sessionId) ?: run {
            refreshSessionList()
            return
        }
        if (session.ledgerId == null) {
            val ledgers = databaseHelper.getLedgers()
            legacySessionDialog?.dismiss()
            legacySessionDialog = null
            if (ledgers.isEmpty()) return
            legacySessionDialog = AppDialogs.singleChoice(
                requireContext(),
                getString(R.string.agent_session_assign_title),
                ledgers.map { it.name },
            ) { index ->
                if (databaseHelper.bindAiChatSession(sessionId, ledgers[index].id)) {
                    refreshSessionList()
                    switchToSession(sessionId)
                }
            }.also { it.show() }
            return
        }
        val allLedgers = databaseHelper.getLedgersIncludingArchived()
        val targetLedger = allLedgers.firstOrNull { it.id == session.ledgerId }
        if (targetLedger == null) {
            Toast.makeText(requireContext(), R.string.agent_session_ledger_unavailable, Toast.LENGTH_SHORT).show()
            refreshSessionList()
            return
        }
        val targetIsActive = databaseHelper.getLedgers().any { it.id == targetLedger.id }
        val targetIsArchived = !targetIsActive
        val backingLedgerId = if (targetIsArchived) {
            DatabaseHelper(requireContext()).use { it.getCurrentLedger()?.id ?: 0L }
        } else {
            0L
        }
        if (sessionId == currentSessionId && targetLedger.id == pageLedgerId) {
            closeSessionDrawer()
            return
        }

        // Stop and invalidate before the database scope changes: late streaming/tool
        // callbacks must remain bound to their captured session and ledger.
        forceStopStreamingIfNeeded()
        clearTransientSessionStateForRemoval()
        databaseHelper.close()
        if (targetIsActive) {
            com.example.cardtally.util.LedgerSession.setCurrentId(requireContext(), targetLedger.id)
        }
        pageLedgerId = targetLedger.id
        viewingArchivedLedger = targetIsArchived
        readOnlyBackingLedgerId = backingLedgerId
        databaseHelper = DatabaseHelper(requireContext(), pageLedgerId)
        currentSessionId = sessionId
        isTransientSession = false
        temporaryPrioritySessionId = null
        currentSessionReadOnly = targetIsArchived || session.isArchived
        if (!currentSessionReadOnly) {
            AiAssistantSettingsHelper.saveActiveSessionId(requireContext(), currentSessionId)
        }
        loadCurrentSessionMessages(scrollToBottomImmediately = true)
        refreshSessionList()
        updateHeaderTitle()
        refreshChatUi()
        updateArchiveProtection(visible = true)
        closeSessionDrawer()
        if (targetIsArchived) {
            Toast.makeText(requireContext(), R.string.agent_session_read_only_archived_ledger, Toast.LENGTH_SHORT).show()
        } else if (session.isArchived) {
            Toast.makeText(requireContext(), R.string.agent_session_archived_read_only, Toast.LENGTH_SHORT).show()
        }
    }

    private fun startNewSession() {
        if (!isAdded || isSending) return
        val context = requireContext()
        val activeLedger = DatabaseHelper(context).use { it.getCurrentLedger() } ?: run {
            Toast.makeText(context, R.string.agent_session_no_active_ledger, Toast.LENGTH_SHORT).show()
            return
        }
        forceStopStreamingIfNeeded()
        clearTransientSessionStateForRemoval()
        if (pageLedgerId != activeLedger.id || viewingArchivedLedger) {
            databaseHelper.close()
            pageLedgerId = activeLedger.id
            databaseHelper = DatabaseHelper(context, pageLedgerId)
        }
        viewingArchivedLedger = false
        currentSessionId = nextTransientSessionId()
        isTransientSession = true
        temporaryPrioritySessionId = currentSessionId
        currentSessionReadOnly = false
        showingArchivedSessions = false
        readOnlyBackingLedgerId = 0L
        loadCurrentSessionMessages(scrollToBottomImmediately = true)
        refreshSessionList()
        updateHeaderTitle()
        refreshChatUi()
        updateArchiveProtection(visible = isResumed)
        closeSessionDrawer()
    }

    private fun isActiveSessionLedger(targetLedgerId: Long): Boolean =
        DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
            scoped.getLedgers().any { it.id == targetLedgerId }
        }

    private fun showSessionActions(sessionId: Long, targetLedgerId: Long) {
        if (sessionId <= 0L || isSending || sessionMutationInProgress) return
        if (!isActiveSessionLedger(targetLedgerId)) {
            Toast.makeText(
                requireContext(),
                R.string.agent_session_read_only_archived_ledger,
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val session = DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
            scoped.getAiChatSessionById(sessionId)?.takeIf { it.ledgerId == targetLedgerId }
        }
        if (session == null) {
            refreshSessionList()
            return
        }
        sessionActionDialog?.dismiss()
        val dialog = BottomSheetDialog(requireContext())
        val content = CategorySheetUi.content(requireContext(), session.title) { dialog.dismiss() }
        content.body.addView(CategorySheetUi.button(
            requireContext(), getString(R.string.agent_session_action_rename)
        ) {
            dialog.dismiss()
            showRenameSessionDialog(sessionId, targetLedgerId)
        })
        if (session.isArchived) {
            content.body.addView(CategorySheetUi.button(
                requireContext(), getString(R.string.agent_session_action_unarchive)
            ) {
                dialog.dismiss()
                performUnarchiveSession(sessionId, targetLedgerId)
            })
        } else {
            content.body.addView(CategorySheetUi.button(
                requireContext(), getString(R.string.agent_session_action_archive)
            ) {
                dialog.dismiss()
                performArchiveSession(sessionId, targetLedgerId)
            })
        }
        content.body.addView(CategorySheetUi.button(
            requireContext(), getString(R.string.agent_session_action_delete), danger = true
        ) {
            dialog.dismiss()
            confirmDeleteSession(sessionId, targetLedgerId)
        })
        dialog.setContentView(content.root)
        dialog.setOnDismissListener { if (sessionActionDialog === dialog) sessionActionDialog = null }
        sessionActionDialog = dialog
        dialog.show()
        CategorySheetUi.configure(dialog, content.root)
    }

    private fun showRenameSessionDialog(sessionId: Long, targetLedgerId: Long) {
        val session = DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
            scoped.getAiChatSessionById(sessionId)?.takeIf { it.ledgerId == targetLedgerId }
        } ?: run {
            refreshSessionList()
            return
        }
        showSessionNameDialog(
            title = getString(R.string.agent_session_rename_title),
            positiveButtonText = getString(R.string.agent_session_rename_confirm),
            initialValue = session.title,
            onConfirm = { newTitle ->
                if (isAdded && isActiveSessionLedger(targetLedgerId)) {
                    val renamed = DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
                        scoped.getAiChatSessionById(sessionId)
                            ?.takeIf { it.ledgerId == targetLedgerId }
                            ?.let { scoped.updateAiChatSessionTitle(sessionId, newTitle) > 0 }
                            ?: false
                    }
                    if (renamed) {
                        refreshSessionList()
                    }
                    if (renamed && targetLedgerId == pageLedgerId && sessionId == currentSessionId) {
                        updateHeaderTitle()
                    }
                }
            }
        )
    }

    private fun showSessionNameDialog(
        title: String,
        positiveButtonText: String,
        initialValue: String,
        onConfirm: (String) -> Unit
    ) {
        val dialog = AppDialogs.textInput(
            context = requireContext(),
            title = title,
            label = getString(R.string.agent_session_name_hint),
            confirmLabel = positiveButtonText,
            initialValue = initialValue,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            cancelLabel = getString(R.string.dialog_cancel),
            validate = { value ->
                if (value.isBlank()) getString(R.string.agent_session_name_empty) else null
            },
            onConfirmed = { value -> onConfirm(value.trim()) }
        )
        sessionNameDialog?.dismiss()
        sessionNameDialog = dialog
        dialog.setOnDismissListener { if (sessionNameDialog === dialog) sessionNameDialog = null }
        dialog.show()
    }

    private fun performArchiveSession(sessionId: Long, targetLedgerId: Long) {
        if (sessionMutationInProgress || !isAdded) return
        if (!isActiveSessionLedger(targetLedgerId)) {
            refreshSessionList()
            return
        }
        val session = DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
            scoped.getAiChatSessionById(sessionId)?.takeIf { it.ledgerId == targetLedgerId }
        } ?: run {
            refreshSessionList()
            return
        }
        if (session.isArchived) return
        sessionMutationInProgress = true
        try {
            val wasCurrent = targetLedgerId == pageLedgerId && sessionId == currentSessionId
            if (wasCurrent) forceStopStreamingIfNeeded()
            val archived = DatabaseHelper(requireContext(), targetLedgerId).use {
                it.archiveAiChatSession(sessionId)
            }
            if (archived) {
                if (wasCurrent) {
                    clearTransientSessionStateForRemoval()
                    switchAwayFromRemovedCurrentSession()
                } else {
                    refreshSessionList()
                }
                showArchiveUndoSnackbar(sessionId, targetLedgerId)
            } else {
                refreshSessionList()
            }
        } finally {
            sessionMutationInProgress = false
        }
    }

    private fun performUnarchiveSession(
        sessionId: Long,
        targetLedgerId: Long,
        fromUndo: Boolean = false
    ) {
        if (sessionMutationInProgress || !isAdded) return
        if (!isActiveSessionLedger(targetLedgerId)) return
        val session = DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
            scoped.getAiChatSessionById(sessionId)?.takeIf { it.ledgerId == targetLedgerId }
        } ?: run {
            refreshSessionList()
            return
        }
        if (!session.isArchived) return
        val restored = DatabaseHelper(requireContext(), targetLedgerId).use {
            it.unarchiveAiChatSession(sessionId)
        }
        if (restored) {
            if (targetLedgerId == pageLedgerId && sessionId == currentSessionId) {
                currentSessionReadOnly = viewingArchivedLedger
                refreshChatUi()
            }
            refreshSessionList()
            Toast.makeText(
                requireContext(),
                if (fromUndo) R.string.agent_session_archive_undone else R.string.agent_session_unarchived,
                Toast.LENGTH_SHORT
            ).show()
        } else {
            refreshSessionList()
        }
    }

    private fun showArchiveUndoSnackbar(sessionId: Long, targetLedgerId: Long) {
        if (!isAdded || view == null) return
        sessionUndoSnackbar?.dismiss()
        var handled = false
        val snackbar = Snackbar.make(
            requireView(), R.string.agent_session_archived, Snackbar.LENGTH_LONG
        ).setAction(R.string.agent_session_archive_undo) {
            if (handled) return@setAction
            handled = true
            if (isAdded) performUnarchiveSession(sessionId, targetLedgerId, fromUndo = true)
        }
        sessionUndoSnackbar = snackbar
        snackbar.show()
    }

    private fun confirmDeleteSession(sessionId: Long, targetLedgerId: Long) {
        if (sessionMutationInProgress || !isAdded) return
        val session = DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
            scoped.getAiChatSessionById(sessionId)?.takeIf { it.ledgerId == targetLedgerId }
        } ?: run {
            refreshSessionList()
            return
        }
        sessionDeleteDialog?.dismiss()
        var handled = false
        lateinit var dialog: AlertDialog
        dialog = AppDialogs.confirm(
            requireContext(),
            getString(R.string.agent_session_delete_title),
            getString(R.string.agent_session_delete_message, session.title),
            getString(R.string.agent_session_delete_confirm),
            onConfirm = {
                if (!handled) {
                    handled = true
                    if (sessionDeleteDialog === dialog) sessionDeleteDialog = null
                    performDeleteSession(sessionId, targetLedgerId)
                }
            },
            cancelLabel = getString(R.string.dialog_cancel),
            dangerous = true
        )
        sessionDeleteDialog = dialog
        dialog.setOnDismissListener { if (sessionDeleteDialog === dialog) sessionDeleteDialog = null }
        dialog.show()
    }

    private fun performDeleteSession(sessionId: Long, targetLedgerId: Long) {
        if (sessionMutationInProgress || !isAdded) return
        if (!isActiveSessionLedger(targetLedgerId)) {
            refreshSessionList()
            return
        }
        sessionMutationInProgress = true
        try {
            val session = DatabaseHelper(requireContext(), targetLedgerId).use { scoped ->
                scoped.getAiChatSessionById(sessionId)?.takeIf { it.ledgerId == targetLedgerId }
            } ?: run {
                refreshSessionList()
                return
            }
            val wasCurrent = targetLedgerId == pageLedgerId && sessionId == currentSessionId
            if (wasCurrent) {
                forceStopStreamingIfNeeded()
                clearTransientSessionStateForRemoval()
            }
            val deleted = DatabaseHelper(requireContext(), targetLedgerId).use {
                it.deleteAiChatSession(sessionId)
            }
            val stillExists = DatabaseHelper(requireContext(), targetLedgerId).use {
                it.getAiChatSessionById(sessionId) != null
            }
            if (wasCurrent && (deleted || !stillExists)) {
                switchAwayFromRemovedCurrentSession()
            } else {
                refreshSessionList()
                showSessionOperationFailedIfNeeded(deleted)
            }
        } finally {
            sessionMutationInProgress = false
        }
    }

    private fun clearTransientSessionStateForRemoval() {
        invalidateVisionPickerTarget()
        invalidateCurrentRequest()
        requestLifecycle.cancelAndReset()
        recordAssistant?.cancel()
        recordAssistant = null
        dismissLocalContextDialogsForLifecycle()
        dismissChatThumbnailPreview()
        clearActiveClarification()
        clearSelectedVisionImage()
        clearCreateProposalEditSession()
        dismissSessionManagementDialogs()
        if (::editMessage.isInitialized) {
            editMessage.setText("")
            editMessage.error = null
        }
        composerDraft = null
        composerDraftSessionId = 0L
        composerDraftLedgerId = 0L
        if (::recordActionPanel.isInitialized) recordActionPanel.visibility = View.GONE
        persistedAssistantMessageId = 0L
        persistedAssistantSessionId = 0L
        persistedAssistantCreatedAt = 0L
        recordTurn = false
        recordTurnReceiptText = ""
        recordTurnCards = emptyList()
        recordTurnBody = ""
        hasActiveStream = false
        isSending = false
    }

    private fun switchAwayFromRemovedCurrentSession() {
        showingArchivedSessions = false
        val next = databaseHelper.getAiChatSessions()
            .firstOrNull { it.updatedAt > 0L }?.id
        temporaryPrioritySessionId = null
        isTransientSession = next == null && !viewingArchivedLedger
        val selectedId = next ?: if (isTransientSession) nextTransientSessionId() else 0L
        currentSessionId = selectedId
        currentSessionReadOnly = viewingArchivedLedger || selectedId == 0L
        if (currentSessionId > 0L && !currentSessionReadOnly) {
            AiAssistantSettingsHelper.saveActiveSessionId(requireContext(), currentSessionId)
        }
        loadCurrentSessionMessages(scrollToBottomImmediately = true)
        refreshSessionList()
        updateHeaderTitle()
        refreshChatUi()
        updateArchiveProtection(visible = isResumed)
        closeSessionDrawer()
    }

    private fun dismissSessionManagementDialogs() {
        sessionActionDialog?.dismiss()
        sessionActionDialog = null
        sessionNameDialog?.dismiss()
        sessionNameDialog = null
        sessionDeleteDialog?.dismiss()
        sessionDeleteDialog = null
        legacySessionDialog?.dismiss()
        legacySessionDialog = null
    }

    private fun showSessionOperationFailedIfNeeded(succeeded: Boolean) {
        if (!succeeded && isAdded && view != null) {
            Toast.makeText(requireContext(), R.string.agent_session_operation_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateArchiveProtection(visible: Boolean) {
        if (currentSessionId <= 0L) {
            AiChatArchiveGuard.clearAll()
            return
        }
        val draftText = if (::editMessage.isInitialized) editMessage.text.toString() else composerDraft.orEmpty()
        val draftSessionId = if (draftText.isNotBlank()) {
            if (::editMessage.isInitialized) currentSessionId
            else if (composerDraftSessionId > 0L) composerDraftSessionId else currentSessionId
        } else 0L
        AiChatArchiveGuard.setVisibleSession(
            if (visible && !currentSessionReadOnly && !viewingArchivedLedger) currentSessionId else 0L
        )
        AiChatArchiveGuard.setDraftSession(draftSessionId)
        AiChatArchiveGuard.setInFlightSession(if (isSending) currentSessionId else 0L)
    }

    private fun nextTransientSessionId(): Long = -transientSessionIdSequence.incrementAndGet()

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
        recordAssistant?.cancel()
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
            AiToolCardType.AGGREGATE -> getString(R.string.ai_aggregate_title)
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
            sessionScrollOffset = sessionScroll?.second ?: 0,
            pageLedgerId = pageLedgerId,
            showingArchivedSessions = showingArchivedSessions,
            readOnlyBackingLedgerId = readOnlyBackingLedgerId,
            isTransientSession = isTransientSession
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

    private fun handleLocalContextCommand(content: String, command: AiContextCommand) {
        when (command) {
            is AiContextCommand.Set -> showContextProposalDialog(content, command.proposal)
            AiContextCommand.MissingValues -> showContextMissingDialog(content)
        }
    }

    private fun restoreContextCommandDraft(content: String) {
        if (!isAdded || !::editMessage.isInitialized) return
        if (editMessage.text.isNullOrEmpty()) editMessage.setText(content)
    }

    private fun finishContextAudit(id: String?, state: String) {
        if (id.isNullOrEmpty() || !::databaseHelper.isInitialized) return
        runCatching { AiRecordAuditStore(databaseHelper.writableDatabase).finish(id, state) }
    }

    private fun dismissLocalContextDialogsForLifecycle() {
        contextMissingDialog?.let { dialog ->
            contextMissingDialog = null
            dialog.setOnDismissListener(null)
            if (dialog.isShowing) dialog.dismiss()
        }
        val dialog = contextProposalDialog ?: return
        contextProposalDialog = null
        if (!contextProposalResolved) {
            contextProposalResolved = true
            finishContextAudit(contextProposalAuditId, "cancelled")
        }
        contextProposalAuditId = null
        contextProposalDraft = null
        dialog.setOnDismissListener(null)
        if (dialog.isShowing) dialog.dismiss()
    }

    private fun showContextMissingDialog(content: String) {
        if (contextMissingDialog?.isShowing == true) return
        var openedSettings = false
        val dialog = AppDialogs.alertBuilder(requireContext())
            .setTitle(R.string.ai_context_command_missing_title)
            .setMessage(R.string.ai_context_command_missing_message)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.ai_context_command_open_settings) { _, _ ->
                openedSettings = true
                openAiContextSettings()
            }
            .create()
        contextMissingDialog = dialog
        dialog.setOnDismissListener {
            if (contextMissingDialog === dialog) contextMissingDialog = null
            if (!openedSettings) restoreContextCommandDraft(content)
        }
        dialog.show()
    }

    private fun showContextProposalDialog(content: String, proposal: com.example.cardtally.ai.AiContextProposal) {
        if (contextProposalDialog?.isShowing == true) return
        val context = requireContext()
        val current = AiAssistantSettingsHelper.getContextSettings(context)
        val config = AiAssistantSettingsHelper.getMiniMaxConfig(context).normalized()
        val origin = config.requestUrl.toHttpUrlOrNull()
            ?.let { "${it.scheme}://${it.host}:${it.port}" }.orEmpty()
        val operationId = UUID.randomUUID().toString()
        val fingerprint = JSONObject()
            .put("current_window", current.windowTokens)
            .put("current_trigger", current.triggerPercent)
            .put("proposed_window", proposal.windowTokens ?: JSONObject.NULL)
            .put("proposed_trigger", proposal.triggerPercent ?: JSONObject.NULL)
            .toString()
        try {
            AiRecordAuditStore(databaseHelper.writableDatabase).propose(
                operationId, currentSessionId.takeIf { it > 0L } ?: 0L,
                pageLedgerId, origin, config.model,
                "context_settings", null, fingerprint
            )
        } catch (_: Exception) {
            restoreContextCommandDraft(content)
            Toast.makeText(context, R.string.ai_context_command_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val view = layoutInflater.inflate(R.layout.dialog_ai_context_settings_proposal, null)
        val textWindow = view.findViewById<TextView>(R.id.text_ai_context_proposal_window)
        val textTrigger = view.findViewById<TextView>(R.id.text_ai_context_proposal_trigger)
        val editWindow = view.findViewById<EditText>(R.id.edit_ai_context_proposal_window)
        val editTrigger = view.findViewById<EditText>(R.id.edit_ai_context_proposal_trigger)
        textWindow.text = context.getString(R.string.ai_context_command_window_current, current.windowTokens)
        textTrigger.text = context.getString(R.string.ai_context_command_trigger_current, current.triggerPercent)
        editWindow.setText((proposal.windowTokens ?: current.windowTokens).toString())
        editTrigger.setText((proposal.triggerPercent ?: current.triggerPercent).toString())

        val dialog = AppDialogs.alertBuilder(context)
            .setTitle(R.string.ai_context_command_title)
            .setView(view)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setNeutralButton(R.string.ai_context_command_open_settings, null)
            .setPositiveButton(R.string.ai_context_command_confirm, null)
            .create()
        contextProposalDialog = dialog
        contextProposalResolved = false
        contextProposalAuditId = operationId
        contextProposalDraft = content
        contextProposalRestoreDraft = true
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val proposed = validateContextProposalInputs(
                    editWindow, editTrigger
                ) ?: return@setOnClickListener
                val auditId = contextProposalAuditId ?: return@setOnClickListener
                try {
                    val audit = AiRecordAuditStore(databaseHelper.writableDatabase)
                    check(audit.recordConfirmation(auditId))
                    check(AiAssistantSettingsHelper.saveContextSettings(requireContext(), proposed))
                    check(audit.finish(auditId, "success"))
                } catch (_: Exception) {
                    finishContextAudit(auditId, "failed")
                    contextProposalResolved = true
                    contextProposalAuditId = null
                    dialog.dismiss()
                    Toast.makeText(context, R.string.ai_context_command_unavailable, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                contextProposalResolved = true
                contextProposalAuditId = null
                dialog.dismiss()
                editMessage.error = null
                editMessage.setText("")
                Toast.makeText(context, R.string.ai_context_command_saved, Toast.LENGTH_SHORT).show()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                contextProposalRestoreDraft = false
                dialog.dismiss()
                openAiContextSettings()
            }
        }
        dialog.setOnDismissListener {
            if (contextProposalDialog === dialog) contextProposalDialog = null
            if (!contextProposalResolved) {
                contextProposalResolved = true
                finishContextAudit(contextProposalAuditId, "cancelled")
                if (contextProposalRestoreDraft) restoreContextCommandDraft(contextProposalDraft.orEmpty())
            }
            contextProposalAuditId = null
            contextProposalDraft = null
        }
        dialog.show()
    }

    private fun validateContextProposalInputs(
        editWindow: EditText,
        editTrigger: EditText
    ): AiContextSettings? {
        val window = editWindow.text.toString().trim().toIntOrNull()
        if (window == null) {
            editWindow.error = getString(
                R.string.ai_context_error_window,
                AiContextPolicy.MIN_WINDOW_TOKENS, AiContextPolicy.MAX_WINDOW_TOKENS
            )
            return null
        }
        val trigger = editTrigger.text.toString().trim().toIntOrNull()
        if (trigger == null) {
            editTrigger.error = getString(
                R.string.ai_context_error_trigger,
                AiContextPolicy.MIN_TRIGGER_PERCENT, AiContextPolicy.MAX_TRIGGER_PERCENT
            )
            return null
        }
        val proposed = AiContextSettings(window, trigger)
        when (AiContextPolicy.validate(proposed)) {
            AiContextSettingsError.WINDOW_RANGE -> {
                editWindow.error = getString(
                    R.string.ai_context_error_window,
                    AiContextPolicy.MIN_WINDOW_TOKENS, AiContextPolicy.MAX_WINDOW_TOKENS
                )
                return null
            }
            AiContextSettingsError.TRIGGER_RANGE -> {
                editTrigger.error = getString(
                    R.string.ai_context_error_trigger,
                    AiContextPolicy.MIN_TRIGGER_PERCENT, AiContextPolicy.MAX_TRIGGER_PERCENT
                )
                return null
            }
            null -> Unit
        }
        return proposed
    }

    private fun openAiContextSettings() {
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, AiContextSettingsFragment())
            .addToBackStack(null)
            .commit()
    }

    private fun openAiSettings() {
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, AiAssistantSettingsFragment())
            .addToBackStack(null)
            .commit()
    }

    companion object {
        private val transientSessionIdSequence =
            AtomicLong(System.currentTimeMillis().coerceAtLeast(1L) * 1_000L)
        private const val STATE_VISION_PICKER_PENDING = "agent_vision_picker_pending"
        private const val STATE_VISION_PICKER_SESSION_ID = "agent_vision_picker_session_id"
        private const val STATE_VISION_PICKER_LEDGER_ID = "agent_vision_picker_ledger_id"
        private const val STATE_VISION_PICKER_CAPTURED_GENERATION =
            "agent_vision_picker_captured_generation"
        private const val STATE_VISION_PICKER_TARGET_GENERATION =
            "agent_vision_picker_target_generation"
        private const val STATE_VISION_SELECTION_GENERATION = "agent_vision_selection_generation"
        private const val ARG_NEW_SESSION_ON_ENTRY = "new_session_on_entry_arg"

        fun newEntryInstance(): AgentFragment = AgentFragment().apply {
            arguments = Bundle().apply { putBoolean(ARG_NEW_SESSION_ON_ENTRY, true) }
        }

        // Injectable seam so a fake AiChatSender can drive stop/restart/late-callback
        // orchestration deterministically in tests. Production uses MiniMaxClient.
        @Volatile
        internal var senderFactory: () -> AiChatSender = { MiniMaxClient() }

        @Volatile
        internal var recordTransportFactory: () -> RecordToolTransport = { OkHttpRecordToolTransport() }

        internal fun createDefaultSender(): AiChatSender = senderFactory.invoke()
    }
}
