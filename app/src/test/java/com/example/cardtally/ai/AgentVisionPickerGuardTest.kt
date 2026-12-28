package com.example.cardtally.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentVisionPickerGuardTest {
    @Test fun launchPausePreviewCleanupThenPickerReturnKeepsOriginalTargetValid() {
        val picker = AgentVisionPickerGuard()
        assertTrue(picker.start(sessionId = 7L, ledgerId = 3L, generation = 4L))
        picker.restorePreviewGeneration(2L)
        // The production onPause cleanup calls this for selected-image/decode invalidation.
        val clearedPreviewGeneration = picker.invalidatePreview()
        assertTrue(
            picker.accepts(
                currentSessionId = 7L,
                currentLedgerId = 3L,
                currentGeneration = 4L,
                currentSessionWritable = true
            )
        )
        assertTrue(clearedPreviewGeneration > 2L)
        assertFalse(clearedPreviewGeneration == picker.target?.generation)
        picker.consume()
        assertFalse(
            picker.accepts(7L, 3L, 4L, currentSessionWritable = true)
        )
    }

    @Test fun rejectsDuplicateLaunchAndInvalidatedOrChangedDestination() {
        val picker = AgentVisionPickerGuard()
        assertTrue(picker.start(7L, 3L, 4L))
        assertFalse(picker.start(7L, 3L, 4L))
        assertFalse(picker.accepts(8L, 3L, 4L, currentSessionWritable = true))
        assertFalse(picker.accepts(7L, 4L, 4L, currentSessionWritable = true))
        assertFalse(picker.accepts(7L, 3L, 4L, currentSessionWritable = false))

        picker.invalidate()
        assertFalse(picker.accepts(7L, 3L, 4L, currentSessionWritable = true))
        assertFalse(picker.start(0L, 3L, 4L))
        assertFalse(picker.start(7L, 0L, 4L))
        assertTrue("temporary unsent sessions retain a distinct picker scope",
            picker.start(-7L, 3L, 4L))
        assertTrue(picker.accepts(-7L, 3L, 4L, currentSessionWritable = true))
    }

    @Test fun recreatedFragmentCanRestorePendingPickerTargetWithoutPreviewGeneration() {
        val original = AgentVisionPickerGuard()
        assertTrue(original.start(-7L, 3L, 9L))
        val recreated = AgentVisionPickerGuard()
        recreated.restore(original.target)
        assertTrue(recreated.accepts(-7L, 3L, 9L, currentSessionWritable = true))
        assertFalse(recreated.accepts(-7L, 3L, 10L, currentSessionWritable = true))
    }
}
