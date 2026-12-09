package com.example.cardtally.cloud

import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Flat chronological stages; repeated blob work is sampled, but the failing stage is always emitted. */
internal class CloudDiagnosticTrace(
    private val clock: () -> Long,
    private val emit: (DiagnosticEvent?, DiagnosticOutcome, Long?, Throwable?) -> Unit
) {
    private val startTime = clock()
    private val samples = mutableMapOf<DiagnosticEvent, Int>()
    private val warnings = mutableMapOf<DiagnosticEvent, Int>()
    private var currentStage: DiagnosticEvent? = null
    private var stageStart = startTime
    private var sampled = false
    private var finished = false

    init { emit(null, DiagnosticOutcome.STARTED, null, null) }

    @Synchronized fun step(stage: DiagnosticEvent) {
        if (finished || stage == currentStage) return
        endStage(DiagnosticOutcome.SUCCEEDED, null)
        currentStage = stage
        stageStart = clock()
        val count = samples[stage] ?: 0
        sampled = count < 2
        if (sampled) {
            samples[stage] = count + 1
            emit(stage, DiagnosticOutcome.STARTED, null, null)
        }
    }

    /** Bound recoverable warnings without suppressing the final stage of a failed operation. */
    @Synchronized fun warning(error: Exception) {
        if (finished) return
        val stage = currentStage ?: return
        val count = warnings[stage] ?: 0
        if (sampled || count < 2) {
            warnings[stage] = count + 1
            endStage(DiagnosticOutcome.FAILED, error)
        } else {
            currentStage = null
        }
    }

    @Synchronized fun finish(outcome: DiagnosticOutcome, error: Exception? = null) {
        if (finished) return
        finished = true
        val recordedStage = endStage(outcome, error)
        // A stage failure carries the error details. Only repeat them if no stage was active.
        emit(null, outcome, elapsed(startTime), if (recordedStage) null else error)
    }

    private fun endStage(outcome: DiagnosticOutcome, error: Throwable?): Boolean {
        val stage = currentStage ?: return false
        currentStage = null
        if (!sampled && outcome == DiagnosticOutcome.SUCCEEDED) return false
        emit(stage, outcome, elapsed(stageStart), error)
        return true
    }

    private fun elapsed(start: Long): Long = TimeUnit.NANOSECONDS.toMillis(clock() - start).coerceAtLeast(0)

    companion object {
        fun start(event: DiagnosticEvent): CloudDiagnosticTrace? {
            if (!AppDiagnostics.enabled) return null
            val id = UUID.randomUUID()
            return CloudDiagnosticTrace(System::nanoTime) { stage, outcome, elapsed, error ->
                val http = error as? CloudHttpException
                AppDiagnostics.event(event, outcome, stage, error, http?.method, http?.status,
                    operationId = id, elapsedMs = elapsed)
            }
        }
    }
}
