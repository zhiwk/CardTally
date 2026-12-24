package com.example.cardtally

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.view.inspector.WindowInspectorCompat
import com.example.cardtally.ai.OkHttpRecordToolTransport
import com.example.cardtally.ai.RecordToolCallHandle
import com.example.cardtally.ai.RecordToolClient
import com.example.cardtally.ai.RecordToolProtocol
import com.example.cardtally.ai.RecordToolTransport
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.Asset
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.model.Record
import com.example.cardtally.network.AiChatSender
import com.example.cardtally.network.AiThinkingEffort
import com.example.cardtally.network.MiniMaxChatResult
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import com.example.cardtally.network.MiniMaxRequestHandle
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiEntryStyle
import com.example.cardtally.util.BottomNavigationPreferences
import com.example.cardtally.util.StartupDestination
import com.example.cardtally.util.StartupDestinationPreferences
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Drives the real AgentFragment send lifecycle with a fake [AiChatSender] — the
 * only place the stop/restart/late-callback ordering and the synchronous-failure
 * race can be observed end to end.
 *
 * Safety: no network request is made, the API key is replaced before the test and
 * cleared afterwards; only isolated verification data and synthetic records are used.
 */
@RunWith(AndroidJUnit4::class)
class AgentSendLifecycleTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    /** Records how the sender was invoked and lets the test choose sync/async. */
    private class FakeSender(
        private val behaviour: (callback: (MiniMaxChatResult) -> Unit) -> Unit
    ) : AiChatSender {
        val handle = MiniMaxRequestHandle { }

        override fun sendChat(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            behaviour(callback)
            return handle
        }
    }

    /** Captures callbacks per send so tests can fire old and new requests independently. */
    private class CapturingSender : AiChatSender {
        private val callbacks = mutableListOf<(MiniMaxChatResult) -> Unit>()
        var cancelCount = 0
            private set

        override fun sendChat(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            callbacks.add(callback)
            return MiniMaxRequestHandle { cancelCount++ }
        }

        fun emit(result: MiniMaxChatResult) {
            callbacks.last().invoke(result)
        }

        fun emit(index: Int, result: MiniMaxChatResult) {
            callbacks[index].invoke(result)
        }
    }

    private class RecordingToolTransport : RecordToolTransport {
        data class Request(
            val allowWrites: Boolean,
            val config: MiniMaxConfig,
            val messages: JSONArray,
            val callback: (RecordToolClient.Result) -> Unit
        )

        val requests = mutableListOf<Request>()
        var cancelCount = 0
            private set

        override fun send(
            config: MiniMaxConfig,
            messages: JSONArray,
            allowWrites: Boolean,
            callback: (RecordToolClient.Result) -> Unit
        ): RecordToolCallHandle {
            requests.add(Request(allowWrites, config, JSONArray(messages.toString()), callback))
            return RecordToolCallHandle { cancelCount++ }
        }

        fun respond(index: Int, result: RecordToolClient.Result) {
            requests[index].callback(result)
        }
    }

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context.deleteDatabase("CardTally.db")
        AiAssistantSettingsHelper.saveActiveSessionId(context, 0L)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, false)
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "test-model",
            requestUrl = "https://service.example/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
    }

    @After
    fun tearDown() {
        AgentFragment.senderFactory = { com.example.cardtally.network.MiniMaxClient() }
        AgentFragment.recordTransportFactory = { OkHttpRecordToolTransport() }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, false)
        AiAssistantSettingsHelper.saveApiKey(context, "")
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, false)
        context.deleteDatabase("CardTally.db")
    }

    private fun withAgentScenario(
        sender: AiChatSender = CapturingSender(),
        check: (ActivityScenario<MainActivity>) -> Unit
    ) {
        AgentFragment.senderFactory = { sender }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, AgentFragment()).commitNow()
            }
            instrumentation.waitForIdleSync()
            waitForActivityWindowFocus(scenario)
            check(scenario)
        }
    }

    private fun waitForActivityWindowFocus(
        scenario: ActivityScenario<MainActivity>,
        timeoutMs: Long = 10_000L
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no activity state inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            var ready = false
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                lastState = "attached=${decor.isAttachedToWindow} focus=${decor.hasWindowFocus()} " +
                    "layoutRequested=${decor.isLayoutRequested}"
                ready = decor.isAttachedToWindow && decor.hasWindowFocus() && !decor.isLayoutRequested
            }
            if (ready) { return }
            Thread.sleep(25L)
        }
        throw AssertionError("Activity window did not become focused within ${timeoutMs}ms: $lastState")
    }

    private fun auditRows(): List<Pair<String, Boolean>> = DatabaseHelper(context).use { helper ->
        helper.readableDatabase.rawQuery(
            "SELECT state, confirmed_at FROM ai_record_audit ORDER BY created_at ASC", null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0) to !cursor.isNull(1))
            }
        }
    }

    private fun writeToolReply(categoryId: Long, date: String) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "",
            listOf(RecordToolProtocol.Call(
                "call-1",
                "create_record",
                JSONObject().put("date", date).put("type", 0).put("amount", "1.00")
                    .put("category_id", categoryId).toString()
            ))
        )
    )

    private fun deleteToolReply(recordId: Long) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "",
            listOf(RecordToolProtocol.Call(
                "call-delete",
                "delete_record",
                JSONObject().put("record_id", recordId).toString()
            ))
        )
    )

    private fun queryToolReply(date: String) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "",
            listOf(RecordToolProtocol.Call(
                "call-query",
                "query_records",
                JSONObject().put("start_date", "2020-01-01").put("end_date", date).toString()
            ))
        )
    )

    private fun databaseSetup(): Pair<Long, String> = DatabaseHelper(context).use { helper ->
        helper.getLeafCategoriesByType(0).first().id to helper.getCurrentDate()
    }

    private fun seedPriorFinancialHistory(): Long = DatabaseHelper(context).use { helper ->
        val id = helper.addAiChatSession("既有财务对话", createdAt = 1_000L, updatedAt = 2_000L)
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id, role = AiChatRole.USER,
            content = "之前问过午餐", createdAt = 1_000L
        ))
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id, role = AiChatRole.ASSISTANT,
            content = "之前答复：午餐 12 元", reasoning = "OLD_REASONING_MUST_NOT_SEND",
            createdAt = 2_000L, isLocalOnly = true
        ))
        id
    }

    private fun agentOf(scenario: ActivityScenario<MainActivity>): AgentFragment {
        var fragment: AgentFragment? = null
        scenario.onActivity { activity ->
            fragment = activity.supportFragmentManager
                .findFragmentById(R.id.fragment_container) as? AgentFragment
        }
        return requireNotNull(fragment) { "AgentFragment must be attached" }
    }

    private fun currentAgent(activity: MainActivity): AgentFragment =
        activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as AgentFragment

    /**
     * Runs [action] on the main thread, lets the main looper drain, then runs
     * [assertion]. [between] runs on the instrumentation thread in between, so it
     * can use runOnMainSync to deliver a fake callback.
     */
    private fun withAgent(
        sender: AiChatSender,
        action: (AgentFragment) -> Unit,
        between: (() -> Unit)? = null,
        assertion: (AgentFragment) -> Unit
    ) {
        AgentFragment.senderFactory = { sender }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, AgentFragment())
                    .commitNow()
            }
            instrumentation.waitForIdleSync()
            val agent = agentOf(scenario)
            scenario.onActivity { action(agent) }
            instrumentation.waitForIdleSync()
            between?.invoke()
            instrumentation.waitForIdleSync()
            scenario.onActivity { assertion(agent) }
        }
    }

    private fun assistantTexts(fragment: AgentFragment): List<String> =
        fragment.messageSnapshotForTest()
            .filter { it.first == AiChatRole.ASSISTANT }
            .map { it.second }

    private fun clarificationCardViews(fragment: AgentFragment): List<View> {
        val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
        return (0 until recycler.childCount)
            .map { recycler.getChildAt(it) }
            .filter { it.findViewById<View>(R.id.layout_ai_clarification_card) != null }
    }

    private fun clarificationCardView(fragment: AgentFragment): View? =
        clarificationCardViews(fragment).firstOrNull()

    private fun optionsToolReply() = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "",
            listOf(RecordToolProtocol.Call("call-options", "record_options", "{}"))
        )
    )

    private fun getRecordToolReply(recordId: Long) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "",
            listOf(RecordToolProtocol.Call(
                "call-read", "get_record", JSONObject().put("record_id", recordId).toString()
            ))
        )
    )

    private fun directCreateToolReply(
        date: String,
        categoryId: Long,
        assetId: Long? = null,
        amount: String = "6.00",
        description: String = "买药"
    ) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "",
            listOf(RecordToolProtocol.Call(
                "call-create",
                "create_record",
                JSONObject()
                    .put("date", date)
                    .put("type", 0)
                    .put("amount", amount)
                    .put("category_id", categoryId)
                    .apply { assetId?.let { put("asset_id", it) } }
                    .put("description", description)
                    .toString()
            ))
        )
    )

    private fun structuredClarificationReply(
        date: String,
        categoryId: Long,
        guessedAssetId: Long? = null,
        includePaymentHint: Boolean = false,
        approximateFlag: Boolean = false,
        fee: String? = null,
        noAsset: Boolean = false
    ) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "```cardtally-clarification\n" +
                JSONObject()
                    .put("version", 1)
                    .put("action", "create_record")
                    .put("type", 0)
                    .put("date", date)
                    .put("category_id", categoryId)
                    .put("description", "买药")
                    .put("amount", "6.00")
                    .put("amount_approximate", approximateFlag)
                    .apply {
                        guessedAssetId?.let { put("asset_id", it) }
                        if (includePaymentHint) put("payment_hint", "支付宝")
                        fee?.let { put("fee", it) }
                        if (noAsset) put("no_asset", true)
                    }
                    .put("question", "请确认")
                    .toString() +
                "\n```",
            emptyList()
        )
    )

    private data class ConfirmWindow(val root: View, val button: View)

    /** Main-thread-only snapshot of all currently attached window decor views. */
    private fun activeWindowRoots(): List<View> {
        return try {
            WindowInspectorCompat.getGlobalWindowViews()
        } catch (error: Exception) {
            throw AssertionError("Unable to inspect active windows", error)
        }
    }

    /**
     * Finds the real confirmation positive button in the current window hierarchy. The
     * default Espresso root matcher can pick the activity root while the dialog window
     * has not acquired focus yet on Android 17; this helper inspects actual attached
     * windows and waits for the dialog itself to be focused before any click.
     */
    private fun confirmWindowsOnMainThread(): List<ConfirmWindow> {
        val matches = mutableListOf<ConfirmWindow>()
        for (root in activeWindowRoots()) {
            fun visit(view: View) {
                if (view.id == R.id.button_ai_record_confirm && view is TextView &&
                    view.isShown && view.visibility == View.VISIBLE &&
                    view.width > 0 && view.height > 0) {
                    matches.add(ConfirmWindow(root, view))
                }
                if (view is ViewGroup) {
                    for (index in 0 until view.childCount) {
                        visit(view.getChildAt(index))
                    }
                }
            }
            visit(root)
        }
        return matches
    }

    private fun confirmWindowState(matches: List<ConfirmWindow>, roots: List<View>): String {
        val base = "windows=${roots.size} confirmButtons=${matches.size}"
        if (matches.size != 1) { return base }
        val decor = matches[0].root
        val button = matches[0].button
        return "$base focus=${decor.hasWindowFocus()} attached=${decor.isAttachedToWindow} " +
            "layoutRequested=${decor.isLayoutRequested} buttonShown=${button.isShown} " +
            "buttonEnabled=${button.isEnabled} buttonLaidOut=${button.isLaidOut} " +
            "buttonSize=${button.width}x${button.height}"
    }

    private fun waitForFocusedConfirmWindow(timeoutMs: Long = 10_000L): ConfirmWindow {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no window inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            instrumentation.waitForIdleSync()
            var ready: ConfirmWindow? = null
            var state = ""
            instrumentation.runOnMainSync {
                val roots = activeWindowRoots()
                val matches = confirmWindowsOnMainThread()
                state = confirmWindowState(matches, roots)
                if (matches.size == 1) {
                    val candidate = matches[0]
                    if (candidate.root.hasWindowFocus() &&
                        candidate.root.isAttachedToWindow &&
                        !candidate.root.isLayoutRequested &&
                        candidate.button.isShown &&
                        candidate.button.isEnabled &&
                        candidate.button.isLaidOut &&
                        candidate.button.width > 0 &&
                        candidate.button.height > 0) {
                        ready = candidate
                    }
                }
            }
            if (ready != null) { return ready!! }
            lastState = state
            Thread.sleep(25L)
        }
        throw AssertionError(
            "Confirmation dialog did not become focused and ready within ${timeoutMs}ms: $lastState"
        )
    }

    private fun clickConfirmAndWaitClosed(window: ConfirmWindow, timeoutMs: Long = 10_000L) {
        var clicked = false
        instrumentation.runOnMainSync {
            val roots = activeWindowRoots()
            val matches = confirmWindowsOnMainThread()
            assertEquals(
                "exactly one confirmation dialog must exist before clicking: " +
                    confirmWindowState(matches, roots),
                1, matches.size
            )
            assertTrue("confirm dialog must still own window focus", window.root.hasWindowFocus())
            assertTrue("confirm button must be attached and enabled",
                window.root.isAttachedToWindow && window.button.isShown && window.button.isEnabled)
            clicked = window.button.performClick()
        }
        assertTrue("confirmation positive button must handle the click", clicked)
        waitForConfirmationClosed(window, timeoutMs)
    }

    private fun waitForConfirmationClosed(previous: ConfirmWindow?, timeoutMs: Long = 10_000L) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no window inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            instrumentation.waitForIdleSync()
            var remaining = -1
            var previousAttached = true
            var state = ""
            instrumentation.runOnMainSync {
                val roots = activeWindowRoots()
                val matches = confirmWindowsOnMainThread()
                remaining = matches.size
                previousAttached = previous?.root?.isAttachedToWindow == true
                state = "windows=${roots.size} confirmButtons=${remaining} " +
                    "previousAttached=$previousAttached previousFocus=${previous?.root?.hasWindowFocus()}"
            }
            if (remaining == 0 && !previousAttached) { return }
            lastState = state
            Thread.sleep(25L)
        }
        throw AssertionError(
            "Confirmation dialog did not close within ${timeoutMs}ms after positive action: $lastState"
        )
    }

    private fun assertNoConfirmationDialogShown() {
        instrumentation.waitForIdleSync()
        var count = -1
        var state = ""
        instrumentation.runOnMainSync {
            val roots = activeWindowRoots()
            val matches = confirmWindowsOnMainThread()
            count = matches.size
            state = confirmWindowState(matches, roots)
        }
        assertEquals("confirmation dialog must not exist: $state", 0, count)
    }

    @Test
    fun firstEntryFromLedger_anchorsLatestMessageBeforeFirstLayout_andRestoresUserScroll() {
        val messageCount = 48
        val sessionId = DatabaseHelper(context).use { helper ->
            val id = helper.addAiChatSession(
                title = "长历史会话",
                createdAt = 1_000L,
                updatedAt = 2_000L
            )
            repeat(messageCount) { index ->
                helper.addAiChatMessage(
                    AiChatMessage(
                        sessionId = id,
                        role = if (index % 2 == 0) AiChatRole.USER else AiChatRole.ASSISTANT,
                        content = "历史消息 ${index + 1}：" + "核算内容".repeat(12),
                        createdAt = 1_000L + index
                    )
                )
            }
            id
        }
        AiAssistantSettingsHelper.saveActiveSessionId(context, sessionId)
        StartupDestinationPreferences.save(context, StartupDestination.LEDGER)
        BottomNavigationPreferences.saveAiEntryStyle(context, AiEntryStyle.IN_MENU)
        AgentFragment.senderFactory = { CapturingSender() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            val firstVisibleOnFirstLayout = AtomicInteger(-1)
            val lastVisibleOnFirstLayout = AtomicInteger(-1)
            val firstLayoutCaptured = AtomicBoolean(false)
            scenario.onActivity { activity ->
                activity.supportFragmentManager.registerFragmentLifecycleCallbacks(
                    object : FragmentManager.FragmentLifecycleCallbacks() {
                        override fun onFragmentViewCreated(
                            fm: FragmentManager,
                            f: Fragment,
                            v: View,
                            savedInstanceState: Bundle?
                        ) {
                            if (f !is AgentFragment) return
                            val recycler = v.findViewById<RecyclerView>(R.id.recycler_agent_messages)
                            recycler.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                                if (recycler.height > 0 && recycler.adapter?.itemCount == messageCount &&
                                    firstLayoutCaptured.compareAndSet(false, true)) {
                                    val manager = recycler.layoutManager as LinearLayoutManager
                                    firstVisibleOnFirstLayout.set(manager.findFirstVisibleItemPosition())
                                    lastVisibleOnFirstLayout.set(manager.findLastVisibleItemPosition())
                                }
                            }
                        }
                    },
                    false
                )
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                requireNotNull(nav.findViewById<View>(R.id.nav_agent)).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val recycler = requireNotNull(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                ).findViewById<RecyclerView>(R.id.recycler_agent_messages)
                assertEquals(messageCount, recycler.adapter?.itemCount)
                assertTrue("first layout must not start at message zero",
                    firstVisibleOnFirstLayout.get() > 0)
                assertEquals("first layout must already show the latest message",
                    messageCount - 1, lastVisibleOnFirstLayout.get())
                (recycler.layoutManager as LinearLayoutManager)
                    .scrollToPositionWithOffset(10, 0)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val recycler = requireNotNull(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                ).findViewById<RecyclerView>(R.id.recycler_agent_messages)
                assertEquals(10, (recycler.layoutManager as LinearLayoutManager)
                    .findFirstVisibleItemPosition())
            }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val recycler = requireNotNull(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.view
                ).findViewById<RecyclerView>(R.id.recycler_agent_messages)
                assertEquals("saved user scroll must survive recreation without jumping to an end",
                    10, (recycler.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition())
            }
        }
    }

    @Test
    fun missingConfiguration_showsRecoveryAndNeverInvokesSender() {
        AiAssistantSettingsHelper.saveApiKey(context, "")
        var sendCount = 0
        val sender = FakeSender { sendCount += 1 }

        withAgent(
            sender = sender,
            action = { fragment ->
                val view = requireNotNull(fragment.view)
                assertEquals(
                    "missing configuration must expose the local recovery card",
                    android.view.View.VISIBLE,
                    view.findViewById<android.view.View>(R.id.layout_agent_config_missing).visibility
                )
                assertFalse(
                    "composer must be disabled until configuration is complete",
                    view.findViewById<android.widget.EditText>(R.id.edit_agent_message).isEnabled
                )
                assertTrue(
                    "the settings recovery action must remain reachable",
                    view.findViewById<android.view.View>(R.id.button_open_ai_settings).isClickable
                )
                fragment.setComposerTextForTest("must not leave device")
                fragment.sendCurrentMessage()
            },
            assertion = { fragment ->
                assertEquals("sender must not be invoked without configuration", 0, sendCount)
                assertFalse("missing configuration is an idle state", fragment.isSending)
            }
        )
    }

    @Test
    fun synchronousFailure_leavesComposerUsableAndLifecycleIdle() {
        // Reported before sendChat returns its handle: the ordering that previously
        // stranded the in-flight lifecycle as loading forever.
        val sender = FakeSender { callback ->
            callback(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_URL, "not-a-url"))
        }

        withAgent(
            sender = sender,
            action = { fragment ->
                fragment.setComposerTextForTest("synthetic probe")
                fragment.sendCurrentMessage()
            },
            assertion = { fragment ->
                assertFalse("stuck busy state after a synchronous failure", fragment.isSending)
                assertTrue("failure must be rendered", assistantTexts(fragment).any { it.isNotBlank() })
            }
        )
    }

    @Test
    fun asynchronousFailure_clearsBusyStateAfterCallbackArrives() {
        val sender = CapturingSender()

        withAgent(
            sender = sender,
            action = { fragment ->
                fragment.setComposerTextForTest("synthetic probe")
                fragment.sendCurrentMessage()
                // While the request is genuinely establishing, the page is busy.
                assertTrue("request must be in flight before the callback", fragment.isSending)
            },
            between = {
                instrumentation.runOnMainSync {
                    sender.emit(MiniMaxChatResult.Failure(MiniMaxErrorType.NETWORK, "offline"))
                }
            },
            assertion = { fragment ->
                assertFalse("busy state must clear once the failure is reported", fragment.isSending)
            }
        )
    }

    @Test
    fun streamingChunkThenDone_rendersFinalTextAndReleasesComposer() {
        val sender = CapturingSender()

        withAgent(
            sender = sender,
            action = { fragment ->
                fragment.setComposerTextForTest("synthetic probe")
                fragment.sendCurrentMessage()
                assertTrue("streaming request must be busy", fragment.isSending)
            },
            between = {
                instrumentation.runOnMainSync {
                    sender.emit(MiniMaxChatResult.StreamingChunk("partial"))
                    sender.emit(MiniMaxChatResult.StreamingDone("final answer"))
                }
            },
            assertion = { fragment ->
                assertFalse("stream finished, composer must be usable", fragment.isSending)
                assertTrue(
                    "final text must be rendered",
                    assistantTexts(fragment).contains("final answer")
                )
            }
        )
    }

    @Test
    fun stoppedRequest_ignoresLateCallbacks() {
        val sender = CapturingSender()

        withAgent(
            sender = sender,
            action = { fragment ->
                fragment.setComposerTextForTest("synthetic probe")
                fragment.sendCurrentMessage()
                fragment.forceStopForTest()
                assertFalse("stop must release the busy state", fragment.isSending)
            },
            between = {
                // A late terminal for the stopped request must not resurrect it.
                instrumentation.runOnMainSync {
                    sender.emit(MiniMaxChatResult.StreamingDone("stale answer"))
                }
            },
            assertion = { fragment ->
                assertFalse("late callback must not mark the page busy", fragment.isSending)
                assertFalse(
                    "stopped request text must not be finalised",
                    assistantTexts(fragment).contains("stale answer")
                )
            }
        )
    }

    @Test
    fun waitingPeriodStopButton_cancelsBeforeFirstChunkAndKeepsResendClean() {
        val sender = CapturingSender()
        withAgentScenario(sender) { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("first synthetic probe")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val view = requireNotNull(agent.view)
                assertTrue(agent.isSending)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.image_agent_stop).visibility)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.progress_agent_sending).visibility)
                assertEquals(
                    context.getString(R.string.agent_stop_waiting_content_description),
                    view.findViewById<View>(R.id.button_agent_send).contentDescription.toString()
                )
                view.findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse("stop in waiting period must release the request", agent.isSending)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.image_agent_send).visibility)
                assertEquals(View.GONE, view.findViewById<View>(R.id.image_agent_stop).visibility)
                assertEquals(
                    context.getString(R.string.agent_send_content_description),
                    view.findViewById<View>(R.id.button_agent_send).contentDescription.toString()
                )
                val texts = assistantTexts(agent)
                assertFalse("no blank placeholder may remain", texts.any { it.isBlank() })
                assertFalse(
                    "no cancelled error message is stored before content",
                    texts.any { it.contains(context.getString(R.string.agent_error_cancelled)) }
                )
            }
            instrumentation.waitForIdleSync()
            assertEquals("transport cancellation must be invoked", 1, sender.cancelCount)
            DatabaseHelper(context).use { helper ->
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val messages = helper.getAiChatMessages(sessionId)
                assertEquals(AiChatRole.USER, messages.last().role)
                assertTrue(messages.filter { it.role == AiChatRole.ASSISTANT }
                    .all { !it.isError && it.content.isNotBlank() })
            }

            // Late callback from the cancelled request must not pollute a new send.
            instrumentation.runOnMainSync {
                sender.emit(0, MiniMaxChatResult.StreamingDone("stale answer"))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertFalse(assistantTexts(agent).contains("stale answer"))
                agent.setComposerTextForTest("second synthetic probe")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue("resend must be in flight", currentAgent(activity).isSending)
            }
            instrumentation.runOnMainSync {
                sender.emit(0, MiniMaxChatResult.StreamingDone("stale after resend"))
                sender.emit(1, MiniMaxChatResult.StreamingChunk("fresh partial"))
                sender.emit(1, MiniMaxChatResult.StreamingDone("fresh answer"))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                val texts = assistantTexts(agent)
                assertTrue(texts.contains("fresh answer"))
                assertFalse(texts.contains("stale answer"))
                assertFalse(texts.contains("stale after resend"))
            }
        }
    }

    @Test
    fun stoppedAfterPartialChunk_keepsPartialContentAndCancelledNotice() {
        val sender = CapturingSender()
        withAgentScenario(sender) { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("partial synthetic probe")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                sender.emit(MiniMaxChatResult.StreamingChunk("partial answer"))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val view = requireNotNull(agent.view)
                assertEquals(
                    context.getString(R.string.agent_stop_content_description),
                    view.findViewById<View>(R.id.button_agent_send).contentDescription.toString()
                )
                view.findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse(agent.isSending)
                val last = assistantTexts(agent).last()
                assertTrue(last.contains("partial answer"))
                assertTrue(last.contains(context.getString(R.string.agent_error_cancelled)))
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                sender.emit(0, MiniMaxChatResult.StreamingDone("late final answer"))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                val last = assistantTexts(agent).last()
                assertTrue(last.contains("partial answer"))
                assertFalse(last.contains("late final answer"))
            }
            DatabaseHelper(context).use { helper ->
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val last = helper.getAiChatMessages(sessionId).last()
                assertEquals(AiChatRole.ASSISTANT, last.role)
                assertTrue(last.isError)
                assertTrue(last.content.contains("partial answer"))
                assertTrue(last.content.contains(context.getString(R.string.agent_error_cancelled)))
            }
        }
    }

    @Test
    fun recordWaitingBeforeFirstResponse_stopButtonCancelsWithoutWriteOrPlaceholder() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val view = requireNotNull(agent.view)
                assertTrue("first tool response wait must be in flight", agent.isSending)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.image_agent_stop).visibility)
                assertEquals(
                    context.getString(R.string.agent_stop_waiting_content_description),
                    view.findViewById<View>(R.id.button_agent_send).contentDescription.toString()
                )
                view.findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse("stop before first tool response must cancel", agent.isSending)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.image_agent_send).visibility)
                assertEquals(View.GONE, view.findViewById<View>(R.id.image_agent_stop).visibility)
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            assertTrue(transport.cancelCount >= 1)
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertEquals(View.GONE, agent.requireView().findViewById<View>(R.id.layout_ai_record_action).visibility)
                assertFalse(assistantTexts(agent).any { it.isBlank() })
                assertTrue(assistantTexts(agent).none { it.contains(context.getString(R.string.ai_record_done)) })
            }
            // A late first-tool response after stop must be ignored completely.
            instrumentation.runOnMainSync {
                transport.respond(0, writeToolReply(categoryId, today))
            }
            instrumentation.waitForIdleSync()
            assertNoConfirmationDialogShown()
            scenario.onActivity { activity ->
                assertFalse(currentAgent(activity).isSending)
                assertEquals(View.GONE, currentAgent(activity).requireView()
                    .findViewById<View>(R.id.layout_ai_record_action).visibility)
            }
            DatabaseHelper(context).use { helper ->
                assertTrue(helper.getAllRecords().isEmpty())
            }
            assertTrue(auditRows().isEmpty())
        }
    }

    @Test
    fun recordPreviewStop_cancelsWithoutWriteOrFakeSuccess() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val view = requireNotNull(agent.view)
                assertTrue("record tool wait must be in flight", agent.isSending)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.image_agent_stop).visibility)
                assertEquals(
                    context.getString(R.string.agent_stop_waiting_content_description),
                    view.findViewById<View>(R.id.button_agent_send).contentDescription.toString()
                )
            }
            assertEquals(1, transport.requests.size)
            assertTrue(transport.requests[0].allowWrites)
            instrumentation.runOnMainSync {
                transport.respond(0, writeToolReply(categoryId, today))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val view = requireNotNull(agent.view)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.layout_ai_record_action).visibility)
                assertEquals(
                    context.getString(R.string.ai_record_waiting),
                    view.findViewById<android.widget.TextView>(R.id.text_agent_status).text.toString()
                )
            }
            val confirmation = waitForFocusedConfirmWindow()
            scenario.onActivity { activity ->
                currentAgent(activity).forceStopForTest()
            }
            instrumentation.waitForIdleSync()
            waitForConfirmationClosed(confirmation)
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertEquals(View.GONE, agent.requireView().findViewById<View>(R.id.layout_ai_record_action).visibility)
                assertTrue(assistantTexts(agent).none { it.contains(context.getString(R.string.ai_record_done)) })
            }
            DatabaseHelper(context).use { helper ->
                assertTrue("no financial record may be written", helper.getAllRecords().isEmpty())
            }
            assertEquals(listOf("cancelled" to false), auditRows())
        }
    }

    @Test
    fun recordQueryReceiptStop_keepsReceiptAndFollowupNoticeWithoutWrites() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查一下账单")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(0, queryToolReply(today))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val view = requireNotNull(agent.view)
                assertTrue(agent.isSending)
                assertEquals(2, transport.requests.size)
                val liveCards = agent.toolCardSnapshotForTest().last()
                val liveQuery = liveCards.single { it.type == AiToolCardType.QUERY }
                assertEquals(AiToolStatus.EMPTY, liveQuery.status)
                assertEquals(0, liveQuery.query?.returnedCount)
                assertEquals(true, liveQuery.query?.explicitDetails)
                view.findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse(agent.isSending)
                val last = assistantTexts(agent).last()
                assertFalse(last.contains(context.getString(R.string.ai_record_done, context.getString(R.string.ai_record_query))))
                assertFalse("stop notice must be rendered as a native status, not model text",
                    last.contains(context.getString(R.string.ai_record_followup_failed)))
                assertEquals(AiLocalNotice.FOLLOWUP_FAILED, agent.localNoticeSnapshotForTest().last())
                val stoppedCards = agent.toolCardSnapshotForTest().last()
                assertTrue(stoppedCards.any { it.type == AiToolCardType.QUERY })
                assertTrue(stoppedCards.any { it.type == AiToolCardType.STATUS && it.status == AiToolStatus.CANCELLED })
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                assertTrue("read-only query must not create records", helper.getAllRecords().isEmpty())
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val cardMessages = helper.getAiChatMessages(sessionId).filter { it.toolCards.isNotEmpty() }
                assertEquals(1, cardMessages.size)
                assertTrue(cardMessages.single().toolCards.any { it.type == AiToolCardType.QUERY })
            }
            assertEquals(listOf("success" to false), auditRows())
            assertTrue(transport.cancelCount >= 1)
        }
    }

    @Test
    fun recordConfirm_executesOnceRefreshesStatusAndStopAfterWriteKeepsReceipt() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(0, writeToolReply(categoryId, today))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val view = requireNotNull(agent.view)
                assertTrue("follow-up request must still be active", agent.isSending)
                assertEquals(2, transport.requests.size)
                assertFalse("follow-up model request must be read-only", transport.requests[1].allowWrites)
                assertEquals(View.GONE, view.findViewById<View>(R.id.layout_ai_record_action).visibility)
                val status = view.findViewById<android.widget.TextView>(R.id.text_agent_status).text.toString()
                assertFalse(
                    "confirmed write must not still show awaiting-confirmation status",
                    status == context.getString(R.string.ai_record_waiting)
                )
                assertEquals(context.getString(R.string.agent_status_receiving), status)
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.image_agent_stop).visibility)
                view.findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse("stop after write must release the request", agent.isSending)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val texts = assistantTexts(agent)
                assertFalse(
                    "old text receipt must be replaced by the structured card",
                    texts.any { it.contains(context.getString(R.string.ai_record_done, context.getString(R.string.ai_record_create))) }
                )
                assertFalse(
                    "follow-up stop notice must be native presentation, not injected into model text",
                    texts.any { it.contains(context.getString(R.string.ai_record_followup_failed)) }
                )
                assertEquals(
                    "stopping follow-up must preserve the native follow-up notice",
                    AiLocalNotice.FOLLOWUP_FAILED, agent.localNoticeSnapshotForTest().last()
                )
                val cards = agent.toolCardSnapshotForTest().last()
                val createCard = cards.single { it.type == AiToolCardType.RECORD_CREATE }
                assertEquals(AiToolStatus.SUCCESS, createCard.status)
                assertEquals("1.00", createCard.after?.amount)
                assertTrue(cards.any { it.type == AiToolCardType.STATUS && it.status == AiToolStatus.CANCELLED })
                assertEquals(View.GONE, agent.requireView().findViewById<View>(R.id.layout_ai_record_action).visibility)
            }
            DatabaseHelper(context).use { helper ->
                assertEquals("native confirmation must write exactly once", 1, helper.getAllRecords().size)
                assertEquals(1.0, helper.getAllRecords().single().amount, 0.0)
            }
            assertEquals(listOf("success" to true), auditRows())
            assertEquals("stop after write must cancel only the follow-up request", 2, transport.requests.size)
            assertTrue(transport.cancelCount >= 1)
        }
    }

    @Test
    fun recordWriteReceipt_isPersistedBeforeFollowupAndSurvivesRecreationWithoutDuplicate() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(0, writeToolReply(categoryId, today))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()

            val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
            DatabaseHelper(context).use { helper ->
                val cardMessages = helper.getAiChatMessages(sessionId).filter { it.toolCards.isNotEmpty() }
                assertEquals("write receipt must persist before follow-up completes", 1, cardMessages.size)
                assertEquals("", cardMessages.single().visibleContent)
                val createCard = cardMessages.single().toolCards.single { it.type == AiToolCardType.RECORD_CREATE }
                assertEquals("1.00", createCard.after?.amount)
                assertEquals(1, helper.getAllRecords().size)
            }

            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val restored = currentAgent(activity)
                assertFalse(restored.isSending)
                val createCard = restored.toolCardSnapshotForTest().last()
                    .single { it.type == AiToolCardType.RECORD_CREATE }
                assertEquals("1.00", createCard.after?.amount)
                assertEquals(AiLocalNotice.FOLLOWUP_FAILED, restored.localNoticeSnapshotForTest().last())
                assertFalse(assistantTexts(restored).any {
                    it.contains(context.getString(R.string.ai_record_followup_failed))
                })
            }
            DatabaseHelper(context).use { helper ->
                val cardMessages = helper.getAiChatMessages(sessionId).filter { it.toolCards.isNotEmpty() }
                assertEquals("re-entering history must not duplicate the receipt", 1, cardMessages.size)
                assertEquals(1, helper.getAllRecords().size)
            }
        }
    }

    @Test
    fun recordWriteVerboseFollowup_foldsTableTotalsOldTaskAndKeepsReminderVisible() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        val verboseReply = "已记好这笔支出。\n\n" +
            "提醒：上次记录的预算余额请再核对。\n\n" +
            "当天其他流水：\n" +
            "| 日期 | 分类 | 金额 |\n" +
            "| --- | --- | --- |\n" +
            "| $today | 餐饮 | -¥12.50 |\n\n" +
            "合计：-¥12.50\n\n" +
            "之前那笔待补充账单还缺少账户，需要补充吗？"

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, writeToolReply(categoryId, today)) }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(verboseReply, emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse("verbose follow-up must finish", agent.isSending)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val row = (0 until recycler.childCount)
                    .map { recycler.getChildAt(it) }
                    .lastOrNull { it.findViewById<View>(R.id.text_ai_reply_toggle) != null }
                assertNotNull("write follow-up must expose a compact reply toggle", row)
                val body = row!!.findViewById<TextView>(R.id.text_agent_message_body)
                assertEquals(View.VISIBLE, body.visibility)
                val collapsed = body.text.toString()
                assertTrue(collapsed.contains("提醒：上次记录的预算余额请再核对。"))
                assertFalse(collapsed.contains("当天其他流水"))
                assertFalse(collapsed.contains("合计"))
                assertFalse(collapsed.contains("待补充"))
                assertFalse(collapsed.contains("|"))

                row.findViewById<View>(R.id.text_ai_reply_toggle).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val row = (0 until recycler.childCount)
                    .map { recycler.getChildAt(it) }
                    .lastOrNull { it.findViewById<View>(R.id.text_ai_reply_toggle) != null }
                val body = requireNotNull(row).findViewById<TextView>(R.id.text_agent_message_body)
                assertEquals(View.VISIBLE, body.visibility)
                val expanded = body.text.toString()
                assertTrue(expanded.contains("提醒：上次记录的预算余额请再核对。"))
                assertTrue(expanded.contains("当天其他流水"))
                assertTrue(expanded.contains("• 日期：$today；分类：餐饮；金额：-¥12.50"))
                assertFalse(expanded.contains("|"))
                assertTrue(expanded.contains("合计：-¥12.50"))
                assertTrue(expanded.contains("之前那笔待补充账单"))
            }
            DatabaseHelper(context).use { helper ->
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.toolCards.isNotEmpty() }
                assertFalse(message.explicitReplyRequest)
                assertTrue(message.content.contains("| $today | 餐饮 | -¥12.50 |"))
                assertEquals(1, helper.getAllRecords().size)
            }
        }
    }

    @Test
    fun successfulDeleteCompletion_foldsWrappedOldTaskAndUnrequestedQueryTableAsOneReply() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        val recordId = DatabaseHelper(context).use { helper ->
            helper.addRecord(Record(
                date = today, amount = 12.0, categoryId = categoryId,
                category = "餐饮", type = 0, description = "示例"
            ))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        val unrequestedReply = "已删除记录 88，即那笔 ¥12.00 的「示例」。\n" +
            "另外，上一条提到的「另一件事」这笔交易还没有记录，我仍在等你确认：\n" +
            "金额按 ¥8.00 记，账户用甲还是乙？\n" +
            "我查询了某日当天的当前记录，目前剩 3 笔，全部为支出。\n" +
            "| 日期 | 分类 | 金额 |\n" +
            "| --- | --- | --- |\n" +
            "| 某日 | 餐饮 | -¥12.00 |\n" +
            "当日合计：-¥36.00"

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("删除记录 $recordId")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync { transport.respond(0, deleteToolReply(recordId)) }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()
            assertEquals("one successful delete has one completion request", 2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(unrequestedReply, emptyList())
                ))
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                val cards = agent.toolCardSnapshotForTest().last()
                assertEquals(1, cards.count {
                    it.type == AiToolCardType.RECORD_DELETE && it.status == AiToolStatus.SUCCESS
                })
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val row = (0 until recycler.childCount)
                    .map { recycler.getChildAt(it) }
                    .lastOrNull { it.findViewById<View>(R.id.text_ai_reply_toggle) != null }
                assertNotNull("successful delete keeps a compact AI reply disclosure", row)
                val attachedRow = requireNotNull(row)
                val body = attachedRow.findViewById<TextView>(R.id.text_agent_message_body)
                assertEquals("all unrequested model prose starts folded", View.GONE, body.visibility)
                attachedRow.findViewById<View>(R.id.text_ai_reply_toggle).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val row = (0 until recycler.childCount)
                    .map { recycler.getChildAt(it) }
                    .last { it.findViewById<View>(R.id.text_ai_reply_toggle) != null }
                val expanded = row.findViewById<TextView>(R.id.text_agent_message_body).text.toString()
                assertTrue(expanded.contains("已删除记录 88，即那笔 ¥12.00 的「示例」。"))
                assertTrue(expanded.contains("另外，上一条提到的「另一件事」这笔交易还没有记录"))
                assertTrue(expanded.contains("我仍在等你确认："))
                assertTrue(expanded.contains("金额按 ¥8.00 记，账户用甲还是乙？"))
                assertTrue(expanded.contains("我查询了某日当天的当前记录，目前剩 3 笔，全部为支出"))
                assertTrue(expanded.contains("• 日期：某日；分类：餐饮；金额：-¥12.00"))
                assertTrue(expanded.contains("当日合计：-¥36.00"))
                assertFalse(expanded.contains("|"))
            }
            DatabaseHelper(context).use { helper ->
                assertNull("native delete actually removed the synthetic record", helper.getRecordById(recordId))
                val message = helper.getAiChatMessages(AiAssistantSettingsHelper.getActiveSessionId(context))
                    .last { it.toolCards.any { card -> card.type == AiToolCardType.RECORD_DELETE } }
                assertFalse("plain delete request is not treated as explicit details", message.explicitReplyRequest)
                assertTrue("folding does not rewrite the persisted model transcript",
                    message.content.contains(unrequestedReply))
            }
        }
    }

    @Test
    fun recordExplicitCompositeWriteRequest_keepsQueryResultAndTableDirect() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        val reply = "已记好这笔支出。\n\n" +
            "今天所有消费：\n" +
            "| 日期 | 分类 | 金额 |\n" +
            "| --- | --- | --- |\n" +
            "| $today | 餐饮 | -¥1.00 |"

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元，然后列出今天所有消费")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, writeToolReply(categoryId, today)) }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync { transport.respond(1, queryToolReply(today)) }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(2, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(reply, emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse("explicit composite request must finish", agent.isSending)
                val cards = agent.toolCardSnapshotForTest().last()
                assertTrue(cards.any { it.type == AiToolCardType.RECORD_CREATE })
                assertTrue(cards.any { it.type == AiToolCardType.QUERY })
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val row = (0 until recycler.childCount)
                    .map { recycler.getChildAt(it) }
                    .lastOrNull { it.findViewById<View>(R.id.text_ai_query_card_count) != null }
                assertNotNull("explicit composite query result must be visible", row)
                assertNull(
                    "explicit composite query must not be hidden in a process fold",
                    row!!.findViewById<View>(R.id.row_ai_process_toggle)
                )
                assertNull(
                    "explicit composite reply must not fold requested details",
                    row.findViewById<View>(R.id.row_ai_reply_toggle)
                )
                val body = row.findViewById<TextView>(R.id.text_agent_message_body)
                assertEquals(View.VISIBLE, body.visibility)
                val rendered = body.text.toString()
                assertFalse(rendered.contains("|"))
                assertTrue(rendered.contains("• 日期：$today；分类：餐饮；金额：-¥1.00"))
            }
            DatabaseHelper(context).use { helper ->
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.toolCards.isNotEmpty() }
                assertTrue(message.explicitReplyRequest)
                assertTrue(message.content.contains("| $today | 餐饮 | -¥1.00 |"))
                assertEquals(1, helper.getAllRecords().size)
            }
        }
    }

    @Test
    fun recordReceiptDetailNavigation_validatesLedgerAnchorAndReturnsToChat() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(0, writeToolReply(categoryId, today))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity -> currentAgent(activity).forceStopForTest() }
            instrumentation.waitForIdleSync()

            var captured: AiRecordSnapshot? = null
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val snapshot = requireNotNull(
                    agent.toolCardSnapshotForTest().last()
                        .single { it.type == AiToolCardType.RECORD_CREATE }.after
                )
                captured = snapshot
                assertTrue(agent.openReceiptRecordDetail(snapshot, navigate = false))
                assertTrue(agent.openReceiptRecordDetail(snapshot, navigate = true))
            }
            val snapshot = requireNotNull(captured)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is RecordDetailFragment
                )
                activity.onBackPressedDispatcher.onBackPressed()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val restored = currentAgent(activity)
                assertTrue(restored.toolCardSnapshotForTest().last()
                    .any { it.type == AiToolCardType.RECORD_CREATE })
                assertTrue(restored.openReceiptRecordDetail(snapshot, navigate = false))
            }

            DatabaseHelper(context).use { helper ->
                val record = requireNotNull(helper.getRecordById(snapshot.recordId))
                assertEquals(1, helper.updateRecord(record.copy(amount = 9.0)))
            }
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse("edited/reused record must not open from a historical card",
                    agent.openReceiptRecordDetail(snapshot, navigate = false))
                assertFalse(agent.openReceiptRecordDetail(
                    snapshot.copy(ledgerId = snapshot.ledgerId + 1L), navigate = false
                ))
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is AgentFragment)
            }

            DatabaseHelper(context).use { helper ->
                helper.deleteRecord(snapshot.recordId)
                assertNull(helper.getRecordById(snapshot.recordId))
            }
            scenario.onActivity { activity ->
                assertFalse("deleted record must not open from a card",
                    currentAgent(activity).openReceiptRecordDetail(snapshot, navigate = false))
            }
        }
    }

    @Test
    fun recordPreviewDialog_rendersStructuredCompactPreviewAndKeepsConfirmButton() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        val assetId = DatabaseHelper(context).use { helper ->
            helper.addAsset(com.example.cardtally.model.Asset(name = "钱包", amount = 100.0))
        }
        val ledgerName = DatabaseHelper(context).use { helper -> requireNotNull(helper.getCurrentLedger()).name }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("记一笔 1 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(0, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "",
                        listOf(RecordToolProtocol.Call(
                            "call-1", "create_record",
                            JSONObject().put("date", today).put("type", 0).put("amount", "1.00")
                                .put("category_id", categoryId).put("asset_id", assetId).toString()
                        ))
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            instrumentation.runOnMainSync {
                val root = confirmation.root
                assertEquals(R.id.button_ai_record_confirm, confirmation.button.id)
                assertEquals(
                    context.getString(R.string.ai_preview_confirm_create),
                    (confirmation.button as TextView).text.toString()
                )
                val sheet = root.findViewById<View>(R.id.layout_ai_preview_sheet)
                assertNotNull("confirmation must use the native Material bottom sheet", sheet)
                assertEquals(
                    context.getString(R.string.ai_record_create),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_sheet_title).text.toString()
                )
                assertEquals(
                    context.getString(R.string.dialog_cancel),
                    sheet.findViewById<TextView>(R.id.button_ai_record_cancel).text.toString()
                )
                assertEquals(
                    context.getString(R.string.ai_card_ledger, ledgerName),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_ledger).text.toString()
                )
                val cards = sheet.findViewById<LinearLayout>(R.id.layout_ai_preview_record_cards)
                assertEquals(1, cards.childCount)
                val card = cards.getChildAt(0)
                assertEquals(
                    "create preview must not repeat the sheet title",
                    View.GONE, card.findViewById<View>(R.id.text_ai_compact_caption).visibility
                )
                assertEquals(
                    "rich compact summary must show category, note and amount once",
                    "-¥1.00", card.findViewById<TextView>(R.id.text_ai_compact_amount).text.toString()
                )
                val meta = card.findViewById<TextView>(R.id.text_ai_compact_meta).text.toString()
                assertTrue(!meta.contains(ledgerName))
                assertEquals(View.GONE, card.findViewById<View>(R.id.text_ai_compact_detail_action).visibility)
                assertEquals(View.GONE, sheet.findViewById<View>(R.id.text_ai_preview_shared).visibility)
                assertTrue((sheet.findViewById<View>(R.id.layout_ai_preview_balances) as LinearLayout).childCount > 0)
                val shareBody = sheet.findViewById<View>(R.id.text_ai_preview_disclosure)
                val details = sheet.findViewById<View>(R.id.text_ai_preview_details_body)
                assertEquals("sharing explanation starts collapsed", View.GONE, shareBody.visibility)
                assertEquals("technical details start collapsed", View.GONE, details.visibility)
                assertEquals(
                    View.VISIBLE,
                    sheet.findViewById<View>(R.id.text_ai_preview_disclosure_summary).visibility
                )
                assertEquals(
                    View.VISIBLE,
                    sheet.findViewById<View>(R.id.text_ai_preview_expiry).visibility
                )
                val destination = sheet.findViewById<TextView>(R.id.text_ai_preview_share_destination).text.toString()
                assertTrue(destination.contains("service.example"))
                sheet.findViewById<View>(R.id.row_ai_preview_details).performClick()
                assertEquals(View.VISIBLE, details.visibility)
                assertEquals(View.GONE, shareBody.visibility)
                val detailsText = sheet.findViewById<TextView>(R.id.text_ai_preview_details_body).text.toString()
                assertTrue(detailsText.contains(context.getString(R.string.ai_record_balances)))
                assertFalse(detailsText.contains("service.example"))
                sheet.findViewById<View>(R.id.row_ai_preview_share).performClick()
                assertEquals(View.VISIBLE, shareBody.visibility)
                val disclosure = sheet.findViewById<TextView>(R.id.text_ai_preview_disclosure).text.toString()
                assertTrue(disclosure.contains("service.example"))
                assertTrue(disclosure.contains("test-model"))
            }
            scenario.onActivity { activity -> currentAgent(activity).forceStopForTest() }
            instrumentation.waitForIdleSync()
            waitForConfirmationClosed(confirmation)
            assertNoConfirmationDialogShown()
        }
    }

    @Test
    fun recordBatchRecordOptions_persistsTwoCardsAndCancellingFollowupStaysResponsive() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查一下账户和分类选项")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(0, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "",
                        listOf(
                            RecordToolProtocol.Call("opt-1", "record_options", "{}"),
                            RecordToolProtocol.Call(
                                "opt-2", "record_options",
                                JSONObject().put("keyword", "餐").toString()
                            )
                        )
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertTrue("follow-up request must be active after the read batch", agent.isSending)
                assertEquals(2, transport.requests.size)
                val cards = agent.toolCardSnapshotForTest().last()
                val optionCards = cards.filter { it.type == AiToolCardType.OPTIONS }
                assertEquals(2, optionCards.size)
                assertTrue(optionCards.all { it.options != null })
                assertTrue((optionCards.first().options?.categoryCount ?: 0) > 0)
                assertTrue(optionCards.all { it.options?.ledgerName?.isNotBlank() == true })
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse("cancelling the follow-up must release the page", agent.isSending)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val cards = agent.toolCardSnapshotForTest().last()
                assertEquals(2, cards.count { it.type == AiToolCardType.OPTIONS })
                assertTrue(cards.any { it.type == AiToolCardType.STATUS && it.status == AiToolStatus.CANCELLED })
                assertEquals(AiLocalNotice.FOLLOWUP_FAILED, agent.localNoticeSnapshotForTest().last())
                assertFalse(assistantTexts(agent).last().contains(
                    context.getString(R.string.ai_record_followup_failed)
                ))
            }
            DatabaseHelper(context).use { helper ->
                assertTrue("record_options is read-only", helper.getAllRecords().isEmpty())
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val cardMessages = helper.getAiChatMessages(sessionId).filter { it.toolCards.isNotEmpty() }
                assertEquals(1, cardMessages.size)
                assertEquals(2, cardMessages.single().toolCards.count { it.type == AiToolCardType.OPTIONS })
                assertTrue(cardMessages.single().toolCards.any {
                    it.type == AiToolCardType.STATUS && it.status == AiToolStatus.CANCELLED
                })
            }
            assertEquals(listOf("success" to false, "success" to false), auditRows())
            assertTrue(transport.cancelCount >= 1)
        }
    }

    @Test
    fun deepSeekToolTurn_flattensApprovedHistoryAndReplaysOnlyCurrentReasoning() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        databaseSetup()
        val sessionId = seedPriorFinancialHistory()
        AiAssistantSettingsHelper.saveActiveSessionId(context, sessionId)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        val config = MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/chat/completions",
            thinkingEffort = AiThinkingEffort.HIGH
        ).normalized()
        AiAssistantSettingsHelper.saveConfiguration(context, config)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查一下账户与分类选项")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            assertEquals(config, transport.requests[0].config)
            instrumentation.runOnMainSync {
                val firstRequest = transport.requests[0].messages
                assertEquals(2, firstRequest.length())
                val system = firstRequest.getJSONObject(0)
                assertEquals("system", system.getString("role"))
                assertTrue(system.getString("content").contains("current_user_request"))
                assertTrue(system.getString("content").contains("read_only_history"))
                val user = firstRequest.getJSONObject(1)
                assertEquals("user", user.getString("role"))
                val block = JSONObject(user.getString("content"))
                assertEquals("查一下账户与分类选项", block.getString("current_user_request"))
                val history = block.getJSONObject("read_only_history")
                assertTrue(history.getBoolean("read_only"))
                assertTrue(history.getBoolean("not_authorization"))
                val prior = history.getJSONArray("messages")
                assertEquals(listOf("user", "assistant"), (0 until prior.length()).map {
                    prior.getJSONObject(it).getString("role")
                })
                assertEquals(listOf("之前问过午餐", "之前答复：午餐 12 元"), (0 until prior.length()).map {
                    prior.getJSONObject(it).getString("content")
                })
                assertFalse(firstRequest.toString().contains("OLD_REASONING_MUST_NOT_SEND"))
                transport.respond(0, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "",
                        listOf(RecordToolProtocol.Call("opt-1", "record_options", "{}")),
                        reasoningContent = "Need options for the user's ledger."
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertTrue("follow-up tool request must be active", agent.isSending)
                assertEquals(2, transport.requests.size)
                assertEquals("follow-up must use the same config snapshot", config, transport.requests[1].config)
                val messages = transport.requests[1].messages
                assertEquals(listOf("system", "user", "assistant", "tool"), (0 until messages.length()).map {
                    messages.getJSONObject(it).getString("role")
                })
                val flattened = JSONObject(messages.getJSONObject(1).getString("content"))
                assertEquals("查一下账户与分类选项", flattened.getString("current_user_request"))
                var assistant: JSONObject? = null
                var toolResult: JSONObject? = null
                for (index in 0 until messages.length()) {
                    val message = messages.getJSONObject(index)
                    if (message.optString("role") == "assistant" && message.has("tool_calls")) assistant = message
                    if (message.optString("role") == "tool" && message.optString("tool_call_id") == "opt-1") {
                        toolResult = message
                    }
                }
                assertNotNull("assistant tool call must be present", assistant)
                assertNotNull("matching tool result must be present", toolResult)
                assertEquals(
                    "Need options for the user's ledger.",
                    assistant!!.getString("reasoning_content")
                )
                assertFalse(messages.toString().contains("OLD_REASONING_MUST_NOT_SEND"))
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse("stopping follow-up must release the page", agent.isSending)
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }

    @Test
    fun deepSeekToolTurn_thinkingOffKeepsRoleHistoryAndDoesNotReplayReasoning() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        databaseSetup()
        val sessionId = seedPriorFinancialHistory()
        AiAssistantSettingsHelper.saveActiveSessionId(context, sessionId)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        val config = MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/chat/completions",
            thinkingEffort = AiThinkingEffort.NONE
        ).normalized()
        AiAssistantSettingsHelper.saveConfiguration(context, config)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查一下账户与分类选项")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            assertEquals(config, transport.requests[0].config)
            instrumentation.runOnMainSync {
                val firstRequest = transport.requests[0].messages
                assertEquals(listOf("system", "user", "assistant", "user"), (0 until firstRequest.length()).map {
                    firstRequest.getJSONObject(it).getString("role")
                })
                assertFalse(firstRequest.toString().contains("read_only_history"))
                assertFalse(firstRequest.toString().contains("OLD_REASONING_MUST_NOT_SEND"))
                transport.respond(0, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "",
                        listOf(RecordToolProtocol.Call("opt-1", "record_options", "{}")),
                        reasoningContent = "THINKING_OFF_REASONING_MUST_NOT_REPLAY"
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertTrue("follow-up tool request must be active", agent.isSending)
                assertEquals(2, transport.requests.size)
                assertEquals(config, transport.requests[1].config)
                val messages = transport.requests[1].messages
                assertEquals(
                    listOf("system", "user", "assistant", "user", "assistant", "tool"),
                    (0 until messages.length()).map { messages.getJSONObject(it).getString("role") }
                )
                val replayAssistant = messages.getJSONObject(4)
                assertTrue(replayAssistant.has("tool_calls"))
                assertFalse(replayAssistant.has("reasoning_content"))
                assertFalse(messages.toString().contains("OLD_REASONING_MUST_NOT_SEND"))
                assertFalse(messages.toString().contains("THINKING_OFF_REASONING_MUST_NOT_REPLAY"))
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse("stopping follow-up must release the page", agent.isSending)
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }

    @Test
    fun recordQueryCompletionAndPlainChat_doNotInjectNoWritesPrefixAndCompleteQueryFolds() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        DatabaseHelper(context).use { helper ->
            val category = helper.getLeafCategoriesByType(0).first { it.id == categoryId }
            helper.addRecord(Record(
                date = today, amount = 12.5, category = category.name,
                categoryId = category.id, type = 0, description = "午餐"
            ))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查一下今天的午餐")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(0, queryToolReply(today))
            }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply("查到 1 条记录", emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse("query turn must finish", agent.isSending)
                val cards = agent.toolCardSnapshotForTest().last()
                val query = cards.single { it.type == AiToolCardType.QUERY }
                assertEquals(AiToolStatus.SUCCESS, query.status)
                assertEquals(1, query.query?.returnedCount)
                assertNull(agent.localNoticeSnapshotForTest().last())
                assertEquals("查到 1 条记录", assistantTexts(agent).last())
                assertFalse(assistantTexts(agent).last().contains(
                    context.getString(R.string.ai_record_no_writes)
                ))
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val lastRow = (0 until recycler.childCount)
                    .map { recycler.getChildAt(it) }
                    .lastOrNull { it.findViewById<View>(R.id.text_ai_reply_toggle) != null }
                assertNotNull("complete query reply must fold behind the reply toggle", lastRow)
                assertEquals(View.GONE, lastRow!!.findViewById<View>(R.id.text_agent_message_body).visibility)
            }
            DatabaseHelper(context).use { helper ->
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.toolCards.isNotEmpty() }
                val legacyNotice = context.getString(R.string.ai_record_no_writes)
                assertTrue(
                    "real completion keeps the local no-writes notice in stored history/context",
                    message.content.contains(legacyNotice)
                )
                assertEquals("$legacyNotice\n\n查到 1 条记录", message.visibleContent)
                assertNull(message.localNotice)
                assertEquals(1, helper.getAllRecords().size)
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("你好")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(2, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply("你好！", emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse("plain chat turn must finish", agent.isSending)
                assertEquals("你好！", assistantTexts(agent).last())
                assertNull(agent.localNoticeSnapshotForTest().last())
                assertTrue(
                    "plain chat must not render tool cards",
                    agent.toolCardSnapshotForTest().last().isEmpty()
                )
            }
            DatabaseHelper(context).use { helper ->
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.toolCards.isEmpty() && !it.isError &&
                        it.content.startsWith(context.getString(R.string.ai_record_no_writes)) }
                val legacyNotice = context.getString(R.string.ai_record_no_writes)
                assertEquals("$legacyNotice\n\n你好！", message.content)
                assertNull(message.localNotice)
            }
        }
    }

    @Test
    fun recordRejectAfterQuery_keepsQueryCardAndShowsCancellationWithoutFollowupNotice() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        DatabaseHelper(context).use { helper ->
            val category = helper.getLeafCategoriesByType(0).first { it.id == categoryId }
            helper.addRecord(Record(
                date = today, amount = 12.5, category = category.name,
                categoryId = category.id, type = 0, description = "午餐"
            ))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查一下午餐并删除")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(0, queryToolReply(today))
            }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, writeToolReply(categoryId, today))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            instrumentation.runOnMainSync {
                val cancel = confirmation.root.findViewById<View>(R.id.button_ai_record_cancel)
                assertNotNull("confirmation sheet must expose cancel", cancel)
                cancel!!.performClick()
            }
            waitForConfirmationClosed(confirmation)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse("reject must finish the turn", agent.isSending)
                val cards = agent.toolCardSnapshotForTest().last()
                assertTrue(cards.any { it.type == AiToolCardType.QUERY && it.status == AiToolStatus.SUCCESS })
                assertTrue(cards.any { it.type == AiToolCardType.STATUS && it.status == AiToolStatus.REJECTED })
                assertFalse(cards.any { it.type == AiToolCardType.RECORD_CREATE })
                val lastText = assistantTexts(agent).last()
                assertEquals(context.getString(R.string.ai_record_rejected), lastText)
                assertFalse(lastText.contains(context.getString(R.string.ai_record_followup_failed)))
                assertNull(agent.localNoticeSnapshotForTest().last())
            }
            instrumentation.waitForIdleSync()
            assertNoConfirmationDialogShown()
            DatabaseHelper(context).use { helper ->
                assertEquals(1, helper.getAllRecords().size)
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val cardMessage = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.toolCards.isNotEmpty() }
                assertFalse(cardMessage.content.contains(
                    context.getString(R.string.ai_record_followup_failed)
                ))
                assertNull(cardMessage.localNotice)
                assertTrue(cardMessage.toolCards.any {
                    it.type == AiToolCardType.STATUS && it.status == AiToolStatus.REJECTED
                })
            }
            assertTrue("query success is never a confirmed write", auditRows().none { it.second })
        }
    }

    @Test
    fun recordClarification_realCompletionCompletesLocallyThroughNativePreviewWithZeroModelOutbound() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        val assetId = DatabaseHelper(context).use { helper ->
            helper.addAsset(Asset(name = "支付宝零钱", amount = 100.0))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("我今天用支付宝买了一个药，大概6块钱吧。")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync { transport.respond(0, optionsToolReply()) }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(
                    1,
                    structuredClarificationReply(today, categoryId, guessedAssetId = assetId)
                )
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse("clarification turn must finish", agent.isSending)
                assertEquals("clarification must not send follow-up data to the model", 2, transport.requests.size)
                val snapshot = requireNotNull(agent.clarificationSnapshotForTest()) {
                    "valid structured clarification must create a local card"
                }
                assertNull("approximate amount must not be preselected", snapshot.amount)
                assertEquals("6.00", snapshot.amountHint)
                assertTrue("category from current-turn tool results is accepted", snapshot.categoryId == categoryId)
                assertNull("guessed channel account must be ignored even without payment_hint", snapshot.assetId)
                assertFalse(snapshot.assetResolved)
                assertEquals("支付宝", snapshot.paymentHint)
                assertEquals(2, snapshot.missingFields().size)
                val cardView = requireNotNull(clarificationCardView(agent))
                assertEquals(
                    context.getString(R.string.ai_clarification_caption),
                    cardView.findViewById<TextView>(R.id.text_ai_clarification_caption).text.toString()
                )
                val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                assertEquals(2, fields.childCount)
                val preview = cardView.findViewById<View>(R.id.button_ai_clarification_preview)
                assertFalse(preview.isEnabled)
                fields.getChildAt(0).findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val picker = requireNotNull(agent.childFragmentManager
                    .findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG)) {
                    "asset picker must open for the missing local account"
                }
                val pickerView = picker.requireView()
                val list = pickerView.findViewById<RecyclerView>(R.id.recycler_default_assets)
                assertTrue("picker must list real local accounts", (list.adapter?.itemCount ?: 0) > 0)
                agent.childFragmentManager.setFragmentResult(
                    RecordAssetPickerBottomSheetFragment.RESULT_KEY,
                    Bundle().apply {
                        putLong(RecordAssetPickerBottomSheetFragment.RESULT_ASSET_ID, assetId)
                        putBoolean(RecordAssetPickerBottomSheetFragment.RESULT_SELECT_DESTINATION, false)
                    }
                )
                (picker as DialogFragment).dismissAllowingStateLoss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val updated = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(assetId, updated.assetId ?: -1L)
                assertTrue(updated.assetResolved)
                assertEquals("6.00", updated.amountHint)
                assertNull(updated.amount)
                val cardView = clarificationCardView(agent)!!
                val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                assertEquals(1, fields.childCount)
                assertFalse(cardView.findViewById<View>(R.id.button_ai_clarification_preview).isEnabled)
                fields.getChildAt(0).findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.clarification != null }
                assertEquals("6.00", message.clarification?.amount)
                assertNull(message.clarification?.amountHint)
                assertTrue(message.clarification!!.isComplete())
            }
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val cardView = clarificationCardView(agent)!!
                assertEquals(View.GONE, cardView.findViewById<View>(R.id.layout_ai_clarification_fields).visibility)
                val preview = cardView.findViewById<View>(R.id.button_ai_clarification_preview)
                assertTrue(preview.isEnabled)
                preview.performClick()
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            instrumentation.runOnMainSync {
                val sheet = requireNotNull(confirmation.root.findViewById<View>(R.id.layout_ai_preview_sheet))
                assertEquals(
                    context.getString(R.string.ai_clarification_preview_local_summary),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_disclosure_summary).text.toString()
                )
                assertEquals(
                    context.getString(R.string.ai_clarification_preview_local_destination),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_share_destination).text.toString()
                )
                assertEquals(2, transport.requests.size)
                assertEquals(R.id.button_ai_record_confirm, confirmation.button.id)
            }
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertEquals("confirming locally must not send follow-up data to the model", 2, transport.requests.size)
                assertNull(agent.clarificationSnapshotForTest())
                assertTrue(agent.toolCardSnapshotForTest().last().any {
                    it.type == AiToolCardType.RECORD_CREATE && it.status == AiToolStatus.SUCCESS
                })
            }
            instrumentation.waitForIdleSync()
            assertNoConfirmationDialogShown()
            DatabaseHelper(context).use { helper ->
                val records = helper.getAllRecords()
                assertEquals(1, records.size)
                assertEquals(6.0, records.single().amount, 0.0)
                assertEquals("买药", records.single().description)
                assertEquals(categoryId, records.single().categoryId ?: -1L)
                assertEquals(assetId, records.single().assetId ?: -1L)
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.toolCards.isNotEmpty() }
                assertNull(message.clarification)
                assertTrue("historical option card remains after success", message.toolCards.any {
                    it.type == AiToolCardType.OPTIONS && it.status == AiToolStatus.SUCCESS
                })
                assertTrue(message.toolCards.any { it.type == AiToolCardType.RECORD_CREATE &&
                    it.status == AiToolStatus.SUCCESS })
            }
            val rows = auditRows()
            assertEquals(2, rows.size)
            assertEquals(1, rows.count { it.first == "success" && it.second })
            assertTrue(rows.any { it.first == "success" && !it.second })
        }
    }

    @Test
    fun recordClarification_misclicksAndCancelWriteNothingAndRecreateInvalidatesCard() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("我今天用支付宝买了一个药，大概6块钱吧。")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, optionsToolReply()) }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(1, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val cardView = clarificationCardView(agent)!!
                val preview = cardView.findViewById<View>(R.id.button_ai_clarification_preview)
                assertFalse(preview.isEnabled)
                preview.performClick()
                assertFalse(agent.isSending)
                val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                fields.getChildAt(0).findViewById<View>(R.id.text_ai_clarification_field_secondary).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val fields = clarificationCardView(agent)!!
                    .findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                assertEquals(1, fields.childCount)
                fields.getChildAt(0).findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val preview = clarificationCardView(agent)!!
                    .findViewById<View>(R.id.button_ai_clarification_preview)
                assertTrue(preview.isEnabled)
                preview.performClick()
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            instrumentation.runOnMainSync {
                val cancel = confirmation.root.findViewById<View>(R.id.button_ai_record_cancel)
                assertNotNull(cancel)
                cancel!!.performClick()
            }
            waitForConfirmationClosed(confirmation)
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
            assertEquals(2, transport.requests.size)
            val cancelAudit = auditRows()
            assertEquals(2, cancelAudit.size)
            assertTrue(cancelAudit.any { it.first == "rejected" && !it.second })
            assertTrue(cancelAudit.none { it.second })

            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val cardView = requireNotNull(clarificationCardView(agent)) {
                    "persisted clarification card must remain readable in history"
                }
                assertEquals(View.GONE, cardView.findViewById<View>(R.id.button_ai_clarification_preview).visibility)
                assertEquals(View.GONE, cardView.findViewById<View>(R.id.layout_ai_clarification_fields).visibility)
                assertEquals(
                    context.getString(R.string.ai_clarification_inactive),
                    cardView.findViewById<TextView>(R.id.text_ai_clarification_inactive).text.toString()
                )
                assertNotNull("history keeps the clarification snapshot but it is inactive",
                    agent.clarificationSnapshotForTest())
                assertEquals(2, transport.requests.size)
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
            assertEquals(2, transport.requests.size)
        }
    }

    @Test
    fun recordClarification_malformedMarkerAndPlainFollowupFallbackStaySafe() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("我今天买了一点药")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(0, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\n```",
                        emptyList()
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertNull(agent.clarificationSnapshotForTest())
                assertEquals(context.getString(R.string.ai_clarification_invalid), assistantTexts(agent).last())
                assertFalse(assistantTexts(agent).last().contains("cardtally-clarification"))
                assertEquals(1, transport.requests.size)
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药大概6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply("请问是用哪个账户支付的？", emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertNull(agent.clarificationSnapshotForTest())
                assertEquals("请问是用哪个账户支付的？", assistantTexts(agent).last())
                assertEquals(2, transport.requests.size)
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天转账100元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(2, structuredClarificationReply(today, categoryId, fee = "bad"))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertNull(agent.clarificationSnapshotForTest())
                assertEquals(context.getString(R.string.ai_clarification_invalid), assistantTexts(agent).last())
                assertFalse(assistantTexts(agent).last().contains("cardtally-clarification"))
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(4, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(3, structuredClarificationReply(today, categoryId, noAsset = true))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertFalse("model no_asset must not auto-resolve the local account", card.assetResolved)
                assertNull(card.assetId)
                assertNull("ungrounded category ID must wait for local selection", card.categoryId)
                assertTrue(card.missingFields().contains(com.example.cardtally.model.AiClarificationField.ASSET))
                assertTrue(card.missingFields().contains(com.example.cardtally.model.AiClarificationField.CATEGORY))
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("我上个月花了多少？")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(5, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(4, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertNull("non-create query intent must never create a clarification card", agent.clarificationSnapshotForTest())
                assertFalse(assistantTexts(agent).last().contains("cardtally-clarification"))
                assertEquals(5, transport.requests.size)
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }

    @Test
    fun recordClarification_expiryAuditsExpiredAndWritesNothing() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, optionsToolReply()) }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(1, card.missingFields().size)
                val fields = clarificationCardView(agent)!!
                    .findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                fields.getChildAt(0).findViewById<View>(R.id.text_ai_clarification_field_secondary).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                clarificationCardView(agent)!!.findViewById<View>(R.id.button_ai_clarification_preview)
                    .performClick()
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            val future = System.currentTimeMillis() + 610_000L
            scenario.onActivity { activity ->
                currentAgent(activity).clarificationNowForTest = { future }
            }
            instrumentation.runOnMainSync { confirmation.button.performClick() }
            waitForConfirmationClosed(confirmation)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val cardView = requireNotNull(clarificationCardView(agent))
                assertEquals(
                    context.getString(R.string.ai_clarification_expired),
                    cardView.findViewById<TextView>(R.id.text_ai_clarification_inactive).text.toString()
                )
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
            val rows = auditRows()
            assertEquals(2, rows.size)
            assertTrue("expired confirm must audit expired", rows.any { it.first == "expired" && !it.second })
            assertTrue("expired confirm must never confirm a write", rows.none { it.second })
            assertEquals(2, transport.requests.size)
        }
    }

    @Test
    fun recordClarification_successConsumesCardAtomicallyEvenWhenUiRefreshFails() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, optionsToolReply()) }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                transport.respond(1, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val fields = clarificationCardView(agent)!!
                    .findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                fields.getChildAt(0).findViewById<View>(R.id.text_ai_clarification_field_secondary).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                clarificationCardView(agent)!!.findViewById<View>(R.id.button_ai_clarification_preview)
                    .performClick()
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            scenario.onActivity { activity ->
                currentAgent(activity).localClarificationUiRefreshForTest = {
                    throw IllegalStateException("simulated UI refresh failure")
                }
            }
            instrumentation.runOnMainSync { confirmation.button.performClick() }
            waitForConfirmationClosed(confirmation)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertNull("successful write must consume the clarification card", agent.clarificationSnapshotForTest())
                val cards = agent.toolCardSnapshotForTest().last()
                assertTrue(cards.any { it.type == AiToolCardType.RECORD_CREATE && it.status == AiToolStatus.SUCCESS })
                assertTrue("historical options card remains after success", cards.any {
                    it.type == AiToolCardType.OPTIONS && it.status == AiToolStatus.SUCCESS
                })
                assertEquals(2, transport.requests.size)
            }
            DatabaseHelper(context).use { helper ->
                assertEquals(1, helper.getAllRecords().size)
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.toolCards.isNotEmpty() }
                assertNull("atomic receipt persistence must clear the card in the database", message.clarification)
                assertTrue(message.toolCards.any { it.type == AiToolCardType.RECORD_CREATE &&
                    it.status == AiToolStatus.SUCCESS })
                assertTrue(message.toolCards.any { it.type == AiToolCardType.OPTIONS })
            }
            val rows = auditRows()
            assertEquals(2, rows.size)
            assertTrue(rows.any { it.first == "success" && it.second })
            assertTrue(rows.none { it.first == "failed" })
            assertEquals(2, transport.requests.size)
        }
    }

    @Test
    fun recordQueryReadAdvice_realCompletionKeepNativeCardsDirectAndAdviceBodyVisible() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        val recordIds = DatabaseHelper(context).use { helper ->
            val category = helper.getLeafCategoriesByType(0).first { it.id == categoryId }
            listOf("午餐", "打车").map { description ->
                helper.addRecord(Record(
                    date = today, amount = 12.5, category = category.name,
                    categoryId = category.id, type = 0, description = description
                ))
            }
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查一下今天的午餐")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync { transport.respond(0, queryToolReply(today)) }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply("查找到 2 条记录", emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val queryRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.text_ai_query_card_count) != null
                }
                assertNotNull("explicit query card must be displayed", queryRow)
                assertNull(
                    "explicit query native result must not be process-folded",
                    queryRow!!.findViewById<View>(R.id.row_ai_process_toggle)
                )
                assertEquals(View.VISIBLE, queryRow.findViewById<View>(R.id.text_ai_query_card_count).visibility)
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("查看记录 ${recordIds.first()}")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(2, getRecordToolReply(recordIds.first()))
            }
            instrumentation.waitForIdleSync()
            assertEquals(4, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(3, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply("这是这笔记录", emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val readRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.text_ai_compact_caption) != null
                }
                assertNotNull("get_record native result must be displayed", readRow)
                assertNull(
                    "get_record native result must not be process-folded",
                    readRow!!.findViewById<View>(R.id.row_ai_process_toggle)
                )
                assertEquals(
                    context.getString(R.string.ai_card_label_read),
                    readRow.findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
                )
                val body = readRow.findViewById<TextView>(R.id.text_agent_message_body)
                assertEquals(View.VISIBLE, body.visibility)
                assertEquals("这是这笔记录", body.text.toString())
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("分析一下我今天的消费")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(5, transport.requests.size)
            instrumentation.runOnMainSync { transport.respond(4, queryToolReply(today)) }
            instrumentation.waitForIdleSync()
            assertEquals(6, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(5, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply("建议少点外卖。今天午餐 12.50 元。", emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val adviceRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.layout_agent_reasoning)?.visibility == View.VISIBLE &&
                        it.findViewById<View>(R.id.text_ai_query_card_count) != null
                }
                assertNotNull("advice must retain its native query evidence", adviceRow)
                assertEquals(
                    View.VISIBLE,
                    adviceRow!!.findViewById<View>(R.id.layout_agent_reasoning).visibility
                )
                val body = adviceRow.findViewById<TextView>(R.id.text_agent_message_body)
                assertEquals("advice body stays direct", View.VISIBLE, body.visibility)
                assertTrue(body.text.toString().contains("建议少点外卖"))
                assertNull(
                    "advice must not nest a second process fold",
                    adviceRow.findViewById<View>(R.id.row_ai_process_toggle)
                )
                assertNull(
                    "advice body must not duplicate behind a reply fold",
                    adviceRow.findViewById<View>(R.id.row_ai_reply_toggle)
                )
            }
            DatabaseHelper(context).use { helper -> assertEquals(2, helper.getAllRecords().size) }
        }
    }

    @Test
    fun recordClarification_foldedPartialQueryShowsCoverageNoticeOutside() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        DatabaseHelper(context).use { helper ->
            val category = helper.getLeafCategoriesByType(0).first { it.id == categoryId }
            repeat(21) { index ->
                helper.addRecord(Record(
                    date = today, amount = 1.0, category = category.name,
                    categoryId = category.id, type = 0, description = "咖啡 $index"
                ))
            }
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, queryToolReply(today)) }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\n```",
                        emptyList()
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val cards = agent.toolCardSnapshotForTest().last()
                assertTrue(cards.any { it.type == AiToolCardType.QUERY && it.query?.hasMore == true })
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val foldedRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.row_ai_process_toggle) != null
                }
                assertNotNull("clarification fallback must fold the intermediate partial query", foldedRow)
                val coverage = foldedRow!!.findViewById<TextView>(R.id.text_agent_coverage_notice)
                assertEquals("coverage notice must stay visible outside the fold", View.VISIBLE, coverage.visibility)
                assertEquals(
                    View.VISIBLE,
                    foldedRow.findViewById<View>(R.id.layout_ai_query_card).visibility
                )
                assertEquals(context.getString(R.string.ai_query_has_more), coverage.text.toString())
                assertEquals(
                    context.resources.getQuantityString(R.plurals.ai_process_view_count, 1, 1),
                    foldedRow.findViewById<TextView>(R.id.text_ai_process_toggle).text.toString()
                )
                assertFalse(assistantTexts(agent).last().contains("cardtally-clarification"))
            }
            DatabaseHelper(context).use { helper -> assertEquals(21, helper.getAllRecords().size) }
        }
    }

    @Test
    fun recordClarification_directCreateWithApproxOrChannelConvertsWithoutWriteAndNormalCreateStaysNative() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        val assetId = DatabaseHelper(context).use { helper ->
            helper.addAsset(Asset(name = "支付宝零钱", amount = 100.0))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("我今天用支付宝买了一个药，大概6块钱吧。")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, optionsToolReply()) }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, directCreateToolReply(today, categoryId, assetId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertEquals("conversion must not send follow-up data to the model", 2, transport.requests.size)
                val card = requireNotNull(agent.clarificationSnapshotForTest()) {
                    "direct create with approximate amount/channel must become the same clarification card"
                }
                assertNull(card.amount)
                assertEquals("6.00", card.amountHint)
                assertNull("guessed channel asset must not be preselected", card.assetId)
                assertFalse(card.assetResolved)
                assertEquals("支付宝", card.paymentHint)
                assertEquals(categoryId, card.categoryId ?: -1L)
                assertTrue(card.missingFields().contains(com.example.cardtally.model.AiClarificationField.ASSET))
                assertTrue(card.missingFields().contains(com.example.cardtally.model.AiClarificationField.AMOUNT))
                assertTrue(agent.toolCardSnapshotForTest().last().none {
                    it.type == AiToolCardType.RECORD_CREATE
                })
            }
            instrumentation.waitForIdleSync()
            assertNoConfirmationDialogShown()
            DatabaseHelper(context).use { helper ->
                assertTrue(helper.getAllRecords().isEmpty())
                val sessionId = AiAssistantSettingsHelper.getActiveSessionId(context)
                val message = helper.getAiChatMessages(sessionId)
                    .last { it.role == AiChatRole.ASSISTANT && it.clarification != null }
                assertNull(message.toolCards.firstOrNull { it.type == AiToolCardType.RECORD_CREATE })
            }
            val convertedAudit = auditRows()
            assertEquals(2, convertedAudit.size)
            assertTrue("unexecuted write suggestion must audit as failed terminal",
                convertedAudit.any { it.first == "failed" && !it.second })
            assertTrue("conversion must never record a confirmation", convertedAudit.none { it.second })
            DatabaseHelper(context).use { helper ->
                helper.readableDatabase.rawQuery(
                    "SELECT tool, state, confirmed_at, result, fingerprint, target_id " +
                        "FROM ai_record_audit WHERE tool = 'create_record'",
                    null
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("create_record", cursor.getString(0))
                    assertEquals("failed", cursor.getString(1))
                    assertTrue("no confirmation time may be recorded", cursor.isNull(2))
                    assertTrue("no raw result/arguments may be recorded", cursor.isNull(3))
                    assertEquals("", cursor.getString(4))
                    assertTrue("no target snapshot identity may be recorded", cursor.isNull(5))
                    assertFalse(cursor.moveToNext())
                }
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(2, directCreateToolReply(today, categoryId, null, "6.00", "买药"))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            instrumentation.runOnMainSync {
                val cancel = requireNotNull(confirmation.root.findViewById<View>(R.id.button_ai_record_cancel))
                cancel.performClick()
            }
            waitForConfirmationClosed(confirmation)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertNull(agent.clarificationSnapshotForTest())
                assertEquals(3, transport.requests.size)
            }
            instrumentation.waitForIdleSync()
            assertNoConfirmationDialogShown()
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
            val finalAudit = auditRows()
            assertEquals(3, finalAudit.size)
            assertTrue(finalAudit.any { it.first == "failed" && !it.second })
            assertTrue(finalAudit.any { it.first == "rejected" && !it.second })
            assertTrue(finalAudit.none { it.second })
        }
    }

    @Test
    fun recordClarification_naturalLanguageSupplementRetainsOneIntentButQueryAndChatDoNot() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { transport.respond(0, optionsToolReply()) }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            var initialCardId = ""
            scenario.onActivity { activity ->
                val initial = requireNotNull(currentAgent(activity).clarificationSnapshotForTest())
                assertEquals(today, initial.date)
                initialCardId = initial.id
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("用支付宝零钱")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                val messages = transport.requests[2].messages
                val system = messages.getJSONObject(0).getString("content")
                assertTrue("clear supplement keeps one clarification continuation intent",
                    system.contains("one-turn follow-up"))
                assertFalse("local card/tool fields must not be added to outbound history",
                    messages.toString().contains("\"category_id\":$categoryId"))
                transport.respond(2, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val newCard = requireNotNull(agent.clarificationSnapshotForTest())
                assertTrue("supplement turn must create a new clarification card", newCard.id != initialCardId)
                assertNull(newCard.assetId)
                assertEquals("支付宝", newCard.paymentHint)
                val cardViews = clarificationCardViews(agent)
                assertTrue(cardViews.isNotEmpty())
                assertEquals(
                    "only the newest clarification card stays active",
                    1,
                    cardViews.count {
                        it.findViewById<View>(R.id.button_ai_clarification_preview).visibility == View.VISIBLE
                    }
                )
                if (cardViews.size >= 2) {
                    val oldCard = cardViews.first()
                    assertEquals(
                        context.getString(R.string.ai_clarification_inactive),
                        oldCard.findViewById<TextView>(R.id.text_ai_clarification_inactive).text.toString()
                    )
                    assertEquals(View.GONE, oldCard.findViewById<View>(R.id.button_ai_clarification_preview).visibility)
                }
                val newestCard = cardViews.last()
                assertEquals(View.VISIBLE, newestCard.findViewById<View>(R.id.button_ai_clarification_preview).visibility)
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("我上个月花了多少？")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(4, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(3, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertNull("explicit query switch must not create a new clarification card",
                    agent.clarificationSnapshotForTest())
                assertEquals(context.getString(R.string.ai_clarification_invalid), assistantTexts(agent).last())
                assertFalse(assistantTexts(agent).last().contains("cardtally-clarification"))
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天买药6元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(5, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(4, structuredClarificationReply(today, categoryId))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertNotNull(currentAgent(activity).clarificationSnapshotForTest())
                currentAgent(activity).setComposerTextForTest("你好")
                currentAgent(activity).requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(6, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(5, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply("你好！", emptyList())
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertEquals("你好！", assistantTexts(agent).last())
                assertNull("ordinary chat must not create a new clarification card",
                    agent.clarificationSnapshotForTest())
                assertEquals(
                    "ordinary chat invalidates every previous clarification card",
                    0,
                    clarificationCardViews(agent).count {
                        it.findViewById<View>(R.id.button_ai_clarification_preview).visibility == View.VISIBLE
                    }
                )
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }
}
