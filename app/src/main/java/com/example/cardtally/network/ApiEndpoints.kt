package com.example.cardtally.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Resolves an OpenAI-compatible base URL or a full chat URL without choosing a provider. */
data class ApiEndpoints(val chat: HttpUrl, val models: HttpUrl) {
    companion object {
        fun from(rawUrl: String): ApiEndpoints? {
            val url = rawUrl.trim().toHttpUrlOrNull() ?: return null
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null
            val path = url.encodedPath.trimEnd('/')
            val chatPath: String
            val prefix: String
            when {
                path.endsWith("/chat/completions") -> {
                    prefix = path.removeSuffix("/chat/completions")
                    chatPath = path
                }
                // Existing MiniMax text-chat configurations keep their original chat endpoint.
                path.endsWith("/text/chatcompletion_v2") -> {
                    prefix = path.removeSuffix("/text/chatcompletion_v2")
                    chatPath = path
                }
                else -> {
                    prefix = path.ifEmpty { "/v1" }
                    chatPath = "$prefix/chat/completions"
                }
            }
            return ApiEndpoints(
                chat = url.newBuilder().encodedPath(chatPath).build(),
                models = url.newBuilder().encodedPath("$prefix/models").build()
            )
        }

        fun isValidApiKey(value: String): Boolean =
            value.trim().isNotEmpty() && value.trim().all { it in '!'..'~' }

        /** Only this exact official host/path is labeled official; custom compatible URLs stay configured-service. */
        fun isOfficialDeepSeek(endpoints: ApiEndpoints): Boolean {
            val url = endpoints.chat
            return url.scheme == "https" &&
                url.host.equals("api.deepseek.com", ignoreCase = true) &&
                url.port == 443 &&
                url.encodedPath.trimEnd('/') in setOf("/chat/completions", "/v1/chat/completions") &&
                url.querySize == 0 &&
                url.username.isEmpty() && url.password.isEmpty() && url.fragment == null
        }
    }
}
