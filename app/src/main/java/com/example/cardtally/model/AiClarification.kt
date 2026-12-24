package com.example.cardtally.model

/** Local-only presentation/state for a new-record clarification (never an execution grant). */
enum class AiClarificationAction {
    CONFIRM_AMOUNT_HINT,
    EDIT_AMOUNT,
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
    val categoryIcon: String? = null,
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
    val question: String? = null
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
