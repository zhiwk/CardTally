package com.example.cardtally

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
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
import com.example.cardtally.ai.AiChatArchivePolicy
import com.example.cardtally.ai.AiChatAutoArchiveSettings
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.ai.AiRecordAssistant
import com.example.cardtally.ai.AiRecordAnalysis
import com.example.cardtally.ai.AiVisionImageProcessor
import com.example.cardtally.ai.OkHttpRecordToolTransport
import com.example.cardtally.ai.RecordClarificationProtocol
import com.example.cardtally.ai.RecordToolCallHandle
import com.example.cardtally.ai.RecordToolClient
import com.example.cardtally.ai.RecordToolProtocol
import com.example.cardtally.ai.RecordToolTransport
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiClarificationField
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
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
import com.example.cardtally.util.AiChatThumbnailStore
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.io.File
import android.media.ExifInterface
import android.util.Base64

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
    private var originalDirectorySharingPreference = true
    private var originalContextSettings = AiContextSettings()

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
        private val visionCallbacks = mutableListOf<(MiniMaxChatResult) -> Unit>()
        val visionArrived = CountDownLatch(1)
        var cancelCount = 0
            private set
        var visionMessages: List<AiChatMessage>? = null
            private set
        var visionDataUrl: String? = null
            private set
        var visionSystemPrompt: String? = null
            private set

        override fun sendChat(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            callbacks.add(callback)
            return MiniMaxRequestHandle { cancelCount++ }
        }

        override fun sendVisionChat(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            imageDataUrl: String,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            visionMessages = messages.toList()
            visionDataUrl = imageDataUrl
            visionCallbacks.add(callback)
            visionArrived.countDown()
            return MiniMaxRequestHandle { cancelCount++ }
        }

        override fun sendVisionChatWithPrompt(
            config: MiniMaxConfig,
            messages: List<AiChatMessage>,
            imageDataUrl: String,
            systemPrompt: String,
            callback: (MiniMaxChatResult) -> Unit
        ): MiniMaxRequestHandle {
            visionSystemPrompt = systemPrompt
            return sendVisionChat(config, messages, imageDataUrl, callback)
        }

        fun emit(result: MiniMaxChatResult) {
            callbacks.last().invoke(result)
        }

        fun emit(index: Int, result: MiniMaxChatResult) {
            callbacks[index].invoke(result)
        }

        fun emitVision(result: MiniMaxChatResult) {
            visionCallbacks.last().invoke(result)
        }
    }

    private class RecordingToolTransport : RecordToolTransport {
        data class Request(
            val allowWrites: Boolean,
            val allowRecordRows: Boolean,
            val allowAggregate: Boolean,
            val allowRecordOptions: Boolean,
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
            allowRecordRows: Boolean,
            allowAggregate: Boolean,
            allowRecordOptions: Boolean,
            callback: (RecordToolClient.Result) -> Unit
        ): RecordToolCallHandle {
            requests.add(Request(
                allowWrites, allowRecordRows, allowAggregate, allowRecordOptions,
                config, JSONArray(messages.toString()), callback
            ))
            return RecordToolCallHandle { cancelCount++ }
        }

        fun respond(index: Int, result: RecordToolClient.Result) {
            requests[index].callback(result)
        }
    }

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        originalDirectorySharingPreference =
            AiAssistantSettingsHelper.getTextDirectorySharingPreference(context)
        originalContextSettings = AiAssistantSettingsHelper.getContextSettings(context)
        com.example.cardtally.util.AiChatThumbnailCoordinator.clearPendingForTest()
        context.deleteDatabase("CardTally.db")
        AiChatThumbnailStore.directory(context).deleteRecursively()
        AiAssistantSettingsHelper.saveActiveSessionId(context, 0L)
        AiAssistantSettingsHelper.saveAutoArchiveSettings(
            context, AiChatAutoArchiveSettings(enabled = false, days = AiChatArchivePolicy.DEFAULT_DAYS)
        )
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, false)
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, false)
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "test-model",
            requestUrl = "https://service.example/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, true)
    }

    @After
    fun tearDown() {
        AiRecordAssistant.analysisWorkerTestHook = null
        AgentFragment.senderFactory = { com.example.cardtally.network.MiniMaxClient() }
        AgentFragment.recordTransportFactory = { OkHttpRecordToolTransport() }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, false)
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(
            context, originalDirectorySharingPreference
        )
        AiAssistantSettingsHelper.saveContextSettings(context, originalContextSettings)
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, true)
        AiAssistantSettingsHelper.saveAutoArchiveSettings(
            context, AiChatAutoArchiveSettings(enabled = true, days = AiChatArchivePolicy.DEFAULT_DAYS)
        )
        AiAssistantSettingsHelper.resetAssistantPrompt(context)
        AiAssistantSettingsHelper.saveApiKey(context, "")
        AiAssistantSettingsHelper.saveAiAssistantEnabled(context, false)
        com.example.cardtally.util.AiChatThumbnailCoordinator.clearPendingForTest()
        AiChatThumbnailStore.directory(context).deleteRecursively()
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

    private fun waitForExpandedQueryCard(
        recycler: RecyclerView,
        timeoutMs: Long = 10_000L
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no RecyclerView state inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            instrumentation.waitForIdleSync()
            var ready = false
            var state = ""
            instrumentation.runOnMainSync {
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val toggleRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.row_ai_query_toggle) != null
                }
                val toggle = toggleRow?.findViewById<View>(R.id.row_ai_query_toggle)
                val expandedRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.text_ai_query_card_count) != null
                }
                val card = expandedRow?.findViewById<View>(R.id.layout_ai_query_card)
                val count = expandedRow?.findViewById<View>(R.id.text_ai_query_card_count)
                val itemPosition = toggleRow?.let(recycler::getChildAdapterPosition)
                    ?: RecyclerView.NO_POSITION
                state = "children=${recycler.childCount} items=${recycler.adapter?.itemCount ?: -1} " +
                    "toggle=${toggle != null} toggleVisibility=${toggle?.visibility ?: -1} " +
                    "itemPosition=$itemPosition count=${count != null} " +
                    "countVisibility=${count?.visibility ?: -1} cardVisibility=${card?.visibility ?: -1} " +
                    "recyclerLayoutRequested=${recycler.isLayoutRequested} " +
                    "rowLayoutRequested=${toggleRow?.isLayoutRequested ?: false} " +
                    "computingLayout=${recycler.isComputingLayout}"
                ready = count != null &&
                    count.visibility == View.VISIBLE &&
                    count.isShown &&
                    count.isLaidOut &&
                    card != null &&
                    card.visibility == View.VISIBLE &&
                    toggle != null &&
                    toggle.isShown &&
                    toggleRow != null &&
                    toggleRow.isLaidOut &&
                    !toggleRow.isLayoutRequested &&
                    !recycler.isLayoutRequested &&
                    !recycler.isComputingLayout
            }
            if (ready) return
            lastState = state
            Thread.sleep(25L)
        }
        throw AssertionError(
            "Expanded query card did not become visible within ${timeoutMs}ms: $lastState"
        )
    }

    private fun waitForRecyclerViewSettled(
        recycler: RecyclerView,
        timeoutMs: Long = 10_000L
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no RecyclerView state inspected"
        var stableReads = 0
        while (SystemClock.uptimeMillis() <= deadline) {
            instrumentation.waitForIdleSync()
            var ready = false
            instrumentation.runOnMainSync {
                val animatorRunning = recycler.itemAnimator?.isRunning == true
                lastState = "children=${recycler.childCount} " +
                    "items=${recycler.adapter?.itemCount ?: -1} " +
                    "computingLayout=${recycler.isComputingLayout} " +
                    "layoutRequested=${recycler.isLayoutRequested} animatorRunning=$animatorRunning"
                ready = !recycler.isComputingLayout &&
                    !recycler.isLayoutRequested &&
                    !animatorRunning
            }
            if (ready) {
                stableReads++
                if (stableReads >= 2) return
            } else {
                stableReads = 0
            }
            Thread.sleep(40L)
        }
        throw AssertionError(
            "RecyclerView did not settle within ${timeoutMs}ms: $lastState"
        )
    }

    private fun waitForAgentMessagesSettled(scenario: ActivityScenario<MainActivity>) {
        var recycler: RecyclerView? = null
        scenario.onActivity { activity ->
            val current = currentAgent(activity).requireView()
                .findViewById<RecyclerView>(R.id.recycler_agent_messages)
            val lastIndex = (current.adapter?.itemCount ?: 0) - 1
            if (lastIndex >= 0) current.scrollToPosition(lastIndex)
            recycler = current
        }
        waitForRecyclerViewSettled(requireNotNull(recycler))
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

    private fun syntheticVisionImageUri(): Uri {
        val file = File.createTempFile("vision-receipt-", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width) {
                    bitmap.setPixel(
                        x, y,
                        if (x < bitmap.width / 2) 0xFF101010.toInt() else 0xFFF0F0F0.toInt()
                    )
                }
            }
            file.outputStream().use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
            }
        } finally {
            bitmap.recycle()
        }
        return Uri.fromFile(file)
    }

    private fun syntheticExifJpeg(orientation: Int): File {
        val file = File.createTempFile("vision-orientation-", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width) {
                    bitmap.setPixel(x, y,
                        if (x < bitmap.width / 2) 0xFF101010.toInt() else 0xFFF0F0F0.toInt())
                }
            }
            file.outputStream().use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output))
            }
        } finally {
            bitmap.recycle()
        }
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return file
    }

    private fun hasExifApp1Segment(bytes: ByteArray): Boolean {
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return false
        var offset = 2
        while (offset + 3 < bytes.size) {
            if (bytes[offset] != 0xFF.toByte()) return false
            while (offset < bytes.size && bytes[offset] == 0xFF.toByte()) offset++
            if (offset >= bytes.size) return false
            val marker = bytes[offset++].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) return false
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (offset + 1 >= bytes.size) return false
            val segmentLength =
                ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            if (segmentLength < 2 || offset + segmentLength > bytes.size) return false
            if (marker == 0xE1 && segmentLength >= 8 &&
                bytes.copyOfRange(offset + 2, offset + 8)
                    .contentEquals(byteArrayOf(0x45, 0x78, 0x69, 0x66, 0, 0))
            ) return true
            offset += segmentLength
        }
        return false
    }

    @Test
    fun visionImageProcessorAppliesRotationAndMirrorThenDropsExif() {
        val rotated = syntheticExifJpeg(ExifInterface.ORIENTATION_ROTATE_90)
        val rotatedUrl = AiVisionImageProcessor.toDataUrl(
            context.contentResolver, Uri.fromFile(rotated)
        )
        val rotatedBytes = Base64.decode(rotatedUrl.substringAfter(','), Base64.DEFAULT)
        val rotatedBitmap = requireNotNull(BitmapFactory.decodeByteArray(rotatedBytes, 0, rotatedBytes.size))
        assertEquals(32, rotatedBitmap.width)
        assertEquals(48, rotatedBitmap.height)
        assertFalse("processed JPEG must not retain an EXIF APP1 segment",
            hasExifApp1Segment(rotatedBytes))
        rotatedBitmap.recycle()

        val mirrored = syntheticExifJpeg(ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
        val mirroredUrl = AiVisionImageProcessor.toDataUrl(
            context.contentResolver, Uri.fromFile(mirrored)
        )
        val mirroredBytes = Base64.decode(mirroredUrl.substringAfter(','), Base64.DEFAULT)
        val mirroredBitmap = requireNotNull(BitmapFactory.decodeByteArray(mirroredBytes, 0, mirroredBytes.size))
        assertTrue((mirroredBitmap.getPixel(4, 16) and 0xFF) > 180)
        assertTrue((mirroredBitmap.getPixel(43, 16) and 0xFF) < 80)
        assertFalse("mirrored processed JPEG must not retain an EXIF APP1 segment",
            hasExifApp1Segment(mirroredBytes))
        mirroredBitmap.recycle()
        val oversized = File.createTempFile("vision-too-large-", ".bin", context.cacheDir)
        oversized.outputStream().use { output ->
            val chunk = ByteArray(64 * 1024)
            repeat(257) { output.write(chunk) }
        }
        var rejectedOversizedInput = false
        try {
            AiVisionImageProcessor.toDataUrl(context.contentResolver, Uri.fromFile(oversized))
        } catch (_: IllegalArgumentException) {
            rejectedOversizedInput = true
        }
        assertTrue("input streams over the hard byte bound are rejected", rejectedOversizedInput)
        rotated.delete()
        mirrored.delete()
        oversized.delete()
    }

    @Test
    fun visionImageSendStartsFromSendTapAndCreatesOnlyLocalCandidateBeforeNativeReview() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        assertTrue(AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings()))
        assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, true)

        withAgentScenario(sender) { scenario ->
            scenario.onActivity { activity ->
                val fragment = currentAgent(activity)
                fragment.setVisionImageForTest(imageUri)
                assertEquals(
                    context.getString(
                        R.string.agent_image_preview_notice_with_directory,
                        AiAssistantSettingsHelper.serviceDestinationLabel(
                            AiAssistantSettingsHelper.getMiniMaxConfig(context)
                        )
                    ),
                    fragment.requireView().findViewById<TextView>(
                        R.id.text_agent_image_preview
                    ).text.toString()
                )
                fragment.setComposerTextForTest("Recognize this receipt")
                assertNull("selection and preview alone never send", sender.visionMessages)
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                assertEquals(0, DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id)
                })
            }
            instrumentation.waitForIdleSync()
            assertTrue(sender.visionArrived.await(10, TimeUnit.SECONDS))
            assertTrue(sender.visionDataUrl?.startsWith("data:image/jpeg;base64,") == true)
            assertEquals(
                context.getString(R.string.agent_image_directory_system_prompt),
                sender.visionSystemPrompt
            )
            assertTrue(
                sender.visionMessages?.singleOrNull()?.content
                    ?.contains("current_ledger_options") == true
            )
            instrumentation.runOnMainSync {
                sender.emitVision(MiniMaxChatResult.Success(
                    """```cardtally-clarification
                         {"version":1,"action":"create_record","type":0,"date":"2026-12-24",
                         "category_hint":"Dining",
                         "description":"Coffee","amount":"4.50","amount_hint":null,
                         "amount_approximate":false,"payment_hint":"Visa"}
                        ```""".trimIndent()
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = currentAgent(activity)
                var card = fragment.clarificationSnapshotForTest()
                assertNotNull("one validated local candidate is rendered", card)
                assertEquals("Coffee", card?.description)
                assertEquals("Dining", card?.categoryHint)
                assertEquals("Visa", card?.paymentHint)
                assertEquals(0, card?.type)
                assertEquals("4.50", card?.amount)
                assertNull("amount_hint:null must keep the clear vision amount exact", card?.amountHint)
                assertTrue("visual origin is only a local card flag", card?.isVisionCandidate == true)
                val emptySchema = """```cardtally-clarification
                    {"version":1,"action":"create_record","type":0,"date":"","category_hint":"",
                    "description":"","amount":"4.50","amount_hint":"","amount_approximate":false,
                    "payment_hint":""}
                    ```""".trimIndent()
                val parsedEmpty = RecordClarificationProtocol.parseVisionSuggestion(emptySchema)
                assertNotNull("empty optional fields are treated as unfilled", parsedEmpty)
                assertEquals("4.50", parsedEmpty?.amount)
                assertNull(parsedEmpty?.amountHint)
                val approximateSchema = """```cardtally-clarification
                    {"version":1,"action":"create_record","type":0,"amount":"4.50",
                    "amount_hint":null,"amount_approximate":true}
                    ```""".trimIndent()
                val parsedApproximate = RecordClarificationProtocol.parseVisionSuggestion(approximateSchema)
                assertNotNull(parsedApproximate)
                assertNull("explicit approximate=true must not be treated as exact", parsedApproximate?.amount)
                assertEquals("4.50", parsedApproximate?.amountHint)
                val conflictSchema = """```cardtally-clarification
                    {"version":1,"action":"create_record","type":0,"amount":"4.50",
                    "amount_hint":"5.00","amount_approximate":true}
                    ```""".trimIndent()
                assertNull("conflicting amount and hint must be rejected",
                    RecordClarificationProtocol.parseVisionSuggestion(conflictSchema))
                assertNull("text outside the single fence must be rejected",
                    RecordClarificationProtocol.parseVisionSuggestion(
                        "explanation\n" + approximateSchema
                    ))
                val cardView = requireNotNull(clarificationCardView(fragment))
                val editButton = requireNotNull(
                    cardView.findViewById<View>(R.id.button_ai_clarification_edit_recognized)
                )
                assertEquals(View.VISIBLE, editButton.visibility)
                editButton.performClick()
                val editSheet = requireNotNull(fragment.clarificationPickerForTest())
                assertTrue(editSheet.isShowing)
                listOf(
                    R.id.ai_clarification_edit_amount, R.id.ai_clarification_edit_date,
                    R.id.ai_clarification_edit_type, R.id.ai_clarification_edit_description,
                    R.id.ai_clarification_edit_category, R.id.ai_clarification_edit_asset
                ).forEach { assertNotNull(editSheet.window?.decorView?.findViewById<View>(it)) }
                assertTrue(
                    requireNotNull(editSheet.window?.decorView
                        ?.findViewById<View>(R.id.ai_clarification_edit_category)
                        ?.contentDescription).toString().contains("Dining")
                )
                assertTrue(
                    requireNotNull(editSheet.window?.decorView
                        ?.findViewById<View>(R.id.ai_clarification_edit_asset)
                        ?.contentDescription).toString().contains("Visa")
                )
                editSheet.window?.decorView?.findViewById<View>(
                    R.id.ai_clarification_edit_amount
                )?.performClick()
                val amountDialog = requireNotNull(fragment.clarificationDialogForTest())
                val amountInput = requireNotNull(
                    amountDialog.window?.decorView?.findViewById<EditText>(
                        R.id.edit_ai_clarification_amount
                    )
                )
                assertEquals("recognized amount can be edited from the compact menu", "4.50",
                    amountInput.text.toString())
                amountInput.setText("5.00")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val amountDialog = requireNotNull(currentAgent(activity).clarificationDialogForTest())
                amountDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = currentAgent(activity)
                var card = requireNotNull(fragment.clarificationSnapshotForTest())
                assertEquals("5.00", card.amount)
                requireNotNull(clarificationCardView(fragment))
                    .findViewById<View>(R.id.button_ai_clarification_edit_recognized).performClick()
                val typeEditSheet = requireNotNull(fragment.clarificationPickerForTest())
                typeEditSheet.window?.decorView
                    ?.findViewById<View>(R.id.ai_clarification_edit_type)?.performClick()
                val typeSheet = requireNotNull(fragment.clarificationPickerForTest())
                assertNull("image candidates never expose a transfer type",
                    typeSheet.window?.decorView?.findViewById<View>(R.id.ai_clarification_type_transfer))
                typeSheet.window?.decorView?.findViewById<View>(R.id.ai_clarification_type_income)
                    ?.performClick()
                card = requireNotNull(fragment.clarificationSnapshotForTest())
                assertEquals(1, card.type)
                assertNull("changing expense to income clears its incompatible category", card.categoryId)
                assertNull("changing type clears its incompatible image category hint", card.categoryHint)
                assertTrue("changing type clears vision category suggestions",
                    card.categorySuggestionIds.isEmpty() && card.categorySuggestionPaths.isEmpty())
                assertTrue(card.isVisionCandidate)
                requireNotNull(clarificationCardView(fragment))
                    .findViewById<View>(R.id.button_ai_clarification_edit_recognized).performClick()
                requireNotNull(fragment.clarificationPickerForTest()).window?.decorView
                    ?.findViewById<View>(R.id.ai_clarification_edit_type)?.performClick()
                val secondTypeSheet = requireNotNull(fragment.clarificationPickerForTest())
                secondTypeSheet.window?.decorView?.findViewById<View>(R.id.ai_clarification_type_expense)
                    ?.performClick()
                card = requireNotNull(fragment.clarificationSnapshotForTest())
                assertEquals(0, card.type)
                assertNull("switching income back to expense never auto-binds a category", card.categoryId)
                assertNull(card.categoryPath)
                assertNull(card.categoryHint)
                assertFalse(card.categorySuggested)
                assertTrue("switching back keeps suggestions cleared until the user chooses",
                    card.categorySuggestionIds.isEmpty() && card.categorySuggestionPaths.isEmpty())
                assertEquals("local edits did not send another model request", 1, sender.visionMessages?.size)
                assertTrue("candidate is not a record write", DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id) == 0
                })
                awaitUserThumbnail()
                val messages = DatabaseHelper(context).use { helper ->
                    val session = requireNotNull(helper.getAiChatSessions().lastOrNull())
                    helper.getAiChatMessages(session.id)
                }
                assertTrue(messages.none {
                    it.content.contains("cardtally-clarification") ||
                        it.content.contains("amount_approximate")
                })
                assertEquals("fixed success placeholder bubble is removed", "",
                    assistantTexts(fragment).last())
                val savedUser = messages.last { it.role == AiChatRole.USER }
                assertTrue(AiChatThumbnailStore.isValidToken(savedUser.localThumbnail))
                assertNotNull("successful visual send persists a private thumbnail",
                    AiChatThumbnailStore.file(context, savedUser.localThumbnail))
                File(requireNotNull(imageUri.path)).delete()
            }
        }
    }

    @Test
    fun visionDirectoryIsAttachedOnSendWhenSharedPreferenceEnabled() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        val testAssetId = DatabaseHelper(context).use {
            it.addAsset(Asset(name = "Synthetic wallet", type = 2, categoryLabel = "e-wallet"))
        }
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        assertTrue(AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings()))
        assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, true)

        withAgent(
            sender,
            action = { fragment ->
                fragment.setVisionImageForTest(imageUri)
                assertEquals(
                    context.getString(
                        R.string.agent_image_preview_notice_with_directory,
                        AiAssistantSettingsHelper.serviceDestinationLabel(
                            AiAssistantSettingsHelper.getMiniMaxConfig(context)
                        )
                    ),
                    fragment.requireView().findViewById<TextView>(
                        R.id.text_agent_image_preview
                    ).text.toString()
                )
                fragment.setComposerTextForTest("Recognize this receipt")
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            },
            between = {
                assertTrue(sender.visionArrived.await(10, TimeUnit.SECONDS))
                val payload = requireNotNull(sender.visionMessages?.singleOrNull()?.content)
                assertTrue(payload.contains("current_ledger_options"))
                assertTrue(payload.contains("Synthetic wallet"))
                assertTrue(payload.contains("a_"))
                assertTrue(payload.contains("c_"))
                assertFalse(payload.contains("\"id\":$testAssetId"))
                assertEquals(
                    context.getString(R.string.agent_image_directory_system_prompt),
                    sender.visionSystemPrompt
                )
            },
            assertion = { }
        )
    }

    @Test
    fun disabledDirectoryPreferenceOmitsDirectoryOnImageSend() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, false)

        withAgent(
            sender,
            action = { fragment ->
                fragment.setVisionImageForTest(imageUri)
                assertEquals(
                    context.getString(
                        R.string.agent_image_preview_notice_without_directory,
                        AiAssistantSettingsHelper.serviceDestinationLabel(
                            AiAssistantSettingsHelper.getMiniMaxConfig(context)
                        )
                    ),
                    fragment.requireView().findViewById<TextView>(
                        R.id.text_agent_image_preview
                    ).text.toString()
                )
                fragment.setComposerTextForTest("Recognize this receipt")
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            },
            between = {
                assertTrue(sender.visionArrived.await(10, TimeUnit.SECONDS))
                assertEquals("", sender.visionSystemPrompt)
                assertFalse(
                    sender.visionMessages?.singleOrNull()?.content
                        ?.contains("current_ledger_options") == true
                )
            },
            assertion = {
                assertFalse(AiAssistantSettingsHelper.getTextDirectorySharingPreference(context))
            }
        )
    }

    @Test
    fun oversizedDirectoryDoesNotSendButStillPersistsTheSentImageThumbnail() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, true)
        assertTrue(AiAssistantSettingsHelper.saveContextSettings(
            context, AiContextSettings(windowTokens = 1_024)
        ))
        DatabaseHelper(context).use { helper ->
            repeat(40) { index ->
                assertTrue(
                    helper.addCategory(Category(
                        name = "超限目录选项${index}完整分类名称范围校验",
                        type = 0
                    )) > 0L
                )
            }
            val payload = com.example.cardtally.ai.AiRecordLocalDirectory.current(helper)
                .visionPayload()
            assertTrue(
                com.example.cardtally.ai.AiContextPolicy.estimateTokens(payload) > 256
            )
        }

        withAgent(
            sender,
            action = { fragment ->
                fragment.setVisionImageForTest(imageUri)
                fragment.setComposerTextForTest("Recognize this receipt")
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            },
            between = {
                val savedUser = awaitUserThumbnail()
                assertTrue(AiChatThumbnailStore.isValidToken(savedUser.localThumbnail))
                assertNotNull(
                    "oversized directory rejection keeps the locally sent image thumbnail",
                    AiChatThumbnailStore.file(context, savedUser.localThumbnail)
                )
                assertNull(
                    "oversized directory must prevent any vision request",
                    sender.visionMessages
                )
                instrumentation.waitForIdleSync()
            },
            assertion = { fragment ->
                assertTrue(
                    assistantTexts(fragment).any {
                        it.contains(context.getString(R.string.agent_image_directory_too_large))
                    }
                )
                assertTrue(DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id) == 0
                })
                File(requireNotNull(imageUri.path)).delete()
            }
        )
    }

    @Test
    fun visionImageRemoveAndStopDropLateResponseWithoutWriteOrRawHistory() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        lateinit var activeFragment: AgentFragment

        withAgent(
            sender,
            action = { fragment ->
                activeFragment = fragment
                fragment.setVisionImageForTest(imageUri)
                fragment.requireView().findViewById<View>(R.id.button_agent_image_remove).performClick()
                assertFalse(fragment.hasSelectedVisionImageForTest())
                fragment.setComposerTextForTest("")
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                assertNull("removing the image cannot trigger a vision request", sender.visionMessages)
                assertTrue(
                    "removing an unsent image and submitting an empty draft leaves no empty session",
                    DatabaseHelper(context).use { it.getAiChatSessions().isEmpty() }
                )
                fragment.setVisionImageForTest(imageUri)
                fragment.setComposerTextForTest("Recognize this receipt")
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            },
            between = {
                assertTrue(sender.visionArrived.await(10, TimeUnit.SECONDS))
                instrumentation.runOnMainSync {
                    activeFragment.forceStopForTest()
                    sender.emitVision(MiniMaxChatResult.Success(
                        "RAW_MODEL_TEXT_MUST_NOT_PERSIST\n```cardtally-clarification\n" +
                            """{"version":1,"action":"create_record","type":0}""" + "\n```"
                    ))
                }
            },
            assertion = { fragment ->
                val savedUser = awaitUserThumbnail()
                assertNull(fragment.clarificationSnapshotForTest())
                assertTrue(assistantTexts(fragment).none { it.contains("RAW_MODEL_TEXT_MUST_NOT_PERSIST") })
                assertTrue("stopped send keeps only the confirmed private user thumbnail",
                    AiChatThumbnailStore.isValidToken(savedUser.localThumbnail) &&
                        AiChatThumbnailStore.file(context, savedUser.localThumbnail) != null)
                assertTrue(DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id) == 0
                })
                File(requireNotNull(imageUri.path)).delete()
            }
        )
    }

    @Test
    fun visionResponseAfterConfigurationSwitch_isDiscardedWithoutCandidateOrWrite() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgent(
            sender,
            action = { fragment ->
                fragment.setVisionImageForTest(imageUri)
                fragment.setComposerTextForTest("Recognize this receipt")
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            },
            between = {
                assertTrue(sender.visionArrived.await(10, TimeUnit.SECONDS))
                AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
                    apiKey = "replacement-test-key",
                    model = "text-only-test-model",
                    requestUrl = "https://text.example/v1/chat/completions"
                ))
                instrumentation.runOnMainSync {
                    sender.emitVision(MiniMaxChatResult.Success(
                        """```cardtally-clarification
                            {"version":1,"action":"create_record","type":0,"description":"STALE_CANDIDATE"}
                            ```""".trimIndent()
                    ))
                }
            },
            assertion = { fragment ->
                val savedUser = awaitUserThumbnail()
                assertNull("stale visual response must not activate a card", fragment.clarificationSnapshotForTest())
                assertTrue(assistantTexts(fragment).none { it.contains("STALE_CANDIDATE") })
                assertTrue(assistantTexts(fragment).last()
                    .contains(context.getString(R.string.agent_image_recognition_failed)))
                assertTrue("failed recognition still keeps the sent user image thumbnail",
                    AiChatThumbnailStore.isValidToken(savedUser.localThumbnail) &&
                        AiChatThumbnailStore.file(context, savedUser.localThumbnail) != null)
                assertTrue(DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id) == 0
                })
                File(requireNotNull(imageUri.path)).delete()
            }
        )
    }

    @Test
    fun visionApproximateUserNoteKeepsRecognizedAmountUnconfirmed() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        withAgent(
            sender,
            action = { fragment ->
                fragment.setVisionImageForTest(imageUri)
                fragment.setComposerTextForTest("Recognize this receipt, about 6")
                fragment.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            },
            between = {
                assertTrue(sender.visionArrived.await(10, TimeUnit.SECONDS))
                instrumentation.runOnMainSync {
                    sender.emitVision(MiniMaxChatResult.Success(
                        """```cardtally-clarification
                            {"version":1,"action":"create_record","type":0,"amount":"6.00"}
                            ```""".trimIndent()
                    ))
                }
            },
            assertion = { fragment ->
                awaitUserThumbnail()
                val card = requireNotNull(fragment.clarificationSnapshotForTest())
                assertNull("user approximate wording must not become a confirmed amount", card.amount)
                assertEquals("6.00", card.amountHint)
                assertTrue(DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id) == 0
                })
                File(requireNotNull(imageUri.path)).delete()
            }
        )
    }

    @Test
    fun visionCategoryHintRowOpensLocalPickerSelectsLeafAndUnlocksPreview() {
        val sender = CapturingSender()
        val imageUri = syntheticVisionImageUri()
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key-no-network",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/v1/chat/completions"
        ))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        val today = DatabaseHelper(context).use { it.getCurrentDate() }
        val customCategoryId = DatabaseHelper(context).use {
            it.addCategory(Category(name = "复核自定义叶子", type = 0))
        }
        withAgentScenario(sender) { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setVisionImageForTest(imageUri)
                agent.setComposerTextForTest("Recognize this receipt")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            assertTrue(sender.visionArrived.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                sender.emitVision(MiniMaxChatResult.Success(
                    """```cardtally-clarification
                        {"version":1,"action":"create_record","type":0,"date":"$today",
                        "category_hint":"餐饮美食","description":"包装大米","amount":"12.50",
                        "amount_hint":null,"amount_approximate":false}
                        ```""".trimIndent()
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(0, card.type)
                assertNull("recognized hint must not bind a local category", card.categoryId)
                assertTrue(card.missingFields().contains(AiClarificationField.CATEGORY))
                assertTrue(card.categorySuggestionPaths.isNotEmpty())
                assertTrue("packaged rice must not suggest dining",
                    card.categorySuggestionPaths.none { it.contains("餐饮") })
                val cardView = requireNotNull(clarificationCardView(agent))
                val categoryRow = requireNotNull(
                    clarificationFieldRow(cardView, context.getString(R.string.ai_clarification_field_category))
                )
                assertTrue(categoryRow.isClickable)
                assertTrue(categoryRow.isFocusable)
                categoryRow.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val picker = requireNotNull(currentAgent(activity).clarificationPickerForTest())
                assertTrue(picker.isShowing)
                val recycler = requireNotNull(
                    picker.window?.decorView?.findViewById<RecyclerView>(
                        R.id.recycler_ai_clarification_categories
                    )
                )
                val firstRoot = requireNotNull(recycler.getChildAt(0))
                val firstName = firstRoot.findViewById<TextView>(R.id.text_parent_name)
                    .text.toString()
                assertEquals("local retail candidates rank first despite the dining platform hint",
                    "日用购物", firstName)
                picker.cancel()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertNull("cancelled category picker keeps the original card",
                    requireNotNull(agent.clarificationSnapshotForTest()).categoryId)
                val cardView = requireNotNull(clarificationCardView(agent))
                requireNotNull(
                    clarificationFieldRow(cardView, context.getString(R.string.ai_clarification_field_category))
                ).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val picker = requireNotNull(currentAgent(activity).clarificationPickerForTest())
                val search = requireNotNull(
                    picker.window?.decorView?.findViewById<EditText>(
                        R.id.edit_ai_clarification_category_search
                    )
                )
                search.setText("复核自定义叶子")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val picker = requireNotNull(currentAgent(activity).clarificationPickerForTest())
                val recycler = requireNotNull(
                    picker.window?.decorView?.findViewById<RecyclerView>(
                        R.id.recycler_ai_clarification_categories
                    )
                )
                val root = requireNotNull(recycler.getChildAt(0))
                root.findViewById<View>(R.id.record_category_group_header).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val updated = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(customCategoryId, updated.categoryId)
                assertNull(updated.categoryHint)
                assertEquals(1, updated.missingFields().size)
                val cardView = requireNotNull(clarificationCardView(agent))
                assertFalse(cardView.findViewById<View>(R.id.button_ai_clarification_preview).isEnabled)
                val assetRow = requireNotNull(
                    clarificationFieldRow(cardView, context.getString(R.string.ai_clarification_field_asset))
                )
                assertEquals(
                    View.GONE,
                    assetRow.findViewById<View>(R.id.text_ai_clarification_field_secondary).visibility
                )
                assetRow.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val picker = requireNotNull(currentAgent(activity).childFragmentManager
                    .findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG))
                val none = requireNotNull(
                    picker.requireView().findViewById<View>(R.id.button_record_asset_none)
                )
                assertEquals(
                    context.getString(R.string.ai_preview_edit_unlinked),
                    none.findViewById<TextView>(R.id.text_default_asset_name).text.toString()
                )
                none.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertTrue(card.isComplete())
                assertTrue(card.assetResolved)
                assertNull(card.assetId)
                assertTrue(clarificationCardView(agent)!!
                    .findViewById<View>(R.id.button_ai_clarification_preview).isEnabled)
                assertEquals("local edits never send another vision request", 1, sender.visionMessages?.size)
                assertTrue(DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id) == 0
                })
                awaitUserThumbnail()
            }
        }
        File(requireNotNull(imageUri.path)).delete()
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

    private fun findViewWithText(root: View, text: String): View? {
        if (root is TextView && root.text?.toString() == text) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findViewWithText(root.getChildAt(index), text)?.let { return it }
            }
        }
        return null
    }

    private fun clarificationCardViews(fragment: AgentFragment): List<View> {
        val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
        return (0 until recycler.childCount)
            .map { recycler.getChildAt(it) }
            .filter { it.findViewById<View>(R.id.layout_ai_clarification_card) != null }
    }

    private fun clarificationCardView(fragment: AgentFragment): View? =
        clarificationCardViews(fragment).firstOrNull()

    private fun clarificationFieldRow(cardView: View, label: String): View? {
        val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
            ?: return null
        return (0 until fields.childCount)
            .map { fields.getChildAt(it) }
            .firstOrNull {
                it.findViewById<TextView>(R.id.text_ai_clarification_field_label)
                    ?.text?.toString() == label
            }
    }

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

    private fun aggregateToolReply(arguments: JSONObject) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "",
            listOf(RecordToolProtocol.Call("aggregate-call", "analyze_records", arguments.toString()))
        )
    )

    private fun localMerchantClarificationReply(date: String) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "```cardtally-clarification\n" +
                JSONObject()
                    .put("version", 1)
                    .put("action", "create_record")
                    .put("date", date)
                    .put("description", "买药")
                    .put("amount", "6.00")
                    .put("amount_approximate", true)
                    .toString() +
                "\n```",
            emptyList()
        )
    )

    private fun awaitToolRequests(
        transport: RecordingToolTransport,
        expectedCount: Int,
        timeoutMs: Long = 10_000L
    ) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (transport.requests.size < expectedCount && SystemClock.elapsedRealtime() < deadline) {
            instrumentation.waitForIdleSync()
            Thread.sleep(10L)
        }
        assertEquals("timed out waiting for local analysis continuation", expectedCount, transport.requests.size)
    }

    private fun awaitUserThumbnail(timeoutMs: Long = 10_000L): AiChatMessage {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val found = DatabaseHelper(context).use { helper ->
                val session = helper.getAiChatSessions().maxByOrNull { it.updatedAt }
                    ?: return@use null
                helper.getAiChatMessages(session.id).lastOrNull {
                    it.role == AiChatRole.USER && !it.localThumbnail.isNullOrBlank()
                }
            }
            if (found != null) return found
            if (SystemClock.elapsedRealtime() >= deadline) break
            Thread.sleep(20L)
        }
        throw AssertionError("timed out waiting for the sent-image thumbnail")
    }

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

    private fun transferClarificationReply(
        date: String,
        amount: String? = null,
        type: Int = 2,
        assetId: Long? = null,
        destinationAssetId: Long? = null
    ) = RecordToolClient.Result.Success(
        RecordToolProtocol.Reply(
            "```cardtally-clarification\n" +
                JSONObject()
                    .put("version", 1)
                    .put("action", "create_record")
                    .put("type", type)
                    .put("date", date)
                    .apply {
                        amount?.let { put("amount", it) }
                        assetId?.let { put("asset_id", it) }
                        destinationAssetId?.let { put("destination_asset_id", it) }
                    }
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
        val focusedWindows = roots.count { it.hasWindowFocus() }
        val base = "windows=${roots.size} focusedWindows=$focusedWindows confirmButtons=${matches.size}"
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
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no window inspected"
        var clickedWindow: ConfirmWindow? = null
        var clickHandled: Boolean? = null
        while (SystemClock.uptimeMillis() <= deadline) {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val roots = activeWindowRoots()
                val matches = confirmWindowsOnMainThread()
                lastState = confirmWindowState(matches, roots)
                if (matches.size == 1) {
                    val active = matches[0]
                    if (active.root.hasWindowFocus() &&
                        active.root.isAttachedToWindow &&
                        !active.root.isLayoutRequested &&
                        active.button.isShown &&
                        active.button.isEnabled &&
                        active.button.isLaidOut &&
                        active.button.width > 0 &&
                        active.button.height > 0
                    ) {
                        clickHandled = active.button.performClick()
                        clickedWindow = active
                    }
                }
            }
            if (clickHandled != null) break
            Thread.sleep(25L)
        }
        assertTrue(
            "Confirmation dialog did not become focused and ready to click within ${timeoutMs}ms: " +
                lastState,
            clickHandled != null
        )
        assertTrue(
            "confirmation positive button must handle the click: $lastState",
            clickHandled == true
        )
        waitForConfirmationClosed(requireNotNull(clickedWindow), timeoutMs)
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
                state = "windows=${roots.size} " +
                    "focusedWindows=${roots.count { it.hasWindowFocus() }} " +
                    "confirmButtons=${remaining} " +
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
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, false)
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
                assertTrue(
                    "pre-send configuration validation does not persist an empty session",
                    DatabaseHelper(context).use { it.getAiChatSessions().isEmpty() }
                )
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
    fun recordSendWithDefaultDirectorySharingNeedsNoConsentPrompt() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        assertTrue(AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings()))
        assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, true)
        assertTrue(AiAssistantSettingsHelper.getRecordToolsEnabled(context))
        assertTrue(AiAssistantSettingsHelper.getTextDirectorySharingPreference(context))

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
            assertTrue(
                "default-on directory sharing attaches eligible record options without a consent prompt",
                transport.requests[0].messages.toString().contains("current_ledger_options")
            )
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
            var replyRecycler: RecyclerView? = null
            scenario.onActivity { activity ->
                replyRecycler = currentAgent(activity).requireView()
                    .findViewById(R.id.recycler_agent_messages)
            }
            waitForRecyclerViewSettled(requireNotNull(replyRecycler))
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

                row.findViewById<View>(R.id.row_ai_reply_toggle).performClick()
            }
            instrumentation.waitForIdleSync()
            waitForRecyclerViewSettled(requireNotNull(replyRecycler))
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
            var deleteReplyRecycler: RecyclerView? = null
            scenario.onActivity { activity ->
                deleteReplyRecycler = currentAgent(activity).requireView()
                    .findViewById(R.id.recycler_agent_messages)
            }
            waitForRecyclerViewSettled(requireNotNull(deleteReplyRecycler))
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
                attachedRow.findViewById<View>(R.id.row_ai_reply_toggle).performClick()
            }
            instrumentation.waitForIdleSync()
            waitForRecyclerViewSettled(requireNotNull(deleteReplyRecycler))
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
                    .lastOrNull { it.findViewById<View>(R.id.row_ai_query_toggle) != null }
                assertNotNull("explicit composite query keeps its compact disclosure", row)
                assertNull(
                    "explicit composite query must not be hidden in a process fold",
                    row!!.findViewById<View>(R.id.row_ai_process_toggle)
                )
                assertNull(
                    "explicit composite query details start collapsed",
                    row.findViewById<View>(R.id.layout_ai_query_card)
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
    fun editedModelCreate_rebasesAuditRepreviewsBalancesAndWritesOnlyAfterFinalConfirm() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        val assetId = DatabaseHelper(context).use { helper ->
            helper.addAsset(Asset(name = "预览编辑钱包", amount = 100.0))
        }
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
                            "edit-create-call", "create_record",
                            JSONObject().put("date", today).put("type", 0).put("amount", "1.00")
                                .put("category_id", categoryId).put("asset_id", assetId).toString()
                        ))
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val root = confirmation.root
                val sheet = requireNotNull(root.findViewById<View>(R.id.layout_ai_preview_sheet))
                assertEquals(0, DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id)
                })
                sheet.findViewById<View>(R.id.button_ai_record_edit).performClick()
                assertEquals(View.GONE, sheet.findViewById<View>(R.id.scroll_ai_record_preview).visibility)
                assertEquals(View.VISIBLE, sheet.findViewById<View>(R.id.scroll_ai_record_edit).visibility)
                sheet.findViewById<View>(R.id.ai_preview_edit_amount_row).performClick()
                val dialog = requireNotNull(agent.proposalEditValueDialogForTest())
                val input = requireNotNull(dialog.window?.decorView
                    ?.findViewById<EditText>(R.id.edit_ai_clarification_amount))
                assertEquals("1.00", input.text.toString())
                input.setText("2.00")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val dialog = requireNotNull(agent.proposalEditValueDialogForTest())
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
                val sheet = requireNotNull(confirmation.root.findViewById<View>(R.id.layout_ai_preview_sheet))
                sheet.findViewById<View>(R.id.button_ai_record_confirm).performClick()
                assertEquals(View.VISIBLE, sheet.findViewById<View>(R.id.scroll_ai_record_preview).visibility)
                assertEquals("-¥2.00",
                    sheet.findViewById<TextView>(R.id.text_ai_compact_amount).text.toString())
                assertEquals(context.getString(R.string.ai_preview_local_edit_summary),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_disclosure_summary).text.toString())
                assertEquals(context.getString(R.string.ai_clarification_preview_local_destination),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_share_destination).text.toString())
                assertEquals("edit completion does not request the model again", 1, transport.requests.size)
                assertEquals(0, DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id)
                })
            }
            clickConfirmAndWaitClosed(confirmation)
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper ->
                val record = helper.getAllRecords().single()
                assertEquals(2.0, record.amount, 0.0)
                assertEquals(assetId, record.assetId ?: -1L)
                assertEquals(98.0, helper.getAllAssets().single { it.id == assetId }.amount, 0.0)
            }
            assertEquals(1, transport.requests.size)
            val audit = auditRows()
            assertEquals(2, audit.size)
            assertTrue(audit.any { it.first == "rejected" && !it.second })
            assertTrue(audit.any { it.first == "success" && it.second })
        }
    }

    @Test
    fun editedModelCreate_configChangeBeforeConfirmInvalidatesTheEditedPlan() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (categoryId, today) = databaseSetup()
        val assetId = DatabaseHelper(context).use {
            it.addAsset(Asset(name = "失效编辑钱包", amount = 100.0))
        }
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
                            "invalidate-edit-call", "create_record",
                            JSONObject().put("date", today).put("type", 0).put("amount", "1.00")
                                .put("category_id", categoryId).put("asset_id", assetId).toString()
                        ))
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            scenario.onActivity { activity ->
                val root = confirmation.root
                val sheet = requireNotNull(root.findViewById<View>(R.id.layout_ai_preview_sheet))
                sheet.findViewById<View>(R.id.button_ai_record_edit).performClick()
                AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
                    apiKey = "changed-test-key",
                    model = "changed-test-model",
                    requestUrl = "https://changed.example/v1/chat/completions"
                ))
                sheet.findViewById<View>(R.id.button_ai_record_confirm).performClick()
                assertEquals(0, DatabaseHelper(context).use {
                    it.getLedgerRecordCount(requireNotNull(it.getCurrentLedger()).id)
                })
            }
            instrumentation.waitForIdleSync()
            waitForConfirmationClosed(confirmation)
            assertEquals(1, transport.requests.size)
            assertTrue(DatabaseHelper(context).use { it.getAllRecords().isEmpty() })
            assertTrue(auditRows().any { it.first == "cancelled" && !it.second })
        }
    }

    @Test
    fun recordBatchRecordOptions_persistsTwoCardsAndCancellingFollowupStaysResponsive() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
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
    fun structuredAnalytics_registersAggregateWithoutRowsAndRejectsModelChangedDateScope() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("本月支出总额")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            val first = transport.requests.single()
            assertFalse(first.allowWrites)
            assertFalse(first.allowRecordRows)
            assertTrue(first.allowAggregate)
            assertFalse(first.allowRecordOptions)
            val tools = RecordToolProtocol.tools(
                first.allowWrites, first.allowRecordRows, first.allowAggregate,
                first.allowRecordOptions
            )
            val registered = (0 until tools.length()).map {
                tools.getJSONObject(it).getJSONObject("function").getString("name")
            }
            assertTrue(registered.contains("analyze_records"))
            assertFalse(registered.contains("record_options"))
            assertFalse(registered.contains("query_records"))
            assertFalse(registered.contains("get_record"))

            instrumentation.runOnMainSync {
                transport.respond(0, aggregateToolReply(JSONObject()
                    .put("operation", "sum")
                    .put("measure", "spending_total")
                    .put("start_date", "2025-01-01")
                    .put("end_date", "2025-01-31")))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertTrue(assistantTexts(agent).last().contains(
                    context.getString(R.string.ai_aggregate_scope_mismatch)
                ))
                assertTrue("invalid model scope must not read records", DatabaseHelper(context).use {
                    it.getAllRecords().isEmpty()
                })
            }
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("本月支出总额")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(1, aggregateToolReply(JSONObject()
                    .put("operation", "sum")
                    .put("measure", "spending_total")
                    .put("start_date", today.substring(0, 7) + "-01")
                    .put("end_date", today)
                    .put("keyword", "药")))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertFalse(currentAgent(activity).isSending)
            }
            assertEquals("invalid arguments are audited without retaining them",
                listOf("failed" to false, "failed" to false), auditRows())
        }
    }

    @Test
    fun mealRanking_derivesCompleteLocalExpenseLeafScopeAndRunsOffMain() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        DatabaseHelper(context).use { helper ->
            assertTrue(helper.addCategory(Category(name = "复核专用餐馆类别", type = 0)) > 0L)
        }
        val (_, today) = databaseSetup()
        val expectedMealScope = DatabaseHelper(context).use { helper ->
            AiRecordAnalysis.resolveMealCategoryScope(helper, "这个月吃得最贵的一顿饭")
        }
        assertTrue("fixture contains multiple relevant expense leaves", expectedMealScope.ids.size >= 2)
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("这个月吃得最贵的一顿饭")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            assertFalse(transport.requests.single().allowWrites)
            assertFalse(transport.requests.single().allowRecordRows)
            assertTrue(transport.requests.single().allowAggregate)
            val args = JSONObject()
                .put("operation", "highest")
                .put("measure", "amount")
                .put("record_type", 0)
                .put("start_date", today.substring(0, 7) + "-01")
                .put("end_date", today)
                .put("category_ids", JSONArray(listOf(expectedMealScope.ids.first())))
            instrumentation.runOnMainSync { transport.respond(0, aggregateToolReply(args)) }
            awaitToolRequests(transport, 2)
            assertFalse("follow-up calls after the aggregate must remain option-free",
                transport.requests[1].allowRecordOptions)

            val followup = transport.requests[1].messages
            val assistantCalls = (0 until followup.length()).map { followup.getJSONObject(it) }
                .first { it.optString("role") == "assistant" && it.has("tool_calls") }
            val actualArgs = JSONObject(
                assistantCalls.getJSONArray("tool_calls").getJSONObject(0)
                    .getJSONObject("function").getString("arguments")
            )
            val returnedScope = actualArgs.getJSONArray("category_ids")
            val returnedIds = (0 until returnedScope.length()).map {
                returnedScope.getLong(it)
            }
            assertEquals(expectedMealScope.ids.size, returnedIds.size)
            assertEquals(returnedIds.size, returnedIds.distinct().size)
            assertEquals(expectedMealScope.ids.toSet(), returnedIds.toSet())
            val followupTools = assistantCalls.getJSONArray("tool_calls")
            assertEquals(1, followupTools.length())
            assertEquals("analyze_records", followupTools.getJSONObject(0)
                .getJSONObject("function").getString("name"))

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val aggregate = agent.toolCardSnapshotForTest().last()
                    .single { it.type == AiToolCardType.AGGREGATE }.aggregate
                val pathsInRequestedIdOrder = returnedIds.mapNotNull(expectedMealScope.pathsById::get)
                val aggregatePaths = requireNotNull(aggregate).categoryPaths
                assertEquals(returnedIds.size, pathsInRequestedIdOrder.size)
                assertEquals(pathsInRequestedIdOrder.size, pathsInRequestedIdOrder.distinct().size)
                assertEquals(expectedMealScope.paths.toSet(), pathsInRequestedIdOrder.toSet())
                assertEquals(pathsInRequestedIdOrder, aggregatePaths)
                assertTrue(agent.isSending)
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse(agent.isSending)
            }
            instrumentation.waitForIdleSync()
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }

    @Test
    fun structuredAnalytics_rejectsRecordOptionsBatchBeforeAnyRead() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("本月支出总额")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            assertFalse(transport.requests.single().allowRecordOptions)
            instrumentation.runOnMainSync {
                transport.respond(0, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "",
                        listOf(
                            RecordToolProtocol.Call("option-call", "record_options", "{}"),
                            RecordToolProtocol.Call(
                                "aggregate-call", "analyze_records",
                                JSONObject()
                                    .put("operation", "sum")
                                    .put("measure", "spending_total")
                                    .put("start_date", "2026-12-01")
                                    .put("end_date", "2026-12-24")
                                    .toString()
                            )
                        )
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertFalse(agent.isSending)
                assertTrue(agent.toolCardSnapshotForTest().flatten()
                    .none { it.type == AiToolCardType.OPTIONS })
                assertTrue(DatabaseHelper(context).use { it.getAllRecords().isEmpty() })
            }
            val auditedCalls = DatabaseHelper(context).use { helper ->
                helper.readableDatabase.rawQuery(
                    "SELECT tool, state, target_id, fingerprint, result, confirmed_at " +
                        "FROM ai_record_audit ORDER BY tool ASC",
                    null
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            assertTrue(cursor.isNull(2))
                            assertEquals("", cursor.getString(3))
                            assertTrue(cursor.isNull(4))
                            assertTrue(cursor.isNull(5))
                            add(cursor.getString(0) to cursor.getString(1))
                        }
                    }
                }
            }
            assertEquals(
                listOf("analyze_records" to "failed", "record_options" to "failed"),
                auditedCalls
            )
        }
    }

    @Test
    fun structuredAnalytics_coreMealExclusionIsClarifiedLocallyWithoutToolRequest() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("本月餐饮以外支出总额")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                assertFalse(agent.isSending)
            }
            instrumentation.waitForIdleSync()
            assertTrue("ambiguous exclusion must not call the model tool", transport.requests.isEmpty())
            val message = assistantTexts(agentOf(scenario)).last()
            assertTrue(message.contains(context.getString(R.string.ai_aggregate_clarify_scope)))
            assertTrue(DatabaseHelper(context).use { it.getAllRecords().isEmpty() })
        }
    }

    @Test
    fun rankingQuestionWithoutPeriodClarifiesButOrdinaryItemizedRequestKeepsRowTools() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                listOf(
                    "Which bill was the biggest?",
                    "Which transaction was the smallest?",
                    "哪张账单花费最多？",
                    "哪笔交易金额最小？"
                ).forEach { request ->
                    agent.setComposerTextForTest(request)
                    agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                    assertFalse(agent.isSending)
                }
            }
            instrumentation.waitForIdleSync()
            assertTrue("missing ranking periods are clarified before any tool", transport.requests.isEmpty())
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                assertTrue(assistantTexts(agent).last()
                    .contains(context.getString(R.string.ai_aggregate_clarify_scope)))
                agent.setComposerTextForTest("列出账单明细")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            assertTrue("a normal itemized request keeps its row tools",
                transport.requests.single().allowRecordRows)
            assertFalse(transport.requests.single().allowAggregate)
            scenario.onActivity { currentAgent(it).forceStopForTest() }
        }
    }

    @Test
    fun structuredAnalysisStop_cancelsBackgroundReadAndDropsLateCallback() {
        val transport = RecordingToolTransport()
        val workerStarted = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        AiRecordAssistant.analysisWorkerTestHook = {
            workerStarted.countDown()
            releaseWorker.await()
        }
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        try {
            withAgentScenario { scenario ->
                scenario.onActivity { activity ->
                    val agent = currentAgent(activity)
                    agent.setComposerTextForTest("本月支出总额")
                    agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    transport.respond(0, aggregateToolReply(JSONObject()
                        .put("operation", "sum")
                        .put("measure", "spending_total")
                        .put("start_date", today.substring(0, 7) + "-01")
                        .put("end_date", today)))
                }
                assertTrue("analysis must leave the main thread", workerStarted.await(5, TimeUnit.SECONDS))
                scenario.onActivity { activity ->
                    currentAgent(activity).forceStopForTest()
                }
                releaseWorker.countDown()
                instrumentation.waitForIdleSync()
                assertEquals("a cancelled analysis must not start another model request", 1, transport.requests.size)
                assertEquals(listOf("cancelled" to false), auditRows())
                DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
            }
        } finally {
            releaseWorker.countDown()
            AiRecordAssistant.analysisWorkerTestHook = null
        }
    }

    @Test
    fun explicitNonRankingItemizedQuery_keepsPagedToolAndDoesNotExposeAggregateTool() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        databaseSetup()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("列出本月账单明细")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            val first = transport.requests.single()
            assertTrue(first.allowRecordRows)
            assertFalse(first.allowAggregate)
            val tools = RecordToolProtocol.tools(
                first.allowWrites, first.allowRecordRows, first.allowAggregate
            )
            val registered = (0 until tools.length()).map {
                tools.getJSONObject(it).getJSONObject("function").getString("name")
            }
            assertTrue(registered.contains("query_records"))
            assertTrue(registered.contains("get_record"))
            assertFalse(registered.contains("analyze_records"))
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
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
        assertTrue(AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings()))
        assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, false)
        assertTrue(AiAssistantSettingsHelper.getRecordToolsEnabled(context))
        assertFalse(AiAssistantSettingsHelper.getTextDirectorySharingPreference(context))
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
                assertTrue("history test stays in the seeded session",
                    agent.currentSessionIdForTest() == sessionId)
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
        assertTrue(AiAssistantSettingsHelper.saveContextSettings(context, AiContextSettings()))
        assertEquals(AiContextSettings(), AiAssistantSettingsHelper.getContextSettings(context))
        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, false)
        assertTrue(AiAssistantSettingsHelper.getRecordToolsEnabled(context))
        assertFalse(AiAssistantSettingsHelper.getTextDirectorySharingPreference(context))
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
                assertTrue("history test stays in the seeded session",
                    agent.currentSessionIdForTest() == sessionId)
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
                assertEquals(2, fields.childCount)
                assertEquals(
                    "支付宝零钱",
                    fields.getChildAt(0).findViewById<TextView>(
                        R.id.text_ai_clarification_field_primary
                    ).text.toString()
                )
                assertFalse(cardView.findViewById<View>(R.id.button_ai_clarification_preview).isEnabled)
                fields.getChildAt(1).findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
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
                val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                assertEquals(View.VISIBLE, fields.visibility)
                assertEquals(1, fields.childCount)
                assertEquals(
                    "支付宝零钱",
                    fields.getChildAt(0).findViewById<TextView>(
                        R.id.text_ai_clarification_field_primary
                    ).text.toString()
                )
                val preview = cardView.findViewById<View>(R.id.button_ai_clarification_preview)
                assertTrue(preview.isEnabled)
                preview.performClick()
            }
            instrumentation.waitForIdleSync()
            val confirmation = waitForFocusedConfirmWindow()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val sheet = requireNotNull(confirmation.root.findViewById<View>(R.id.layout_ai_preview_sheet))
                sheet.findViewById<View>(R.id.button_ai_record_edit).performClick()
                assertEquals(View.VISIBLE, sheet.findViewById<View>(R.id.scroll_ai_record_edit).visibility)
                val amountRow = requireNotNull(
                    sheet.findViewById<View>(R.id.ai_preview_edit_amount_row)
                )
                amountRow.performClick()
                val discardAmountDialog = requireNotNull(agent.proposalEditValueDialogForTest())
                val discardAmountInput = requireNotNull(
                    discardAmountDialog.window?.decorView?.findViewById<EditText>(
                        R.id.edit_ai_clarification_amount
                    )
                )
                assertEquals("6.00", discardAmountInput.text.toString())
                discardAmountInput.setText("8.00")
                sheet.findViewById<View>(R.id.button_ai_record_cancel).performClick()
                assertFalse(discardAmountDialog.isShowing)
                assertEquals(View.VISIBLE, sheet.findViewById<View>(R.id.scroll_ai_record_preview).visibility)
                assertEquals("-¥6.00", sheet.findViewById<TextView>(R.id.text_ai_compact_amount).text.toString())

                sheet.findViewById<View>(R.id.button_ai_record_edit).performClick()
                sheet.findViewById<View>(R.id.ai_preview_edit_amount_row).performClick()
                val amountDialog = requireNotNull(agent.proposalEditValueDialogForTest())
                val amountInput = requireNotNull(
                    amountDialog.window?.decorView?.findViewById<EditText>(
                        R.id.edit_ai_clarification_amount
                    )
                )
                assertEquals("6.00", amountInput.text.toString())
                amountInput.setText("7.00")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val amountDialog = requireNotNull(agent.proposalEditValueDialogForTest())
                amountDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            }
            val editConfirmation = waitForFocusedConfirmWindow()
            scenario.onActivity { activity ->
                val sheet = requireNotNull(editConfirmation.root.findViewById<View>(R.id.layout_ai_preview_sheet))
                editConfirmation.button.performClick()
                assertEquals(View.VISIBLE, sheet.findViewById<View>(R.id.scroll_ai_record_preview).visibility)
                assertEquals("-¥7.00", sheet.findViewById<TextView>(R.id.text_ai_compact_amount).text.toString())
                assertEquals("only the original read request is retained; local edits do not request the model",
                    2, transport.requests.size)
                assertEquals(
                    context.getString(R.string.ai_clarification_preview_local_summary),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_disclosure_summary).text.toString()
                )
                assertEquals(
                    context.getString(R.string.ai_clarification_preview_local_destination),
                    sheet.findViewById<TextView>(R.id.text_ai_preview_share_destination).text.toString()
                )
                assertEquals(2, transport.requests.size)
                assertEquals(R.id.button_ai_record_confirm, editConfirmation.button.id)
            }
            instrumentation.waitForIdleSync()
            val finalConfirmation = waitForFocusedConfirmWindow()
            clickConfirmAndWaitClosed(finalConfirmation)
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
                assertEquals(7.0, records.single().amount, 0.0)
                assertEquals("买药", records.single().description)
                assertEquals(categoryId, records.single().categoryId ?: -1L)
                assertEquals(assetId, records.single().assetId ?: -1L)
                assertEquals(93.0, helper.getAllAssets().single { it.id == assetId }.amount, 0.0)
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
            assertEquals("the original proposal is rejected and a rebased proposal is confirmed", 3, rows.size)
            assertEquals(1, rows.count { it.first == "success" && it.second })
            assertTrue(rows.any { it.first == "success" && !it.second })
            assertTrue(rows.any { it.first == "rejected" && !it.second })
        }
    }

    @Test
    fun clarificationLocalShaXianSuggestion_isVisibleEditableAndCategoryPickerMatchesRecordSheets() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
        val unrelatedCategoryId = DatabaseHelper(context).use { helper ->
            helper.addCategory(Category(name = "复核药品专用类别", type = 0))
        }
        val unrelatedPath = DatabaseHelper(context).use { it.buildCategoryPathLabel(unrelatedCategoryId) }
        var suggestedCategoryId = 0L
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("我今天在沙县小吃买药，大概6块钱。")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            assertFalse(transport.requests[0].allowAggregate)
            assertTrue(transport.requests[0].allowRecordRows)
            instrumentation.runOnMainSync {
                transport.respond(0, localMerchantClarificationReply(today))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val initial = requireNotNull(agent.clarificationSnapshotForTest())
                assertNull(initial.type)
                assertNull(initial.categoryId)
                assertEquals(1, initial.categorySuggestionIds.size)
                assertTrue(initial.categorySuggestionPaths.single().contains("餐饮"))
                assertNull(initial.amount)
                assertEquals("6.00", initial.amountHint)
                assertEquals(1, transport.requests.size)

                val cardView = requireNotNull(clarificationCardView(agent))
                val typeLabel = requireNotNull(findViewWithText(
                    cardView, context.getString(R.string.ai_clarification_field_type)
                ))
                (typeLabel.parent as ViewGroup)
                    .findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val picker = requireNotNull(agent.clarificationPickerForTest())
                assertTrue(picker.isShowing)
                val expense = picker.window?.decorView?.findViewById<View>(R.id.ai_clarification_type_expense)
                assertNotNull(expense)
                expense!!.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val suggested = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(0, suggested.type)
                assertEquals(1, suggested.categorySuggestionIds.size)
                assertEquals(suggested.categorySuggestionIds.single(), suggested.categoryId)
                assertTrue(suggested.categorySuggested)
                suggestedCategoryId = requireNotNull(suggested.categoryId)
                val categoryRow = findViewWithText(
                    clarificationCardView(agent)!!,
                    context.getString(R.string.ai_clarification_category_change)
                )
                assertNotNull("local category suggestion is visible and editable", categoryRow)
                categoryRow!!.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val picker = requireNotNull(agent.clarificationPickerForTest())
                val search = requireNotNull(
                    picker.window?.decorView?.findViewById<EditText>(R.id.edit_ai_clarification_category_search)
                )
                search.setText("no-category-match")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val picker = requireNotNull(agent.clarificationPickerForTest())
                assertEquals(View.VISIBLE, picker.window?.decorView
                    ?.findViewById<View>(R.id.text_ai_clarification_category_empty)?.visibility)
                picker.window?.decorView
                    ?.findViewById<View>(R.id.button_ai_clarification_category_clear_search)?.performClick()
                picker.cancel()
                val unchanged = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(suggestedCategoryId, unchanged.categoryId)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val before = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(suggestedCategoryId, before.categoryId ?: -1L)
                val categoryRow = requireNotNull(findViewWithText(
                    clarificationCardView(agent)!!,
                    context.getString(R.string.ai_clarification_category_change)
                ))
                categoryRow.performClick()
                val picker = requireNotNull(agent.clarificationPickerForTest())
                picker.window?.decorView
                    ?.findViewById<EditText>(R.id.edit_ai_clarification_category_search)
                    ?.setText("复核药品专用类别")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val picker = requireNotNull(agent.clarificationPickerForTest())
                val recycler = requireNotNull(
                    picker.window?.decorView?.findViewById<RecyclerView>(R.id.recycler_ai_clarification_categories)
                )
                assertEquals(1, recycler.adapter?.itemCount)
                val root = recycler.getChildAt(0)
                assertNotNull(root)
                root.findViewById<View>(R.id.record_category_group_header).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val selected = requireNotNull(agent.clarificationSnapshotForTest())
                assertEquals(unrelatedCategoryId, selected.categoryId ?: -1L)
                assertEquals(unrelatedPath, selected.categoryPath)
                assertFalse(selected.categorySuggested)
                assertTrue(selected.amountHint == "6.00" && selected.amount == null)
                assertEquals(1, transport.requests.size)
            }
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
                fields.getChildAt(0).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val picker = requireNotNull(agent.childFragmentManager
                    .findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG)) {
                    "asset row must open the shared asset picker"
                }
                val none = requireNotNull(
                    picker.requireView().findViewById<View>(R.id.button_record_asset_none)
                )
                assertEquals(
                    context.getString(R.string.ai_preview_edit_unlinked),
                    none.findViewById<TextView>(R.id.text_default_asset_name).text.toString()
                )
                assertFalse("unselected account must not preselect unlinked", none.isSelected)
                requireNotNull(picker as? androidx.fragment.app.DialogFragment).dismiss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertNull(card.assetId)
                assertFalse("cancelled picker must keep the unresolved account", card.assetResolved)
                val cardView = clarificationCardView(agent)!!
                val preview = cardView.findViewById<View>(R.id.button_ai_clarification_preview)
                assertFalse("cancelled picker must keep preview locked", preview.isEnabled)
                val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                assertEquals(2, fields.childCount)
                assertEquals(
                    context.getString(R.string.ai_clarification_action_choose_asset),
                    fields.getChildAt(0).findViewById<TextView>(
                        R.id.text_ai_clarification_field_primary
                    ).text.toString()
                )
                fields.getChildAt(0).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val picker = requireNotNull(currentAgent(activity).childFragmentManager
                    .findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG))
                val none = requireNotNull(
                    picker.requireView().findViewById<View>(R.id.button_record_asset_none)
                )
                assertFalse(none.isSelected)
                none.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertNull(card.assetId)
                assertTrue("explicit panel choice must resolve as unlinked", card.assetResolved)
                val cardView = clarificationCardView(agent)!!
                assertFalse(cardView.findViewById<View>(R.id.button_ai_clarification_preview).isEnabled)
                val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                assertEquals(2, fields.childCount)
                assertEquals(
                    context.getString(R.string.ai_preview_edit_unlinked),
                    fields.getChildAt(0).findViewById<TextView>(
                        R.id.text_ai_clarification_field_primary
                    ).text.toString()
                )
                fields.getChildAt(1).findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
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
                fields.getChildAt(0).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val picker = requireNotNull(currentAgent(activity).childFragmentManager
                    .findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG))
                requireNotNull(
                    picker.requireView().findViewById<View>(R.id.button_record_asset_none)
                ).performClick()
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
                fields.getChildAt(0).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val picker = requireNotNull(currentAgent(activity).childFragmentManager
                    .findFragmentByTag(RecordAssetPickerBottomSheetFragment.TAG))
                requireNotNull(
                    picker.requireView().findViewById<View>(R.id.button_record_asset_none)
                ).performClick()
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
            var queryRecycler: RecyclerView? = null
            scenario.onActivity { activity ->
                queryRecycler = currentAgent(activity).requireView()
                    .findViewById(R.id.recycler_agent_messages)
            }
            waitForRecyclerViewSettled(requireNotNull(queryRecycler))
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val queryRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.row_ai_query_toggle) != null
                }
                assertNotNull("explicit query disclosure must be displayed", queryRow)
                assertNull(
                    "explicit query native result must not be process-folded",
                    queryRow!!.findViewById<View>(R.id.row_ai_process_toggle)
                )
                assertEquals(
                    View.VISIBLE,
                    queryRow.findViewById<View>(R.id.row_ai_query_toggle).visibility
                )
                assertNull(
                    "explicit query details start collapsed",
                    queryRow.findViewById<View>(R.id.layout_ai_query_card)
                )
                queryRow.findViewById<View>(R.id.row_ai_query_toggle).performClick()
            }
            instrumentation.waitForIdleSync()
            waitForRecyclerViewSettled(requireNotNull(queryRecycler))
            waitForExpandedQueryCard(requireNotNull(queryRecycler))
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val expandedQueryRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.text_ai_query_card_count) != null
                }
                assertNotNull("expanded query card must be displayed", expandedQueryRow)
                assertEquals(
                    View.VISIBLE,
                    expandedQueryRow!!.findViewById<View>(R.id.layout_ai_query_card).visibility
                )
                assertEquals(
                    View.VISIBLE,
                    expandedQueryRow.findViewById<View>(R.id.text_ai_query_card_count).visibility
                )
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
            waitForAgentMessagesSettled(scenario)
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
            waitForAgentMessagesSettled(scenario)
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val recycler = agent.requireView().findViewById<RecyclerView>(R.id.recycler_agent_messages)
                val rows = (0 until recycler.childCount).map { recycler.getChildAt(it) }
                val adviceRow = rows.lastOrNull {
                    it.findViewById<View>(R.id.layout_agent_reasoning)?.visibility == View.VISIBLE &&
                        it.findViewById<View>(R.id.row_ai_query_toggle) != null
                }
                assertNotNull("advice must retain its folded query disclosure", adviceRow)
                assertEquals(
                    View.VISIBLE,
                    adviceRow!!.findViewById<View>(R.id.layout_agent_reasoning).visibility
                )
                assertNull(
                    "advice query details start collapsed",
                    adviceRow.findViewById<View>(R.id.layout_ai_query_card)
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
            waitForAgentMessagesSettled(scenario)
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
            waitForAgentMessagesSettled(scenario)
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

    @Test
    fun recordClarification_transferRoleSupplementKeepsCardFieldsAndOverridesReversedDraft() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
        val (sourceId, destinationId) = DatabaseHelper(context).use { helper ->
            helper.addAsset(Asset(name = "青松钱包", amount = 500.0)) to
                helper.addAsset(Asset(name = "白鹭账户", amount = 100.0))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("今天转账 140 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(0, transferClarificationReply(today, amount = "140.00"))
            }
            instrumentation.waitForIdleSync()
            var initialCardId = ""
            scenario.onActivity { activity ->
                val initial = requireNotNull(currentAgent(activity).clarificationSnapshotForTest())
                assertEquals(2, initial.type)
                assertEquals(today, initial.date)
                assertEquals("140.00", initial.amount)
                assertNull(initial.assetId)
                assertNull(initial.destinationAssetId)
                assertFalse(initial.isComplete())
                initialCardId = initial.id
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("青松钱包是转出账户，白鹭账户是转入账户")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                val system = transport.requests[1].messages.getJSONObject(0).getString("content")
                assertTrue("role supplement must continue the active card: $system",
                    system.contains("one-turn follow-up"))
                transport.respond(1, optionsToolReply())
            }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(2, transferClarificationReply(
                    "2000-01-01", amount = "999.00", type = 0,
                    assetId = destinationId, destinationAssetId = sourceId
                ))
            }
            instrumentation.waitForIdleSync()
            waitForAgentMessagesSettled(scenario)
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertTrue("a supplement turn creates a new card id", card.id != initialCardId)
                assertEquals("old transfer type must not be downgraded by the model", 2, card.type)
                assertEquals("old date must survive account supplementation", today, card.date)
                assertEquals("old amount must survive account supplementation", "140.00", card.amount)
                assertEquals("explicit source must override a reversed model id",
                    sourceId, card.assetId ?: -1L)
                assertEquals("explicit destination must override a reversed model id",
                    destinationId, card.destinationAssetId ?: -1L)
                assertTrue("complete transfer card is ready for existing preview", card.isComplete())
                assertEquals(3, transport.requests.size)
                assertEquals(
                    "only the newest clarification card stays active",
                    1,
                    clarificationCardViews(agent).count {
                        it.findViewById<View>(R.id.button_ai_clarification_preview).visibility == View.VISIBLE
                    }
                )
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }

    @Test
    fun recordClarification_amountOnlySupplementContinuesButNewTransferIsNotSwallowed() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
        val (sourceId, destinationId) = DatabaseHelper(context).use { helper ->
            helper.addAsset(Asset(name = "青松钱包", amount = 500.0)) to
                helper.addAsset(Asset(name = "白鹭账户", amount = 100.0))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("从青松钱包往白鹭账户转账")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(0, transferClarificationReply(today))
            }
            instrumentation.waitForIdleSync()
            var firstCardId = ""
            scenario.onActivity { activity ->
                val card = requireNotNull(currentAgent(activity).clarificationSnapshotForTest())
                assertEquals(2, card.type)
                assertEquals(sourceId, card.assetId ?: -1L)
                assertEquals(destinationId, card.destinationAssetId ?: -1L)
                assertNull(card.amount)
                assertFalse(card.isComplete())
                firstCardId = card.id
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("37元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(2, transport.requests.size)
            instrumentation.runOnMainSync {
                val system = transport.requests[1].messages.getJSONObject(0).getString("content")
                assertTrue("amount-only supplement must continue the active card",
                    system.contains("one-turn follow-up"))
                transport.respond(1, transferClarificationReply(today, amount = "37.00"))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertTrue(card.id != firstCardId)
                assertEquals(2, card.type)
                assertEquals(today, card.date)
                assertEquals("37.00", card.amount)
                assertEquals(sourceId, card.assetId ?: -1L)
                assertEquals(destinationId, card.destinationAssetId ?: -1L)
                assertTrue(card.isComplete())
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("从白鹭账户往青松钱包转账")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(3, transport.requests.size)
            instrumentation.runOnMainSync {
                transport.respond(2, transferClarificationReply(today))
            }
            instrumentation.waitForIdleSync()
            var incompleteCardId = ""
            scenario.onActivity { activity ->
                val card = requireNotNull(currentAgent(activity).clarificationSnapshotForTest())
                assertEquals(destinationId, card.assetId ?: -1L)
                assertEquals(sourceId, card.destinationAssetId ?: -1L)
                assertNull(card.amount)
                assertFalse(card.isComplete())
                incompleteCardId = card.id
            }

            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("从白鹭账户往青松钱包转 88 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(4, transport.requests.size)
            instrumentation.runOnMainSync {
                val system = transport.requests[3].messages.getJSONObject(0).getString("content")
                assertFalse("a new transfer with amount must not be swallowed as a supplement",
                    system.contains("one-turn follow-up"))
                transport.respond(3, transferClarificationReply(today, amount = "88.00"))
            }
            instrumentation.waitForIdleSync()
            waitForAgentMessagesSettled(scenario)
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest())
                assertTrue(card.id != incompleteCardId)
                assertEquals(2, card.type)
                assertEquals("88.00", card.amount)
                assertEquals(destinationId, card.assetId ?: -1L)
                assertEquals(sourceId, card.destinationAssetId ?: -1L)
                assertTrue(card.isComplete())
                assertEquals(
                    "previous cards become inactive when a new transfer is sent",
                    1,
                    clarificationCardViews(agent).count {
                        it.findViewById<View>(R.id.button_ai_clarification_preview).visibility == View.VISIBLE
                    }
                )
            }
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }

    @Test
    fun recordClarification_directTransferCreateWithReversedDraftCannotSkipCard() {
        val transport = RecordingToolTransport()
        AgentFragment.recordTransportFactory = { transport }
        val (_, today) = databaseSetup()
        val (sourceId, destinationId) = DatabaseHelper(context).use { helper ->
            helper.addAsset(Asset(name = "青松钱包", amount = 500.0)) to
                helper.addAsset(Asset(name = "白鹭账户", amount = 100.0))
        }
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)

        withAgentScenario { scenario ->
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                agent.setComposerTextForTest("从青松钱包往白鹭账户转 140 元")
                agent.requireView().findViewById<View>(R.id.button_agent_send).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, transport.requests.size)
            instrumentation.runOnMainSync {
                val args = JSONObject()
                    .put("date", today)
                    .put("type", 2)
                    .put("amount", "140.00")
                    .put("asset_id", destinationId)
                    .put("destination_asset_id", sourceId)
                transport.respond(0, RecordToolClient.Result.Success(
                    RecordToolProtocol.Reply(
                        "",
                        listOf(RecordToolProtocol.Call(
                            "call-reversed-transfer", "create_record", args.toString()
                        ))
                    )
                ))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val agent = currentAgent(activity)
                val card = requireNotNull(agent.clarificationSnapshotForTest()) {
                    "conflicting direct create_record must become a local clarification card"
                }
                assertEquals(2, card.type)
                assertEquals(today, card.date)
                assertEquals("140.00", card.amount)
                assertEquals(sourceId, card.assetId ?: -1L)
                assertEquals(destinationId, card.destinationAssetId ?: -1L)
                assertTrue(card.isComplete())
                assertEquals(1, transport.requests.size)
            }
            instrumentation.waitForIdleSync()
            assertNoConfirmationDialogShown()
            assertTrue("unexecuted conflicting draft has no confirmation time",
                auditRows().none { it.second })
            DatabaseHelper(context).use { helper -> assertTrue(helper.getAllRecords().isEmpty()) }
        }
    }
}
