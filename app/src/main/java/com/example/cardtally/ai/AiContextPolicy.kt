package com.example.cardtally.ai

/** Local estimated-token settings for context compaction. Characters are never treated as exact tokens. */
data class AiContextSettings(
    val windowTokens: Int = AiContextPolicy.DEFAULT_WINDOW_TOKENS,
    val triggerPercent: Int = AiContextPolicy.DEFAULT_TRIGGER_PERCENT
)

enum class AiContextSettingsError {
    WINDOW_RANGE, TRIGGER_RANGE
}

data class AiContextPlan(
    val triggerConversationTokens: Int,
    val targetHistoryTokens: Int,
    val maxHistoryTokens: Int,
    val outputReserveTokens: Int,
    val fixedOverheadTokens: Int
)

data class AiHistoryCompression(
    val plan: AiContextPlan,
    val currentInputTokens: Int
)

object AiContextPolicy {
    const val DEFAULT_WINDOW_TOKENS = 32_768
    const val DEFAULT_TRIGGER_PERCENT = 75
    const val OUTPUT_RESERVE_TOKENS = 2_048
    const val MIN_WINDOW_TOKENS = 1_024
    const val MAX_WINDOW_TOKENS = 10_000_000
    const val MIN_TRIGGER_PERCENT = 10
    const val MAX_TRIGGER_PERCENT = 95
    const val OVERHEAD_MARGIN_TOKENS = 256

    fun normalize(settings: AiContextSettings): AiContextSettings =
        AiContextSettings(
            windowTokens = settings.windowTokens.takeIf {
                it in MIN_WINDOW_TOKENS..MAX_WINDOW_TOKENS
            } ?: DEFAULT_WINDOW_TOKENS,
            triggerPercent = settings.triggerPercent.takeIf {
                it in MIN_TRIGGER_PERCENT..MAX_TRIGGER_PERCENT
            } ?: DEFAULT_TRIGGER_PERCENT
        )

    fun triggerTokens(settings: AiContextSettings): Long =
        settings.windowTokens.toLong() * settings.triggerPercent / 100L

    /** Automatic post-compaction target: about two thirds of the trigger value. */
    fun targetTokens(settings: AiContextSettings): Long = triggerTokens(settings) * 2L / 3L

    fun validate(settings: AiContextSettings): AiContextSettingsError? = when {
        settings.windowTokens !in MIN_WINDOW_TOKENS..MAX_WINDOW_TOKENS ->
            AiContextSettingsError.WINDOW_RANGE
        settings.triggerPercent !in MIN_TRIGGER_PERCENT..MAX_TRIGGER_PERCENT ->
            AiContextSettingsError.TRIGGER_RANGE
        else -> null
    }

    /**
     * Conservative local estimate only: non-ASCII (including CJK) counts 1 token per character,
     * ASCII counts 1 token per 4 characters. This is not a provider tokenizer.
     */
    fun estimateTokens(text: CharSequence): Int {
        if (text.isEmpty()) return 0
        var tokens = 0
        var asciiRun = 0
        for (char in text) {
            if (char.code <= 0x7F) {
                asciiRun++
                if (asciiRun == 4) {
                    tokens++
                    asciiRun = 0
                }
            } else {
                if (asciiRun > 0) {
                    tokens++
                    asciiRun = 0
                }
                tokens++
            }
        }
        if (asciiRun > 0) tokens++
        return tokens
    }

    fun resolve(
        settings: AiContextSettings,
        fixedOverheadTokens: Int,
        currentInputTokens: Int
    ): AiContextPlan {
        val normalized = normalize(settings)
        val reserve = minOf(OUTPUT_RESERVE_TOKENS, normalized.windowTokens / 4)
        val usable = (normalized.windowTokens.toLong() - reserve - fixedOverheadTokens)
            .coerceAtLeast(0L)
        // Trigger is a ratio of the total window with fixed prompt/tool overhead already occupying part of it.
        val rawTrigger = triggerTokens(normalized) - fixedOverheadTokens
        val trigger = rawTrigger.coerceIn(1L, maxOf(1L, usable)).toInt()
        val target = minOf(targetTokens(normalized), maxOf(0L, trigger.toLong() - 1L)).toInt()
        val maxHistory = (usable - currentInputTokens).coerceAtLeast(0L).toInt()
        return AiContextPlan(
            triggerConversationTokens = trigger,
            targetHistoryTokens = target,
            maxHistoryTokens = maxHistory,
            outputReserveTokens = reserve,
            fixedOverheadTokens = fixedOverheadTokens
        )
    }
}
