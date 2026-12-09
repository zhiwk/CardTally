package com.example.cardtally.cloud

import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CloudDiagnosticTraceTest {
    private data class Line(
        val stage: DiagnosticEvent?, val outcome: DiagnosticOutcome, val elapsedMs: Long? = null,
        val error: Throwable? = null
    )

    @Test fun reportsPhaseAndOperationTimingsWithoutDuplicatingFailure() {
        val lines = mutableListOf<Line>()
        var time = 0L
        val trace = CloudDiagnosticTrace({ time * 1_000_000 }) { stage, outcome, elapsed, error ->
            lines += Line(stage, outcome, elapsed, error)
        }
        val failure = CloudHttpException(503, "GET")
        trace.step(DiagnosticEvent.CLOUD_MANIFEST)
        time = 10
        trace.step(DiagnosticEvent.CLOUD_DOWNLOAD)
        time = 35
        trace.finish(DiagnosticOutcome.FAILED, failure)
        assertEquals(listOf(
            Line(null, DiagnosticOutcome.STARTED),
            Line(DiagnosticEvent.CLOUD_MANIFEST, DiagnosticOutcome.STARTED),
            Line(DiagnosticEvent.CLOUD_MANIFEST, DiagnosticOutcome.SUCCEEDED, 10L),
            Line(DiagnosticEvent.CLOUD_DOWNLOAD, DiagnosticOutcome.STARTED),
            Line(DiagnosticEvent.CLOUD_DOWNLOAD, DiagnosticOutcome.FAILED, 25L, failure),
            Line(null, DiagnosticOutcome.FAILED, 35L)
        ), lines)
    }

    @Test fun laterFailuresSurviveSamplingAndFinishRunsOnlyOnce() {
        val lines = mutableListOf<Line>()
        val trace = CloudDiagnosticTrace({ 0L }) { stage, outcome, elapsed, error ->
            lines += Line(stage, outcome, elapsed, error)
        }
        repeat(10) {
            trace.step(DiagnosticEvent.CLOUD_DOWNLOAD)
            trace.step(DiagnosticEvent.CLOUD_VERIFY)
        }
        trace.step(DiagnosticEvent.CLOUD_DOWNLOAD)
        val failure = CloudHttpException(404, "GET")
        trace.finish(DiagnosticOutcome.FAILED, failure)
        trace.finish(DiagnosticOutcome.CANCELLED)
        trace.step(DiagnosticEvent.CLOUD_STAGE_FILE)
        assertEquals(2, lines.count { it.stage == DiagnosticEvent.CLOUD_DOWNLOAD && it.outcome == DiagnosticOutcome.STARTED })
        val failedStage = lines.single { it.stage != null && it.outcome == DiagnosticOutcome.FAILED }
        assertEquals(DiagnosticEvent.CLOUD_DOWNLOAD, failedStage.stage)
        assertSame(failure, failedStage.error)
        assertEquals(Line(null, DiagnosticOutcome.FAILED, 0L), lines.last())
    }

    @Test fun warningDoesNotTurnPublishedBackupIntoFailure() {
        val lines = mutableListOf<Line>()
        val trace = CloudDiagnosticTrace({ 0L }) { stage, outcome, elapsed, error ->
            lines += Line(stage, outcome, elapsed, error)
        }
        trace.step(DiagnosticEvent.CLOUD_RETENTION)
        trace.warning(CloudHttpException(403, "DELETE"))
        trace.finish(DiagnosticOutcome.SUCCEEDED)
        assertEquals(DiagnosticOutcome.FAILED, lines[2].outcome)
        assertEquals(DiagnosticEvent.CLOUD_RETENTION, lines[2].stage)
        assertEquals(Line(null, DiagnosticOutcome.SUCCEEDED, 0L), lines.last())
    }
}
