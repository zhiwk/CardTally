package com.example.cardtally.network

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Network timeout budgets for one AI HTTP request, expressed in seconds. */
data class AiRequestTimeouts(
    val connectSeconds: Int = 15,
    val readSeconds: Int = 120,
    val writeSeconds: Int = 30,
    val callSeconds: Int = 180
)

object AiRequestTimeoutPolicy {
    const val MIN_SECONDS = 1
    const val MAX_SECONDS = 3_600
    val DEFAULTS = AiRequestTimeouts()

    fun isValid(settings: AiRequestTimeouts): Boolean =
        settings.connectSeconds in MIN_SECONDS..MAX_SECONDS &&
            settings.readSeconds in MIN_SECONDS..MAX_SECONDS &&
            settings.writeSeconds in MIN_SECONDS..MAX_SECONDS &&
            settings.callSeconds in MIN_SECONDS..MAX_SECONDS

    /** Replaces invalid persisted values with defaults; never clamps user input. */
    fun normalizeStored(settings: AiRequestTimeouts): AiRequestTimeouts = AiRequestTimeouts(
        connectSeconds = settings.connectSeconds.takeIf { it in MIN_SECONDS..MAX_SECONDS }
            ?: DEFAULTS.connectSeconds,
        readSeconds = settings.readSeconds.takeIf { it in MIN_SECONDS..MAX_SECONDS }
            ?: DEFAULTS.readSeconds,
        writeSeconds = settings.writeSeconds.takeIf { it in MIN_SECONDS..MAX_SECONDS }
            ?: DEFAULTS.writeSeconds,
        callSeconds = settings.callSeconds.takeIf { it in MIN_SECONDS..MAX_SECONDS }
            ?: DEFAULTS.callSeconds
    )

    fun applyTo(client: OkHttpClient, settings: AiRequestTimeouts): OkHttpClient {
        require(isValid(settings))
        return client.newBuilder()
            .connectTimeout(settings.connectSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(settings.readSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(settings.writeSeconds.toLong(), TimeUnit.SECONDS)
            .callTimeout(settings.callSeconds.toLong(), TimeUnit.SECONDS)
            .build()
    }
}
