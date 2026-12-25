package com.example.cardtally.model

/** Local-only presentation/state for a new-record clarification (never an execution grant). */
enum class AiClarificationAction {
    EDIT_RECOGNIZED_FIELDS,
    CONFIRM_AMOUNT_HINT,
    EDIT_AMOUNT,
    EDIT_DESCRIPTION,
    CHOOSE_ASSET,
    CHOOSE_NO_ASSET,
    CHOOSE_DESTINATION_ASSET,
    CHOOSE_CATEGORY,
    CHOOSE_DATE,
    CHOOSE_TYPE,
    PREVIEW
}

enum class AiClarificationField {
    ASSET,
    DESTINATION_ASSET,
    AMOUNT,
    CATEGORY,
    DATE,
    TYPE
}

data class AiClarificationCard(
    val id: String,
    val ledgerId: Long,
    val sessionId: Long,
    val createdAtMillis: Long,
    val type: Int? = null,
    val date: String? = null,
    val categoryId: Long? = null,
    val categoryPath: String? = null,
    /** Unbound, model-read category label; never accepted as a local category ID. */
    val categoryHint: String? = null,
    val categoryIcon: String? = null,
    /** Local semantic recommendation; never a model-provided or execution-authorizing ID. */
    val categorySuggested: Boolean = false,
    /** Local-only candidate ordering for an ambiguous but relevant category choice. */
    val categorySuggestionIds: List<Long> = emptyList(),
    val categorySuggestionPaths: List<String> = emptyList(),
    val description: String? = null,
    val amount: String? = null,
    val amountHint: String? = null,
    val assetId: Long? = null,
    val assetName: String? = null,
    val assetResolved: Boolean = false,
    val destinationAssetId: Long? = null,
    val destinationAssetName: String? = null,
    val fee: String = "0.00",
    val paymentHint: String? = null,
    val question: String? = null,
    /** Identifies a validated single-image candidate; no image or URI is retained. */
    val isVisionCandidate: Boolean = false
) {
    fun missingFields(): List<AiClarificationField> {
        val result = mutableListOf<AiClarificationField>()
        when (type) {
            2 -> {
                if (assetId == null) result += AiClarificationField.ASSET
                if (destinationAssetId == null) result += AiClarificationField.DESTINATION_ASSET
            }
            else -> if (assetId == null && !assetResolved) result += AiClarificationField.ASSET
        }
        if (amount == null) result += AiClarificationField.AMOUNT
        if (type != null && type != 2 && categoryId == null) result += AiClarificationField.CATEGORY
        if (date.isNullOrBlank()) result += AiClarificationField.DATE
        if (type == null || type !in 0..2) result += AiClarificationField.TYPE
        return result
    }

    fun isComplete(): Boolean = missingFields().isEmpty()

    fun isExpiredAt(nowMillis: Long): Boolean =
        nowMillis - createdAtMillis !in 0..TTL_MS

    companion object {
        const val TTL_MS = 10 * 60_000L
    }
}
