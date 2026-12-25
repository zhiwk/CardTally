package com.example.cardtally

import android.app.AlertDialog
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.ai.OkHttpRecordToolTransport
import com.example.cardtally.ai.RecordToolCallHandle
import com.example.cardtally.ai.RecordToolClient
import com.example.cardtally.ai.RecordToolTransport
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.network.AiChatSender
import com.example.cardtally.network.MiniMaxChatResult
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxRequestHandle
import org.json.JSONArray
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiEntryStyle
import com.example.cardtally.util.BottomNavigationPreferences
import com.example.cardtally.util.StartupDestination
import com.example.cardtally.util.StartupDestinationPreferences
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiSessionEntryTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private var chatSendCount = 0
    private val noNetworkSender = object : AiChatSender {
        override fun sendChat(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            chatSendCount++
            return MiniMaxRequestHandle {}
        }
    }
    private var recordSendCount = 0
    private val noOpRecordTransport = object : RecordToolTransport {
        override fun send(
            config: MiniMaxConfig,
            messages: JSONArray,
            allowWrites: Boolean,
            allowRecordRows: Boolean,
            allowAggregate: Boolean,
            allowRecordOptions: Boolean,
            callback: (RecordToolClient.Result) -> Unit
        ): RecordToolCallHandle {
            recordSendCount++
            return RecordToolCallHandle {}
        }
    }

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context.deleteDatabase("CardTally.db")
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "test-model",
            requestUrl = "https://service.example/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, true)
        AiAssistantSettingsHelper.saveActiveSessionId(context, 0L)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, false)
        AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings())
        AiAssistantSettingsHelper.resetAssistantPrompt(context)
        chatSendCount = 0
        recordSendCount = 0
        StartupDestinationPreferences.save(context, StartupDestination.LEDGER)
        BottomNavigationPreferences.saveAiEntryStyle(context, AiEntryStyle.IN_MENU)
        AgentFragment.senderFactory = { noNetworkSender }
        AgentFragment.recordTransportFactory = { noOpRecordTransport }
    }

    @After
    fun tearDown() {
        AgentFragment.senderFactory = { com.example.cardtally.network.MiniMaxClient() }
        AgentFragment.recordTransportFactory = { OkHttpRecordToolTransport() }
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, true)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, false)
        AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings())
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, false)
        AiAssistantSettingsHelper.saveApiKey(context, "")
        AiAssistantSettingsHelper.resetAssistantPrompt(context)
        context.deleteDatabase("CardTally.db")
    }

    private fun seedUsedSession(): Long = DatabaseHelper(context).use { helper ->
        val id = helper.addAiChatSession("既有会话", createdAt = 1_000L, updatedAt = 2_000L)
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id, role = AiChatRole.USER, content = "之前的问题", createdAt = 1_000L
        ))
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id, role = AiChatRole.ASSISTANT, content = "之前的回答", createdAt = 2_000L
        ))
        id
    }

    private fun seedLegacyGreetingOnlySession(
        title: String = "旧空会话",
        createdAt: Long = 3_000L,
        greetingAt: Long = 4_000L
    ): Long = DatabaseHelper(context).use { helper ->
        val id = helper.addAiChatSession(title, createdAt = createdAt, updatedAt = greetingAt)
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id,
            role = AiChatRole.ASSISTANT,
            content = "你好，我是卡片记账的 AI 助手。可以和我聊聊消费、预算和财务安排。开启账单操作后，可请求查询、新增、修改或删除当前账本的账单；新增、修改和删除需你核对并确认后执行。",
            createdAt = greetingAt
        ))
        id
    }

    private fun seedGreetingThenRealHistory(): Long = DatabaseHelper(context).use { helper ->
        val id = helper.addAiChatSession("欢迎后有真实消息", createdAt = 1_500L)
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id,
            role = AiChatRole.ASSISTANT,
            content = "Hello. MiniMax text chat is ready here. Ask for budget thinking, spending reflections, or help structuring a financial thought.",
            createdAt = 1_600L
        ))
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id, role = AiChatRole.USER, content = "真实问题", createdAt = 2_000L
        ))
        helper.addAiChatMessage(AiChatMessage(
            sessionId = id, role = AiChatRole.ASSISTANT, content = "真实回答", createdAt = 2_500L
        ))
        id
    }

    private class ManualSender : AiChatSender {
        var callback: ((MiniMaxChatResult) -> Unit)? = null
            private set

        override fun sendChat(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            this.callback = callback
            return MiniMaxRequestHandle {}
        }
    }

    private fun sessions(): List<Long> = DatabaseHelper(context).use { helper ->
        helper.getAiChatSessions().map { it.id }
    }

    private fun clickAiEntry(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
            requireNotNull(nav.findViewById<View>(R.id.nav_agent)).performClick()
        }
        instrumentation.waitForIdleSync()
    }

    private fun leaveAi(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        instrumentation.waitForIdleSync()
    }

    @Test
    fun defaultEntryCreatesSessionOnlyForUsedHistoryAndReusesEmptyWithoutLifecycleLeaks() {
        val oldSession = seedUsedSession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldSession)
        assertTrue(AiAssistantSettingsHelper.getNewSessionOnEntry(context))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            val firstNew = AiAssistantSettingsHelper.getActiveSessionId(context)
            assertNotEquals("active entry with default ON starts a new session", oldSession, firstNew)
            assertEquals(2, sessions().size)

            scenario.recreate()
            instrumentation.waitForIdleSync()
            assertEquals("recreation must not create another session",
                firstNew, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(2, sessions().size)

            // Returning from a subpage keeps the same session and unsent draft.
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.setComposerTextForTest("未发送草稿")
                agent.requireView().findViewById<View>(R.id.button_open_ai_settings).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals(firstNew, AiAssistantSettingsHelper.getActiveSessionId(context))
                assertEquals("未发送草稿",
                    agent.requireView().findViewById<EditText>(R.id.edit_agent_message).text.toString())
            }
            assertEquals("returning from settings must not create a session", 2, sessions().size)

            leaveAi(scenario)
            clickAiEntry(scenario)
            assertEquals("an empty previous session is reused instead of piling up",
                firstNew, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(2, sessions().size)

            DatabaseHelper(context).use { helper ->
                helper.addAiChatMessage(AiChatMessage(
                    sessionId = firstNew, role = AiChatRole.USER, content = "已使用", createdAt = 3_000L
                ))
            }
            leaveAi(scenario)
            clickAiEntry(scenario)
            val nextNew = AiAssistantSettingsHelper.getActiveSessionId(context)
            assertNotEquals("used history gets a fresh session on the next explicit entry", firstNew, nextNew)
            assertEquals(3, sessions().size)
            DatabaseHelper(context).use { helper ->
                assertTrue("new entry must not persist an automatic welcome message",
                    helper.getAiChatMessages(nextNew).isEmpty())
            }
        }
    }

    @Test
    fun coldStartIntoAgentWithDefaultOnReusesLegacyEmptySessionAndHidesOldGreeting() {
        val oldUsed = seedUsedSession()
        val legacyEmpty = seedLegacyGreetingOnlySession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldUsed)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        StartupDestinationPreferences.save(context, StartupDestination.AGENT)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            assertEquals(legacyEmpty, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(listOf(oldUsed, legacyEmpty), sessions())
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertTrue("old greeting placeholder must not render as a chat bubble",
                    agent.messageSnapshotForTest().isEmpty())
                val status = agent.requireView().findViewById<TextView>(R.id.text_agent_status)
                assertEquals(context.getString(R.string.ai_record_ready), status.text.toString())
            }
            DatabaseHelper(context).use { helper ->
                assertEquals("old greeting row is preserved, not deleted",
                    "你好，我是卡片记账的 AI 助手。可以和我聊聊消费、预算和财务安排。开启账单操作后，可请求查询、新增、修改或删除当前账本的账单；新增、修改和删除需你核对并确认后执行。",
                    helper.getAiChatMessages(legacyEmpty).single().content)
                assertEquals(listOf("之前的问题", "之前的回答"),
                    helper.getAiChatMessages(oldUsed).map { it.content })
                assertEquals(0L, helper.getAiChatSessionById(legacyEmpty)?.updatedAt)
            }

            scenario.recreate()
            instrumentation.waitForIdleSync()
            assertEquals("recreation must not create another session",
                legacyEmpty, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(listOf(oldUsed, legacyEmpty), sessions())
        }
    }

    @Test
    fun coldStartWithoutEmptyCreatesOneSessionWithoutGreeting() {
        val oldUsed = seedUsedSession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldUsed)
        StartupDestinationPreferences.save(context, StartupDestination.AGENT)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            val created = AiAssistantSettingsHelper.getActiveSessionId(context)
            assertNotEquals(oldUsed, created)
            assertEquals("empty new session sorts after real history",
                listOf(oldUsed, created), sessions())
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertTrue("a fresh session has no automatic welcome bubble",
                    agent.messageSnapshotForTest().isEmpty())
            }
            DatabaseHelper(context).use { helper ->
                assertTrue("no greeting row may be written on cold start",
                    helper.getAiChatMessages(created).isEmpty())
                assertEquals("existing real history stays intact",
                    listOf("之前的问题", "之前的回答"),
                    helper.getAiChatMessages(oldUsed).map { it.content })
                assertEquals(oldUsed, helper.getAiChatSessions().last().id)
            }

            scenario.recreate()
            instrumentation.waitForIdleSync()
            assertEquals("rotation must not double-create",
                created, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(2, sessions().size)
        }
    }

    @Test
    fun entryReusesAnyEmptyInCurrentLedgerEvenWhenHistoryWasLastViewed() {
        val history = seedGreetingThenRealHistory()
        val empty = seedLegacyGreetingOnlySession(title = "可复用空会话", createdAt = 2_600L, greetingAt = 2_700L)
        val (otherLedgerId, otherLedgerSession) = DatabaseHelper(context).use { helper ->
            val ledgerId = helper.addLedger("隔离账本")
            val sessionId = DatabaseHelper(context, ledgerId).use { other ->
                other.addAiChatSession("隔离空会话", createdAt = 10_000L)
            }
            ledgerId to sessionId
        }
        AiAssistantSettingsHelper.saveActiveSessionId(context, history)
        StartupDestinationPreferences.save(context, StartupDestination.LEDGER)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            val active = AiAssistantSettingsHelper.getActiveSessionId(context)
            assertEquals("old active history must not force another empty session",
                empty, active)
            assertNotEquals("other-ledger empty session must not be chosen", otherLedgerSession, active)
            assertEquals(listOf(history, empty), sessions())
            assertEquals("other-ledger empty session stays untouched", 1,
                DatabaseHelper(context, otherLedgerId).use { it.getAiChatSessions().size })
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertTrue("greeting-only empty session renders no bubble",
                    agent.messageSnapshotForTest().isEmpty())
                agent.switchSessionForTest(history)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals("legacy greeting is hidden while real messages stay visible",
                    listOf(AiChatRole.USER to "真实问题", AiChatRole.ASSISTANT to "真实回答"),
                    agent.messageSnapshotForTest())
            }
            DatabaseHelper(context).use { helper ->
                assertEquals("greeting plus real messages are preserved in SQLite", 3,
                    helper.getAiChatMessages(history).size)
                assertEquals(2_500L, helper.getAiChatSessionById(history)?.updatedAt)
            }
        }
    }

    @Test
    fun streamingReplyAndViewingUseLastMessageTimeWithoutPinningOnBrowse() {
        val sender = ManualSender()
        AgentFragment.senderFactory = { sender }
        val oldUsed = seedUsedSession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldUsed)
        StartupDestinationPreferences.save(context, StartupDestination.LEDGER)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            val created = AiAssistantSettingsHelper.getActiveSessionId(context)
            assertNotEquals(oldUsed, created)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.setComposerTextForTest("流式问题")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                val user = helper.getAiChatMessages(created).single()
                assertEquals(AiChatRole.USER, user.role)
                assertEquals(user.createdAt, helper.getAiChatSessionById(created)?.updatedAt)
                assertEquals(created, helper.getAiChatSessions().first().id)
            }
            instrumentation.runOnMainSync {
                sender.callback?.invoke(MiniMaxChatResult.StreamingDone("流式回答"))
            }
            instrumentation.waitForIdleSync()
            var lastMessageAt = 0L
            DatabaseHelper(context).use { helper ->
                val messages = helper.getAiChatMessages(created)
                assertEquals(2, messages.size)
                assertEquals("流式回答", messages.last().content)
                lastMessageAt = messages.last().createdAt
                assertEquals(lastMessageAt, helper.getAiChatSessionById(created)?.updatedAt)
                assertEquals(created, helper.getAiChatSessions().first().id)
            }

            // With the preference off, entry restores the last viewed session independently
            // of message-time sort; browsing another history must not change time or order.
            AiAssistantSettingsHelper.saveNewSessionOnEntry(context, false)
            leaveAi(scenario)
            clickAiEntry(scenario)
            assertEquals("preference off restores last viewed session",
                created, AiAssistantSettingsHelper.getActiveSessionId(context))
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.switchSessionForTest(oldUsed)
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                assertEquals(oldUsed, AiAssistantSettingsHelper.getActiveSessionId(context))
                assertEquals("viewing must not update session time",
                    lastMessageAt, helper.getAiChatSessionById(created)?.updatedAt)
                assertEquals(2_000L, helper.getAiChatSessionById(oldUsed)?.updatedAt)
                assertEquals("message-time order must survive viewing older history",
                    listOf(created, oldUsed), helper.getAiChatSessions().map { it.id })
            }
            leaveAi(scenario)
            clickAiEntry(scenario)
            assertEquals("preference off restores the last viewed (older) session",
                oldUsed, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(2, sessions().size)
        }
    }

    @Test
    fun disablingPreferenceRestoresPreviousSessionWithoutCreatingOne() {
        val oldSession = seedUsedSession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldSession)
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, false)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            assertEquals(oldSession, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(1, sessions().size)
        }
    }

    @Test
    fun selectingHistoryDoesNotCreateAnotherSession() {
        val oldSession = seedUsedSession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldSession)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            val created = AiAssistantSettingsHelper.getActiveSessionId(context)
            assertNotEquals(oldSession, created)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.switchSessionForTest(oldSession)
            }
            instrumentation.waitForIdleSync()
            assertEquals("selecting history must not create a session", 2, sessions().size)
            assertEquals(oldSession, AiAssistantSettingsHelper.getActiveSessionId(context))
        }
    }

    private fun auditRows(): List<Triple<String, String, Boolean>> =
        DatabaseHelper(context).use { helper ->
            helper.readableDatabase.rawQuery(
                "SELECT tool, state, confirmed_at FROM ai_record_audit ORDER BY created_at ASC", null
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(Triple(cursor.getString(0), cursor.getString(1), !cursor.isNull(2)))
                    }
                }
            }
        }

    private fun openAgent(scenario: ActivityScenario<MainActivity>): AgentFragment {
        clickAiEntry(scenario)
        var agent: AgentFragment? = null
        scenario.onActivity { activity ->
            agent = activity.supportFragmentManager
                .findFragmentById(R.id.fragment_container) as? AgentFragment
        }
        return requireNotNull(agent)
    }

    private fun sendCommand(scenario: ActivityScenario<MainActivity>, text: String) {
        scenario.onActivity { activity ->
            val agent = activity.supportFragmentManager
                .findFragmentById(R.id.fragment_container) as AgentFragment
            agent.setComposerTextForTest(text)
            agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
        }
        instrumentation.waitForIdleSync()
    }

    @Test
    fun explicitContextInstruction_opensEditableProposalSavesWithSharedValidationAndAudits() {
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            openAgent(scenario)
            sendCommand(
                scenario,
                "请把上下文窗口上限设置为 64000，压缩触发比例调到 70%，压缩后保留目标设为 20000"
            )
            assertEquals("context instruction must not reach chat", 0, chatSendCount)
            assertEquals("context instruction must not reach record tools", 0, recordSendCount)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.contextSettingsProposalDialogForTest())
                assertTrue(dialog.isShowing)
                assertEquals("64000", dialog.findViewById<EditText>(R.id.edit_ai_context_proposal_window)
                    .text.toString())
                assertEquals("70", dialog.findViewById<EditText>(R.id.edit_ai_context_proposal_trigger)
                    .text.toString())
                val currentWindow = dialog.findViewById<android.widget.TextView>(
                    R.id.text_ai_context_proposal_window
                ).text.toString()
                assertTrue("panel must show the current value", currentWindow.contains("32768"))
                // Edit the prefilled proposal before confirming; legacy retained target is ignored.
                dialog.findViewById<EditText>(R.id.edit_ai_context_proposal_trigger)
                    .setText("65")
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertNull(agent.contextSettingsProposalDialogForTest())
            }
            assertEquals(AiContextSettings(64_000, 65),
                AiAssistantSettingsHelper.getContextSettings(context))
            assertEquals(0, chatSendCount)
            assertEquals(0, recordSendCount)
            assertEquals(listOf(Triple("context_settings", "success", true)), auditRows())
        }
    }

    @Test
    fun invalidProposalStaysOpenUntilSharedValidationPassesAndCancelSavesNothing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            openAgent(scenario)
            sendCommand(
                scenario,
                "把上下文窗口上限设为 2000，触发比例设为 150"
            )
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.contextSettingsProposalDialogForTest())
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                assertTrue("range failure keeps the editable panel open", dialog.isShowing)
                assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
            assertEquals(listOf(Triple("context_settings", "cancelled", false)), auditRows())
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val composer = agent.requireView().findViewById<EditText>(R.id.edit_agent_message)
                assertTrue("cancel restores the unfinished instruction draft",
                    composer.text.toString().contains("上下文窗口上限"))
            }
        }
    }

    @Test
    fun smallWindowLowTriggerProposalIsSavable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            openAgent(scenario)
            sendCommand(scenario, "把上下文窗口上限设为 1024，触发比例设为 10")
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.contextSettingsProposalDialogForTest())
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(AiContextSettings(1_024, 10),
                AiAssistantSettingsHelper.getContextSettings(context))
            assertEquals(0, chatSendCount)
            assertEquals(0, recordSendCount)
        }
    }

    @Test
    fun missingContextValuesCanOpenSettingsAndFinancialAmountIsNotParsedAsContext() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            openAgent(scenario)
            sendCommand(scenario, "帮我设置一下上下文参数")
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.contextSettingsMissingDialogForTest())
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    is AiContextSettingsFragment)
            }
            assertEquals(0, chatSendCount)
            assertEquals(0, recordSendCount)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            openAgent(scenario)
            AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
            sendCommand(scenario, "压缩后保留目标设为 20000")
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertNull(agent.contextSettingsProposalDialogForTest())
                val dialog = requireNotNull(agent.contextSettingsMissingDialogForTest())
                assertTrue(dialog.isShowing)
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(0, chatSendCount)
            assertEquals(0, recordSendCount)
            assertTrue(auditRows().isEmpty())
            assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            openAgent(scenario)
            AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
            sendCommand(scenario, "这个月预算上限设为 5000 元")
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertNull("financial wording must not open the context panel",
                    agent.contextSettingsProposalDialogForTest())
                agent.forceStopForTest()
            }
            instrumentation.waitForIdleSync()
            assertEquals(0, chatSendCount)
            assertEquals(1, recordSendCount)
            assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
        }
    }
}
