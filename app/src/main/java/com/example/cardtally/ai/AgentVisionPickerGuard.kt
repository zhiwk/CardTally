package com.example.cardtally.ai

/** Picker destination lifetime is independent of preview/decode invalidation. */
internal class AgentVisionPickerGuard {
    data class Target(val sessionId: Long, val ledgerId: Long, val generation: Long)

    var target: Target? = null
        private set
    var previewGeneration: Long = 0L
        private set

    /** Invalidates preview/decode callbacks without changing the outstanding picker target. */
    fun invalidatePreview(): Long {
        previewGeneration++
        return previewGeneration
    }

    /** Refuses a second launch while a system picker result is still outstanding. */
    fun start(sessionId: Long, ledgerId: Long, generation: Long): Boolean {
        if (target != null || sessionId == 0L || ledgerId <= 0L) return false
        target = Target(sessionId, ledgerId, generation)
        return true
    }

    fun accepts(
        currentSessionId: Long,
        currentLedgerId: Long,
        currentGeneration: Long,
        currentSessionWritable: Boolean
    ): Boolean {
        val captured = target ?: return false
        return captured.sessionId == currentSessionId &&
            captured.ledgerId == currentLedgerId &&
            captured.generation == currentGeneration &&
            currentSessionWritable
    }

    fun consume() {
        target = null
    }

    fun invalidate() {
        target = null
    }

    fun restore(saved: Target?) {
        target = saved?.takeIf { it.sessionId != 0L && it.ledgerId > 0L }
    }

    fun restorePreviewGeneration(saved: Long) {
        previewGeneration = saved
    }
}
