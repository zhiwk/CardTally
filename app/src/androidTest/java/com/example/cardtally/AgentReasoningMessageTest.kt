package com.example.cardtally

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.adapter.AgentChatAdapter
import com.example.cardtally.adapter.AiRecordPreviewRenderer
import com.example.cardtally.ai.AiRecordEngine
import com.example.cardtally.ai.RecordToolProtocol
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiClarificationAction
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiOptionsCard
import com.example.cardtally.model.AiQueryCard
import com.example.cardtally.model.AiRecordChangeFields
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.util.AiChatThumbnailCoordinator
import com.example.cardtally.util.AiChatThumbnailStore
import com.example.cardtally.util.ThemeColorHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentReasoningMessageTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun themedContext() = ContextThemeWrapper(
        instrumentation.targetContext,
        R.style.Theme_CardTally_Light
    )

    private fun bindFirst(message: AiChatMessage): AgentChatAdapter.AgentChatViewHolder {
        val adapter = AgentChatAdapter()
        adapter.submitMessages(listOf(message))
        val parent = FrameLayout(themedContext())
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0)
        return holder
    }

    @Test
    fun assistantReasoning_showsCollapsedByDefaultAndExpandsOnTap() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val adapter = AgentChatAdapter()
            adapter.submitMessages(
                listOf(
                    AiChatMessage(
                        id = 7L,
                        role = AiChatRole.ASSISTANT,
                        content = "answer",
                        reasoning = "thinking text",
                        createdAt = 1L
                    )
                )
            )
            val parent = FrameLayout(adapterContext)
            val holder = adapter.onCreateViewHolder(parent, 0)
            adapter.onBindViewHolder(holder, 0)

            assertEquals(View.VISIBLE, holder.layoutReasoning.visibility)
            assertEquals("thinking text", holder.textReasoningBody.text.toString())
            assertEquals("collapsed by default shows a short preview", 2, holder.textReasoningBody.maxLines)

            holder.rowReasoningHeader.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(Int.MAX_VALUE, holder.textReasoningBody.maxLines)
        }
    }

    @Test
    fun messageWithoutReasoning_hidesTheReasoningBlock() {
        instrumentation.runOnMainSync {
            val holder = bindFirst(
                AiChatMessage(id = 8L, role = AiChatRole.ASSISTANT, content = "answer", createdAt = 1L)
            )
            assertEquals(View.GONE, holder.layoutReasoning.visibility)
        }
    }

    @Test
    fun userMessage_neverShowsReasoning() {
        instrumentation.runOnMainSync {
            val holder = bindFirst(
                AiChatMessage(
                    id = 9L,
                    role = AiChatRole.USER,
                    content = "question",
                    reasoning = "should not matter",
                    createdAt = 1L
                )
            )
            assertEquals(View.GONE, holder.layoutReasoning.visibility)
        }
    }

    @Test
    fun partialAdviceWarning_usesActualCoverageScope() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val receipt = "Record 12"
            val actualScope = "Date range: 2026-12-01 to 2026-12-10 · Keyword: coffee"
            val holder = bindFirst(
                AiChatMessage(
                    role = AiChatRole.ASSISTANT,
                    content = "$receipt\n\nGive advice.",
                    analysis = AiChatAnalysis(
                        receipt.length, "Date range: 2026-12-01 to 2026-12-10", partial = true,
                        partialScope = actualScope
                    )
                )
            )
            assertEquals("Give advice.", holder.textMessage.text.toString())
            assertEquals(View.VISIBLE, holder.textCoverageNotice.visibility)
            assertEquals(
                adapterContext.getString(R.string.ai_record_analysis_partial_scope, actualScope),
                holder.textCoverageNotice.text.toString()
            )
        }
    }

    @Test
    fun streamingReasoning_autoExpandsUntilAnswerStarts() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val adapter = AgentChatAdapter()
            adapter.startStreamingMessage()
            adapter.updateStreamingContent("", "thinking...")
            val parent = FrameLayout(adapterContext)
            val holder = adapter.onCreateViewHolder(parent, 0)

            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, holder.layoutReasoning.visibility)
            assertEquals(Int.MAX_VALUE, holder.textReasoningBody.maxLines)

            adapter.updateStreamingContent("answer", "thinking...")
            adapter.onBindViewHolder(holder, 0)
            assertTrue(
                "reasoning collapses once the answer starts",
                holder.textReasoningBody.maxLines == 2
            )

            val receipt = "Record 12"
            val scope = "Date range: 2026-12-01 to 2026-12-10"
            val advice = AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "$receipt\n\nSet a weekly limit.",
                analysis = AiChatAnalysis(receipt.length, scope, partial = true)
            )
            adapter.finalizeStreamingMessage(advice.content, analysis = advice.analysis)
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.GONE, holder.textReasoningBody.visibility)
            assertEquals("Set a weekly limit.", holder.textMessage.text.toString())
            assertEquals(View.VISIBLE, holder.textCoverageNotice.visibility)
            assertEquals(
                adapterContext.getString(R.string.ai_record_analysis_partial),
                holder.textCoverageNotice.text.toString()
            )
            holder.rowReasoningHeader.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertTrue(holder.textReasoningBody.text.contains(scope))
            assertTrue(holder.textReasoningBody.text.contains(receipt))

            // Both this finalized draft and the next one have id=0; reusing the row must not expand it.
            adapter.startStreamingMessage()
            adapter.finalizeStreamingMessage(advice.content, analysis = advice.analysis)
            adapter.onBindViewHolder(holder, 1)
            assertEquals(View.GONE, holder.textReasoningBody.visibility)
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, holder.textReasoningBody.visibility)
            holder.rowReasoningHeader.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.GONE, holder.textReasoningBody.visibility)
        }
    }

    private fun recordSnapshot(amount: String = "12.50", note: String = "午餐") = AiRecordSnapshot(
        recordId = 7L,
        ledgerId = 1L,
        ledgerName = "日常账本",
        type = 0,
        amount = amount,
        fee = "0.00",
        date = "2026-12-02",
        categoryId = 3L,
        categoryPath = "餐饮食品 / 餐饮",
        categoryName = "餐饮",
        categoryIcon = "tabler_tools_kitchen",
        assetId = 4L,
        assetName = "钱包",
        description = note,
        anchor = "anchor-7"
    )

    private fun bindWithAdapter(
        adapterContext: ContextThemeWrapper,
        adapter: AgentChatAdapter,
        message: AiChatMessage
    ): AgentChatAdapter.AgentChatViewHolder {
        adapter.submitMessages(listOf(message))
        val parent = FrameLayout(adapterContext)
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0)
        return holder
    }

    private fun childContaining(container: LinearLayout, id: Int): View? =
        (0 until container.childCount)
            .map { container.getChildAt(it) }
            .firstOrNull { it.findViewById<View>(id) != null }

    private fun queryToggle(container: LinearLayout): View? =
        childContaining(container, R.id.row_ai_query_toggle)

    private fun assertBoldSpan(text: CharSequence, boldPart: String) {
        val spanned = text as? Spanned ?: throw AssertionError("Expected spanned text: $text")
        val start = spanned.toString().indexOf(boldPart)
        assertTrue("bold text not found: $boldPart", start >= 0)
        val bold = spanned.getSpans(start, start + boldPart.length, StyleSpan::class.java)
        assertTrue(bold.any {
            it.style == Typeface.BOLD &&
                spanned.getSpanStart(it) <= start &&
                spanned.getSpanEnd(it) >= start + boldPart.length
        })
    }

    @Test
    fun createCard_rendersStructuredSnapshotAndDetailAction() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            var opened: AiRecordSnapshot? = null
            val adapter = AgentChatAdapter(onOpenRecord = { opened = it })
            val receipt = "已完成：新增账单\n账单 7"
            val snapshot = recordSnapshot()
            val message = AiChatMessage(
                id = 1L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n已记好",
                isLocalOnly = true,
                toolCards = listOf(AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot)),
                transcriptPrefixLength = receipt.length
            )
            val holder = bindWithAdapter(adapterContext, adapter, message)
            assertEquals(View.VISIBLE, holder.layoutRecordCards.visibility)
            assertEquals("card plus folded reply toggle", 2, holder.layoutRecordCards.childCount)
            assertEquals("已记好", holder.textMessage.text.toString())
            assertEquals("successful create reply starts folded", View.GONE, holder.textMessage.visibility)
            assertEquals(View.GONE, holder.textRole.visibility)
            val replyToggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(replyToggle)
            assertEquals(
                adapterContext.getString(R.string.ai_reply_view),
                replyToggle!!.findViewById<TextView>(R.id.text_ai_reply_toggle).text.toString()
            )
            val card = holder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_receipt_recorded),
                card.findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
            )
            assertEquals("-¥12.50", card.findViewById<TextView>(R.id.text_ai_compact_amount).text.toString())
            assertEquals("午餐", card.findViewById<TextView>(R.id.text_ai_receipt_title).text.toString())
            assertEquals(
                "餐饮食品 / 餐饮",
                card.findViewById<TextView>(R.id.text_ai_receipt_subtitle).text.toString()
            )
            assertEquals("钱包", card.findViewById<TextView>(R.id.text_ai_receipt_account).text.toString())
            val contextText = card.findViewById<TextView>(R.id.text_ai_receipt_context).text.toString()
            assertTrue(contextText.contains("日常账本"))
            assertTrue(contextText.contains("2026-12-02"))
            assertFalse(contextText.startsWith("账本"))
            val detail = card.findViewById<TextView>(R.id.text_ai_receipt_detail)
            assertEquals(View.VISIBLE, detail.visibility)
            assertEquals(adapterContext.getString(R.string.ai_receipt_detail), detail.text.toString())
            assertNull(card.findViewById<View>(R.id.text_ai_compact_detail_action))
            assertTrue(card.isClickable)
            assertTrue(card.isFocusable)
            assertTrue(card.contentDescription.toString().contains("已记账"))
            assertTrue(card.contentDescription.toString().contains("查看账单详情"))
            card.performClick()
            assertEquals(snapshot, opened)
        }
    }

    @Test
    fun updateCard_rendersBeforeAfterSummaryAndChangedMarkers() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            var opened: AiRecordSnapshot? = null
            val adapter = AgentChatAdapter(onOpenRecord = { opened = it })
            val receipt = "已完成：修改账单\n账单 7"
            val before = recordSnapshot(amount = "12.50", note = "旧备注")
            val after = recordSnapshot(amount = "20.00", note = "新备注")
            val changed = listOf(AiRecordChangeFields.AMOUNT, AiRecordChangeFields.DESCRIPTION)
            val message = AiChatMessage(
                id = 2L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n已修改",
                isLocalOnly = true,
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_UPDATE, AiToolStatus.SUCCESS,
                    before = before, after = after, changedFields = changed
                )),
                transcriptPrefixLength = receipt.length
            )
            val holder = bindWithAdapter(adapterContext, adapter, message)
            assertEquals("update card plus folded reply toggle", 2, holder.layoutRecordCards.childCount)
            assertEquals(View.GONE, holder.textMessage.visibility)
            val card = holder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_result_modified_count, 2),
                card.findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
            )
            assertEquals("-¥20.00", card.findViewById<TextView>(R.id.text_ai_compact_amount).text.toString())
            assertEquals("新备注", card.findViewById<TextView>(R.id.text_ai_receipt_title).text.toString())
            assertEquals(
                "餐饮食品 / 餐饮",
                card.findViewById<TextView>(R.id.text_ai_receipt_subtitle).text.toString()
            )
            val diffs = card.findViewById<LinearLayout>(R.id.layout_ai_compact_diffs)
            assertEquals(View.VISIBLE, diffs.visibility)
            assertEquals(2, diffs.childCount)
            val amountDiff = diffs.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_card_field_amount),
                amountDiff.findViewById<TextView>(R.id.text_ai_diff_label).text.toString()
            )
            assertEquals("-¥12.50", amountDiff.findViewById<TextView>(R.id.text_ai_diff_before).text.toString())
            assertEquals("-¥20.00", amountDiff.findViewById<TextView>(R.id.text_ai_diff_after).text.toString())
            val noteDiff = diffs.getChildAt(1)
            assertEquals(
                adapterContext.getString(R.string.record_detail_note),
                noteDiff.findViewById<TextView>(R.id.text_ai_diff_label).text.toString()
            )
            assertEquals("旧备注", noteDiff.findViewById<TextView>(R.id.text_ai_diff_before).text.toString())
            assertEquals("新备注", noteDiff.findViewById<TextView>(R.id.text_ai_diff_after).text.toString())
            val detail = card.findViewById<TextView>(R.id.text_ai_receipt_detail)
            assertEquals(View.VISIBLE, detail.visibility)
            assertNull(card.findViewById<View>(R.id.text_ai_compact_detail_action))
            assertTrue(card.isClickable)
            card.performClick()
            assertEquals(after, opened)

            val accountMessage = message.copy(
                id = 21L,
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_UPDATE, AiToolStatus.SUCCESS,
                    before = before.copy(assetName = "旧钱包"),
                    after = after.copy(assetName = "新钱包"),
                    changedFields = listOf(AiRecordChangeFields.ASSET)
                ))
            )
            val accountHolder = bindWithAdapter(adapterContext, adapter, accountMessage)
            val accountCard = accountHolder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_result_modified_one,
                    adapterContext.getString(R.string.ai_card_field_payment_account)),
                accountCard.findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
            )
            val accountDiff = accountCard.findViewById<LinearLayout>(R.id.layout_ai_compact_diffs)
                .getChildAt(0)
            assertEquals("旧钱包", accountDiff.findViewById<TextView>(R.id.text_ai_diff_before).text.toString())
            assertEquals("新钱包", accountDiff.findViewById<TextView>(R.id.text_ai_diff_after).text.toString())
        }
    }

    @Test
    fun writeResult_foldsPreActionStepsUnderProcessToggle() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：新增账单\n账单 7"
            val message = AiChatMessage(
                id = 22L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n已记好",
                isLocalOnly = true,
                toolCards = listOf(
                    AiToolCard(
                        AiToolCardType.OPTIONS, AiToolStatus.SUCCESS,
                        options = AiOptionsCard(ledgerName = "日常账本", assetCount = 2, categoryCount = 5)
                    ),
                    AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot)
                ),
                transcriptPrefixLength = receipt.length
            )
            val adapter = AgentChatAdapter()
            val holder = bindWithAdapter(adapterContext, adapter, message)
            assertEquals("write card, process toggle/body and reply toggle", 4, holder.layoutRecordCards.childCount)
            assertEquals(
                adapterContext.getString(R.string.ai_receipt_recorded),
                holder.layoutRecordCards.getChildAt(0)
                    .findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
            )
            val toggle = holder.layoutRecordCards.getChildAt(1)
            assertEquals(
                adapterContext.resources.getQuantityString(R.plurals.ai_process_view_count, 1, 1),
                toggle.findViewById<TextView>(R.id.text_ai_process_toggle).text.toString()
            )
            val process = holder.layoutRecordCards.getChildAt(2) as LinearLayout
            assertEquals(View.GONE, process.visibility)
            assertEquals(1, process.childCount)
            toggle.performClick()
            adapter.onBindViewHolder(holder, 0)
            val expandedProcess = holder.layoutRecordCards.getChildAt(2) as LinearLayout
            assertEquals(View.VISIBLE, expandedProcess.visibility)
            assertEquals(
                adapterContext.resources.getQuantityString(R.plurals.ai_process_hide_count, 1, 1),
                holder.layoutRecordCards.getChildAt(1)
                    .findViewById<TextView>(R.id.text_ai_process_toggle).text.toString()
            )
            assertEquals(View.GONE, holder.textMessage.visibility)
            assertEquals(
                adapterContext.getString(R.string.ai_reply_view),
                holder.layoutRecordCards.getChildAt(3)
                    .findViewById<TextView>(R.id.text_ai_reply_toggle).text.toString()
            )
        }
    }

    @Test
    fun deleteAndQueryCards_renderDeletedSnapshotAndCompactOverview() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：删除账单\n账单 7"
            var deleteOpened: AiRecordSnapshot? = null
            val deleteHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(onOpenRecord = { deleteOpened = it }),
                AiChatMessage(
                    id = 3L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n已删除",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.RECORD_DELETE, AiToolStatus.SUCCESS, before = snapshot
                    )),
                    transcriptPrefixLength = receipt.length
                )
            )
            val deleteCard = deleteHolder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_card_label_deleted),
                deleteCard.findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
            )
            assertNull(deleteCard.findViewById<View>(R.id.text_ai_compact_detail_action))
            assertEquals(
                View.GONE,
                deleteCard.findViewById<View>(R.id.text_ai_receipt_detail).visibility
            )
            assertFalse(deleteCard.isClickable)
            assertFalse(deleteCard.isFocusable)
            assertFalse(deleteCard.hasOnClickListeners())
            assertFalse(deleteCard.performClick())
            assertNull(deleteOpened)
            val amount = deleteCard.findViewById<TextView>(R.id.text_ai_compact_amount)
            assertTrue(amount.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG != 0)
            assertEquals(
                "deleted amount keeps a readable high-contrast foreground",
                ThemeColorHelper.resolveColor(
                    adapterContext, com.google.android.material.R.attr.colorOnSurface
                ),
                amount.currentTextColor
            )

            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                keyword = "咖啡", returnedCount = 1, hasMore = true, explicitDetails = false,
                rows = listOf(snapshot)
            )
            val adviceAdapter = AgentChatAdapter()
            val adviceHolder = bindWithAdapter(
                adapterContext, adviceAdapter,
                AiChatMessage(
                    id = 4L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n建议",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query
                    )),
                    transcriptPrefixLength = receipt.length,
                    analysis = AiChatAnalysis(receipt.length, "范围：2026-12-03", partial = true)
                )
            )
            val adviceQueryToggle = queryToggle(adviceHolder.layoutRecordCards)
            assertNotNull("advice query evidence starts folded", adviceQueryToggle)
            assertEquals(
                adapterContext.getString(R.string.ai_query_view),
                adviceQueryToggle!!.findViewById<TextView>(R.id.text_ai_query_toggle).text.toString()
            )
            assertNull(adviceHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            adviceQueryToggle.performClick()
            adviceAdapter.onBindViewHolder(adviceHolder, 0)
            val queryCard = adviceHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card)
            assertEquals(
                adapterContext.getString(R.string.ai_query_hide),
                queryToggle(adviceHolder.layoutRecordCards)!!
                    .findViewById<TextView>(R.id.text_ai_query_toggle).text.toString()
            )
            assertEquals(
                adapterContext.resources.getQuantityString(R.plurals.ai_query_returned_count, 1, 1),
                queryCard.findViewById<TextView>(R.id.text_ai_query_card_count).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_query_has_more),
                queryCard.findViewById<TextView>(R.id.text_ai_query_card_partial).text.toString()
            )
            assertEquals(View.GONE, queryCard.findViewById<View>(R.id.layout_ai_query_card_rows).visibility)
            assertEquals(View.VISIBLE, adviceHolder.textCoverageNotice.visibility)
            assertEquals(
                adapterContext.getString(R.string.ai_record_analysis_partial),
                adviceHolder.textCoverageNotice.text.toString()
            )

            val explicitAdapter = AgentChatAdapter()
            val explicitHolder = bindWithAdapter(
                adapterContext, explicitAdapter,
                AiChatMessage(
                    id = 5L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n明细如下",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.QUERY, AiToolStatus.SUCCESS,
                        query = query.copy(explicitDetails = true, hasMore = false)
                    )),
                    transcriptPrefixLength = receipt.length
                )
            )
            assertNotNull("explicit query card starts folded", queryToggle(explicitHolder.layoutRecordCards))
            assertNull(
                "explicit query details stay out of the collapsed layout",
                explicitHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card)
            )
            assertEquals(
                "query toggle plus reply toggle, without a process fold",
                2, explicitHolder.layoutRecordCards.childCount
            )
            queryToggle(explicitHolder.layoutRecordCards)!!.performClick()
            explicitAdapter.onBindViewHolder(explicitHolder, 0)
            val explicitCard = explicitHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card)
            val rows = explicitCard.findViewById<LinearLayout>(R.id.layout_ai_query_card_rows)
            assertEquals(View.VISIBLE, rows.visibility)
            assertEquals(1, rows.childCount)
            assertEquals(
                "餐饮食品 / 餐饮",
                rows.getChildAt(0).findViewById<TextView>(R.id.text_ai_query_row_title).text.toString()
            )
            assertEquals(
                "-¥12.50",
                rows.getChildAt(0).findViewById<TextView>(R.id.text_ai_query_row_amount).text.toString()
            )

            val deletePreview = AiRecordEngine.Preview(
                ledgerId = 1L, ledgerName = "日常账本",
                action = AiToolCardType.RECORD_DELETE, recordId = 7L,
                before = snapshot, after = null, changedFields = emptyList(),
                balanceChanges = emptyList(), sharedLedgerNames = emptyList(), attachmentCount = 1
            )
            val previewPlan = AiRecordEngine.Plan(
                call = RecordToolProtocol.Call("call", "delete_record", "{\"record_id\":7}"),
                title = adapterContext.getString(R.string.ai_record_delete),
                details = "technical details",
                fingerprint = "preview-fp", createdAt = 0L, targetId = 7L, preview = deletePreview
            )
            val dialogView = LayoutInflater.from(adapterContext)
                .inflate(R.layout.bottom_sheet_ai_record_preview, FrameLayout(adapterContext), false)
            AiRecordPreviewRenderer.bind(dialogView, previewPlan, "https://service.example", "test-model")
            assertEquals(
                adapterContext.getString(R.string.ai_record_delete),
                dialogView.findViewById<TextView>(R.id.text_ai_preview_sheet_title).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_preview_ledger_target, "日常账本", 7L),
                dialogView.findViewById<TextView>(R.id.text_ai_preview_ledger).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_preview_confirm_delete),
                dialogView.findViewById<TextView>(R.id.button_ai_record_confirm).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.dialog_cancel),
                dialogView.findViewById<TextView>(R.id.button_ai_record_cancel).text.toString()
            )
            val pendingCard = dialogView.findViewById<LinearLayout>(R.id.layout_ai_preview_record_cards)
                .getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_card_label_pending_delete),
                pendingCard.findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
            )
            assertTrue(
                pendingCard.findViewById<TextView>(R.id.text_ai_compact_amount)
                    .paintFlags and Paint.STRIKE_THRU_TEXT_FLAG == 0
            )
            val deleteNote = dialogView.findViewById<TextView>(R.id.text_ai_preview_delete_note).text.toString()
            assertTrue(deleteNote.contains(adapterContext.getString(R.string.ai_preview_delete_irreversible)))
            assertTrue(deleteNote.contains(
                adapterContext.resources.getQuantityString(
                    R.plurals.ai_preview_delete_attachments, 1, 1
                )
            ))
            assertEquals(View.GONE, dialogView.findViewById<View>(R.id.text_ai_preview_shared).visibility)
        }
    }

    @Test
    fun statusAndOptionsCards_shareCompactLayoutAndHideDuplicateStatusBody() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val statusText = adapterContext.getString(R.string.ai_record_rejected)
            val statusHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 6L, role = AiChatRole.ASSISTANT, content = statusText,
                    isError = true, isLocalOnly = true,
                    toolCards = listOf(AiToolCard(AiToolCardType.STATUS, AiToolStatus.REJECTED))
                )
            )
            assertEquals(View.GONE, statusHolder.textMessage.visibility)
            val statusCard = statusHolder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_status_rejected),
                statusCard.findViewById<TextView>(R.id.text_ai_tool_card_title).text.toString()
            )
            assertEquals(
                statusText,
                statusCard.findViewById<TextView>(R.id.text_ai_tool_card_detail).text.toString()
            )

            val receipt = "已完成：查看账户与分类选项"
            val optionsHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 7L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n选项已读取",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.OPTIONS, AiToolStatus.SUCCESS,
                        options = AiOptionsCard(ledgerName = "日常账本", assetCount = 2, categoryCount = 5)
                    )),
                    transcriptPrefixLength = receipt.length
                )
            )
            assertEquals(View.VISIBLE, optionsHolder.textMessage.visibility)
            assertEquals("选项已读取", optionsHolder.textMessage.text.toString())
            val optionsCard = optionsHolder.layoutRecordCards.getChildAt(0)
            val detail = optionsCard.findViewById<TextView>(R.id.text_ai_tool_card_detail).text.toString()
            assertTrue(detail.contains(
                adapterContext.resources.getQuantityString(R.plurals.ai_options_assets, 2, 2) +
                    " · " +
                    adapterContext.resources.getQuantityString(R.plurals.ai_options_categories, 5, 5)
            ))
            assertTrue(detail.contains("日常账本"))
        }
    }

    @Test
    fun successfulCardsAndCompleteQuery_foldReplyAndRenderBoldMarkdownOnExpand() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot().copy(recordId = 110L)
            val receipt = "已完成：新增账单\n账单 110"
            val rawReply = "已记好这笔支出，记录编号 **110**：\n\n" +
                "- 日期：2026-12-24（今天）\n" +
                "- 金额：12.50\n" +
                "- 类型：支出\n" +
                "- 分类：餐饮（编号 3）\n" +
                "- 账户：招商银行工资卡（编号 4）\n" +
                "- 备注：午餐\n" +
                "- 手续费：无"
            val adapter = AgentChatAdapter()
            val message = AiChatMessage(
                id = 101L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n$rawReply",
                isLocalOnly = true,
                toolCards = listOf(
                    AiToolCard(
                        AiToolCardType.OPTIONS, AiToolStatus.SUCCESS,
                        options = AiOptionsCard(ledgerName = "日常账本", assetCount = 2, categoryCount = 5)
                    ),
                    AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot)
                ),
                transcriptPrefixLength = receipt.length
            )
            val holder = bindWithAdapter(adapterContext, adapter, message)
            assertEquals(View.GONE, holder.textMessage.visibility)
            assertEquals("original transcript text remains available", rawReply,
                adapter.messageSnapshot().single().second)
            val replyToggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(replyToggle)
            assertEquals(
                adapterContext.getString(R.string.ai_reply_view),
                replyToggle!!.findViewById<TextView>(R.id.text_ai_reply_toggle).text.toString()
            )
            replyToggle.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            val renderedReply = holder.textMessage.text.toString()
            assertFalse(renderedReply.contains("**"))
            assertFalse(renderedReply.contains("- "))
            assertTrue(renderedReply.contains("已记好这笔支出，记录编号 110："))
            assertTrue(renderedReply.contains("• 日期：2026-12-24（今天）"))
            assertTrue(renderedReply.contains("• 金额：12.50"))
            assertBoldSpan(holder.textMessage.text, "110")
            val expandedToggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)!!
            assertEquals(
                adapterContext.getString(R.string.ai_reply_hide),
                expandedToggle.findViewById<TextView>(R.id.text_ai_reply_toggle).text.toString()
            )

            // Process and reply folds keep independent expanded states while rebinding.
            holder.layoutRecordCards.getChildAt(1).performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(
                View.VISIBLE,
                (holder.layoutRecordCards.getChildAt(2) as LinearLayout).visibility
            )
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)!!.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.GONE, holder.textMessage.visibility)
            assertEquals(
                View.VISIBLE,
                (holder.layoutRecordCards.getChildAt(2) as LinearLayout).visibility
            )

            val updateAdapter = AgentChatAdapter()
            val update = AiChatMessage(
                id = 102L, role = AiChatRole.ASSISTANT, content = "已修改 **金额**",
                isLocalOnly = true,
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_UPDATE, AiToolStatus.SUCCESS,
                    before = snapshot, after = snapshot.copy(amount = "20.00"),
                    changedFields = listOf(AiRecordChangeFields.AMOUNT)
                ))
            )
            val updateHolder = bindWithAdapter(adapterContext, updateAdapter, update)
            assertEquals(View.GONE, updateHolder.textMessage.visibility)
            val updateToggle = childContaining(updateHolder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(updateToggle)
            updateToggle!!.performClick()
            updateAdapter.onBindViewHolder(updateHolder, 0)
            assertEquals(View.VISIBLE, updateHolder.textMessage.visibility)
            assertBoldSpan(updateHolder.textMessage.text, "金额")

            val deleteHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 103L, role = AiChatRole.ASSISTANT, content = "已删除这条账单",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.RECORD_DELETE, AiToolStatus.SUCCESS, before = snapshot
                    ))
                )
            )
            assertEquals(View.GONE, deleteHolder.textMessage.visibility)
            assertNotNull(childContaining(deleteHolder.layoutRecordCards, R.id.text_ai_reply_toggle))

            val queryAdapter = AgentChatAdapter()
            val completeQuery = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                keyword = "午餐", returnedCount = 1, hasMore = false, explicitDetails = true,
                rows = listOf(snapshot)
            )
            val queryHolder = bindWithAdapter(
                adapterContext, queryAdapter,
                AiChatMessage(
                    id = 104L, role = AiChatRole.ASSISTANT, content = "查到 **1** 条记录",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = completeQuery
                    ))
                )
            )
            assertEquals(View.GONE, queryHolder.textMessage.visibility)
            val queryToggle = childContaining(queryHolder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(queryToggle)
            queryToggle!!.performClick()
            queryAdapter.onBindViewHolder(queryHolder, 0)
            assertEquals(View.VISIBLE, queryHolder.textMessage.visibility)
            assertBoldSpan(queryHolder.textMessage.text, "1")
        }
    }

    @Test
    fun replyFold_staysDirectForAdvicePartialFailureOptionsUncertaintyAndPlainChat() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            fun assertDirect(message: AiChatMessage): AgentChatAdapter.AgentChatViewHolder {
                val holder = bindWithAdapter(adapterContext, AgentChatAdapter(), message)
                assertEquals(View.VISIBLE, holder.textMessage.visibility)
                assertNull(childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle))
                return holder
            }

            val receipt = "已完成：查询账单"
            val partialQuery = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = true, explicitDetails = false, rows = listOf(snapshot)
            )
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "$receipt\n\n建议 **少花钱**",
                analysis = AiChatAnalysis(receipt.length, "范围：2026-12-01 至 2026-12-10", partial = true),
                isLocalOnly = true,
                toolCards = listOf(AiToolCard(
                    AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = partialQuery
                )),
                transcriptPrefixLength = receipt.length
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "查询到部分结果",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = partialQuery
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "保存失败，请稍后重试",
                toolCards = listOf(AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.FAILED))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "已取消本次操作",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_DELETE, AiToolStatus.CANCELLED, before = snapshot
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "已记好，但该账户可能余额不足，请核对。",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "已记好。你已超出本月预算 200 元。",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "已记好。\n\n你已超出本月预算 200 元。",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "已记好。\n\n这笔已计入餐饮分类。",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "已记好，需要再记一笔吗？",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                ))
            ))
            val completeQuery = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = false, rows = listOf(snapshot)
            )
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "本月餐饮占总支出60%，比上月翻倍。",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = completeQuery
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "查询结果。\n\n本月餐饮占总支出60%。",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = completeQuery
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "没有符合条件的账单。",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.QUERY, AiToolStatus.EMPTY,
                    query = completeQuery.copy(returnedCount = 0, rows = emptyList())
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "选项已读取",
                toolCards = listOf(AiToolCard(
                    AiToolCardType.OPTIONS, AiToolStatus.SUCCESS,
                    options = AiOptionsCard(ledgerName = "日常账本", assetCount = 2, categoryCount = 5)
                ))
            ))
            assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "请问这笔支出发生在哪一天？"
            ))
            val recordRead = assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "这是这笔记录",
                isLocalOnly = true,
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_READ, AiToolStatus.SUCCESS, after = snapshot
                ))
            ))
            assertNotNull(recordRead.layoutRecordCards.findViewById<View>(R.id.text_ai_compact_caption))
            val plain = assertDirect(AiChatMessage(
                role = AiChatRole.ASSISTANT, content = "记录编号 **110** 已保存"
            ))
            assertEquals("记录编号 110 已保存", plain.textMessage.text.toString())
            assertBoldSpan(plain.textMessage.text, "110")
        }
    }

    @Test
    fun previewRenderer_collapsesTechnicalAndSharingSectionsWithIndependentTogglesAndShortDestination() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val preview = AiRecordEngine.Preview(
                ledgerId = 1L, ledgerName = "日常账本",
                action = AiToolCardType.RECORD_CREATE, recordId = null,
                before = null, after = snapshot, changedFields = emptyList(),
                balanceChanges = emptyList(), sharedLedgerNames = emptyList(), attachmentCount = 0
            )
            val plan = AiRecordEngine.Plan(
                call = RecordToolProtocol.Call("call", "create_record", "{}"),
                title = adapterContext.getString(R.string.ai_record_create),
                details = "technical details\n" + adapterContext.getString(R.string.ai_record_balances),
                fingerprint = "preview-fp", createdAt = 0L, targetId = null, preview = preview
            )
            val nonOfficial = LayoutInflater.from(adapterContext)
                .inflate(R.layout.bottom_sheet_ai_record_preview, FrameLayout(adapterContext), false)
            AiRecordPreviewRenderer.bind(nonOfficial, plan, "https://service.example:443", "test-model")
            val detailsHeader = nonOfficial.findViewById<View>(R.id.row_ai_preview_details)
            val shareHeader = nonOfficial.findViewById<View>(R.id.row_ai_preview_share)
            val detailsBody = nonOfficial.findViewById<View>(R.id.text_ai_preview_details_body)
            val shareBody = nonOfficial.findViewById<View>(R.id.text_ai_preview_disclosure)
            assertEquals(View.GONE, detailsBody.visibility)
            assertEquals(View.GONE, shareBody.visibility)
            assertEquals(
                View.VISIBLE,
                nonOfficial.findViewById<View>(R.id.text_ai_preview_disclosure_summary).visibility
            )
            assertEquals(
                View.VISIBLE,
                nonOfficial.findViewById<View>(R.id.text_ai_preview_expiry).visibility
            )
            assertEquals(
                adapterContext.getString(R.string.ai_preview_share_destination, "service.example"),
                nonOfficial.findViewById<TextView>(R.id.text_ai_preview_share_destination).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_preview_share_expand_destination, "service.example"),
                shareHeader.contentDescription.toString()
            )
            assertTrue(shareHeader.contentDescription.toString().contains("service.example"))
            assertEquals(
                adapterContext.getString(R.string.ai_preview_details_expand),
                detailsHeader.contentDescription.toString()
            )
            val density = adapterContext.resources.displayMetrics.density
            assertTrue(detailsHeader.minimumHeight >= (48 * density).toInt() - 1)
            assertTrue(shareHeader.minimumHeight >= (48 * density).toInt() - 1)
            val detailsVisual = (detailsHeader as android.view.ViewGroup).getChildAt(0)
            val shareVisual = (shareHeader as android.view.ViewGroup).getChildAt(0)
            assertTrue(detailsVisual.minimumHeight >= (32 * density).toInt() - 1)
            assertTrue(detailsVisual.minimumHeight <= (36 * density).toInt() + 1)
            assertTrue(shareVisual.minimumHeight >= (32 * density).toInt() - 1)
            assertTrue(shareVisual.minimumHeight <= (36 * density).toInt() + 1)

            detailsHeader.performClick()
            assertEquals(View.VISIBLE, detailsBody.visibility)
            assertEquals(View.GONE, shareBody.visibility)
            assertEquals(
                adapterContext.getString(R.string.ai_preview_details_collapse),
                detailsHeader.contentDescription.toString()
            )
            assertFalse(
                nonOfficial.findViewById<TextView>(R.id.text_ai_preview_details_body)
                    .text.toString().contains("service.example")
            )
            shareHeader.performClick()
            assertEquals(View.VISIBLE, shareBody.visibility)
            assertEquals(View.VISIBLE, detailsBody.visibility)
            assertEquals(
                adapterContext.getString(R.string.ai_preview_share_collapse_destination, "service.example"),
                shareHeader.contentDescription.toString()
            )
            assertTrue(shareHeader.contentDescription.toString().contains("service.example"))
            val disclosure = nonOfficial.findViewById<TextView>(R.id.text_ai_preview_disclosure)
                .text.toString()
            assertTrue(disclosure.contains("https://service.example:443"))
            assertTrue(disclosure.contains("test-model"))
            shareHeader.performClick()
            assertEquals(View.GONE, shareBody.visibility)
            assertEquals(View.VISIBLE, detailsBody.visibility)

            val official = LayoutInflater.from(adapterContext)
                .inflate(R.layout.bottom_sheet_ai_record_preview, FrameLayout(adapterContext), false)
            AiRecordPreviewRenderer.bind(official, plan, "https://api.deepseek.com:443", "deepseek-flash")
            assertEquals(
                adapterContext.getString(
                    R.string.ai_preview_share_destination,
                    adapterContext.getString(R.string.ai_preview_provider_deepseek)
                ),
                official.findViewById<TextView>(R.id.text_ai_preview_share_destination).text.toString()
            )
            assertTrue(
                official.findViewById<View>(R.id.row_ai_preview_share).contentDescription
                    .toString().contains("DeepSeek")
            )
            val full = official.findViewById<TextView>(R.id.text_ai_preview_disclosure).text.toString()
            assertTrue(full.contains("https://api.deepseek.com:443"))
            assertTrue(full.contains("deepseek-flash"))

            val officialNonStandardPort = LayoutInflater.from(adapterContext)
                .inflate(R.layout.bottom_sheet_ai_record_preview, FrameLayout(adapterContext), false)
            AiRecordPreviewRenderer.bind(
                officialNonStandardPort, plan, "https://api.deepseek.com:8443", "deepseek-flash"
            )
            assertEquals(
                adapterContext.getString(
                    R.string.ai_preview_share_destination, "api.deepseek.com:8443"
                ),
                officialNonStandardPort.findViewById<TextView>(R.id.text_ai_preview_share_destination)
                    .text.toString()
            )
            assertTrue(
                officialNonStandardPort.findViewById<View>(R.id.row_ai_preview_share)
                    .contentDescription.toString().contains("api.deepseek.com:8443")
            )

            val officialHttp = LayoutInflater.from(adapterContext)
                .inflate(R.layout.bottom_sheet_ai_record_preview, FrameLayout(adapterContext), false)
            AiRecordPreviewRenderer.bind(
                officialHttp, plan, "http://api.deepseek.com:443", "deepseek-flash"
            )
            assertEquals(
                adapterContext.getString(
                    R.string.ai_preview_share_destination, "api.deepseek.com:443"
                ),
                officialHttp.findViewById<TextView>(R.id.text_ai_preview_share_destination)
                    .text.toString()
            )
        }
    }

    @Test
    fun compactMeta_wrapsLongAccountNameWithoutOrphanSeparator() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val longAccount = "招商银行工资卡（非常长的账户名称用于窄屏大字体）"
            val snapshot = recordSnapshot().copy(assetName = longAccount)
            val holder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 201L, role = AiChatRole.ASSISTANT, content = "已完成",
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                    ))
                )
            )
            val card = holder.layoutRecordCards.getChildAt(0)
            val accountView = card.findViewById<TextView>(R.id.text_ai_receipt_account)
            val contextView = card.findViewById<TextView>(R.id.text_ai_receipt_context)
            val meta = contextView.text.toString()
            assertTrue(accountView.text.toString().contains(longAccount))
            assertTrue(meta.contains("日常账本"))
            assertTrue(meta.contains("2026-12-02"))
            assertFalse(meta.startsWith("账本"))
            assertEquals(Int.MAX_VALUE, accountView.maxLines)
            assertNull(accountView.ellipsize)
            assertEquals(Int.MAX_VALUE, contextView.maxLines)
            assertNull(contextView.ellipsize)
            assertEquals("日常账本\u00A0·\u00A02026-12-02", meta)
            assertTrue(meta.contains("\u00A0·\u00A0"))
            assertFalse(meta.contains(" · "))

            val footer = card.findViewById<LinearLayout>(R.id.row_ai_receipt_footer)
            fun layoutFooter(widthDp: Int) {
                val widthPx = (widthDp * adapterContext.resources.displayMetrics.density).toInt()
                footer.measure(
                    View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                footer.layout(0, 0, widthPx, footer.measuredHeight)
            }
            layoutFooter(420)
            assertEquals(LinearLayout.HORIZONTAL, footer.orientation)
            assertEquals("日常账本\u00A0·\u00A02026-12-02", contextView.text.toString())
            layoutFooter(96)
            assertEquals("narrow footer stacks account and ledger/date metadata",
                LinearLayout.VERTICAL, footer.orientation)
            assertEquals("日常账本\n2026-12-02", contextView.text.toString())
            assertFalse("stacked metadata drops the now-orphaned separator",
                contextView.text.toString().contains("·"))
            assertTrue(accountView.text.toString().contains(longAccount))
            assertEquals(Int.MAX_VALUE, accountView.maxLines)
            assertNull(accountView.ellipsize)
            layoutFooter(420)
            assertEquals(LinearLayout.HORIZONTAL, footer.orientation)
            assertEquals("日常账本\u00A0·\u00A02026-12-02", contextView.text.toString())

            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true,
                rows = listOf(snapshot)
            )
            val queryAdapter = AgentChatAdapter()
            val queryHolder = bindWithAdapter(
                adapterContext, queryAdapter,
                AiChatMessage(
                    id = 202L, role = AiChatRole.ASSISTANT, content = "查询结果",
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query
                    ))
                )
            )
            queryToggle(queryHolder.layoutRecordCards)!!.performClick()
            queryAdapter.onBindViewHolder(queryHolder, 0)
            val rows = queryHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card)
                .findViewById<LinearLayout>(R.id.layout_ai_query_card_rows)
            val rowMetaView = rows.getChildAt(0).findViewById<TextView>(R.id.text_ai_query_row_meta)
            assertTrue(rowMetaView.text.toString().contains(longAccount))
            assertEquals(Int.MAX_VALUE, rowMetaView.maxLines)
            assertNull(rowMetaView.ellipsize)
            assertEquals(
                "2026-12-02\u00A0·\u00A0" + longAccount + "\u00A0·\u00A0午餐",
                rowMetaView.text.toString()
            )
            assertTrue(rowMetaView.text.toString().contains("\u00A0·\u00A0"))
            assertFalse(rowMetaView.text.toString().contains(" · "))
        }
    }

    @Test
    fun receiptCard_withoutNote_showsCategoryOnceAndWholeCardAction() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot().copy(description = null)
            var opened: AiRecordSnapshot? = null
            val adapter = AgentChatAdapter(onOpenRecord = { opened = it })
            val holder = bindWithAdapter(
                adapterContext, adapter,
                AiChatMessage(
                    id = 301L, role = AiChatRole.ASSISTANT, content = "已记好",
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                    ))
                )
            )
            val card = holder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_receipt_recorded),
                card.findViewById<TextView>(R.id.text_ai_compact_caption).text.toString()
            )
            assertEquals(
                "餐饮食品 / 餐饮",
                card.findViewById<TextView>(R.id.text_ai_receipt_title).text.toString()
            )
            assertEquals(
                View.GONE,
                card.findViewById<View>(R.id.text_ai_receipt_subtitle).visibility
            )
            val detail = card.findViewById<TextView>(R.id.text_ai_receipt_detail)
            assertEquals(View.VISIBLE, detail.visibility)
            assertEquals(adapterContext.getString(R.string.ai_receipt_detail), detail.text.toString())
            assertNull(card.findViewById<View>(R.id.text_ai_compact_detail_action))
            assertTrue(card.isClickable)
            assertTrue(card.isFocusable)
            assertNotNull(card.foreground)
            val description = card.contentDescription.toString()
            listOf("已记账", "餐饮食品 / 餐饮", "-¥12.50", "钱包", "日常账本", "查看账单详情")
                .forEach { assertTrue("missing accessibility text: $it", description.contains(it)) }
            assertTrue(card.performClick())
            assertEquals(snapshot, opened)
        }
    }

    @Test
    fun receiptCard_transferPreservesBothAccountsFeeAndWrappingMetadata() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val longFrom = "招商银行工资卡（非常长的付款账户名称用于窄屏测试）"
            val longTo = "余额宝灵活存取账户（非常长的转入账户名称用于窄屏测试）"
            val snapshot = recordSnapshot().copy(
                type = 2,
                categoryPath = "",
                categoryName = "",
                categoryIcon = null,
                assetName = longFrom,
                destinationAssetName = longTo,
                fee = "2.50",
                description = "转账备注"
            )
            val holder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 302L, role = AiChatRole.ASSISTANT, content = "已记好",
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot
                    ))
                )
            )
            val card = holder.layoutRecordCards.getChildAt(0)
            assertEquals("转账备注", card.findViewById<TextView>(R.id.text_ai_receipt_title).text.toString())
            assertEquals(
                adapterContext.getString(R.string.record_type_transfer),
                card.findViewById<TextView>(R.id.text_ai_receipt_subtitle).text.toString()
            )
            assertEquals("¥12.50", card.findViewById<TextView>(R.id.text_ai_compact_amount).text.toString())
            val accountView = card.findViewById<TextView>(R.id.text_ai_receipt_account)
            val account = accountView.text.toString()
            assertTrue(account.contains(longFrom))
            assertTrue(account.contains(longTo))
            assertTrue(account.contains("\u00A0→\u00A0"))
            assertTrue(account.contains(
                adapterContext.getString(R.string.record_fee_included, "¥2.50")
            ))
            assertEquals(Int.MAX_VALUE, accountView.maxLines)
            assertNull(accountView.ellipsize)
            val contextView = card.findViewById<TextView>(R.id.text_ai_receipt_context)
            val contextText = contextView.text.toString()
            assertTrue(contextText.contains("日常账本"))
            assertTrue(contextText.contains("2026-12-02"))
            assertTrue(contextText.contains("\u00A0·\u00A0"))
            assertFalse(contextText.startsWith("账本"))
            assertEquals(Int.MAX_VALUE, contextView.maxLines)
            assertNull(contextView.ellipsize)
            assertFalse(
                card.findViewById<TextView>(R.id.text_ai_receipt_title).text.toString() ==
                    card.findViewById<TextView>(R.id.text_ai_receipt_subtitle).text.toString()
            )
        }
    }

    @Test
    fun legacyNoWritesPrefixAndNaturalMarkdownReply_foldWithCollapsedQueryRows() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：查询账单"
            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            val legacyPrefix = adapterContext.getString(R.string.ai_record_no_writes)
            val rawReply = "好的，已经帮你查到 **1** 笔记录。\n\n" +
                "### 查询结果\n" +
                "- **日期**：2026-12-02\n" +
                "- `分类`：餐饮"
            val adapter = AgentChatAdapter()
            val holder = bindWithAdapter(
                adapterContext, adapter,
                AiChatMessage(
                    id = 401L, role = AiChatRole.ASSISTANT,
                    content = "$receipt\n\n$legacyPrefix\n\n$rawReply",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query)),
                    transcriptPrefixLength = receipt.length
                )
            )
            val storedVisible = adapter.messageSnapshot().single().second
            assertTrue("stored transcript keeps legacy prefix", storedVisible.contains(legacyPrefix))
            assertTrue("stored transcript keeps raw Markdown and local prefix", storedVisible.contains("### 查询结果"))
            assertTrue(storedVisible.contains("**日期**"))
            assertEquals(View.GONE, holder.textMessage.visibility)
            assertEquals("", holder.textCoverageNotice.text.toString())
            assertEquals(View.GONE, holder.textCoverageNotice.visibility)
            assertNull(holder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            val queryDisclosure = queryToggle(holder.layoutRecordCards)
            assertNotNull("query results start folded", queryDisclosure)
            queryDisclosure!!.performClick()
            adapter.onBindViewHolder(holder, 0)
            val card = holder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card)
            val rows = card.findViewById<LinearLayout>(R.id.layout_ai_query_card_rows)
            assertEquals(View.VISIBLE, rows.visibility)
            assertEquals(1, rows.childCount)
            assertEquals(
                "餐饮食品 / 餐饮",
                rows.getChildAt(0).findViewById<TextView>(R.id.text_ai_query_row_title).text.toString()
            )
            val toggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(toggle)
            toggle!!.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            val rendered = holder.textMessage.text.toString()
            assertFalse(rendered.contains("**"))
            assertFalse(rendered.contains("##"))
            assertFalse(rendered.contains("`"))
            assertFalse(rendered.contains("- "))
            assertTrue(rendered.contains("好的，已经帮你查到 1 笔记录。"))
            assertTrue(rendered.contains("查询结果"))
            assertTrue(rendered.contains("• 日期：2026-12-02"))
            assertTrue(rendered.contains("• 分类：餐饮"))
            assertBoldSpan(holder.textMessage.text, "查询结果")
            val spanned = holder.textMessage.text as Spanned
            val headingStart = rendered.indexOf("查询结果")
            assertTrue(spanned.getSpans(headingStart, headingStart + 4, RelativeSizeSpan::class.java).isNotEmpty())
            val codeStart = rendered.indexOf("分类")
            assertTrue(spanned.getSpans(codeStart, codeStart + 2, TypefaceSpan::class.java)
                .any { it.family == "monospace" })
        }
    }

    @Test
    fun multiCompleteReadCardsFoldWhileAdviceSubstantiveAndOptionsStayDirect() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val completeQuery = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            val queryCard = AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = completeQuery)
            val multiQueryAdapter = AgentChatAdapter()
            val multiQueryHolder = bindWithAdapter(
                adapterContext, multiQueryAdapter,
                AiChatMessage(
                    id = 402L, role = AiChatRole.ASSISTANT, content = "已查到 2 笔记录。",
                    isLocalOnly = true, toolCards = listOf(queryCard, queryCard)
                )
            )
            assertEquals(View.GONE, multiQueryHolder.textMessage.visibility)
            assertNotNull(childContaining(multiQueryHolder.layoutRecordCards, R.id.text_ai_reply_toggle))
            assertEquals(2, multiQueryHolder.layoutRecordCards.childCount)
            assertNotNull("consecutive queries share one toggle", queryToggle(multiQueryHolder.layoutRecordCards))
            assertNull(multiQueryHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            queryToggle(multiQueryHolder.layoutRecordCards)!!.performClick()
            multiQueryAdapter.onBindViewHolder(multiQueryHolder, 0)
            val multiDetails = multiQueryHolder.layoutRecordCards.getChildAt(1) as LinearLayout
            assertEquals("both consecutive query cards expand under one toggle", 2, multiDetails.childCount)
            (0 until multiDetails.childCount).forEach { index ->
                val card = multiDetails.getChildAt(index)
                assertEquals(
                    View.VISIBLE,
                    card.findViewById<View>(R.id.layout_ai_query_card_rows).visibility
                )
            }

            val optionsCard = AiToolCard(
                AiToolCardType.OPTIONS, AiToolStatus.SUCCESS,
                options = AiOptionsCard(ledgerName = "日常账本", assetCount = 2, categoryCount = 5)
            )
            val optionsQueryHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 403L, role = AiChatRole.ASSISTANT,
                    content = "查询结果如下：\n- 日期：2026-12-02\n- 金额：-¥12.50",
                    isLocalOnly = true, toolCards = listOf(optionsCard, queryCard)
                )
            )
            assertEquals(View.GONE, optionsQueryHolder.textMessage.visibility)
            assertNotNull(childContaining(optionsQueryHolder.layoutRecordCards, R.id.text_ai_reply_toggle))

            val readHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 404L, role = AiChatRole.ASSISTANT,
                    content = "记录详情如下：\n- 金额：-¥12.50",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(AiToolCardType.RECORD_READ, AiToolStatus.SUCCESS, after = snapshot))
                )
            )
            assertEquals(View.GONE, readHolder.textMessage.visibility)
            assertNotNull(childContaining(readHolder.layoutRecordCards, R.id.text_ai_reply_toggle))

            val optionsOnly = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 405L, role = AiChatRole.ASSISTANT, content = "选项已读取",
                    isLocalOnly = true, toolCards = listOf(optionsCard)
                )
            )
            assertEquals(View.VISIBLE, optionsOnly.textMessage.visibility)
            assertNull(childContaining(optionsOnly.layoutRecordCards, R.id.text_ai_reply_toggle))

            val advice = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 406L, role = AiChatRole.ASSISTANT,
                    content = "建议减少外卖。本月外卖占比较高，可以先设定每周上限。",
                    isLocalOnly = true, toolCards = listOf(queryCard),
                    analysis = AiChatAnalysis(0, "范围：2026-12-01 至 2026-12-31", partial = false)
                )
            )
            assertEquals(View.VISIBLE, advice.textMessage.visibility)
            assertTrue(advice.textMessage.text.toString().contains("建议减少外卖"))
            assertNull(childContaining(advice.layoutRecordCards, R.id.text_ai_reply_toggle))

            val substantive = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 407L, role = AiChatRole.ASSISTANT, content = "已记好。\n\n提醒：余额可能不足。",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot))
                )
            )
            assertEquals(View.VISIBLE, substantive.textMessage.visibility)
            assertNull(childContaining(substantive.layoutRecordCards, R.id.text_ai_reply_toggle))
        }
    }

    @Test
    fun localNoticesAndUnconfirmedWriteClaimsStayClearAndNative() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：新增账单\n账单 7"
            val queryReceipt = "已完成：查询账单"
            val completeQuery = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            val legacyFollowup = adapterContext.getString(R.string.ai_record_followup_failed)
            val followupHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 410L, role = AiChatRole.ASSISTANT,
                    content = "$receipt\n\n$legacyFollowup\n\n已取消",
                    isError = true, isLocalOnly = true, transcriptPrefixLength = receipt.length,
                    toolCards = listOf(
                        AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot),
                        AiToolCard(AiToolCardType.STATUS, AiToolStatus.CANCELLED)
                    )
                )
            )
            assertEquals("已取消", followupHolder.textMessage.text.toString())
            val followStatus = childContaining(followupHolder.layoutRecordCards, R.id.text_ai_tool_card_title)!!
            assertEquals(
                adapterContext.getString(R.string.ai_status_followup_failed),
                followStatus.findViewById<TextView>(R.id.text_ai_tool_card_title).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_status_followup_failed_detail),
                followStatus.findViewById<TextView>(R.id.text_ai_tool_card_detail).text.toString()
            )

            val rejectedText = adapterContext.getString(R.string.ai_record_rejected)
            val rejectHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 411L, role = AiChatRole.ASSISTANT,
                    content = "$queryReceipt\n\n$legacyFollowup\n\n$rejectedText",
                    isError = true, isLocalOnly = true, transcriptPrefixLength = queryReceipt.length,
                    toolCards = listOf(
                        AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = completeQuery),
                        AiToolCard(AiToolCardType.STATUS, AiToolStatus.REJECTED)
                    )
                )
            )
            assertEquals(rejectedText, rejectHolder.textMessage.text.toString())
            assertFalse(rejectHolder.textMessage.text.toString().contains(legacyFollowup))
            val rejectStatus = childContaining(rejectHolder.layoutRecordCards, R.id.text_ai_tool_card_title)!!
            assertEquals(
                adapterContext.getString(R.string.ai_status_rejected),
                rejectStatus.findViewById<TextView>(R.id.text_ai_tool_card_title).text.toString()
            )
            assertEquals(
                "legacy follow-up prefix must not add a warning to a rejected turn",
                2,
                rejectHolder.layoutRecordCards.childCount
            )

            val analysisLegacy = adapterContext.getString(R.string.ai_record_analysis_incomplete)
            val analysisHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 412L, role = AiChatRole.ASSISTANT,
                    content = "$queryReceipt\n\n$analysisLegacy\n\n服务失败",
                    isError = true, isLocalOnly = true, transcriptPrefixLength = queryReceipt.length,
                    analysis = AiChatAnalysis(queryReceipt.length, "范围", partial = false),
                    toolCards = listOf(
                        AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = completeQuery),
                        AiToolCard(AiToolCardType.STATUS, AiToolStatus.FAILED)
                    )
                )
            )
            assertEquals("服务失败", analysisHolder.textMessage.text.toString())
            val analysisStatus = childContaining(analysisHolder.layoutRecordCards, R.id.text_ai_tool_card_title)!!
            assertEquals(
                adapterContext.getString(R.string.ai_status_analysis_incomplete),
                analysisStatus.findViewById<TextView>(R.id.text_ai_tool_card_title).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_status_analysis_incomplete_detail),
                analysisStatus.findViewById<TextView>(R.id.text_ai_tool_card_detail).text.toString()
            )

            val writeFinishedHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 413L, role = AiChatRole.ASSISTANT,
                    content = "$receipt\n\n" + adapterContext.getString(R.string.ai_record_write_finished),
                    isError = true, isLocalOnly = true, transcriptPrefixLength = receipt.length,
                    localNotice = AiLocalNotice.WRITE_ALREADY_COMPLETED,
                    toolCards = listOf(
                        AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot),
                        AiToolCard(AiToolCardType.STATUS, AiToolStatus.FAILED)
                    )
                )
            )
            val writeStatus = childContaining(writeFinishedHolder.layoutRecordCards, R.id.text_ai_tool_card_title)!!
            assertEquals(
                adapterContext.getString(R.string.ai_status_write_already_completed),
                writeStatus.findViewById<TextView>(R.id.text_ai_tool_card_title).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_status_write_already_completed_detail),
                writeStatus.findViewById<TextView>(R.id.text_ai_tool_card_detail).text.toString()
            )

            val claimHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 414L, role = AiChatRole.ASSISTANT,
                    content = "已为你记好这笔午餐支出，金额 12.50 元。",
                    isLocalOnly = true
                )
            )
            assertEquals(View.VISIBLE, claimHolder.layoutRecordCards.visibility)
            val claimTitle = claimHolder.layoutRecordCards.getChildAt(0)
                .findViewById<TextView>(R.id.text_ai_tool_card_title)
            assertEquals(
                adapterContext.getString(R.string.ai_unconfirmed_write_title), claimTitle.text.toString()
            )
            assertEquals(View.VISIBLE, claimHolder.textMessage.visibility)
            assertTrue(claimHolder.textMessage.text.toString().contains("已为你记好"))

            val queryClaimHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 415L, role = AiChatRole.ASSISTANT, content = "已经帮你记账成功。",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = completeQuery))
                )
            )
            assertEquals(
                adapterContext.getString(R.string.ai_unconfirmed_write_title),
                queryClaimHolder.layoutRecordCards.getChildAt(0)
                    .findViewById<TextView>(R.id.text_ai_tool_card_title).text.toString()
            )
            assertNull(childContaining(queryClaimHolder.layoutRecordCards, R.id.text_ai_reply_toggle))

            val plainHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 416L, role = AiChatRole.ASSISTANT,
                    content = "你好，请问今天想记哪一笔？", isLocalOnly = true
                )
            )
            assertEquals(View.GONE, plainHolder.layoutRecordCards.visibility)
            assertEquals(View.VISIBLE, plainHolder.textMessage.visibility)

            val legacyPlain = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 417L, role = AiChatRole.ASSISTANT,
                    content = adapterContext.getString(R.string.ai_record_no_writes) + "\n\n你好",
                    isLocalOnly = true
                )
            )
            assertEquals("你好", legacyPlain.textMessage.text.toString())
            assertEquals(View.GONE, legacyPlain.layoutRecordCards.visibility)
        }
    }

    @Test
    fun markdownRendererAndDisclosureControlsStayUnifiedSafeAndReadable() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val raw = "## 本周汇总\n\n" +
                "- **金额**：`12.50` 元\n" +
                "1. 第一项\n" +
                "> 引用\n" +
                "~~旧~~ *斜体* <b>不是HTML</b>"
            val markdownAdapter = AgentChatAdapter()
            val markdownHolder = bindWithAdapter(
                adapterContext, markdownAdapter,
                AiChatMessage(id = 420L, role = AiChatRole.ASSISTANT, content = raw)
            )
            assertEquals(raw, markdownAdapter.messageSnapshot().single().second)
            val rendered = markdownHolder.textMessage.text.toString()
            assertFalse(rendered.contains("##"))
            assertFalse(rendered.contains("**"))
            assertFalse(rendered.contains("`"))
            assertFalse(rendered.contains("~~"))
            assertTrue(rendered.contains("本周汇总"))
            assertTrue(rendered.contains("• 金额：12.50 元"))
            assertTrue(rendered.contains("1. 第一项"))
            assertTrue(rendered.contains("│ 引用"))
            assertTrue(rendered.contains("<b>不是HTML</b>"))
            assertBoldSpan(markdownHolder.textMessage.text, "本周汇总")
            assertBoldSpan(markdownHolder.textMessage.text, "金额")
            val spanned = markdownHolder.textMessage.text as Spanned
            val headingStart = rendered.indexOf("本周汇总")
            assertTrue(spanned.getSpans(headingStart, headingStart + 4, RelativeSizeSpan::class.java).isNotEmpty())
            val codeStart = rendered.indexOf("12.50")
            assertTrue(spanned.getSpans(codeStart, codeStart + 5, TypefaceSpan::class.java)
                .any { it.family == "monospace" })
            assertTrue(spanned.getSpans(codeStart, codeStart + 5, BackgroundColorSpan::class.java).isNotEmpty())
            val strikeStart = rendered.indexOf("旧")
            assertTrue(spanned.getSpans(strikeStart, strikeStart + 1, StrikethroughSpan::class.java).isNotEmpty())
            val italicStart = rendered.indexOf("斜体")
            assertTrue(spanned.getSpans(italicStart, italicStart + 2, StyleSpan::class.java)
                .any { it.style == Typeface.ITALIC })

            val reasoningAdapter = AgentChatAdapter()
            reasoningAdapter.submitMessages(listOf(AiChatMessage(
                id = 421L, role = AiChatRole.ASSISTANT,
                content = "answer", reasoning = "thinking"
            )))
            val reasoningHolder = reasoningAdapter.onCreateViewHolder(FrameLayout(adapterContext), 0)
            reasoningAdapter.onBindViewHolder(reasoningHolder, 0)
            val density = adapterContext.resources.displayMetrics.density
            assertTrue(reasoningHolder.rowReasoningHeader.minimumHeight >= (48 * density).toInt() - 1)
            assertEquals(
                adapterContext.getString(R.string.agent_reasoning_expand),
                reasoningHolder.rowReasoningHeader.contentDescription.toString()
            )
            assertEquals(2, reasoningHolder.textReasoningBody.maxLines)
            reasoningHolder.rowReasoningHeader.performClick()
            reasoningAdapter.onBindViewHolder(reasoningHolder, 0)
            assertEquals(Int.MAX_VALUE, reasoningHolder.textReasoningBody.maxLines)

            val longLedger = "这是一个非常长的日常账本名称用于窄屏和大字体测试"
            val longSnapshot = recordSnapshot().copy(
                ledgerName = longLedger,
                categoryPath = "非常长的分类路径 / 用于测试不截断 / 叶子分类",
                description = "非常长的备注用于确认紧凑卡不会静默裁切内容"
            )
            val longQuery = AiQueryCard(
                ledgerName = longLedger, startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(longSnapshot)
            )
            val longQueryAdapter = AgentChatAdapter()
            val queryHolder = bindWithAdapter(
                adapterContext, longQueryAdapter,
                AiChatMessage(
                    id = 422L, role = AiChatRole.ASSISTANT, content = "查询结果",
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = longQuery
                    ))
                )
            )
            queryToggle(queryHolder.layoutRecordCards)!!.performClick()
            longQueryAdapter.onBindViewHolder(queryHolder, 0)
            val queryCard = queryHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card)
            val queryLedger = queryCard.findViewById<TextView>(R.id.text_ai_query_card_ledger)
            assertEquals(Int.MAX_VALUE, queryLedger.maxLines)
            assertNull(queryLedger.ellipsize)
            val queryRow = queryCard.findViewById<LinearLayout>(R.id.layout_ai_query_card_rows).getChildAt(0)
            val queryRowTitle = queryRow.findViewById<TextView>(R.id.text_ai_query_row_title)
            assertEquals(Int.MAX_VALUE, queryRowTitle.maxLines)
            assertNull(queryRowTitle.ellipsize)

            val compactHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 423L, role = AiChatRole.ASSISTANT, content = "记录",
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.RECORD_READ, AiToolStatus.SUCCESS, after = longSnapshot
                    ))
                )
            )
            val compactCard = compactHolder.layoutRecordCards.getChildAt(0)
            val compactCategory = compactCard.findViewById<TextView>(R.id.text_ai_compact_category)
            val compactNote = compactCard.findViewById<TextView>(R.id.text_ai_compact_note)
            assertEquals(Int.MAX_VALUE, compactCategory.maxLines)
            assertNull(compactCategory.ellipsize)
            assertEquals(Int.MAX_VALUE, compactNote.maxLines)
            assertNull(compactNote.ellipsize)

            val waitingHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 424L, role = AiChatRole.ASSISTANT, content = "",
                    localStatus = "正在分析…",
                    toolCards = listOf(AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = longQuery))
                )
            )
            assertEquals(View.GONE, waitingHolder.textMessage.visibility)
            assertEquals(View.VISIBLE, waitingHolder.textLocalStatus.visibility)
            assertEquals("正在分析…", waitingHolder.textLocalStatus.text.toString())

            val preview = AiRecordEngine.Preview(
                ledgerId = 1L, ledgerName = longLedger,
                action = AiToolCardType.RECORD_CREATE, recordId = null,
                before = null, after = longSnapshot, changedFields = emptyList(),
                balanceChanges = listOf(AiRecordEngine.BalanceChange(
                    assetId = 1L, assetName = longLedger, beforeYuan = "1000.00", afterYuan = "987.50"
                )),
                sharedLedgerNames = emptyList(), attachmentCount = 0
            )
            val plan = AiRecordEngine.Plan(
                call = RecordToolProtocol.Call("call", "create_record", "{}"),
                title = adapterContext.getString(R.string.ai_record_create),
                details = "technical details", fingerprint = "fp", createdAt = 0L,
                targetId = null, preview = preview
            )
            val sheet = LayoutInflater.from(adapterContext)
                .inflate(R.layout.bottom_sheet_ai_record_preview, FrameLayout(adapterContext), false)
            AiRecordPreviewRenderer.bind(sheet, plan, "https://very-long-destination-host.example:8443", "test-model")
            val previewLedger = sheet.findViewById<TextView>(R.id.text_ai_preview_ledger)
            assertEquals(Int.MAX_VALUE, previewLedger.maxLines)
            assertNull(previewLedger.ellipsize)
            val destination = sheet.findViewById<TextView>(R.id.text_ai_preview_share_destination)
            assertEquals(Int.MAX_VALUE, destination.maxLines)
            assertNull(destination.ellipsize)
            val balanceRow = sheet.findViewById<LinearLayout>(R.id.layout_ai_preview_balances).getChildAt(0)
            assertEquals(LinearLayout.VERTICAL, (balanceRow as LinearLayout).orientation)
            assertTrue(sheet.findViewById<View>(R.id.row_ai_preview_share).minimumHeight >= (48 * density).toInt() - 1)
            assertTrue(sheet.findViewById<View>(R.id.row_ai_preview_details).minimumHeight >= (48 * density).toInt() - 1)
        }
    }

    @Test
    fun clarificationCard_rendersCompactPendingStateMissingRowsAndProcessFold() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            var clickedCardId: String? = null
            var clickedAction: AiClarificationAction? = null
            val card = AiClarificationCard(
                id = "clarify-1", ledgerId = 1L, sessionId = 2L, createdAtMillis = 1_000L,
                type = 0, date = "2026-12-24",
                categoryId = 3L, categoryPath = "医疗 / 药品", categoryIcon = "tabler_pill",
                description = "买药", amountHint = "6.00", paymentHint = "支付宝",
                question = "请确认"
            )
            val message = AiChatMessage(
                id = 501L, sessionId = 2L, role = AiChatRole.ASSISTANT,
                content = "本轮未新增、修改或删除账单。\n\n",
                isLocalOnly = true,
                toolCards = listOf(
                    AiToolCard(
                        AiToolCardType.OPTIONS, AiToolStatus.SUCCESS,
                        options = AiOptionsCard(ledgerName = "日常账本", assetCount = 2, categoryCount = 5)
                    ),
                    AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query)
                ),
                clarification = card
            )
            val adapter = AgentChatAdapter(
                onClarificationAction = { id, action ->
                    clickedCardId = id
                    clickedAction = action
                },
                isClarificationActive = { true },
                nowMillis = { 2_000L }
            )
            val holder = bindWithAdapter(adapterContext, adapter, message)
            assertEquals(View.GONE, holder.textMessage.visibility)
            assertEquals(View.VISIBLE, holder.layoutRecordCards.visibility)
            assertEquals(3, holder.layoutRecordCards.childCount)
            val cardView = holder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_caption),
                cardView.findViewById<TextView>(R.id.text_ai_clarification_caption).text.toString()
            )
            assertEquals("买药", cardView.findViewById<TextView>(R.id.text_ai_clarification_title).text.toString())
            val summary = cardView.findViewById<TextView>(R.id.text_ai_clarification_summary).text.toString()
            assertTrue(summary.contains("2026-12-24"))
            assertTrue(summary.contains("支出"))
            assertTrue(summary.contains("医疗 / 药品"))
            assertEquals("请确认", cardView.findViewById<TextView>(R.id.text_ai_clarification_question).text.toString())
            assertEquals(
                adapterContext.resources.getQuantityString(R.plurals.ai_clarification_remaining_count, 2, 2),
                cardView.findViewById<TextView>(R.id.text_ai_clarification_remaining).text.toString()
            )
            val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
            assertEquals(2, fields.childCount)
            val assetRow = fields.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_payment_source, "支付宝"),
                assetRow.findViewById<TextView>(R.id.text_ai_clarification_field_label).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_action_choose_asset),
                assetRow.findViewById<TextView>(R.id.text_ai_clarification_field_primary).text.toString()
            )
            assertEquals(
                View.GONE,
                assetRow.findViewById<View>(R.id.text_ai_clarification_field_secondary).visibility
            )
            assetRow.findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
            assertEquals("clarify-1", clickedCardId)
            assertEquals(AiClarificationAction.CHOOSE_ASSET, clickedAction)
            clickedAction = null
            assetRow.performClick()
            assertEquals("clarify-1", clickedCardId)
            assertEquals(AiClarificationAction.CHOOSE_ASSET, clickedAction)
            clickedAction = null
            assetRow.findViewById<View>(R.id.image_ai_clarification_field_chevron).performClick()
            assertEquals(AiClarificationAction.CHOOSE_ASSET, clickedAction)
            val amountRow = fields.getChildAt(1)
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_field_amount),
                amountRow.findViewById<TextView>(R.id.text_ai_clarification_field_label).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_action_amount_confirm, "6.00"),
                amountRow.findViewById<TextView>(R.id.text_ai_clarification_field_primary).text.toString()
            )
            amountRow.findViewById<View>(R.id.text_ai_clarification_field_primary).performClick()
            assertEquals(AiClarificationAction.CONFIRM_AMOUNT_HINT, clickedAction)
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_action_amount_edit),
                amountRow.findViewById<TextView>(R.id.text_ai_clarification_field_secondary).text.toString()
            )
            amountRow.findViewById<View>(R.id.text_ai_clarification_field_secondary).performClick()
            assertEquals(AiClarificationAction.EDIT_AMOUNT, clickedAction)
            val preview = cardView.findViewById<View>(R.id.button_ai_clarification_preview)
            assertFalse(preview.isEnabled)
            clickedAction = null
            preview.performClick()
            assertNull(clickedAction)

            val toggle = holder.layoutRecordCards.getChildAt(1)
            assertEquals(
                adapterContext.resources.getQuantityString(R.plurals.ai_process_view_count, 2, 2),
                toggle.findViewById<TextView>(R.id.text_ai_process_toggle).text.toString()
            )
            val process = holder.layoutRecordCards.getChildAt(2) as LinearLayout
            assertEquals(View.GONE, process.visibility)
            toggle.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, (holder.layoutRecordCards.getChildAt(2) as LinearLayout).visibility)

            val complete = card.copy(
                amount = "6.00", amountHint = null, assetId = 4L, assetName = "支付宝",
                assetResolved = true
            )
            val completeAdapter = AgentChatAdapter(
                onClarificationAction = { _, action -> clickedAction = action },
                isClarificationActive = { true },
                nowMillis = { 2_000L }
            )
            val completeHolder = bindWithAdapter(
                adapterContext, completeAdapter, message.copy(clarification = complete)
            )
            val completeCard = completeHolder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_ready),
                completeCard.findViewById<TextView>(R.id.text_ai_clarification_remaining).text.toString()
            )
            val completeFields = completeCard.findViewById<LinearLayout>(
                R.id.layout_ai_clarification_fields
            )
            assertEquals(View.VISIBLE, completeFields.visibility)
            assertEquals(1, completeFields.childCount)
            val completeAssetRow = completeFields.getChildAt(0)
            assertEquals(
                "支付宝",
                completeAssetRow.findViewById<TextView>(
                    R.id.text_ai_clarification_field_primary
                ).text.toString()
            )
            assertEquals(
                View.GONE,
                completeAssetRow.findViewById<View>(
                    R.id.text_ai_clarification_field_secondary
                ).visibility
            )
            clickedAction = null
            completeAssetRow.performClick()
            assertEquals(AiClarificationAction.CHOOSE_ASSET, clickedAction)
            val readyPreview = completeCard.findViewById<View>(R.id.button_ai_clarification_preview)
            assertTrue(readyPreview.isEnabled)
            clickedAction = null
            readyPreview.performClick()
            assertEquals(AiClarificationAction.PREVIEW, clickedAction)

            val unlinked = card.copy(
                amount = "6.00", amountHint = null, assetId = null, assetName = null,
                assetResolved = true
            )
            val unlinkedHolder = bindWithAdapter(
                adapterContext, completeAdapter, message.copy(clarification = unlinked)
            )
            val unlinkedCard = unlinkedHolder.layoutRecordCards.getChildAt(0)
            val unlinkedFields = unlinkedCard.findViewById<LinearLayout>(
                R.id.layout_ai_clarification_fields
            )
            assertEquals(View.VISIBLE, unlinkedFields.visibility)
            assertEquals(1, unlinkedFields.childCount)
            val unlinkedAssetRow = unlinkedFields.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_preview_edit_unlinked),
                unlinkedAssetRow.findViewById<TextView>(
                    R.id.text_ai_clarification_field_primary
                ).text.toString()
            )
            assertEquals(
                View.GONE,
                unlinkedAssetRow.findViewById<View>(
                    R.id.text_ai_clarification_field_secondary
                ).visibility
            )
            clickedAction = null
            unlinkedAssetRow.performClick()
            assertEquals(AiClarificationAction.CHOOSE_ASSET, clickedAction)
            assertTrue(unlinkedCard.findViewById<View>(
                R.id.button_ai_clarification_preview
            ).isEnabled)

            val inactiveAdapter = AgentChatAdapter(
                isClarificationActive = { false },
                nowMillis = { 2_000L }
            )
            val inactiveHolder = bindWithAdapter(adapterContext, inactiveAdapter, message)
            val inactiveCard = inactiveHolder.layoutRecordCards.getChildAt(0)
            assertEquals(View.GONE, inactiveCard.findViewById<View>(R.id.button_ai_clarification_preview).visibility)
            assertEquals(View.GONE, inactiveCard.findViewById<View>(R.id.layout_ai_clarification_fields).visibility)
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_inactive),
                inactiveCard.findViewById<TextView>(R.id.text_ai_clarification_inactive).text.toString()
            )
            val expiredAdapter = AgentChatAdapter(
                isClarificationActive = { true },
                nowMillis = { AiClarificationCard.TTL_MS + 5_000L }
            )
            val expiredHolder = bindWithAdapter(adapterContext, expiredAdapter, message)
            val expiredCard = expiredHolder.layoutRecordCards.getChildAt(0)
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_expired),
                expiredCard.findViewById<TextView>(R.id.text_ai_clarification_inactive).text.toString()
            )

            val reminderText = "请确认：本次未关联任何账户，也不会自动扣款。"
            val reminderHolder = bindWithAdapter(
                adapterContext,
                AgentChatAdapter(isClarificationActive = { true }, nowMillis = { 2_000L }),
                message.copy(content = reminderText, toolCards = emptyList())
            )
            assertEquals(View.VISIBLE, reminderHolder.textMessage.visibility)
            assertTrue(reminderHolder.textMessage.text.toString().contains("请确认"))

            val longText = "这是一段重复整理已知信息的说明，没有额外内容。".repeat(12)
            val longAdapter = AgentChatAdapter(
                isClarificationActive = { true }, nowMillis = { 2_000L }
            )
            val longHolder = bindWithAdapter(
                adapterContext, longAdapter,
                message.copy(content = longText, toolCards = emptyList())
            )
            assertEquals("long duplicate explanation folds instead of disappearing", View.GONE, longHolder.textMessage.visibility)
            val replyToggle = childContaining(longHolder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(replyToggle)
            replyToggle!!.performClick()
            longAdapter.onBindViewHolder(longHolder, 0)
            assertEquals(View.VISIBLE, longHolder.textMessage.visibility)
            assertTrue(longHolder.textMessage.text.toString().contains("重复整理"))

            val genericJson = "```json\n{\"action\":\"create_record\"}\n```"
            val genericHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(id = 509L, role = AiChatRole.ASSISTANT, content = genericJson, isLocalOnly = true)
            )
            assertEquals(View.VISIBLE, genericHolder.textMessage.visibility)
            assertTrue(genericHolder.textMessage.text.toString().contains("create_record"))

            val plainFollowupHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 510L, role = AiChatRole.ASSISTANT, content = "请问是用哪个账户支付的？",
                    isLocalOnly = true, toolCards = message.toolCards, foldProcessCards = true
                )
            )
            assertEquals(View.VISIBLE, plainFollowupHolder.textMessage.visibility)
            assertEquals("请问是用哪个账户支付的？", plainFollowupHolder.textMessage.text.toString())
            assertEquals(2, plainFollowupHolder.layoutRecordCards.childCount)
            val followupProcess = plainFollowupHolder.layoutRecordCards.getChildAt(1) as LinearLayout
            assertEquals(View.GONE, followupProcess.visibility)
        }
    }

    @Test
    fun newUserTurnRebindsHistoricalClarificationAndRejectsStaleAction() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val clarification = AiClarificationCard(
                id = "turn-clear", ledgerId = 1L, sessionId = 2L, createdAtMillis = 1_000L,
                type = 0, date = "2026-12-24", categoryId = 3L,
                categoryPath = "医疗 / 药品", categoryIcon = "tabler_pill",
                description = "买药", amountHint = "6.00", paymentHint = "支付宝",
                question = "请确认"
            )
            var active = true
            var actionCount = 0
            val assistant = AiChatMessage(
                id = 511L, sessionId = 2L, role = AiChatRole.ASSISTANT,
                content = "请确认", clarification = clarification
            )
            val adapter = AgentChatAdapter(
                onClarificationAction = { _, _ -> actionCount++ },
                isClarificationActive = { active },
                nowMillis = { 2_000L }
            )
            adapter.submitMessages(listOf(assistant))
            val parent = FrameLayout(adapterContext)
            val holder = adapter.onCreateViewHolder(parent, 0)
            adapter.onBindViewHolder(holder, 0)
            val oldFields = holder.layoutRecordCards.getChildAt(0)
                .findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
            val oldActionRow = oldFields.getChildAt(0)
            assertTrue(oldActionRow.isClickable)

            active = false
            adapter.appendMessage(AiChatMessage(
                id = 512L, sessionId = 2L, role = AiChatRole.USER, content = "继续"
            ))
            oldActionRow.performClick()
            assertEquals(0, actionCount)
            // The host refreshes the prior card after clearing its active clarification identity.
            adapter.replaceMessageAt(0, assistant)
            adapter.onBindViewHolder(holder, 0)
            val inactiveCard = holder.layoutRecordCards.getChildAt(0)
            assertEquals(
                View.GONE,
                inactiveCard.findViewById<View>(R.id.layout_ai_clarification_fields).visibility
            )
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_inactive),
                inactiveCard.findViewById<TextView>(R.id.text_ai_clarification_inactive).text.toString()
            )
        }
    }

    @Test
    fun localClarificationPreview_disclosesOnDeviceOnlyAndNeverSendsToModel() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val preview = AiRecordEngine.Preview(
                ledgerId = 1L, ledgerName = "日常账本",
                action = AiToolCardType.RECORD_CREATE, recordId = null,
                before = null, after = snapshot, changedFields = emptyList(),
                balanceChanges = emptyList(), sharedLedgerNames = emptyList(), attachmentCount = 0
            )
            val plan = AiRecordEngine.Plan(
                call = RecordToolProtocol.Call("clarification-1", "create_record", "{}"),
                title = adapterContext.getString(R.string.ai_record_create),
                details = "local technical details", fingerprint = "fp", createdAt = 0L,
                targetId = null, preview = preview
            )
            val sheet = LayoutInflater.from(adapterContext)
                .inflate(R.layout.bottom_sheet_ai_record_preview, FrameLayout(adapterContext), false)
            AiRecordPreviewRenderer.bind(
                sheet, plan, "https://service.example/v1/chat/completions",
                "test-model", sendResultToModel = false
            )
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_preview_local_destination),
                sheet.findViewById<TextView>(R.id.text_ai_preview_share_destination).text.toString()
            )
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_preview_local_summary),
                sheet.findViewById<TextView>(R.id.text_ai_preview_disclosure_summary).text.toString()
            )
            val shareHeader = sheet.findViewById<View>(R.id.row_ai_preview_share)
            assertEquals(
                adapterContext.getString(R.string.ai_preview_share_expand_local),
                shareHeader.contentDescription.toString()
            )
            shareHeader.performClick()
            val disclosure = sheet.findViewById<TextView>(R.id.text_ai_preview_disclosure).text.toString()
            assertEquals(
                adapterContext.getString(R.string.ai_clarification_preview_local_disclosure),
                disclosure
            )
            assertFalse(disclosure.contains("service.example"))
            assertFalse(disclosure.contains("test-model"))
            assertEquals(
                adapterContext.getString(R.string.ai_preview_share_collapse_local),
                shareHeader.contentDescription.toString()
            )
        }
    }

    @Test
    fun successfulDeleteMixedReply_keepsReminderVisibleAndFoldsTableTotalsAndOldTask() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：删除账单\n账单 7"
            val rawReply = "已删除这笔账单。\n\n" +
                "提醒：上次记录的预算余额请再核对。\n\n" +
                "当天其他流水：\n" +
                "| 日期 | 分类 | 金额 |\n" +
                "| --- | --- | --- |\n" +
                "| 2026-12-02 | 餐饮 | -¥12.50 |\n\n" +
                "合计：-¥12.50\n\n" +
                "另外，之前那笔待补充账单还缺少账户，需要补充吗？"
            val adapter = AgentChatAdapter()
            val message = AiChatMessage(
                id = 601L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n$rawReply",
                isLocalOnly = true,
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_DELETE, AiToolStatus.SUCCESS, before = snapshot
                )),
                transcriptPrefixLength = receipt.length
            )
            val holder = bindWithAdapter(adapterContext, adapter, message)
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            val collapsed = holder.textMessage.text.toString()
            assertTrue(collapsed.contains("提醒：上次记录的预算余额请再核对。"))
            assertFalse(collapsed.contains("当天其他流水"))
            assertFalse(collapsed.contains("合计"))
            assertFalse(collapsed.contains("待补充"))
            assertFalse(collapsed.contains("|"))
            assertTrue(
                "collapsed reminder stays above the receipt card",
                (holder.container as LinearLayout).indexOfChild(holder.textMessage) <
                    (holder.container as LinearLayout).indexOfChild(holder.layoutRecordCards)
            )
            assertTrue(
                "stored transcript keeps complete model reply",
                adapter.messageSnapshot().single().second.contains("| 日期 | 分类 | 金额 |")
            )
            val toggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(toggle)
            toggle!!.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            val expanded = holder.textMessage.text.toString()
            assertTrue(expanded.contains("提醒：上次记录的预算余额请再核对。"))
            assertTrue(expanded.contains("当天其他流水"))
            assertTrue(expanded.contains("• 日期：2026-12-02；分类：餐饮；金额：-¥12.50"))
            assertFalse(expanded.contains("|"))
            assertFalse(expanded.contains("| --- | --- | --- |"))
            assertTrue(expanded.contains("合计：-¥12.50"))
            assertTrue(expanded.contains("之前那笔待补充账单"))
            assertTrue(
                "expanded full reply returns below the receipt card",
                (holder.container as LinearLayout).indexOfChild(holder.layoutRecordCards) <
                    (holder.container as LinearLayout).indexOfChild(holder.textMessage)
            )
            val expandedToggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(expandedToggle)
            assertEquals(
                adapterContext.getString(R.string.ai_reply_hide),
                expandedToggle!!.findViewById<TextView>(R.id.text_ai_reply_toggle).text.toString()
            )
        }
    }

    @Test
    fun successfulDeleteVerboseFollowupWithoutReminder_startsFullyFolded() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：删除账单\n账单 7"
            val rawReply = "已删除这条账单。\n\n" +
                "当天其他流水：\n" +
                "| 日期 | 金额 |\n" +
                "| --- | --- |\n" +
                "| 2026-12-02 | -¥12.50 |\n\n" +
                "合计：-¥12.50\n\n" +
                "之前那笔待补充记录还没完成，需要补充吗？"
            val adapter = AgentChatAdapter()
            val holder = bindWithAdapter(
                adapterContext, adapter,
                AiChatMessage(
                    id = 602L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n$rawReply",
                    isLocalOnly = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.RECORD_DELETE, AiToolStatus.SUCCESS, before = snapshot
                    )),
                    transcriptPrefixLength = receipt.length
                )
            )
            assertEquals(View.GONE, holder.textMessage.visibility)
            val toggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(toggle)
            toggle!!.performClick()
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            val expanded = holder.textMessage.text.toString()
            assertFalse(expanded.contains("|"))
            assertTrue(expanded.contains("• 日期：2026-12-02；金额：-¥12.50"))
            assertTrue(expanded.contains("之前那笔待补充记录还没完成"))
        }
    }

    @Test
    fun successfulSingleDelete_foldsWrappedOldFollowupAndUnrequestedQueryTableButKeepsCurrentQuestionAndRisk() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：删除账单\n账单 88"
            val oldFollowupAndUnrequestedQuery = "已删除记录 88，即那笔 ¥12.00 的「示例」。\n" +
                "另外，上一条提到的「另一件事」这笔交易还没有记录，我仍在等你确认：\n" +
                "金额按 ¥8.00 记，账户用甲还是乙？\n" +
                "我查询了某日当天的当前记录，目前剩 3 笔，全部为支出\n" +
                "| 日期 | 分类 | 金额 |\n" +
                "| --- | --- | --- |\n" +
                "| 某日 | 餐饮 | -¥12.00 |\n" +
                "当日合计：-¥36.00"
            val deleted = AiChatMessage(
                id = 605L, role = AiChatRole.ASSISTANT,
                content = "$receipt\n\n$oldFollowupAndUnrequestedQuery",
                isLocalOnly = true,
                toolCards = listOf(AiToolCard(
                    AiToolCardType.RECORD_DELETE, AiToolStatus.SUCCESS, before = snapshot
                )),
                transcriptPrefixLength = receipt.length
            )
            val adapter = AgentChatAdapter()
            val holder = bindWithAdapter(adapterContext, adapter, deleted)
            assertEquals("one successful write keeps only the native card and reply control", View.GONE,
                holder.textMessage.visibility)
            val toggle = childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle)
            assertNotNull(toggle)
            assertTrue(adapter.messageSnapshot().single().second.contains(oldFollowupAndUnrequestedQuery))
            toggle!!.performClick()
            adapter.onBindViewHolder(holder, 0)
            val expanded = holder.textMessage.text.toString()
            assertTrue(expanded.contains("已删除记录 88，即那笔 ¥12.00 的「示例」。"))
            assertTrue(expanded.contains("另外，上一条提到的「另一件事」这笔交易还没有记录"))
            assertTrue(expanded.contains("我仍在等你确认："))
            assertTrue(expanded.contains("金额按 ¥8.00 记，账户用甲还是乙？"))
            assertTrue(expanded.contains("我查询了某日当天的当前记录，目前剩 3 笔，全部为支出"))
            assertTrue(expanded.contains("• 日期：某日；分类：餐饮；金额：-¥12.00"))
            assertTrue(expanded.contains("当日合计：-¥36.00"))
            assertFalse("expanded view never exposes a raw pipe table", expanded.contains("|"))

            val ordinaryConfirm = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                deleted.copy(id = 606L, content = "$receipt\n\n请确认：金额按 ¥8.00 记，账户用甲还是乙？")
            )
            assertEquals("a current-turn confirmation question stays visible",
                View.VISIBLE, ordinaryConfirm.textMessage.visibility)
            assertTrue(ordinaryConfirm.textMessage.text.toString().contains("请确认"))
            assertNull(childContaining(ordinaryConfirm.layoutRecordCards, R.id.text_ai_reply_toggle))

            val risk = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                deleted.copy(
                    id = 607L,
                    content = "$receipt\n\n警告：删除可能影响共享余额，请核对账户余额。"
                )
            )
            assertEquals(View.VISIBLE, risk.textMessage.visibility)
            assertTrue(risk.textMessage.text.toString().contains("警告：删除可能影响共享余额"))
            assertNull("a standalone safety warning stays direct without a redundant disclosure",
                childContaining(risk.layoutRecordCards, R.id.text_ai_reply_toggle))
        }
    }

    @Test
    fun explicitCompositeWriteRequest_keepsQueryCardAndTableDirect() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val receipt = "已完成：删除账单\n账单 7"
            val rawReply = "已删除这笔账单。\n\n" +
                "提醒：其他记录不受影响。\n\n" +
                "### 今天所有消费\n" +
                "| 日期 | 分类 | 金额 |\n" +
                "| --- | --- | --- |\n" +
                "| 2026-12-02 | 餐饮 | -¥12.50 |"
            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-02", endDate = "2026-12-02",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            val holder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 603L, role = AiChatRole.ASSISTANT, content = "$receipt\n\n$rawReply",
                    isLocalOnly = true,
                    toolCards = listOf(
                        AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query),
                        AiToolCard(AiToolCardType.RECORD_DELETE, AiToolStatus.SUCCESS, before = snapshot)
                    ),
                    transcriptPrefixLength = receipt.length,
                    explicitReplyRequest = true
                )
            )
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            assertNull(childContaining(holder.layoutRecordCards, R.id.text_ai_reply_toggle))
            assertNull(
                childContaining(holder.layoutRecordCards, R.id.text_ai_process_toggle)
            )
            assertEquals(2, holder.layoutRecordCards.childCount)
            assertNotNull(
                "explicit query details start folded without hiding the write receipt",
                queryToggle(holder.layoutRecordCards)
            )
            assertNull(holder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            val rendered = holder.textMessage.text.toString()
            assertFalse(rendered.contains("|"))
            assertTrue(rendered.contains("• 日期：2026-12-02；分类：餐饮；金额：-¥12.50"))
            assertTrue(rendered.contains("提醒：其他记录不受影响。"))
        }
    }

    @Test
    fun markdownTables_convertToNarrowSafeRowsAndFencedCodeStaysLiteral() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val raw = "| 日期 | 分类 | 金额 |\n" +
                "| --- | --- | --- |\n" +
                "| 2026-12-02 | 餐饮 | **-¥12.50** |\n\n" +
                "日期 | 备注\n" +
                "2026-12-02 | 午餐\n\n" +
                "| 单独 | 一行 |\n\n" +
                "```\na | b\n```"
            val holder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(id = 604L, role = AiChatRole.ASSISTANT, content = raw)
            )
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            val rendered = holder.textMessage.text.toString()
            assertFalse(rendered.contains("| 日期 | 分类 | 金额 |"))
            assertFalse(rendered.contains("| --- |"))
            assertFalse(rendered.contains("| 单独 | 一行 |"))
            assertTrue(rendered.contains("• 日期：2026-12-02；分类：餐饮；金额：-¥12.50"))
            assertBoldSpan(holder.textMessage.text, "-¥12.50")
            assertTrue(rendered.contains("• 日期：2026-12-02；备注：午餐"))
            assertTrue(rendered.contains("• 单独；一行"))
            assertTrue("fenced code keeps literal pipe text", rendered.contains("a | b"))
            assertFalse(rendered.contains("```"))
        }
    }

    @Test
    fun userThumbnailAndClarificationRows_areDiscoverableClickableAndFailClosed() {
        instrumentation.runOnMainSync {
            val target = instrumentation.targetContext
            val token = requireNotNull(AiChatThumbnailStore.save(target, byteArrayOf(1, 2, 3)))
            try {
                var openedToken: String? = null
                val thumbnailAdapter = AgentChatAdapter(onOpenImage = { openedToken = it })
                val holder = bindWithAdapter(
                    themedContext(), thumbnailAdapter,
                    AiChatMessage(
                        id = 901L, role = AiChatRole.USER, content = "看图",
                        localThumbnail = token
                    )
                )
                assertEquals(View.VISIBLE, holder.layoutUserThumbnail.visibility)
                assertTrue(holder.cardUserThumbnail.isClickable)
                assertTrue(holder.cardUserThumbnail.isFocusable)
                assertTrue(holder.cardUserThumbnail.contentDescription.toString().isNotBlank())
                holder.cardUserThumbnail.performClick()
                assertEquals(token, openedToken)

                AiChatThumbnailStore.delete(target, token)
                val missingHolder = bindWithAdapter(
                    themedContext(), thumbnailAdapter,
                    AiChatMessage(
                        id = 902L, role = AiChatRole.USER, content = "看图",
                        localThumbnail = token
                    )
                )
                assertEquals(View.GONE, missingHolder.layoutUserThumbnail.visibility)

                val pendingBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                var openedPending: Bitmap? = null
                val pendingAdapter = AgentChatAdapter(
                    onOpenPendingImage = { openedPending = it }
                )
                val pendingMessage = AiChatMessage(
                    id = 904L, role = AiChatRole.USER, content = "刚发送的图"
                )
                pendingAdapter.submitMessages(listOf(pendingMessage))
                pendingAdapter.setPendingUserThumbnail(904L, pendingBitmap)
                val pendingParent = FrameLayout(themedContext())
                val pendingHolder = pendingAdapter.onCreateViewHolder(pendingParent, 0)
                pendingAdapter.onBindViewHolder(pendingHolder, 0)
                assertEquals(View.VISIBLE, pendingHolder.layoutUserThumbnail.visibility)
                assertTrue(pendingHolder.cardUserThumbnail.isClickable)
                pendingHolder.cardUserThumbnail.performClick()
                assertTrue("pending memory thumbnail opens locally",
                    openedPending === pendingBitmap)
                pendingAdapter.clearPendingThumbnails()

                val coordinatorBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                var openedCoordinator: Bitmap? = null
                AiChatThumbnailCoordinator.rememberPendingPreview(77L, 907L, coordinatorBitmap)
                try {
                    val coordinatorAdapter = AgentChatAdapter(
                        onOpenPendingImage = { openedCoordinator = it }
                    )
                    val coordinatorHolder = bindWithAdapter(
                        themedContext(), coordinatorAdapter,
                        AiChatMessage(
                            id = 907L, sessionId = 77L, role = AiChatRole.USER,
                            content = "重进会话后的待绑定图"
                        )
                    )
                    assertEquals("new view sees a global pending preview immediately",
                        View.VISIBLE, coordinatorHolder.layoutUserThumbnail.visibility)
                    coordinatorHolder.cardUserThumbnail.performClick()
                    assertTrue(openedCoordinator === coordinatorBitmap)
                } finally {
                    AiChatThumbnailCoordinator.cancelPendingForSession(77L)
                }

                val existingToken = requireNotNull(
                    AiChatThumbnailStore.save(target, byteArrayOf(3, 3, 3))
                )
                try {
                    var openedExistingToken: String? = null
                    val existingAdapter = AgentChatAdapter(onOpenImage = { openedExistingToken = it })
                    AiChatThumbnailCoordinator.rememberPendingPreview(78L, 909L, coordinatorBitmap)
                    AiChatThumbnailCoordinator.cancelPendingForSession(78L)
                    val existingHolder = bindWithAdapter(
                        themedContext(), existingAdapter,
                        AiChatMessage(
                            id = 909L, sessionId = 78L, role = AiChatRole.USER,
                            content = "已有图片", localThumbnail = existingToken
                        )
                    )
                    assertEquals(View.VISIBLE, existingHolder.layoutUserThumbnail.visibility)
                    existingHolder.cardUserThumbnail.performClick()
                    assertEquals(existingToken, openedExistingToken)
                    assertNotNull("cancelling pending leaves the existing thumbnail untouched",
                        AiChatThumbnailStore.file(target, existingToken))
                } finally {
                    AiChatThumbnailCoordinator.cancelPendingForSession(78L)
                    AiChatThumbnailStore.delete(target, existingToken)
                }

                val card = AiClarificationCard(
                    id = "clarify-rows", ledgerId = 1L, sessionId = 1L, createdAtMillis = 1L,
                    type = 0, categoryHint = "餐饮美食"
                )
                val actions = mutableListOf<AiClarificationAction>()
                val clarificationAdapter = AgentChatAdapter(
                    onClarificationAction = { _, action -> actions += action },
                    isClarificationActive = { true },
                    nowMillis = { 2L }
                )
                val message = AiChatMessage(
                    id = 903L, role = AiChatRole.ASSISTANT, content = "",
                    isLocalOnly = true, clarification = card
                )
                val clarifyHolder = bindWithAdapter(themedContext(), clarificationAdapter, message)
                val cardView = clarifyHolder.layoutRecordCards.getChildAt(0)
                val fields = cardView.findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                val missing = card.missingFields()
                assertEquals(missing.size, fields.childCount)
                val minTouch = (48 * target.resources.displayMetrics.density).toInt()
                missing.forEachIndexed { index, _ ->
                    val row = fields.getChildAt(index)
                    assertTrue("missing row must be clickable", row.isClickable)
                    assertTrue("missing row must be focusable", row.isFocusable)
                    assertTrue("missing row must keep a 48dp target", row.minimumHeight >= minTouch)
                    assertTrue("missing row needs an accessible description",
                        row.contentDescription.toString().contains("选择"))
                    row.performClick()
                }
                assertEquals(
                    listOf(
                        AiClarificationAction.CHOOSE_ASSET,
                        AiClarificationAction.EDIT_AMOUNT,
                        AiClarificationAction.CHOOSE_CATEGORY,
                        AiClarificationAction.CHOOSE_DATE
                    ),
                    actions
                )
                val categoryRow = fields.getChildAt(2)
                assertTrue(categoryRow.findViewById<TextView>(
                    R.id.text_ai_clarification_field_primary
                ).text.toString().contains("点此选择分类"))

                actions.clear()
                val withCandidates = card.copy(
                    categorySuggestionIds = listOf(9L),
                    categorySuggestionPaths = listOf("日用购物 / 日用百货")
                )
                val candidateHolder = bindWithAdapter(
                    themedContext(), clarificationAdapter,
                    message.copy(clarification = withCandidates)
                )
                val candidateCard = candidateHolder.layoutRecordCards.getChildAt(0)
                val candidateFields = candidateCard.findViewById<LinearLayout>(
                    R.id.layout_ai_clarification_fields
                )
                val expectedCandidates = themedContext().getString(
                    R.string.ai_clarification_category_candidates,
                    "日用购物 / 日用百货"
                )
                assertEquals("candidate paths stay in the picker instead of the card",
                    missing.size, candidateFields.childCount)
                assertTrue("candidate paths must not be repeated on the card",
                    (0 until candidateFields.childCount)
                        .map { candidateFields.getChildAt(it) }
                        .filterIsInstance<TextView>()
                        .none { it.text.toString().contains(expectedCandidates) })
                candidateFields.getChildAt(2).performClick()
                assertEquals(listOf(AiClarificationAction.CHOOSE_CATEGORY), actions)

                actions.clear()
                val typeUnknownCard = card.copy(
                    id = "clarify-no-type", type = null,
                    categorySuggestionIds = listOf(9L),
                    categorySuggestionPaths = listOf("餐饮食品 / 餐饮")
                )
                val unknownHolder = bindWithAdapter(
                    themedContext(), clarificationAdapter,
                    message.copy(id = 905L, clarification = typeUnknownCard)
                )
                val unknownFields = unknownHolder.layoutRecordCards.getChildAt(0)
                    .findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                assertEquals(typeUnknownCard.missingFields().size, unknownFields.childCount)
                val unknownCandidateText = themedContext().getString(
                    R.string.ai_clarification_category_candidates,
                    "餐饮食品 / 餐饮"
                )
                assertTrue("unknown type never exposes orphan candidate rows",
                    (0 until unknownFields.childCount)
                        .map { unknownFields.getChildAt(it) }
                        .filterIsInstance<TextView>()
                        .none { it.text.toString() == unknownCandidateText })
                val typeRow = (0 until unknownFields.childCount)
                    .map { unknownFields.getChildAt(it) }
                    .first { child ->
                        child.findViewById<TextView>(R.id.text_ai_clarification_field_label)
                            ?.text?.toString() == themedContext().getString(
                                R.string.ai_clarification_field_type
                            )
                    }
                assertTrue("type row stays actionable", typeRow.isEnabled && typeRow.isClickable)

                val transferHolder = bindWithAdapter(
                    themedContext(), clarificationAdapter,
                    message.copy(
                        id = 906L,
                        clarification = card.copy(
                            id = "clarify-transfer", type = 2, categoryId = null,
                            categorySuggestionIds = emptyList(),
                            categorySuggestionPaths = emptyList(), assetId = null
                        )
                    )
                )
                val transferFields = transferHolder.layoutRecordCards.getChildAt(0)
                    .findViewById<LinearLayout>(R.id.layout_ai_clarification_fields)
                val destinationRow = (0 until transferFields.childCount)
                    .map { transferFields.getChildAt(it) }
                    .first { child ->
                        child.findViewById<TextView>(R.id.text_ai_clarification_field_label)
                            ?.text?.toString() == themedContext().getString(
                                R.string.ai_clarification_field_destination
                            )
                    }
                assertFalse("destination stays disabled before a source account is selected",
                    destinationRow.isEnabled)
                assertFalse(destinationRow.isClickable)
                assertTrue(destinationRow.contentDescription.toString().contains(
                    themedContext().getString(R.string.ai_clarification_choose_source_first)
                ))
                assertEquals("disabled rows never dispatch clarification actions", 0, actions.size)
            } finally {
                AiChatThumbnailStore.delete(target, token)
            }
        }
    }

    @Test
    fun readOnlyQueryResults_collapseSingleAndMultipageByDefaultWithAccessibleDisclosure() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val dates = listOf("2026-12-01", "2026-12-02")
            val completeQuery = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 2, hasMore = false, explicitDetails = true,
                rows = dates.mapIndexed { index, date ->
                    snapshot.copy(recordId = index + 1L, date = date, description = "午餐 $index")
                }
            )
            val multipageQuery = completeQuery.copy(returnedCount = 20, hasMore = true)
            listOf(completeQuery, multipageQuery).forEachIndexed { index, query ->
                val adapter = AgentChatAdapter()
                val holder = bindWithAdapter(
                    adapterContext, adapter,
                    AiChatMessage(
                        id = 700L + index, role = AiChatRole.ASSISTANT,
                        content = "助手说明仍然可见。",
                        toolCards = listOf(AiToolCard(
                            AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query
                        ))
                    )
                )
                assertEquals("assistant prose stays direct", View.VISIBLE, holder.textMessage.visibility)
                assertEquals(View.VISIBLE, holder.layoutRecordCards.visibility)
                val toggle = queryToggle(holder.layoutRecordCards)
                assertNotNull(toggle)
                assertEquals(adapterContext.getString(R.string.ai_query_view),
                    toggle!!.findViewById<TextView>(R.id.text_ai_query_toggle).text.toString())
                assertFalse("toggle must not invent totals or counts",
                    toggle.findViewById<TextView>(R.id.text_ai_query_toggle).text.toString().contains("20"))
                assertEquals(adapterContext.getString(R.string.ai_query_expand),
                    toggle.contentDescription.toString())
                assertTrue(toggle.minimumHeight >=
                    (48 * adapterContext.resources.displayMetrics.density).toInt() - 1)
                assertTrue(toggle.isClickable)
                assertTrue(toggle.isFocusable)
                assertNull(holder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
                toggle.performClick()
                adapter.onBindViewHolder(holder, 0)
                val card = holder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card)
                assertNotNull("expanded query card returns with original rows", card)
                val rows = card.findViewById<LinearLayout>(R.id.layout_ai_query_card_rows)
                assertEquals(View.VISIBLE, rows.visibility)
                assertEquals(query.rows.size, rows.childCount)
                val expandedToggle = queryToggle(holder.layoutRecordCards)!!
                assertEquals(adapterContext.getString(R.string.ai_query_hide),
                    expandedToggle.findViewById<TextView>(R.id.text_ai_query_toggle).text.toString())
                assertEquals(adapterContext.getString(R.string.ai_query_collapse),
                    expandedToggle.contentDescription.toString())
                expandedToggle.performClick()
                adapter.onBindViewHolder(holder, 0)
                assertNull(holder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            }
        }
    }

    @Test
    fun queryFolds_groupConsecutiveCardsInSameTurnWithoutCrossTurnOrInterveningMerges() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            val queryCard = AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query)
            val optionsCard = AiToolCard(
                AiToolCardType.OPTIONS, AiToolStatus.SUCCESS,
                options = AiOptionsCard(ledgerName = "日常账本", assetCount = 2, categoryCount = 5)
            )
            val adapter = AgentChatAdapter()
            val holder = bindWithAdapter(
                adapterContext, adapter,
                AiChatMessage(
                    id = 710L, role = AiChatRole.ASSISTANT, content = "分析可见。",
                    toolCards = listOf(queryCard, queryCard, optionsCard, queryCard)
                )
            )
            assertEquals(View.VISIBLE, holder.textMessage.visibility)
            assertEquals(3, holder.layoutRecordCards.childCount)
            fun directQueryToggles(): List<View> =
                (0 until holder.layoutRecordCards.childCount)
                    .map { holder.layoutRecordCards.getChildAt(it) }
                    .filter { it.findViewById<View>(R.id.row_ai_query_toggle) != null }
            assertEquals("two consecutive runs produce two toggles", 2, directQueryToggles().size)
            assertNotNull("options card stays direct between query groups",
                childContaining(holder.layoutRecordCards, R.id.text_ai_tool_card_title))
            assertNull(holder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            directQueryToggles().first().performClick()
            adapter.onBindViewHolder(holder, 0)
            val firstDetails = holder.layoutRecordCards.getChildAt(1) as LinearLayout
            assertEquals("first group expands both consecutive cards", 2, firstDetails.childCount)
            assertNull("second group remains collapsed",
                firstDetails.findViewById<View>(R.id.row_ai_query_toggle))
            assertEquals(2, directQueryToggles().size)
            directQueryToggles().last().performClick()
            adapter.onBindViewHolder(holder, 0)
            val secondDetails = holder.layoutRecordCards.getChildAt(4) as LinearLayout
            assertEquals("second group keeps its own single card", 1, secondDetails.childCount)

            val secondTurn = AiChatMessage(
                id = 711L, role = AiChatRole.ASSISTANT, content = "第二轮分析可见。",
                toolCards = listOf(queryCard)
            )
            adapter.submitMessages(listOf(
                AiChatMessage(id = 709L, role = AiChatRole.ASSISTANT, content = "", toolCards = listOf(queryCard)),
                secondTurn
            ))
            val firstTurnHolder = adapter.onCreateViewHolder(FrameLayout(adapterContext), 0)
            val secondTurnHolder = adapter.onCreateViewHolder(FrameLayout(adapterContext), 0)
            adapter.onBindViewHolder(firstTurnHolder, 0)
            adapter.onBindViewHolder(secondTurnHolder, 1)
            queryToggle(firstTurnHolder.layoutRecordCards)!!.performClick()
            adapter.onBindViewHolder(firstTurnHolder, 0)
            adapter.onBindViewHolder(secondTurnHolder, 1)
            assertNotNull(firstTurnHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            assertNull("same-turn state never leaks into another turn",
                secondTurnHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            assertEquals(View.VISIBLE, secondTurnHolder.textMessage.visibility)
            assertEquals("第二轮分析可见。", secondTurnHolder.textMessage.text.toString())
        }
    }

    @Test
    fun queryFoldState_resetsOnHistoryReloadRecyclingAndStreamingUpdates() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            val queryCard = AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query)
            val message = AiChatMessage(
                id = 720L, role = AiChatRole.ASSISTANT, content = "",
                toolCards = listOf(queryCard, queryCard)
            )
            val adapter = AgentChatAdapter()
            adapter.submitMessages(listOf(message, message.copy(id = 721L)))
            val recycledHolder = adapter.onCreateViewHolder(FrameLayout(adapterContext), 0)
            adapter.onBindViewHolder(recycledHolder, 0)
            queryToggle(recycledHolder.layoutRecordCards)!!.performClick()
            adapter.onBindViewHolder(recycledHolder, 0)
            assertNotNull(recycledHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            adapter.onBindViewHolder(recycledHolder, 1)
            assertNull("recycled row starts collapsed for another position",
                recycledHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            adapter.onBindViewHolder(recycledHolder, 0)
            assertNotNull("per-position expanded state survives normal rebind",
                recycledHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            adapter.submitMessages(listOf(message))
            adapter.onBindViewHolder(recycledHolder, 0)
            assertNull("history reopen starts collapsed",
                recycledHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))

            val streamingAdapter = AgentChatAdapter()
            streamingAdapter.startStreamingMessage()
            streamingAdapter.updateStreamingMessage(message.copy(id = 0L, content = "流式更新中"))
            val streamingHolder = streamingAdapter.onCreateViewHolder(FrameLayout(adapterContext), 0)
            streamingAdapter.onBindViewHolder(streamingHolder, 0)
            queryToggle(streamingHolder.layoutRecordCards)!!.performClick()
            streamingAdapter.onBindViewHolder(streamingHolder, 0)
            assertNotNull(streamingHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            streamingAdapter.updateStreamingMessage(message.copy(id = 0L, content = "再次更新"))
            streamingAdapter.onBindViewHolder(streamingHolder, 0)
            assertNull("streaming replacement clears stale expanded state",
                streamingHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            queryToggle(streamingHolder.layoutRecordCards)!!.performClick()
            streamingAdapter.onBindViewHolder(streamingHolder, 0)
            assertNotNull(streamingHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
            streamingAdapter.finalizeStreamingMessage(
                finalContent = "完成", toolCards = listOf(queryCard, queryCard)
            )
            streamingAdapter.onBindViewHolder(streamingHolder, 0)
            assertNull("finalized message starts collapsed",
                streamingHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
        }
    }

    @Test
    fun queryFold_keepsErrorsEmptyStatusesAndWriteConfirmationsVisible() {
        instrumentation.runOnMainSync {
            val adapterContext = themedContext()
            val snapshot = recordSnapshot()
            val query = AiQueryCard(
                ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                returnedCount = 1, hasMore = false, explicitDetails = true, rows = listOf(snapshot)
            )
            val failedHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 730L, role = AiChatRole.ASSISTANT, content = "查询失败，请稍后重试。",
                    isError = true,
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.QUERY, AiToolStatus.FAILED, query = query
                    ))
                )
            )
            assertEquals(View.VISIBLE, failedHolder.textMessage.visibility)
            assertNull("failed query card is never hidden in a query fold",
                queryToggle(failedHolder.layoutRecordCards))
            assertNotNull(failedHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))

            val emptyHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 731L, role = AiChatRole.ASSISTANT, content = "没有符合条件的账单。",
                    toolCards = listOf(AiToolCard(
                        AiToolCardType.QUERY, AiToolStatus.EMPTY,
                        query = query.copy(returnedCount = 0, rows = emptyList())
                    ))
                )
            )
            assertEquals(View.VISIBLE, emptyHolder.textMessage.visibility)
            assertNull(queryToggle(emptyHolder.layoutRecordCards))
            assertNotNull(emptyHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))

            val writeHolder = bindWithAdapter(
                adapterContext, AgentChatAdapter(),
                AiChatMessage(
                    id = 732L, role = AiChatRole.ASSISTANT, content = "已记好这笔账单。",
                    toolCards = listOf(
                        AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS, query = query),
                        AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot)
                    ),
                    explicitReplyRequest = true
                )
            )
            assertEquals(View.VISIBLE, writeHolder.textMessage.visibility)
            assertNotNull("write receipt stays visible beside a folded query",
                childContaining(writeHolder.layoutRecordCards, R.id.text_ai_receipt_title))
            assertNotNull(queryToggle(writeHolder.layoutRecordCards))
            assertNull(writeHolder.layoutRecordCards.findViewById<View>(R.id.layout_ai_query_card))
        }
    }
}
