package com.example.cardtally.network

import org.json.JSONObject
import kotlin.math.floor

data class ApiModelInfo(
    val id: String,
    val contextWindowTokens: Int? = null,
    /** Service-declared output ceiling only; never used as a compression target or actual reserve. */
    val maxOutputTokens: Int? = null
)

object ApiModelCatalog {
    private const val MIN_WINDOW_TOKENS = 1_024L
    private const val MIN_OUTPUT_TOKENS = 1L
    private const val MAX_TOKENS = 10_000_000L

    /** An empty list is distinct from a malformed response; never invent fallback models. */
    fun parse(body: String): List<String> = parseModels(body).map { it.id }

    fun parseModels(body: String): List<ApiModelInfo> {
        val data = JSONObject(body).getJSONArray("data")
        val seen = LinkedHashMap<String, ApiModelInfo>()
        for (index in 0 until data.length()) {
            val item = data.optJSONObject(index) ?: continue
            val id = (item.opt("id") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (id in seen) continue
            seen[id] = ApiModelInfo(
                id = id,
                contextWindowTokens = positiveTokenInt(item.opt("context_window"), MIN_WINDOW_TOKENS),
                maxOutputTokens = positiveTokenInt(item.opt("max_output_tokens"), MIN_OUTPUT_TOKENS)
            )
        }
        return seen.values.toList()
    }

    private fun positiveTokenInt(raw: Any?, minimum: Long): Int? {
        val number = raw as? Number ?: return null
        val value = number.toDouble()
        if (!value.isFinite() || value != floor(value)) return null
        if (value < minimum || value > MAX_TOKENS) return null
        return value.toInt()
    }
}
