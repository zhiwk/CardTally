package com.example.cardtally

import android.app.AlertDialog
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.ai.AiChatArchivePolicy
import com.example.cardtally.ai.AiChatAutoArchiveSettings
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.ai.AiRecordAuditStore
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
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
import com.example.cardtally.testing.WindowFocusWait
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiEntryStyle
import com.example.cardtally.util.BottomNavigationPreferences
import com.example.cardtally.util.StartupDestination
import com.example.cardtally.util.StartupDestinationPreferences
import com.example.cardtally.util.LedgerSession
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.materialswitch.MaterialSwitch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiSessionEntryTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var originalDirectorySharingPreference = true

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
        originalDirectorySharingPreference =
            AiAssistantSettingsHelper.getTextDirectorySharingPreference(context)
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
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, false)
        AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings())
        AiAssistantSettingsHelper.saveAutoArchiveSettings(
            context, AiChatAutoArchiveSettings(enabled = false, days = AiChatArchivePolicy.DEFAULT_DAYS)
        )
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
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(
            context, originalDirectorySharingPreference
        )
        AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings())
        AiAssistantSettingsHelper.saveAutoArchiveSettings(
            context, AiChatAutoArchiveSettings(enabled = true, days = AiChatArchivePolicy.DEFAULT_DAYS)
        )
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
        var cancelCount = 0
            private set

        override fun sendChat(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            this.callback = callback
            return MiniMaxRequestHandle { cancelCount++ }
        }
    }

    private fun findClickableWithText(root: View, text: String): View? {
        if (root is TextView && root.text.toString() == text && root.isClickable) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findClickableWithText(root.getChildAt(index), text)?.let { return it }
            }
        }
        return null
    }

    private fun clickText(root: View, text: String) {
        val target = requireNotNull(findClickableWithText(root, text)) { "Missing clickable text: $text" }
        target.performClick()
    }

    private fun findEditText(root: View): EditText? {
        if (root is EditText) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findEditText(root.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun clickSessionAction(scenario: ActivityScenario<MainActivity>, sessionId: Long, action: Int) {
        scenario.onActivity { activity ->
            val agent = activity.supportFragmentManager
                .findFragmentById(R.id.fragment_container) as AgentFragment
            agent.showSessionActionsForTest(sessionId)
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val agent = activity.supportFragmentManager
                .findFragmentById(R.id.fragment_container) as AgentFragment
            val sheet = requireNotNull(agent.sessionActionSheetForTest())
            clickText(requireNotNull(sheet.window).decorView, activity.getString(action))
        }
        instrumentation.waitForIdleSync()
    }

    private fun findSessionRow(
        recycler: androidx.recyclerview.widget.RecyclerView,
        title: String
    ): View? {
        for (index in 0 until recycler.childCount) {
            val row = recycler.getChildAt(index)
            if (row.findViewById<TextView>(R.id.text_agent_session_title).text.toString() == title) {
                return row
            }
        }
        return null
    }

    private fun sessions(): List<Long> = DatabaseHelper(context).use { helper ->
        helper.getAiChatSessions().map { it.id }
    }

    private fun scenarioTransientSessionId(scenario: ActivityScenario<MainActivity>): Long {
        var sessionId = 0L
        scenario.onActivity { activity ->
            sessionId = (activity.supportFragmentManager
                .findFragmentById(R.id.fragment_container) as AgentFragment)
                .currentSessionIdForTest()
        }
        return sessionId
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
    fun defaultEntryKeepsNewSessionTransientUntilFirstSendAndRestoresDraft() {
        val oldSession = seedUsedSession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldSession)
        assertTrue(AiAssistantSettingsHelper.getNewSessionOnEntry(context))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            val firstNew = scenarioTransientSessionId(scenario)
            assertTrue("new blank session is in-memory only", firstNew < 0L)
            assertNotEquals("active entry with default ON starts a new session", oldSession, firstNew)
            assertEquals("opening AI must not persist an empty session", 1, sessions().size)
            assertEquals("transient session does not overwrite last persistent selection",
                oldSession, AiAssistantSettingsHelper.getActiveSessionId(context))

            scenario.recreate()
            instrumentation.waitForIdleSync()
            assertEquals("recreation restores the same transient page identity",
                firstNew, scenarioTransientSessionId(scenario))
            assertEquals(1, sessions().size)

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
                assertEquals(firstNew, agent.currentSessionIdForTest())
                assertEquals("未发送草稿",
                    agent.requireView().findViewById<EditText>(R.id.edit_agent_message).text.toString())
            }
            assertEquals("returning from settings must not create a session", 1, sessions().size)

            leaveAi(scenario)
            clickAiEntry(scenario)
            val nextNew = scenarioTransientSessionId(scenario)
            assertNotEquals("each entry gets an in-memory empty identity", firstNew, nextNew)
            assertEquals("leaving without send leaves no blank history", 1, sessions().size)
        }
    }

    @Test
    fun coldStartHidesLegacyEmptyRowsAndKeepsThemWithoutReusingAsNewSessions() {
        val oldUsed = seedUsedSession()
        val legacyEmpty = seedLegacyGreetingOnlySession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldUsed)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        StartupDestinationPreferences.save(context, StartupDestination.AGENT)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            val transientSession = scenarioTransientSessionId(scenario)
            assertTrue(transientSession < 0L)
            assertEquals(oldUsed, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(listOf(oldUsed, legacyEmpty), sessions())
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertTrue("old greeting placeholder must not render as a chat bubble",
                    agent.messageSnapshotForTest().isEmpty())
                agent.requireView().findViewById<View>(R.id.button_agent_history).performClick()
                assertEquals(context.getString(R.string.ai_record_ready),
                    agent.requireView().findViewById<TextView>(R.id.text_agent_status).text.toString())
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val recycler = agent.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions
                )
                assertEquals("only real history and the current transient row are shown", 2,
                    recycler.adapter!!.itemCount)
                assertEquals(
                    "the transient current session is visually first",
                    View.VISIBLE,
                    requireNotNull(recycler.getChildAt(0))
                        .findViewById<View>(R.id.view_agent_session_indicator).visibility
                )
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
            assertEquals("recreation restores the same transient identity",
                transientSession, scenarioTransientSessionId(scenario))
            assertEquals(oldUsed, AiAssistantSettingsHelper.getActiveSessionId(context))
            assertEquals(listOf(oldUsed, legacyEmpty), sessions())
        }
    }

    @Test
    fun coldStartWithoutEmptyKeepsBlankSessionTransientUntilSend() {
        val oldUsed = seedUsedSession()
        AiAssistantSettingsHelper.saveActiveSessionId(context, oldUsed)
        StartupDestinationPreferences.save(context, StartupDestination.AGENT)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            val created = scenarioTransientSessionId(scenario)
            assertTrue(created < 0L)
            assertNotEquals(oldUsed, created)
            assertEquals("empty current row is not inserted in SQLite", listOf(oldUsed), sessions())
            assertEquals(oldUsed, AiAssistantSettingsHelper.getActiveSessionId(context))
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
                assertEquals(oldUsed, helper.getAiChatSessions().single().id)
            }

            scenario.recreate()
            instrumentation.waitForIdleSync()
            assertEquals("rotation preserves the transient session identity",
                created, scenarioTransientSessionId(scenario))
            assertEquals("rotation must not create a database row", 1, sessions().size)
        }
    }

    @Test
    fun entryDoesNotReuseOrDisplayLegacyEmptyRowsAcrossLedgers() {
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
            val active = scenarioTransientSessionId(scenario)
            assertTrue("new empty session is transient", active < 0L)
            assertEquals("entry does not change last persistent session", history,
                AiAssistantSettingsHelper.getActiveSessionId(context))
            assertNotEquals("other-ledger empty session must not be chosen", otherLedgerSession, active)
            assertEquals(listOf(history, empty), sessions())
            assertEquals(listOf(history), DatabaseHelper(context).use {
                it.getAiChatSessionPreviews().map { preview -> preview.session.id }
            })
            assertEquals("other-ledger empty session stays untouched", 1,
                DatabaseHelper(context, otherLedgerId).use { it.getAiChatSessions().size })
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertTrue("greeting-only empty session renders no bubble",
                    agent.messageSnapshotForTest().isEmpty())
                assertTrue("transient session is selected in the drawer view",
                    agent.currentSessionIdForTest() < 0L)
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
    fun topAndDrawerNewSessionActionsUseTransientCurrentLedgerSessions() {
        val used = seedUsedSession()
        val (empty, otherLedgerId, otherLedgerEmpty) = DatabaseHelper(context).use { helper ->
            val reusable = helper.addAiChatSession("当前账本空会话", createdAt = 3_000L)
            val otherLedger = helper.addLedger("另一账本")
            val otherEmpty = DatabaseHelper(context, otherLedger).use {
                it.addAiChatSession("另一账本空会话", createdAt = 4_000L)
            }
            Triple(reusable, otherLedger, otherEmpty)
        }
        AiAssistantSettingsHelper.saveActiveSessionId(context, used)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            var firstTransient = scenarioTransientSessionId(scenario)
            assertTrue(firstTransient < 0L)
            assertEquals(used, AiAssistantSettingsHelper.getActiveSessionId(context))
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.requireView().findViewById<View>(R.id.button_agent_new_session).performClick()
            }
            instrumentation.waitForIdleSync()
            val topTransient = scenarioTransientSessionId(scenario)
            assertNotEquals(firstTransient, topTransient)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.requireView().findViewById<View>(R.id.button_agent_history).performClick()
                agent.requireView().findViewById<View>(R.id.button_agent_drawer_new_session).performClick()
            }
            instrumentation.waitForIdleSync()
            val drawerTransient = scenarioTransientSessionId(scenario)
            assertNotEquals(topTransient, drawerTransient)
            assertEquals("new session commands do not persist blank rows", listOf(used, empty), sessions())
            assertEquals("last persisted selection is untouched",
                used, AiAssistantSettingsHelper.getActiveSessionId(context))
            DatabaseHelper(context, otherLedgerId).use { other ->
                assertEquals(listOf(otherLedgerEmpty), other.getAiChatSessions().map { it.id })
            }
        }
    }

    @Test
    fun crossLedgerHistorySwitchesCurrentLedgerAndArchivedLedgerRemainsReadOnly() {
        val sender = ManualSender()
        AgentFragment.senderFactory = { sender }
        val homeLedgerId = requireNotNull(DatabaseHelper(context).use { it.getCurrentLedger() }).id
        val activeLedgerId = DatabaseHelper(context).use { helper ->
            val id = helper.addLedger("另一个活跃账本")
            DatabaseHelper(context, id).use { other ->
                val sessionId = other.addAiChatSession("另一本的会话")
                other.addAiChatMessage(AiChatMessage(
                    sessionId = sessionId,
                    role = AiChatRole.USER,
                    content = "只属于另一本账本的问题",
                    createdAt = 5_000L
                ))
                id to sessionId
            }
        }.let { it.first }
        val activeSessionId = DatabaseHelper(context, activeLedgerId).use { other ->
            other.getAiChatSessions().single().id
        }
        val archivedLedgerId = DatabaseHelper(context).use { helper ->
            val id = helper.addLedger("已归档的账本")
            DatabaseHelper(context, id).use { archived ->
                val sessionId = archived.addAiChatSession("归档账本中的会话")
                archived.addAiChatMessage(AiChatMessage(
                    sessionId = sessionId,
                    role = AiChatRole.ASSISTANT,
                    content = "该会话只允许查看",
                    createdAt = 6_000L
                ))
                assertTrue(helper.archiveLedger(id))
                id to sessionId
            }
        }
        val archivedSessionId = archivedLedgerId.second
        val archivedLedger = archivedLedgerId.first
        assertEquals(homeLedgerId, LedgerSession.getCurrentId(context))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.setComposerTextForTest("仍在发送的旧账本问题")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.switchSessionForTest(activeSessionId)
            }
            instrumentation.waitForIdleSync()
            assertTrue("switch cancels the old ledger request", sender.cancelCount > 0)
            instrumentation.runOnMainSync {
                sender.callback?.invoke(MiniMaxChatResult.StreamingDone("旧账本迟到回复"))
            }
            instrumentation.waitForIdleSync()
            assertEquals("opening another active ledger session changes the app selection",
                activeLedgerId, LedgerSession.getCurrentId(context))
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals(
                    listOf(AiChatRole.USER to "只属于另一本账本的问题"),
                    agent.messageSnapshotForTest()
                )
                assertTrue("late old reply cannot enter the selected session",
                    agent.messageSnapshotForTest().none { it.second == "旧账本迟到回复" })
                agent.requireView().findViewById<View>(R.id.button_agent_new_session).performClick()
            }
            instrumentation.waitForIdleSync()
            val newSessionId = scenarioTransientSessionId(scenario)
            assertTrue(newSessionId < 0L)
            assertEquals(
                "creating another empty session does not change the saved real session",
                activeSessionId,
                AiAssistantSettingsHelper.getActiveSessionId(context)
            )
            DatabaseHelper(context, activeLedgerId).use { other ->
                assertEquals(listOf(activeSessionId), other.getAiChatSessions().map { it.id })
                assertTrue(other.getAiChatMessages(newSessionId).isEmpty())
            }

            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.setComposerTextForTest("另一本账本的未发送草稿")
                LedgerSession.setCurrentId(context, homeLedgerId)
            }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            assertEquals("an external active-ledger change wins over a stale saved page scope",
                homeLedgerId, LedgerSession.getCurrentId(context))
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals("draft from a different ledger session is not carried over", "",
                    agent.requireView().findViewById<EditText>(R.id.edit_agent_message).text.toString())
                DatabaseHelper(context).use { home ->
                    assertTrue(agent.requireView().findViewById<TextView>(R.id.text_agent_ledger)
                        .text.toString().contains(requireNotNull(home.getCurrentLedger()).name))
                    assertEquals(homeLedgerId,
                        home.getAiChatSessionById(AiAssistantSettingsHelper.getActiveSessionId(context))?.ledgerId)
                }
                agent.switchSessionForTest(archivedSessionId)
                assertFalse(agent.requireView().findViewById<EditText>(R.id.edit_agent_message).isEnabled)
                agent.setComposerTextForTest("不能发到归档账本")
                agent.sendCurrentMessage()
            }
            instrumentation.waitForIdleSync()
            assertEquals("archived owner never becomes the app's current ledger",
                homeLedgerId, LedgerSession.getCurrentId(context))
            assertTrue(DatabaseHelper(context, archivedLedger).use { archived ->
                archived.getAiChatMessages(archivedSessionId).none { it.content == "不能发到归档账本" }
            })
            assertEquals(0, chatSendCount)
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
            val transient = scenarioTransientSessionId(scenario)
            assertTrue(transient < 0L)
            assertEquals("blank session is not yet persisted", 1, sessions().size)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.setComposerTextForTest("流式问题")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            val created = AiAssistantSettingsHelper.getActiveSessionId(context)
            assertTrue("first actual send promotes the transient session to SQLite", created > 0L)
            assertNotEquals(oldUsed, created)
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
            val created = scenarioTransientSessionId(scenario)
            assertTrue(created < 0L)
            assertEquals("entry blank must remain in memory until send", 1, sessions().size)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                agent.switchSessionForTest(oldSession)
            }
            instrumentation.waitForIdleSync()
            assertEquals("selecting history must not create a session", 1, sessions().size)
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
            assertTrue("local settings command does not persist an empty chat session", sessions().isEmpty())
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.contextSettingsProposalDialogForTest())
                assertTrue(dialog.isShowing)
                assertEquals("64000", requireNotNull(
                    dialog.findViewById<EditText>(R.id.edit_ai_context_proposal_window)
                ).text.toString())
                assertEquals("70", requireNotNull(
                    dialog.findViewById<EditText>(R.id.edit_ai_context_proposal_trigger)
                ).text.toString())
                val currentWindow = requireNotNull(dialog.findViewById<android.widget.TextView>(
                    R.id.text_ai_context_proposal_window
                )).text.toString()
                assertTrue("panel must show the current value", currentWindow.contains("32768"))
                // Edit the prefilled proposal before confirming; legacy retained target is ignored.
                requireNotNull(dialog.findViewById<EditText>(
                    R.id.edit_ai_context_proposal_trigger
                )).setText("65")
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
            assertEquals(0L, DatabaseHelper(context).use { helper ->
                helper.readableDatabase.rawQuery(
                    "SELECT session_id FROM ai_record_audit LIMIT 1", null
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    cursor.getLong(0)
                }
            })
            assertTrue(sessions().isEmpty())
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

    @Test
    fun aiSettingsAutoArchiveDefaultsValidatePersistAndDisable() {
        context.getSharedPreferences("ai_assistant_settings_prefs", Context.MODE_PRIVATE).edit()
            .remove("auto_archive_enabled")
            .remove("auto_archive_days")
            .commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId = R.id.nav_settings
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                    .requireView().findViewById<View>(R.id.card_ai_assistant).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertTrue(fragment is AiAssistantSettingsFragment)
                val root = requireNotNull(fragment?.view)
                assertNotNull(root.findViewById<View>(R.id.switch_ai_assistant))
                assertNotNull(root.findViewById<View>(R.id.switch_ai_new_session))
                assertNotNull(root.findViewById<View>(R.id.card_ai_prompt))
                assertNotNull(root.findViewById<View>(R.id.card_ai_context))
                val switch = root.findViewById<MaterialSwitch>(R.id.switch_ai_auto_archive)
                val days = root.findViewById<EditText>(R.id.edit_ai_auto_archive_days)
                val save = root.findViewById<View>(R.id.button_save_ai_auto_archive)
                val hint = root.findViewById<TextView>(R.id.text_ai_auto_archive_hint)
                assertTrue(switch.isChecked)
                assertEquals("30", days.text.toString())
                assertEquals(context.getString(R.string.ai_auto_archive_hint), hint.text.toString())
                assertTrue(hint.text.toString().contains("30"))

                days.setText("45")
                save.performClick()
                assertEquals(AiChatAutoArchiveSettings(enabled = true, days = 45),
                    AiAssistantSettingsHelper.getAutoArchiveSettings(context))

                days.setText("0")
                save.performClick()
                assertNotNull(days.error)
                assertEquals(45, AiAssistantSettingsHelper.getAutoArchiveSettings(context).days)

                switch.performClick()
                assertEquals(AiChatAutoArchiveSettings(enabled = false, days = 45),
                    AiAssistantSettingsHelper.getAutoArchiveSettings(context))
                assertFalse(days.isEnabled)
                assertFalse(save.isEnabled)

                switch.performClick()
                assertEquals(AiChatAutoArchiveSettings(enabled = true, days = 45),
                    AiAssistantSettingsHelper.getAutoArchiveSettings(context))
                assertTrue(days.isEnabled)
            }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                    .requireView()
                assertTrue(root.findViewById<MaterialSwitch>(R.id.switch_ai_auto_archive).isChecked)
                assertEquals("45",
                    root.findViewById<EditText>(R.id.edit_ai_auto_archive_days).text.toString())
            }
        }
    }

    @Test
    fun archivedEmptyRowsAreHiddenAndBlankEntryIsTransient() {
        val active = seedUsedSession()
        val archivedEmpty = DatabaseHelper(context).use { helper ->
            val id = helper.addAiChatSession("已归档空会话", createdAt = 5_000L)
            assertTrue(helper.archiveAiChatSession(id, 6_000L))
            id
        }
        AiAssistantSettingsHelper.saveActiveSessionId(context, archivedEmpty)
        assertTrue(AiAssistantSettingsHelper.getNewSessionOnEntry(context))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            val transient = scenarioTransientSessionId(scenario)
            assertTrue("archived empty row is not reused; current blank is transient", transient < 0L)
            assertEquals(archivedEmpty, AiAssistantSettingsHelper.getActiveSessionId(context))
            DatabaseHelper(context).use { helper ->
                assertEquals(listOf(active), helper.getAiChatSessions().map { it.id })
                assertEquals(listOf(archivedEmpty),
                    helper.getAiChatSessions(archived = true).map { it.id })
            }
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val view = agent.requireView()
                view.findViewById<View>(R.id.button_agent_history).performClick()
                val activeRecycler = view.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                assertEquals(2, activeRecycler.adapter!!.itemCount)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val view = agent.requireView()
                val activeRecycler = view.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                val transientRow = requireNotNull(activeRecycler.getChildAt(0))
                assertEquals(View.VISIBLE,
                    transientRow.findViewById<View>(R.id.view_agent_session_indicator).visibility)
                assertEquals(View.GONE,
                    transientRow.findViewById<View>(R.id.button_agent_session_actions).visibility)
                val activeRow = requireNotNull(findSessionRow(activeRecycler, "既有会话"))
                assertEquals(
                    activity.getString(R.string.agent_session_ux_actions),
                    activeRow.findViewById<View>(R.id.button_agent_session_actions).contentDescription
                )
                assertEquals(1, activeRow.findViewById<TextView>(R.id.text_agent_session_title).maxLines)
                assertEquals(2, activeRow.findViewById<TextView>(R.id.text_agent_session_preview).maxLines)
                assertEquals("AI 回复：之前的回答",
                    activeRow.findViewById<TextView>(R.id.text_agent_session_preview).text.toString())
                val actionButton = activeRow.findViewById<View>(R.id.button_agent_session_actions)
                assertEquals(View.VISIBLE, actionButton.visibility)
                val minTouchSize = (48f * activity.resources.displayMetrics.density).toInt()
                assertTrue(actionButton.width >= minTouchSize)
                assertTrue(actionButton.height >= minTouchSize)
                val marker = transientRow.findViewById<View>(R.id.view_agent_session_indicator)
                val density = activity.resources.displayMetrics.density
                assertEquals(Math.round(5f * density), marker.width)
                assertEquals(Math.round(46f * density), marker.height)
                assertEquals(2,
                    view.findViewById<ViewGroup>(R.id.button_agent_archived_sessions).childCount)
                view.findViewById<View>(R.id.button_agent_archived_sessions).performClick()
                assertTrue(agent.showingArchivedSessionsForTest())
                assertEquals(context.getString(R.string.agent_archived_sessions_title),
                    view.findViewById<TextView>(R.id.text_agent_sessions_title).text.toString())
                val archivedRecycler = view.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                assertEquals("archived old empty rows stay out of history",
                    0, archivedRecycler.adapter!!.itemCount)
                assertNotNull(DatabaseHelper(context).use {
                    it.getAiChatSessionAcrossLedgers(archivedEmpty)
                })
            }
        }
    }

    @Test
    fun sessionActionMenusKeepDrawerSessionAndLedgerForCurrentAndOtherLedgerRows() {
        val currentSession = seedUsedSession()
        val homeLedgerId = requireNotNull(LedgerSession.getCurrentId(context))
        val (otherLedgerId, otherLedgerSession) = DatabaseHelper(context).use { helper ->
            val ledgerId = helper.addLedger("菜单所属账本")
            val sessionId = DatabaseHelper(context, ledgerId).use { other ->
                val id = other.addAiChatSession("另一账本会话", createdAt = 10_000L)
                other.addAiChatMessage(AiChatMessage(
                    sessionId = id,
                    role = AiChatRole.USER,
                    content = "这条会话属于另一本账本",
                    createdAt = 11_000L
                ))
                id
            }
            ledgerId to sessionId
        }
        LedgerSession.setCurrentId(context, homeLedgerId)
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, false)
        AiAssistantSettingsHelper.saveActiveSessionId(context, currentSession)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var drawerFirstPosition = -1
            var drawerScrollOffset = -1
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val root = agent.requireView()
                val drawer = root.findViewById<View>(R.id.layout_agent_session_drawer)
                root.findViewById<View>(R.id.button_agent_history).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val root = agent.requireView()
                val drawer = root.findViewById<View>(R.id.layout_agent_session_drawer)
                val recycler = root.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                assertEquals(
                    "currently open session is only visually promoted",
                    "既有会话",
                    requireNotNull(recycler.getChildAt(0))
                        .findViewById<TextView>(R.id.text_agent_session_title).text.toString()
                )
                drawerFirstPosition = (recycler.layoutManager as androidx.recyclerview.widget.LinearLayoutManager)
                    .findFirstVisibleItemPosition()
                drawerScrollOffset = recycler.computeVerticalScrollOffset()
                val otherRow = requireNotNull(findSessionRow(recycler, "另一账本会话"))
                otherRow.findViewById<View>(R.id.button_agent_session_actions).performClick()
                assertNotNull(agent.sessionActionSheetForTest())
                assertEquals(View.VISIBLE, drawer.visibility)
                assertEquals(currentSession, agent.currentSessionIdForTest())
                assertEquals(homeLedgerId, LedgerSession.getCurrentId(context))
                assertEquals(otherLedgerId,
                    DatabaseHelper(context).use {
                        it.getAiChatSessionAcrossLedgers(otherLedgerSession)?.ledgerId
                    })
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                requireNotNull(agent.sessionActionSheetForTest()).cancel()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals(View.VISIBLE,
                    agent.requireView().findViewById<View>(R.id.layout_agent_session_drawer).visibility)
                assertEquals(currentSession, agent.currentSessionIdForTest())
                assertEquals(homeLedgerId, LedgerSession.getCurrentId(context))

                val recycler = agent.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                assertEquals(drawerFirstPosition,
                    (recycler.layoutManager as androidx.recyclerview.widget.LinearLayoutManager)
                        .findFirstVisibleItemPosition())
                assertEquals(drawerScrollOffset, recycler.computeVerticalScrollOffset())
                val currentRow = requireNotNull(findSessionRow(recycler, "既有会话"))
                currentRow.findViewById<View>(R.id.button_agent_session_actions).performClick()
                assertNotNull(agent.sessionActionSheetForTest())
                assertEquals(View.VISIBLE,
                    agent.requireView().findViewById<View>(R.id.layout_agent_session_drawer).visibility)
                assertEquals(currentSession, agent.currentSessionIdForTest())
                assertEquals(homeLedgerId, LedgerSession.getCurrentId(context))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                requireNotNull(agent.sessionActionSheetForTest()).cancel()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val root = agent.requireView()
                val recycler = root.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                val currentRow = requireNotNull(findSessionRow(recycler, "既有会话"))
                assertTrue(currentRow.findViewById<View>(R.id.card_agent_session).performLongClick())
                assertNotNull(agent.sessionActionSheetForTest())
                assertEquals(View.VISIBLE,
                    root.findViewById<View>(R.id.layout_agent_session_drawer).visibility)
                assertEquals(currentSession, agent.currentSessionIdForTest())
                assertEquals(homeLedgerId, LedgerSession.getCurrentId(context))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                requireNotNull(agent.sessionActionSheetForTest()).cancel()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val root = agent.requireView()
                val recycler = root.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                val otherRow = requireNotNull(findSessionRow(recycler, "另一账本会话"))
                assertTrue(otherRow.findViewById<View>(R.id.card_agent_session)
                    .performAccessibilityAction(R.id.action_agent_session_actions, null))
                val sheet = requireNotNull(agent.sessionActionSheetForTest())
                clickText(requireNotNull(sheet.window).decorView,
                    activity.getString(R.string.agent_session_action_rename))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val renameDialog = requireNotNull(agent.sessionNameDialogForTest())
                val input = requireNotNull(findEditText(requireNotNull(renameDialog.window).decorView))
                input.setText("未切换账本的改名")
                renameDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val root = agent.requireView()
                assertEquals("未切换账本的改名", DatabaseHelper(context, otherLedgerId).use {
                    it.getAiChatSessionById(otherLedgerSession)?.title
                })
                assertEquals(View.VISIBLE,
                    root.findViewById<View>(R.id.layout_agent_session_drawer).visibility)
                assertEquals(currentSession, agent.currentSessionIdForTest())
                assertEquals(homeLedgerId, LedgerSession.getCurrentId(context))
            }
            var actionSheetRoot: View? = null
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val recycler = agent.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                requireNotNull(findSessionRow(recycler, "既有会话"))
                    .findViewById<View>(R.id.button_agent_session_actions).performClick()
                val sheet = requireNotNull(agent.sessionActionSheetForTest())
                actionSheetRoot = requireNotNull(sheet.window).decorView
            }
            val focusedSheet = WindowFocusWait.waitForFocusedWindowWithText(
                context.getString(R.string.agent_session_action_rename),
                "session action sheet"
            )
            assertEquals("session action sheet owns window focus before system Back",
                actionSheetRoot, focusedSheet.root)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            WindowFocusWait.waitForWindowDetached(
                requireNotNull(actionSheetRoot), "session action sheet"
            )
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertNull(agent.sessionActionSheetForTest())
                assertEquals(View.VISIBLE,
                    agent.requireView().findViewById<View>(R.id.layout_agent_session_drawer).visibility)
                assertEquals(currentSession, agent.currentSessionIdForTest())
                assertEquals(homeLedgerId, LedgerSession.getCurrentId(context))
            }
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val recycler = agent.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                requireNotNull(findSessionRow(recycler, "未切换账本的改名"))
                    .findViewById<View>(R.id.card_agent_session).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals(otherLedgerSession, agent.currentSessionIdForTest())
                assertEquals(otherLedgerId, LedgerSession.getCurrentId(context))
                assertFalse(agent.sessionDrawerOpenForTest())
                agent.requireView().findViewById<View>(R.id.button_agent_history).performClick()
                val recycler = agent.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions
                )
                assertEquals(
                    "switching without a new message returns to real-message time order",
                    "未切换账本的改名",
                    requireNotNull(recycler.getChildAt(0))
                        .findViewById<TextView>(R.id.text_agent_session_title).text.toString()
                )
            }
        }
    }

    @Test
    fun manualSessionActionsRenameArchiveUndoUnarchiveAndConfirmedDelete() {
        val active = seedUsedSession()
        val archivedId = DatabaseHelper(context).use { helper ->
            val id = helper.addAiChatSession("已归档会话", createdAt = 1_000L)
            helper.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.USER, content = "归档内容", createdAt = 1_200L
            ))
            assertTrue(helper.archiveAiChatSession(id, 2_000L))
            id
        }
        val deleteTarget = DatabaseHelper(context).use { helper ->
            val id = helper.addAiChatSession("待删除会话", createdAt = 1_000L)
            helper.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.USER, content = "待删内容", createdAt = 1_300L
            ))
            id
        }
        DatabaseHelper(context).use { helper ->
            val ledgerId = requireNotNull(helper.getCurrentLedger()).id
            helper.addAsset(Asset(name = "保留钱包", amount = 50.0))
            helper.addRecord(Record(date = "2026-12-01", amount = 5.0, category = "餐饮", type = 0))
            AiRecordAuditStore(helper.writableDatabase).propose(
                "ui-delete-audit", deleteTarget, ledgerId, "provider", "model",
                "create_record", null, "fp"
            )
        }
        val originalUpdatedAt = DatabaseHelper(context).use {
            requireNotNull(it.getAiChatSessionById(active)).updatedAt
        }
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, false)
        AiAssistantSettingsHelper.saveActiveSessionId(context, active)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals(active, agent.currentSessionIdForTest())
            }

            // Long-press style sheet keeps rename and renames without touching message time.
            clickSessionAction(scenario, active, R.string.agent_session_action_rename)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.sessionNameDialogForTest())
                val input = requireNotNull(findEditText(requireNotNull(dialog.window).decorView))
                input.setText("改名后的会话")
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                val renamed = requireNotNull(helper.getAiChatSessionById(active))
                assertEquals("改名后的会话", renamed.title)
                assertEquals(originalUpdatedAt, renamed.updatedAt)
            }

            // Archiving the current session switches safely; the short undo restores with grace.
            clickSessionAction(scenario, active, R.string.agent_session_action_archive)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertNotEquals(active, agent.currentSessionIdForTest())
                assertNotNull(agent.sessionUndoSnackbarForTest())
            }
            DatabaseHelper(context).use { helper ->
                val archived = requireNotNull(helper.getAiChatSessionById(active))
                assertTrue(archived.isArchived)
                assertEquals(originalUpdatedAt, archived.updatedAt)
                assertEquals(listOf("之前的问题", "之前的回答"),
                    helper.getAiChatMessages(active).map { it.content })
            }
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val snackbar = requireNotNull(agent.sessionUndoSnackbarForTest())
                clickText(snackbar.view, activity.getString(R.string.agent_session_archive_undo))
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                val restored = requireNotNull(helper.getAiChatSessionById(active))
                assertFalse(restored.isArchived)
                assertTrue(restored.restoredAt > 0L)
                assertEquals(originalUpdatedAt, restored.updatedAt)
            }

            // Archived entry lists archived sessions; actions there include rename/unarchive/delete.
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val view = agent.requireView()
                val drawer = view.findViewById<View>(R.id.layout_agent_session_drawer)
                if (drawer.visibility != View.VISIBLE) {
                    view.findViewById<View>(R.id.button_agent_history).performClick()
                }
                view.findViewById<View>(R.id.button_agent_archived_sessions).performClick()
                assertTrue(agent.showingArchivedSessionsForTest())
                val recycler = view.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    R.id.recycler_agent_sessions)
                assertEquals(1, recycler.adapter!!.itemCount)
            }
            clickSessionAction(scenario, archivedId, R.string.agent_session_action_rename)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.sessionNameDialogForTest())
                val input = requireNotNull(findEditText(requireNotNull(dialog.window).decorView))
                input.setText("归档改名")
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                val renamed = requireNotNull(helper.getAiChatSessionById(archivedId))
                assertEquals("归档改名", renamed.title)
                assertTrue(renamed.isArchived)
                assertEquals(listOf("归档内容"), helper.getAiChatMessages(archivedId).map { it.content })
            }
            clickSessionAction(scenario, archivedId, R.string.agent_session_action_unarchive)
            DatabaseHelper(context).use { helper ->
                val restored = requireNotNull(helper.getAiChatSessionById(archivedId))
                assertFalse(restored.isArchived)
                assertTrue(restored.restoredAt > 0L)
                assertEquals("归档改名", restored.title)
            }

            // Delete requires the native confirmation and keeps records/assets/audit untouched.
            clickSessionAction(scenario, deleteTarget, R.string.agent_session_action_delete)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val dialog = requireNotNull(agent.sessionDeleteDialogForTest())
                val message = dialog.findViewById<TextView>(android.R.id.message)?.text?.toString().orEmpty()
                assertEquals(context.getString(R.string.agent_session_delete_message, "待删除会话"), message)
                DatabaseHelper(context).use { helper ->
                    assertNotNull("session must exist before confirmation", helper.getAiChatSessionById(deleteTarget))
                }
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                assertNotNull(helper.getAiChatSessionById(deleteTarget))
            }
            clickSessionAction(scenario, deleteTarget, R.string.agent_session_action_delete)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                requireNotNull(agent.sessionDeleteDialogForTest())
                    .getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                assertNull(helper.getAiChatSessionById(deleteTarget))
                assertTrue(helper.getAiChatMessages(deleteTarget).isEmpty())
                assertEquals(1, helper.getAllRecords().size)
                assertEquals(1, helper.getAllAssets().size)
                assertEquals("proposed", AiRecordAuditStore(helper.writableDatabase).state("ui-delete-audit"))
            }
        }
    }

    @Test
    fun deletingCurrentSessionClearsDraftAndCancelsInFlightWithStaleCallbackIgnored() {
        val sender = ManualSender()
        AgentFragment.senderFactory = { sender }
        val original = seedUsedSession()
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, false)
        AiAssistantSettingsHelper.saveActiveSessionId(context, original)
        var deletedInFlight = 0L
        var staleCallback: ((MiniMaxChatResult) -> Unit)? = null

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            clickAiEntry(scenario)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertEquals(original, agent.currentSessionIdForTest())
                agent.setComposerTextForTest("未发送草稿")
            }
            clickSessionAction(scenario, original, R.string.agent_session_action_delete)
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                requireNotNull(agent.sessionDeleteDialogForTest())
                    .getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertNotEquals(original, agent.currentSessionIdForTest())
                assertEquals("", agent.requireView().findViewById<EditText>(R.id.edit_agent_message).text.toString())
                DatabaseHelper(context).use { helper ->
                    assertNull(helper.getAiChatSessionById(original))
                }
                agent.setComposerTextForTest("进行中的问题")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                assertTrue(agent.isSending)
                deletedInFlight = agent.currentSessionIdForTest()
                staleCallback = requireNotNull(sender.callback)
                agent.deleteSessionForTest(deletedInFlight)
                assertFalse(agent.isSending)
                assertNotEquals(deletedInFlight, agent.currentSessionIdForTest())
                assertEquals(1, sender.cancelCount)
            }
            instrumentation.runOnMainSync {
                staleCallback?.invoke(MiniMaxChatResult.StreamingDone("延迟回答"))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container) as AgentFragment
                val current = agent.currentSessionIdForTest()
                DatabaseHelper(context).use { helper ->
                    assertNull(helper.getAiChatSessionById(deletedInFlight))
                    assertTrue(helper.getAiChatMessages(current).isEmpty())
                }
            }
        }
    }
}
