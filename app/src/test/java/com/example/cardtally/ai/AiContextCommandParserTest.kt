package com.example.cardtally.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiContextCommandParserTest {
    @Test fun explicitChineseInstruction_parsesWindowAndTriggerAndIgnoresLegacyTarget() {
        val command = AiContextCommandParser.parse(
            "请把上下文窗口上限设置为 64000，压缩触发比例调到 70%，压缩后保留目标设为 20000 tokens"
        )
        assertTrue(command is AiContextCommand.Set)
        val proposal = (command as AiContextCommand.Set).proposal
        assertEquals(64_000, proposal.windowTokens)
        assertEquals(70, proposal.triggerPercent)
    }

    @Test fun explicitEnglishInstruction_parsesWindowAndTriggerAndIgnoresLegacyTarget() {
        val command = AiContextCommandParser.parse(
            "Set context window limit to 128,000, trigger percent 75, retained target 32,000"
        )
        assertTrue(command is AiContextCommand.Set)
        val proposal = (command as AiContextCommand.Set).proposal
        assertEquals(128_000, proposal.windowTokens)
        assertEquals(75, proposal.triggerPercent)
    }

    @Test fun partialInstruction_keepsOnlyMentionedValuesAndMissingIntentIsExplicit() {
        val partial = AiContextCommandParser.parse("把压缩触发比例改为 60") as AiContextCommand.Set
        assertNull(partial.proposal.windowTokens)
        assertEquals(60, partial.proposal.triggerPercent)

        assertEquals(AiContextCommand.MissingValues, AiContextCommandParser.parse("帮我设置一下上下文参数"))
        assertEquals(AiContextCommand.MissingValues, AiContextCommandParser.parse("调整上下文窗口上限"))
        assertNull(AiContextCommandParser.parse("上下文窗口设置"))
    }

    @Test fun legacyRetainedTargetOnlyInstruction_isRecognizedButHasNothingToSave() {
        assertEquals(
            AiContextCommand.MissingValues,
            AiContextCommandParser.parse("压缩后保留目标设为 20000")
        )
        assertEquals(
            AiContextCommand.MissingValues,
            AiContextCommandParser.parse("Set retained target after compaction to 20000")
        )
        assertNull(AiContextCommandParser.parse("把保留目标设为 5000"))
    }

    @Test fun financialAndAmountInstructions_areNeverParsedAsContext() {
        assertNull(AiContextCommandParser.parse("把预算上限设为 5000 元"))
        assertNull(AiContextCommandParser.parse("把上下文窗口上限设为 5000 元"))
        assertNull(AiContextCommandParser.parse("记账：午餐 25 元，预算 2000"))
        assertNull(AiContextCommandParser.parse("设置上下文窗口后记一笔 30 元午餐"))
        assertNull(AiContextCommandParser.parse("把保留目标设为 5000"))
        assertNull(AiContextCommandParser.parse("change ledger budget to 5000"))
    }

    @Test fun questionsAndCasualMentions_doNotTrigger() {
        assertNull(AiContextCommandParser.parse("上下文窗口上限是多少？"))
        assertNull(AiContextCommandParser.parse("what is the context window?"))
        assertNull(AiContextCommandParser.parse("我的上下文窗口是 64000"))
        assertNull(AiContextCommandParser.parse("今天天气不错"))
    }

    @Test fun explicitValuesWinOverOldValuesInFromToInstructions() {
        val command = AiContextCommandParser.parse(
            "把窗口从32768调整为64000，触发比例从75改为70，保留目标从默认16384调到12000"
        ) as AiContextCommand.Set
        assertEquals(64_000, command.proposal.windowTokens)
        assertEquals(70, command.proposal.triggerPercent)

        val english = AiContextCommandParser.parse(
            "change context window from 32768 to 64000 and trigger percent from 75 to 70"
        ) as AiContextCommand.Set
        assertEquals(64_000, english.proposal.windowTokens)
        assertEquals(70, english.proposal.triggerPercent)

        val ambiguous = AiContextCommandParser.parse("把上下文窗口从32768调整一下")
        assertTrue(ambiguous is AiContextCommand.MissingValues)
    }

    @Test fun nonInstructionNarrativesAndWhereQuestionsAreNotIntercepted() {
        assertNull(AiContextCommandParser.parse("我调整了上下文窗口设置"))
        assertNull(AiContextCommandParser.parse("上下文窗口设置在哪里"))
        assertNull(AiContextCommandParser.parse("I adjusted the context window settings"))
        assertNull(AiContextCommandParser.parse("where are the context window settings"))
    }

    @Test fun outOfRangeValuesRemainEditableProposalForSharedValidation() {
        val command = AiContextCommandParser.parse("把上下文窗口上限设为 2000，触发比例设为 150，保留目标设为 500") as AiContextCommand.Set
        assertEquals(2_000, command.proposal.windowTokens)
        assertEquals(150, command.proposal.triggerPercent)
    }
}
