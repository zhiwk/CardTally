package com.example.cardtally.testing

import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

/**
 * File-backed verification-only diagnostics that start before JUnit @Before
 * and survive force-stop in the isolated verification app's private files
 * directory. Test stages are written synchronously without holding a monitor
 * needed by the watchdog. A daemon watchdog writes a heartbeat first, then
 * bounded per-thread stack snapshots captured outside the file lock using
 * elapsedRealtime thresholds. Only fixed stage names, elapsed times, thread
 * roles/states and class/method/file/line frames are written; never view text,
 * fixture values, passwords, exception messages or device identifiers.
 */
class TestLifecycleDiagnosticsRule(
    private val logFileName: String = TestLifecycleDiagnostics.DEFAULT_ASSET_RECORDS_LOG
) : TestRule {
    init {
        require(logFileName.matches(Regex("[a-z0-9._-]+"))) { "Invalid diagnostics log file name" }
    }

    override fun apply(base: Statement, description: Description): Statement {
        val className = description.className?.substringAfterLast('.') ?: "Test"
        val methodName = description.methodName?.takeIf { it.isNotBlank() } ?: "unknown"
        return object : Statement() {
            override fun evaluate() {
                TestLifecycleDiagnostics.start("$className#$methodName", logFileName)
                var failed = false
                try {
                    TestLifecycleDiagnostics.stage("rule:before-base")
                    base.evaluate()
                    TestLifecycleDiagnostics.stage("rule:after-base")
                } catch (error: Throwable) {
                    failed = true
                    throw error
                } finally {
                    TestLifecycleDiagnostics.stop(failed)
                }
            }
        }
    }
}

internal object TestLifecycleDiagnostics {
    const val DEFAULT_ASSET_RECORDS_LOG = "asset-records-refresh.log"
    private const val DIAGNOSTICS_DIR = "test-diagnostics"
    private const val MAX_FILE_BYTES = 512 * 1024
    private const val HEARTBEAT_INTERVAL_MS = 1_000L
    private const val WORKER_SLEEP_MS = 200L
    private const val STACK_CAPTURE_TIMEOUT_MS = 1_000L
    private const val LOG_TAG = "CardTallyTestDiagnostics"
    private val earlyThresholds = longArrayOf(
        2_000L, 5_000L, 10_000L, 20_000L, 30_000L, 45_000L,
        60_000L, 90_000L, 120_000L, 180_000L, 240_000L
    )
    private val lifecycleLock = Any()
    @Volatile private var session: Session? = null

    fun start(testName: String, logFileName: String = DEFAULT_ASSET_RECORDS_LOG) {
        synchronized(lifecycleLock) {
            session?.stop(failed = false)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val directory = File(context.filesDir, DIAGNOSTICS_DIR)
            runCatching { directory.mkdirs() }
            val next = Session(
                testName,
                logFileName,
                File(directory, logFileName),
                SystemClock.elapsedRealtime(),
                DiagnosticTestArguments.enabled(DiagnosticTestArguments.STACK_SAMPLES)
            )
            session = next
            next.start()
        }
    }

    fun stage(name: String) {
        session?.stage(name)
    }

    fun stop(failed: Boolean) {
        synchronized(lifecycleLock) {
            val current = session
            session = null
            current?.stop(failed)
        }
    }

    private class Session(
        private val testName: String,
        private val logFileName: String,
        private val file: File,
        private val startedAt: Long,
        private val stackSamplingEnabled: Boolean
    ) {
        private val closed = AtomicBoolean(false)
        @Volatile private var stageName = "session-start"
        private var nextDumpAt = earlyThresholds[0]
        private var thresholdIndex = 0
        private val fileLock = ReentrantLock()
        private val testThread = Thread.currentThread()
        private val mainThread = Looper.getMainLooper().thread
        private val worker = Thread({ runWorker() }, "cardtally-file-diagnostics").apply { isDaemon = true }

        private fun elapsed(): Long = SystemClock.elapsedRealtime() - startedAt
        private fun uptimeMs(): Long = SystemClock.uptimeMillis()

        fun start() {
            writeHeader()
            appendLine("WORKER_START_REQUESTED elapsedMs=${elapsed()} uptimeMs=${uptimeMs()}\n")
            if (!stackSamplingEnabled) appendLine("STACK_SAMPLING_DISABLED\n")
            worker.start()
            stage("rule:start")
        }

        fun stage(name: String) {
            if (closed.get()) return
            stageName = name
            appendLine("STAGE elapsedMs=${elapsed()} uptimeMs=${uptimeMs()} name=$name\n")
        }

        private fun writeHeader() {
            try {
                file.parentFile?.mkdirs()
                FileOutputStream(file, false).use { output ->
                    val header = "CARDTALLY_TEST_DIAGNOSTICS v3\n" +
                        "test=$testName\nfile=$logFileName\n"
                    output.write(header.toByteArray(Charsets.UTF_8))
                    output.flush()
                }
            } catch (error: Throwable) {
                reportWriteError("header", error)
            }
        }

        private fun runWorker() {
            appendLine("WORKER_STARTED elapsedMs=${elapsed()} uptimeMs=${uptimeMs()}\n")
            var nextHeartbeatAt = 0L
            try {
                while (true) {
                    val now = elapsed()
                    if (now >= nextHeartbeatAt) {
                        appendLine("HEARTBEAT elapsedMs=$now uptimeMs=${uptimeMs()} " +
                            "stage=$stageName workerAlive=true\n")
                        nextHeartbeatAt = now + HEARTBEAT_INTERVAL_MS
                    }
                    if (stackSamplingEnabled && now >= nextDumpAt) {
                        writeSnapshot(now)
                        if (thresholdIndex < earlyThresholds.lastIndex) {
                            thresholdIndex++
                            nextDumpAt = earlyThresholds[thresholdIndex]
                        } else {
                            nextDumpAt += 60_000L
                        }
                    }
                    if (closed.get()) break
                    try {
                        Thread.sleep(WORKER_SLEEP_MS)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            } catch (error: Throwable) {
                appendLine("WORKER_ERROR class=${error.javaClass.simpleName}\n")
            } finally {
                appendLine("WORKER_EXIT elapsedMs=${elapsed()} uptimeMs=${uptimeMs()} " +
                    "closed=${closed.get()}\n")
            }
        }

        private fun writeSnapshot(startedAtMs: Long) {
            val currentStage = stageName
            appendLine("\nSNAPSHOT elapsedMs=$startedAtMs uptimeMs=${uptimeMs()} stage=$currentStage\n")
            appendLine("SNAPSHOT_BEGIN elapsedMs=$startedAtMs\n")
            captureThread(mainThread, "main")
            val testRole = if (testThread.name.lowercase(Locale.ROOT).let {
                    it.contains("instr") || it.contains("instrument")
                }) "test-instrumentation" else "test"
            captureThread(testThread, testRole)
            instrumentationThreads().forEachIndexed { index, thread ->
                captureThread(thread, "instrumentation-${index + 1}")
            }
            appendLine("SNAPSHOT_END elapsedMs=${elapsed()} uptimeMs=${uptimeMs()}\n")
        }

        private fun instrumentationThreads(): List<Thread> {
            val array = arrayOfNulls<Thread>(128)
            val count = try {
                Thread.enumerate(array)
            } catch (error: Throwable) {
                appendLine("THREAD_LIST_ERROR class=${error.javaClass.simpleName}\n")
                return emptyList()
            }
            val result = mutableListOf<Thread>()
            for (index in 0 until count) {
                val thread = array[index] ?: continue
                if (thread === mainThread || thread === testThread || thread === worker) continue
                val lower = thread.name.lowercase(Locale.ROOT)
                if (lower.contains("instr") || lower.contains("instrument")) {
                    result.add(thread)
                    if (result.size >= 3) break
                }
            }
            return result
        }

        private fun safeState(thread: Thread): String = try {
            thread.state.name
        } catch (error: Throwable) {
            "UNKNOWN(${error.javaClass.simpleName})"
        }

        private fun captureThread(thread: Thread, role: String) {
            if (closed.get()) return
            appendLine("STACK_CAPTURE_BEGIN role=$role state=${safeState(thread)}\n")
            val framesRef = AtomicReference<Array<StackTraceElement>?>(null)
            val errorRef = AtomicReference<Throwable?>(null)
            val latch = CountDownLatch(1)
            val capture = Thread({
                try {
                    framesRef.set(thread.stackTrace)
                } catch (error: Throwable) {
                    errorRef.set(error)
                } finally {
                    latch.countDown()
                }
            }, "diag-stack").apply { isDaemon = true }
            try {
                capture.start()
            } catch (error: Throwable) {
                appendLine("STACK_ERROR role=$role class=${error.javaClass.simpleName}\n")
                return
            }
            val finished = try {
                latch.await(STACK_CAPTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (!finished) {
                appendLine("STACK_TIMEOUT role=$role timeoutMs=$STACK_CAPTURE_TIMEOUT_MS\n")
                return
            }
            if (closed.get()) return
            val error = errorRef.get()
            if (error != null) {
                appendLine("STACK_ERROR role=$role class=${error.javaClass.simpleName}\n")
                return
            }
            val frames = framesRef.get() ?: emptyArray()
            val text = StringBuilder()
                .append("THREAD role=").append(role)
                .append(" state=").append(safeState(thread))
                .append(" frames=").append(frames.size)
                .append('\n')
            frames.take(60).forEach { frame ->
                text.append("  at ").append(frame.className).append('.').append(frame.methodName)
                    .append('(').append(frame.fileName).append(':').append(frame.lineNumber).append(")\n")
            }
            appendLine(text.toString())
        }

        private fun appendLine(text: String) {
            try {
                val bytes = text.toByteArray(Charsets.UTF_8)
                var locked = false
                try {
                    locked = fileLock.tryLock(250L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                try {
                    if (locked) trimIfNeededLocked(bytes.size)
                    FileOutputStream(file, true).use { output -> output.write(bytes) }
                } finally {
                    if (locked) fileLock.unlock()
                }
            } catch (error: Throwable) {
                reportWriteError("append", error)
            }
        }

        private fun trimIfNeededLocked(nextBytes: Int) {
            if (file.length() + nextBytes <= MAX_FILE_BYTES) return
            val old = if (file.exists()) file.readBytes() else ByteArray(0)
            val keep = minOf(old.size, MAX_FILE_BYTES / 2)
            val start = (old.size - keep).coerceAtLeast(0)
            val tail = old.copyOfRange(start, old.size)
            FileOutputStream(file, false).use { output ->
                output.write("...TRUNCATED...\n".toByteArray(Charsets.UTF_8))
                output.write(tail)
            }
        }

        private fun reportWriteError(where: String, error: Throwable) {
            Log.e(LOG_TAG, "${where}_error class=${error.javaClass.simpleName}")
            runCatching {
                FileOutputStream(file, true).use { output ->
                    output.write("WRITE_ERROR where=$where class=${error.javaClass.simpleName}\n"
                        .toByteArray(Charsets.UTF_8))
                }
            }
        }

        fun stop(failed: Boolean) {
            if (!closed.compareAndSet(false, true)) return
            appendLine("STOP elapsedMs=${elapsed()} uptimeMs=${uptimeMs()} failed=$failed\n")
            if (worker.isAlive) worker.interrupt()
            if (Thread.currentThread() !== worker && worker.isAlive) {
                try {
                    worker.join(2_000L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            if (worker.isAlive) appendLine("WORKER_STOP_TIMEOUT alive=true\n")
        }
    }
}
