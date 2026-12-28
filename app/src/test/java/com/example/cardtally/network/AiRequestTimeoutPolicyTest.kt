package com.example.cardtally.network

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRequestTimeoutPolicyTest {
    @Test
    fun defaultsMatchConfiguredAiBudgets() {
        assertEquals(AiRequestTimeouts(15, 120, 30, 180), AiRequestTimeoutPolicy.DEFAULTS)
    }

    @Test
    fun validatesWholePositiveRangeWithoutClamping() {
        assertTrue(AiRequestTimeoutPolicy.isValid(AiRequestTimeouts(1, 3_600, 1, 3_600)))
        listOf(
            AiRequestTimeouts(0, 120, 30, 180),
            AiRequestTimeouts(15, 0, 30, 180),
            AiRequestTimeouts(15, 120, 3_601, 180),
            AiRequestTimeouts(15, 120, 30, Int.MAX_VALUE)
        ).forEach { assertFalse(AiRequestTimeoutPolicy.isValid(it)) }
        assertEquals(
            AiRequestTimeouts(15, 120, 30, 180),
            AiRequestTimeoutPolicy.normalizeStored(AiRequestTimeouts(Int.MAX_VALUE, 0, 30, 180))
        )
    }

    @Test
    fun appliesAllFourTimeoutsToEachClientSnapshot() {
        val settings = AiRequestTimeouts(11, 22, 33, 44)
        val client = AiRequestTimeoutPolicy.applyTo(OkHttpClient.Builder().build(), settings)
        assertEquals(11_000L, client.connectTimeoutMillis.toLong())
        assertEquals(22_000L, client.readTimeoutMillis.toLong())
        assertEquals(33_000L, client.writeTimeoutMillis.toLong())
        assertEquals(44_000L, client.callTimeoutMillis.toLong())

        val next = AiRequestTimeoutPolicy.applyTo(
            OkHttpClient.Builder().build(), AiRequestTimeouts(9, 8, 7, 6)
        )
        assertEquals(44_000L, client.callTimeoutMillis.toLong())
        assertEquals(6_000L, next.callTimeoutMillis.toLong())
    }
}
