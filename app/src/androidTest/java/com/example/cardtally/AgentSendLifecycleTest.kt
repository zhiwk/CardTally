package com.example.cardtally

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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
import com.example.cardtally.network.AiChatSender
import com.example.cardtally.network.MiniMaxChatResult
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import com.example.cardtally.network.MiniMaxRequestHandle
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.AiAssistantSettingsHelper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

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
            requests.add(Request(allowWrites, callback))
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
        val expected = context.getString(R.string.ai_record_confirm)
        val matches = mutableListOf<ConfirmWindow>()
        for (root in activeWindowRoots()) {
            fun visit(view: View) {
                if (view.id == android.R.id.button1 && view is TextView &&
                    view.text.toString() == expected && view.isShown &&
                    view.visibility == View.VISIBLE && view.width > 0 && view.height > 0) {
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
                assertTrue(assistantTexts(agent).any {
                    it.contains(context.getString(R.string.ai_record_done, context.getString(R.string.ai_record_query)))
                })
                view.findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse(agent.isSending)
                val last = assistantTexts(agent).last()
                assertTrue(last.contains(context.getString(R.string.ai_record_done, context.getString(R.string.ai_record_query))))
                assertTrue(last.contains(context.getString(R.string.ai_record_followup_failed)))
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                assertTrue("read-only query must not create records", helper.getAllRecords().isEmpty())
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
                assertTrue(
                    "successful write receipt must be preserved",
                    texts.any { it.contains(context.getString(R.string.ai_record_done, context.getString(R.string.ai_record_create))) }
                )
                assertTrue(
                    "stopping follow-up must explain the model summary was stopped",
                    texts.any { it.contains(context.getString(R.string.ai_record_followup_failed)) }
                )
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
}
