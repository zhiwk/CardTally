package com.example.cardtally.model

/** Local-only presentation model for every AI financial tool result. */
enum class AiToolCardType(val wire: String) {
    RECORD_CREATE("record_create"),
    RECORD_UPDATE("record_update"),
    RECORD_DELETE("record_delete"),
    RECORD_READ("record_read"),
    QUERY("query"),
    AGGREGATE("aggregate"),
    OPTIONS("options"),
    STATUS("status");

    val isWrite: Boolean
        get() = this == RECORD_CREATE || this == RECORD_UPDATE || this == RECORD_DELETE

    companion object {
        fun fromWire(value: String?): AiToolCardType? = entries.firstOrNull { it.wire == value }
    }
}

enum class AiToolStatus(val wire: String) {
    SUCCESS("success"),
    EMPTY("empty"),
    PENDING("pending"),
    CANCELLED("cancelled"),
    REJECTED("rejected"),
    EXPIRED("expired"),
    FAILED("failed"),
    INFO("info");

    companion object {
        fun fromWire(value: String?): AiToolStatus? = entries.firstOrNull { it.wire == value }
    }
}

/** Immutable operation-time record snapshot shown in cards and previews. */
data class AiRecordSnapshot(
    val recordId: Long = 0L,
    val ledgerId: Long = 0L,
    val ledgerName: String = "",
    val type: Int = 0,
    /** Exact formatted yuan strings copied from the local record at operation time. */
    val amount: String = "0.00",
    val fee: String = "0.00",
    val date: String = "",
    val categoryId: Long? = null,
    val categoryPath: String = "",
    val categoryName: String = "",
    val categoryIcon: String? = null,
    val assetId: Long? = null,
    val assetName: String? = null,
    val destinationAssetId: Long? = null,
    val destinationAssetName: String? = null,
    val description: String? = null,
    /** Fingerprint of the raw record row; used only for safe local detail navigation. */
    val anchor: String = ""
)

data class AiQueryCard(
    val ledgerName: String = "",
    val startDate: String? = null,
    val endDate: String? = null,
    val keyword: String? = null,
    val categoryId: Long? = null,
    val categoryPath: String? = null,
    val returnedCount: Int = 0,
    val hasMore: Boolean = false,
    /** Explicit record listing answers show rows directly; spending advice keeps rows in the folded process. */
    val explicitDetails: Boolean = true,
    val rows: List<AiRecordSnapshot> = emptyList()
)

data class AiOptionsCard(
    val ledgerName: String = "",
    val assetCount: Int = 0,
    val categoryCount: Int = 0
)

data class AiAggregateRecord(
    val snapshot: AiRecordSnapshot,
    /** The exact metric value that produced this ranking row, in formatted yuan. */
    val valueYuan: String
)

data class AiAggregateCategory(
    val categoryId: Long,
    val categoryPath: String,
    val recordCount: Int,
    val totalYuan: String
)

data class AiAggregatePeriod(
    val startDate: String,
    val endDate: String,
    val recordCount: Int,
    val totalYuan: String
)

/** Local-only card for bounded, read-only statistics computed from this ledger's SQLite rows. */
data class AiAggregateCard(
    val operation: String,
    val measure: String,
    val ledgerName: String,
    val startDate: String,
    val endDate: String,
    val requestedLimit: Int = 1,
    val compareStartDate: String? = null,
    val compareEndDate: String? = null,
    val categoryPaths: List<String> = emptyList(),
    val accountNames: List<String> = emptyList(),
    val keyword: String? = null,
    val minAmount: String? = null,
    val maxAmount: String? = null,
    val matchedCount: Int = 0,
    val scannedCount: Int = 0,
    val complete: Boolean = true,
    val totalYuan: String? = null,
    val averageYuan: String? = null,
    val denominatorCount: Int? = null,
    val calendarDayCount: Int? = null,
    val differenceYuan: String? = null,
    val percentChange: String? = null,
    val baseWasZero: Boolean = false,
    val rankedRecords: List<AiAggregateRecord> = emptyList(),
    val rankedCategories: List<AiAggregateCategory> = emptyList(),
    val comparedPeriods: List<AiAggregatePeriod> = emptyList(),
    val tiesTruncated: Boolean = false
)

data class AiToolCard(
    val type: AiToolCardType,
    val status: AiToolStatus = AiToolStatus.SUCCESS,
    val before: AiRecordSnapshot? = null,
    val after: AiRecordSnapshot? = null,
    val changedFields: List<String> = emptyList(),
    val query: AiQueryCard? = null,
    val options: AiOptionsCard? = null,
    val aggregate: AiAggregateCard? = null
)

/** Stable field keys persisted with update cards so change summaries stay language-aware. */
object AiRecordChangeFields {
    const val DATE = "date"
    const val AMOUNT = "amount"
    const val TYPE = "type"
    const val CATEGORY = "category"
    const val ASSET = "asset"
    const val DESTINATION_ASSET = "destination_asset"
    const val FEE = "fee"
    const val DESCRIPTION = "description"
}
