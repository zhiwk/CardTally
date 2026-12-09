package com.example.cardtally.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticJournalTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun logsOnlySafeErrorFieldsAndApplicationFrames() {
        val error = IllegalStateException(
            "https://user:secret@example.invalid/backup\npassword=private",
            java.io.IOException("SELECT * FROM records WHERE amount = 123")
        ).apply {
            stackTrace = arrayOf(
                StackTraceElement("com.example.cardtally.cloud.Fixture", "restore", "/private/photo.jpg", 42),
                StackTraceElement("third.party.Network", "read", "Network.java", 7)
            )
        }
        val line = DiagnosticLine.format(
            1234L, "0.0.5/5/debug sdk=34", DiagnosticEvent.CLOUD_PREVIEW, DiagnosticOutcome.FAILED,
            DiagnosticEvent.CLOUD_VERIFY, error, "GET", 503, null, null
        )
        assertTrue(line.contains("stage=CLOUD_VERIFY"))
        assertTrue(line.contains("exception=java.lang.IllegalStateException"))
        assertTrue(line.contains("exception=java.io.IOException"))
        assertTrue(line.contains("at=cloud.Fixture.restore:42"))
        assertTrue(line.contains("http_method=GET http_status=503"))
        for (text in listOf("example.invalid", "password=", "SELECT", "/private/", "third.party", "Network.java")) {
            assertFalse(line.contains(text))
        }
        assertEquals(1, line.count { it == '\n' })
    }

    @Test fun rejectsUnexpectedHttpFieldsAndNonApplicationScreenNames() {
        val line = DiagnosticLine.format(0, "fixture", DiagnosticEvent.SCREEN, null,
            null, null, "GET https://example.invalid/password", 888, String::class.java, null)
        assertFalse(line.contains("http_method="))
        assertFalse(line.contains("http_status="))
        assertFalse(line.contains("screen="))
    }

    @Test fun rotationKeepsNewestTwoFilesInOrderAndClearRemovesPersistedEntries() {
        val directory = folder.newFolder()
        val journal = DiagnosticJournal(directory, fileLimit = 8)
        for (line in listOf("old\n", "two\n", "new\n", "end\n", "now\n")) journal.append(line)
        assertTrue(DiagnosticJournal(directory, fileLimit = 8).hasEntries())
        assertEquals("new\nend\nnow\n", journal.snapshot().toString(Charsets.UTF_8))
        journal.append("too-long-for-test-limit\n")
        assertEquals("new\nend\nnow\n", journal.snapshot().toString(Charsets.UTF_8))
        assertTrue(directory.listFiles()!!.all { it.length() <= 8L })
        journal.clear()
        assertFalse(journal.hasEntries())
        assertTrue(journal.snapshot().isEmpty())
        journal.append("again\n")
        assertEquals("again\n", journal.snapshot().toString(Charsets.UTF_8))
    }
}
