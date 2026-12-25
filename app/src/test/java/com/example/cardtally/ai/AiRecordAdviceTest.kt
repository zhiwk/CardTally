package com.example.cardtally.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRecordAdviceTest {
    @Test
    fun adviceFoldsEvidenceUnlessIndividualRecordsAreRequested() {
        listOf(
            "查询本月账单" to false,
            "查询本月账单明细，并给点建议" to false,
            "先列出本月账单，再给建议" to false,
            "帮我看看这笔消费，也给点建议" to false,
            "把本月消费明细给我，并给出建议" to false,
            "把本月消费明细发给我并给出建议" to false,
            "给我本月消费明细，再给点建议" to false,
            "给我本月消费明细和建议" to false,
            "给我本月消费明细以及分析" to false,
            "发给我本月消费明细和建议" to false,
            "不用给建议，只给我本月消费明细" to false,
            "不用给我建议只给我本月消费明细" to false,
            "不需要给我本月明细，请列出上月账单并给建议" to false,
            "List my transactions this month and give me advice." to false,
            "Show record #123 and suggest how to categorize it." to false,

            "你查询一下，我本月的消费，给出建议" to true,
            "查一下本月消费，给出建议" to true,
            "根据明细给出建议" to true,
            "根据明细给我建议" to true,
            "给我根据本月消费明细，再结合预算提建议" to true,
            "不要列明细，只给建议" to true,
            "不需要列明细，只给建议" to true,
            "分析这个月的消费，不用列账单明细" to true,
            "别逐笔列出明细，只给建议" to true,
            "不用发给我本月消费明细，只给建议" to true,
            "不要把本月消费明细发给我，只给建议" to true,
            "Review my spending this month and give me advice." to true,
            "Give me advice based on the transaction details." to true,
            "Don't list the transactions, just give me advice." to true
        ).forEach { (request, folds) ->
            assertEquals(request, folds, AiRecordAdvice.matches(request))
        }
    }

    @Test
    fun colloquialSavingsRequests_foldAdviceUnlessDetailsAreRequestedOrAdviceIsNegated() {
        listOf(
            "本月花得有点多，能帮我省点钱吗" to true,
            "哪些开销可以砍" to true,
            "哪里能省" to true,
            "哪些钱不该花" to true,
            "本月花得有点多，帮我看看哪里能省一点" to true,
            "哪些开销可以砍，不用列明细" to true,
            "本月花得有点多，不用列明细，能帮我省点钱吗" to true,
            "哪些钱不该花，别逐笔列出明细" to true,
            "Where can I save money this month?" to true,
            "Which expenses can I cut this month?" to true,

            "本月花得有点多，能帮我省点钱吗？列出本月账单明细" to false,
            "哪些开销可以砍，给我逐笔列一下账单" to false,
            "哪里能省，列出本月消费明细" to false,
            "哪些钱不该花，不要建议，只给我本月明细" to false,
            "本月花得有点多，不用给建议" to false,
            "不用给建议，本月消费明细发给我" to false,
            "Which expenses can I cut? Show me the transactions." to false,
            "No advice, just list my bills." to false
        ).forEach { (request, folds) ->
            assertEquals(request, folds, AiRecordAdvice.matches(request))
        }
    }

    @Test
    fun explicitReplyRequests_keepNativeResultsAndProseDirectWithoutMatchingPlainSingleRecordPhrase() {
        listOf(
            "删除这笔",
            "把这条账单删掉",
            "今天买药6元",
            "查询本月账单",
            "hello"
        ).forEach { assertFalse(it, AiRecordAdvice.requestsExplicitReply(it)) }
        listOf(
            "删除这笔并列出今天所有消费",
            "删掉后给我本月消费分析",
            "把今天流水展开看看",
            "继续",
            "展开看看",
            "显示明细",
            "再给我详细说说"
        ).forEach { assertTrue(it, AiRecordAdvice.requestsExplicitReply(it)) }
        listOf(
            "Delete this record and show my other expenses today.",
            "After that analyze my spending this month.",
            "continue",
            "show me the breakdown"
        ).forEach { assertTrue(it, AiRecordAdvice.requestsExplicitReply(it)) }
    }

    @Test
    fun structuredAnalytics_areLocalUnlessTheUserExplicitlyRequestsItemizedRows() {
        listOf(
            "这个月吃得最贵的一顿饭",
            "本月消费总额是多少",
            "平均每笔支出",
            "比较本月和上月总支出",
            "top 5 expenses this month",
            "priciest lunch this month",
            "biggest spend this month",
            "花钱最多的一次",
            "Which bill was the biggest?",
            "Which transaction was the smallest?",
            "哪张账单花费最多？",
            "哪笔交易金额最小？"
        ).forEach {
            assertTrue(it, AiRecordAdvice.requiresStructuredQuery(it))
            assertFalse(it, AiRecordAdvice.requestsRecordRows(it))
        }
        listOf(
            "列出本月最贵的十笔消费",
            "show the top 5 records"
        ).forEach {
            assertTrue(it, AiRecordAdvice.requiresStructuredQuery(it))
            assertTrue(it, AiRecordAdvice.requestsRecordRows(it))
        }
        assertTrue(AiRecordAdvice.requiresMealCategoryScope("这个月吃得最贵的一顿饭"))
    }
}
