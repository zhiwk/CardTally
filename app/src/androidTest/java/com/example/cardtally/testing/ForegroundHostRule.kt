package com.example.cardtally.testing

import android.app.Activity
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.Locale

internal object DiagnosticTestArguments {
    const val FOREGROUND_HOST = "cardtallyForegroundHost"
    const val STACK_SAMPLES = "cardtallyStackSamples"

    fun enabled(name: String): Boolean {
        val value = InstrumentationRegistry.getArguments()
            .getString(name)?.trim()?.lowercase(Locale.ROOT)
        return value != "false" && value != "0"
    }
}

/**
 * Verification-test-only rule that keeps the target process in a resumed
 * foreground host Activity for the backup-db differential. It references the
 * verification-only Activity by explicit component name so dev androidTest
 * sources never depend on a verification-specific class. The host is enabled
 * by default and can be disabled with instrumentation argument
 * cardtallyForegroundHost=false for a control run.
 */
class ForegroundHostRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement {
        return object : Statement() {
            override fun evaluate() {
                if (!IsolatedTestGuard.isIsolatedBuild) {
                    TestLifecycleDiagnostics.stage("host:skipped-not-isolated")
                    base.evaluate()
                    return
                }
                if (!DiagnosticTestArguments.enabled(DiagnosticTestArguments.FOREGROUND_HOST)) {
                    TestLifecycleDiagnostics.stage("host:disabled")
                    base.evaluate()
                    return
                }
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val intent = Intent()
                    .setClassName(context.packageName, HOST_ACTIVITY_CLASS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                TestLifecycleDiagnostics.stage("host:start")
                var scenario: ActivityScenario<Activity>? = null
                try {
                    scenario = ActivityScenario.launch(intent)
                    TestLifecycleDiagnostics.stage("host:resumed")
                    base.evaluate()
                } finally {
                    val current = scenario
                    if (current == null) {
                        TestLifecycleDiagnostics.stage("host:close-not-started")
                    } else {
                        runCatching { current.close() }
                            .onSuccess { TestLifecycleDiagnostics.stage("host:close") }
                            .onFailure { TestLifecycleDiagnostics.stage("host:close-error") }
                    }
                }
            }
        }
    }

    private companion object {
        const val HOST_ACTIVITY_CLASS = "com.example.cardtally.testing.VerificationHostActivity"
    }
}
