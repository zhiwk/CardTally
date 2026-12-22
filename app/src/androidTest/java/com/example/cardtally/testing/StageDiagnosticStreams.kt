package com.example.cardtally.testing

import java.io.InputStream
import java.io.OutputStream

/**
 * Verification-only stream wrappers that record fixed boundary stage names
 * around the real stream operations without changing bytes or behavior.
 */
internal class StageDiagnosticOutputStream(
    private val delegate: OutputStream,
    private val prefix: String = "export",
    private val firstWriteLabel: String = "header",
    private val secondWriteLabel: String = "cipher"
) : OutputStream() {
    private var writeCalls = 0
    private var singleByteEntered = false
    private var singleByteReturned = false
    private var flushEntered = false
    private var flushReturned = false
    private var closeEntered = false
    private var closeReturned = false

    private fun stage(name: String) = TestLifecycleDiagnostics.stage("$prefix:stream-$name")

    override fun write(value: Int) {
        if (!singleByteEntered) {
            singleByteEntered = true
            stage("single-byte-write-enter")
        }
        try {
            delegate.write(value)
        } catch (error: Throwable) {
            stage("single-byte-write-error")
            throw error
        }
        if (!singleByteReturned) {
            singleByteReturned = true
            stage("single-byte-write-return")
        }
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length <= 0) {
            delegate.write(bytes, offset, length)
            return
        }
        writeCalls++
        val label = when (writeCalls) {
            1 -> firstWriteLabel
            2 -> secondWriteLabel
            else -> null
        }
        if (label != null) stage("$label-write-enter")
        try {
            delegate.write(bytes, offset, length)
        } catch (error: Throwable) {
            if (label != null) stage("$label-write-error")
            throw error
        }
        if (label != null) stage("$label-write-return")
    }

    override fun flush() {
        if (!flushEntered) {
            flushEntered = true
            stage("flush-enter")
        }
        try {
            delegate.flush()
        } catch (error: Throwable) {
            stage("flush-error")
            throw error
        }
        if (!flushReturned) {
            flushReturned = true
            stage("flush-return")
        }
    }

    override fun close() {
        if (!closeEntered) {
            closeEntered = true
            stage("close-enter")
        }
        try {
            delegate.close()
        } catch (error: Throwable) {
            stage("close-error")
            throw error
        }
        if (!closeReturned) {
            closeReturned = true
            stage("close-return")
        }
    }
}

internal class StageDiagnosticInputStream(
    private val delegate: InputStream,
    private val prefix: String = "import"
) : InputStream() {
    private var readCalls = 0
    private var eofSeen = false
    private var closeEntered = false
    private var closeReturned = false

    private fun stage(name: String) = TestLifecycleDiagnostics.stage("$prefix:stream-$name")

    private fun readEntered() {
        if (readCalls == 0) stage("first-read-enter")
    }

    private fun readReturned(value: Int) {
        if (readCalls == 0) stage("first-read-return")
        readCalls++
        if (value < 0 && !eofSeen) {
            eofSeen = true
            stage("eof")
        }
    }

    override fun read(): Int {
        readEntered()
        val value = try {
            delegate.read()
        } catch (error: Throwable) {
            stage("first-read-error")
            throw error
        }
        readReturned(value)
        return value
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        readEntered()
        val count = try {
            delegate.read(bytes, offset, length)
        } catch (error: Throwable) {
            stage("first-read-error")
            throw error
        }
        readReturned(count)
        return count
    }

    override fun close() {
        if (!closeEntered) {
            closeEntered = true
            stage("close-enter")
        }
        try {
            delegate.close()
        } catch (error: Throwable) {
            stage("close-error")
            throw error
        }
        if (!closeReturned) {
            closeReturned = true
            stage("close-return")
        }
    }
}
