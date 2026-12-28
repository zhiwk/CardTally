package com.example.cardtally.database

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import com.example.cardtally.model.Record

/** Ledger-scoped and asset-scoped record queries with cursor pagination. */
internal class RecordReadRepository(
    private val readableDatabase: () -> SQLiteDatabase,
    private val currentLedgerId: () -> Long,
    private val fromCursor: (Cursor) -> Record,
    private val columns: Columns,
    private val pageLimit: Int
) {
    data class Columns(
        val table: String,
        val id: String,
        val ledgerId: String,
        val date: String,
        val sortOrder: String,
        val amount: String,
        val categoryId: String,
        val category: String,
        val categoryPathSnapshot: String,
        val description: String,
        val type: String,
        val fee: String,
        val sourceAssetId: String,
        val destinationAssetId: String,
        val assetSource: String
    )

    data class AnalysisCategory(
        val categoryId: Long,
        val categoryPath: String,
        val count: Int,
        val totalMinor: Long
    )

    data class AnalysisPeriod(val count: Int, val totalMinor: Long, val scannedCount: Int)

    data class AnalysisOutput(
        val matchedCount: Int,
        val totalMinor: Long,
        val scannedCount: Int,
        val complete: Boolean,
        val records: List<Record>,
        val categories: List<AnalysisCategory>,
        val periods: List<AnalysisPeriod>
    )

    /**
     * One bounded, parameterized SQLite statement per analysis. Candidate CTEs are capped inside
     * SQLite, and only a small ranked hit set crosses the cursor boundary; there is no 20-row
     * paging loop or Kotlin materialization of the candidate ledger.
     */
    fun analyze(
        operation: String,
        measure: String,
        recordType: Int?,
        direction: String,
        startDate: String,
        endDate: String,
        compareStartDate: String?,
        compareEndDate: String?,
        categoryIds: List<Long>,
        assetIds: List<Long>,
        keyword: String?,
        minAmountMinor: Long?,
        maxAmountMinor: Long?,
        scanLimit: Int,
        resultLimit: Int,
        cancellationSignal: CancellationSignal
    ): AnalysisOutput {
        require(scanLimit > 0 && resultLimit > 0)
        val expression = when (measure) {
            "amount" -> columns.amount
            "transfer_fee" -> columns.fee
            "spending_total" ->
                "CASE WHEN ${columns.type} = 0 THEN ${columns.amount} " +
                    "WHEN ${columns.type} = 2 THEN ${columns.fee} ELSE NULL END"
            else -> throw IllegalArgumentException("measure")
        }
        fun rangeSelection(from: String, through: String): Pair<String, MutableList<String>> {
            val clauses = mutableListOf("${columns.ledgerId} = ?", "${columns.date} >= ?", "${columns.date} <= ?")
            val args = mutableListOf(currentLedgerId().toString(), from, through)
            return clauses.joinToString(" AND ") to args
        }
        val scanFilterClauses = mutableListOf<String>()
        val scanFilterArgs = mutableListOf<String>()
        if (categoryIds.isNotEmpty()) {
            scanFilterClauses += "${columns.categoryId} IN (${categoryIds.joinToString(",") { "?" }})"
            scanFilterArgs.addAll(categoryIds.map { it.toString() })
        }
        if (assetIds.isNotEmpty()) {
            val placeholders = assetIds.joinToString(",") { "?" }
            scanFilterClauses += "(${columns.sourceAssetId} IN ($placeholders) OR " +
                "${columns.destinationAssetId} IN ($placeholders))"
            scanFilterArgs.addAll(assetIds.map { it.toString() })
            scanFilterArgs.addAll(assetIds.map { it.toString() })
        }
        if (!keyword.isNullOrBlank()) {
            scanFilterClauses += "(instr(lower(COALESCE(${columns.categoryPathSnapshot}, ${columns.category}, '')), lower(?)) > 0 " +
                "OR instr(lower(COALESCE(${columns.description}, '')), lower(?)) > 0 " +
                "OR instr(printf('%d.%02d', ${columns.amount} / 100, ABS(${columns.amount} % 100)), ?) > 0 " +
                "OR instr(lower(COALESCE(${columns.assetSource}, '')), lower(?)) > 0 " +
                "OR instr(${columns.date}, ?) > 0)"
            repeat(5) { scanFilterArgs += keyword }
        }
        if (recordType != null) {
            scanFilterClauses += "${columns.type} = ?"
            scanFilterArgs += recordType.toString()
        }
        when (measure) {
            "transfer_fee" -> scanFilterClauses += "${columns.type} = 2 AND ${columns.fee} > 0"
            "spending_total" -> scanFilterClauses +=
                "(${columns.type} = 0 OR (${columns.type} = 2 AND ${columns.fee} > 0))"
        }
        val scanFilter = scanFilterClauses.ifEmpty { listOf("1 = 1") }.joinToString(" AND ")
        val rangeProjection = listOf(
            columns.date, columns.amount, columns.type, columns.fee,
            columns.categoryId, columns.categoryPathSnapshot, columns.category,
            columns.description, columns.sourceAssetId, columns.destinationAssetId, columns.assetSource
        ).distinct().joinToString(",")
        val rankedProjection = listOf(
            columns.id, columns.date, columns.sortOrder, columns.amount,
            columns.type, columns.fee, columns.categoryId, columns.categoryPathSnapshot,
            columns.category, columns.description, columns.sourceAssetId,
            columns.destinationAssetId, columns.assetSource
        ).distinct().joinToString(",")
        val amountClauses = buildList {
            if (minAmountMinor != null) add("$expression >= ?")
            if (maxAmountMinor != null) add("$expression <= ?")
        }
        val amountSelection = amountClauses.ifEmpty { listOf("1 = 1") }.joinToString(" AND ")
        val amountArgs = buildList {
            minAmountMinor?.let { add(it.toString()) }
            maxAmountMinor?.let { add(it.toString()) }
        }
        if (operation == "compare_periods") {
            val (firstRange, firstRangeArgs) = rangeSelection(startDate, endDate)
            val secondStart = requireNotNull(compareStartDate)
            val secondEnd = requireNotNull(compareEndDate)
            val (secondRange, secondRangeArgs) = rangeSelection(secondStart, secondEnd)
            val sql = """
                WITH period_a_scan AS (
                    SELECT $rangeProjection
                    FROM ${columns.table} WHERE $firstRange LIMIT ${scanLimit + 1}
                ), period_a AS (
                    SELECT * FROM period_a_scan WHERE $scanFilter AND $amountSelection
                ), period_b_scan AS (
                    SELECT $rangeProjection
                    FROM ${columns.table} WHERE $secondRange LIMIT ${scanLimit + 1}
                ), period_b AS (
                    SELECT * FROM period_b_scan WHERE $scanFilter AND $amountSelection
                )
                SELECT 0 AS period_index, COUNT(*) AS record_count,
                    COALESCE(SUM($expression), 0) AS total_minor,
                    (SELECT COUNT(*) FROM period_a_scan) AS scanned_count FROM period_a
                UNION ALL
                SELECT 1 AS period_index, COUNT(*) AS record_count,
                    COALESCE(SUM($expression), 0) AS total_minor,
                    (SELECT COUNT(*) FROM period_b_scan) AS scanned_count FROM period_b
            """.trimIndent()
            val args = firstRangeArgs + scanFilterArgs + amountArgs +
                secondRangeArgs + scanFilterArgs + amountArgs
            val periods = readableDatabase().rawQuery(sql, args.toTypedArray(), cancellationSignal).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(AnalysisPeriod(cursor.getInt(1), cursor.getLong(2), cursor.getInt(3)))
                    }
                }
            }
            require(periods.size == 2)
            val scanned = periods.sumOf { it.scannedCount }
            return AnalysisOutput(
                matchedCount = scanned,
                totalMinor = 0L,
                scannedCount = scanned,
                complete = periods.all { it.scannedCount <= scanLimit },
                records = emptyList(),
                categories = emptyList(),
                periods = periods
            )
        }

        val (where, rangeArgs) = rangeSelection(startDate, endDate)
        val baseCte = """
            WITH scanned AS (
                SELECT $rankedProjection
                FROM ${columns.table} WHERE $where LIMIT ${scanLimit + 1}
            ), candidates AS (
                SELECT * FROM scanned WHERE $scanFilter AND $amountSelection
            ), stats AS (
                SELECT COUNT(*) AS match_count, COALESCE(SUM($expression), 0) AS total_minor,
                    (SELECT COUNT(*) FROM scanned) AS scan_count
                FROM candidates
            )
        """.trimIndent()
        val queryArgs = rangeArgs + scanFilterArgs + amountArgs
        val maxResultRows = resultLimit + 1
        return when (operation) {
            "highest", "lowest", "top_n" -> {
                val order = if (operation == "lowest" || direction == "lowest") "ASC" else "DESC"
                val sql = """
                    $baseCte
                    SELECT stats.match_count AS analysis_match_count,
                        stats.total_minor AS analysis_total_minor,
                        stats.scan_count AS analysis_scan_count, full_record.*
                    FROM stats LEFT JOIN (
                        SELECT * FROM candidates
                        ORDER BY $expression $order, ${columns.date} DESC,
                            ${columns.sortOrder} ASC, ${columns.id} ASC
                        LIMIT $maxResultRows
                    ) AS ranked ON 1 = 1
                    LEFT JOIN ${columns.table} AS full_record
                        ON full_record.${columns.id} = ranked.${columns.id}
                """.trimIndent()
                val records = mutableListOf<Record>()
                var matchedCount = 0
                var totalMinor = 0L
                var scannedCount = 0
                readableDatabase().rawQuery(sql, queryArgs.toTypedArray(), cancellationSignal).use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(columns.id)
                    while (cursor.moveToNext()) {
                        matchedCount = cursor.getInt(cursor.getColumnIndexOrThrow("analysis_match_count"))
                        totalMinor = cursor.getLong(cursor.getColumnIndexOrThrow("analysis_total_minor"))
                        scannedCount = cursor.getInt(cursor.getColumnIndexOrThrow("analysis_scan_count"))
                        if (!cursor.isNull(idIndex)) records.add(fromCursor(cursor))
                    }
                }
                AnalysisOutput(
                    matchedCount = matchedCount,
                    totalMinor = totalMinor,
                    scannedCount = scannedCount,
                    complete = scannedCount <= scanLimit,
                    records = records,
                    categories = emptyList(),
                    periods = emptyList()
                )
            }
            "category_ranking" -> {
                val order = if (direction == "lowest") "ASC" else "DESC"
                val sql = """
                    $baseCte
                    SELECT stats.match_count AS analysis_match_count,
                        stats.total_minor AS analysis_total_minor,
                        stats.scan_count AS analysis_scan_count,
                        ranked.category_id, ranked.category_path, ranked.category_count,
                        ranked.category_total
                    FROM stats LEFT JOIN (
                        SELECT ${columns.categoryId} AS category_id,
                            MAX(COALESCE(${columns.categoryPathSnapshot}, ${columns.category}, '')) AS category_path,
                            COUNT(*) AS category_count,
                            COALESCE(SUM($expression), 0) AS category_total
                        FROM candidates
                        GROUP BY ${columns.categoryId}
                        ORDER BY category_total $order, category_id ASC
                        LIMIT $maxResultRows
                    ) AS ranked ON 1 = 1
                """.trimIndent()
                var matchedCount = 0
                var scannedCount = 0
                val categories = mutableListOf<AnalysisCategory>()
                readableDatabase().rawQuery(sql, queryArgs.toTypedArray(), cancellationSignal).use { cursor ->
                    while (cursor.moveToNext()) {
                        matchedCount = cursor.getInt(cursor.getColumnIndexOrThrow("analysis_match_count"))
                        scannedCount = cursor.getInt(cursor.getColumnIndexOrThrow("analysis_scan_count"))
                        val id = cursor.getColumnIndexOrThrow("category_id")
                        if (!cursor.isNull(id)) {
                            categories.add(
                                AnalysisCategory(
                                    categoryId = cursor.getLong(id),
                                    categoryPath = cursor.getString(cursor.getColumnIndexOrThrow("category_path")),
                                    count = cursor.getInt(cursor.getColumnIndexOrThrow("category_count")),
                                    totalMinor = cursor.getLong(cursor.getColumnIndexOrThrow("category_total"))
                                )
                            )
                        }
                    }
                }
                AnalysisOutput(
                    matchedCount = matchedCount,
                    totalMinor = 0L,
                    scannedCount = scannedCount,
                    complete = scannedCount <= scanLimit,
                    records = emptyList(),
                    categories = categories,
                    periods = emptyList()
                )
            }
            "sum", "average_per_record", "average_per_calendar_day", "count" -> {
                val sql = "$baseCte SELECT match_count, total_minor, scan_count FROM stats"
                var matchedCount = 0
                var totalMinor = 0L
                var scannedCount = 0
                readableDatabase().rawQuery(sql, queryArgs.toTypedArray(), cancellationSignal).use { cursor ->
                    if (cursor.moveToFirst()) {
                        matchedCount = cursor.getInt(0)
                        totalMinor = cursor.getLong(1)
                        scannedCount = cursor.getInt(2)
                    }
                }
                AnalysisOutput(
                    matchedCount = matchedCount,
                    totalMinor = totalMinor,
                    scannedCount = scannedCount,
                    complete = scannedCount <= scanLimit,
                    records = emptyList(),
                    categories = emptyList(),
                    periods = emptyList()
                )
            }
            else -> throw IllegalArgumentException("operation")
        }
    }

    fun getById(db: SQLiteDatabase, id: Long): Record? = db.rawQuery(
        "SELECT * FROM ${columns.table} WHERE ${columns.id} = ? AND ${columns.ledgerId} = ?",
        arrayOf(id.toString(), currentLedgerId().toString())
    ).use { cursor -> if (cursor.moveToFirst()) fromCursor(cursor) else null }

    /** Deletion-only lookup; callers must verify the record's actual ledger inside the write transaction. */
    fun getByIdForDeletion(db: SQLiteDatabase, id: Long): Record? = db.rawQuery(
        "SELECT * FROM ${columns.table} WHERE ${columns.id} = ?",
        arrayOf(id.toString())
    ).use { cursor -> if (cursor.moveToFirst()) fromCursor(cursor) else null }

    fun getAll(): List<Record> = query(
        "SELECT * FROM ${columns.table} WHERE ${columns.ledgerId} = ? " +
            "ORDER BY ${columns.date} DESC, ${columns.sortOrder} ASC",
        arrayOf(currentLedgerId().toString())
    )

    fun byDateRange(startDate: String, endDate: String): List<Record> = query(
        "SELECT * FROM ${columns.table} WHERE ${columns.ledgerId} = ? AND ${columns.date} BETWEEN ? AND ? " +
            "ORDER BY ${columns.date} DESC, ${columns.sortOrder} ASC",
        arrayOf(currentLedgerId().toString(), startDate, endDate)
    )

    fun dateBounds(): Pair<String, String>? = readableDatabase().rawQuery(
        "SELECT MIN(${columns.date}), MAX(${columns.date}) FROM ${columns.table} WHERE ${columns.ledgerId} = ?",
        arrayOf(currentLedgerId().toString())
    ).use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) to cursor.getString(1) else null
    }

    fun listPage(
        startDate: String? = null,
        endDate: String? = null,
        keyword: String? = null,
        categoryId: Long? = null,
        after: DatabaseHelper.RecordListCursor? = null,
        descendingWithinDate: Boolean = false,
        limit: Int = pageLimit
    ): DatabaseHelper.RecordListPage {
        val (selection, args) = selection(startDate, endDate, keyword, categoryId)
        return pagedQuery(selection, args, after, descendingWithinDate, limit)
    }

    /**
     * Search amount pages are paged by complete date groups. The group key is the maximum
     * absolute stored amount for that date; records within each returned group use the same
     * absolute-amount ordering with deterministic time/order and ID tie-breakers.
     */
    fun searchAmountPage(
        startDate: String? = null,
        endDate: String? = null,
        keyword: String? = null,
        categoryId: Long? = null,
        after: DatabaseHelper.SearchAmountCursor? = null,
        limit: Int = pageLimit
    ): DatabaseHelper.SearchAmountPage {
        require(limit in 1..pageLimit)
        val (selection, args) = selection(startDate, endDate, keyword, categoryId)
        val cursorHaving = if (after == null) "" else
            " HAVING MAX(ABS(${columns.amount})) < CAST(? AS INTEGER) OR " +
                "(MAX(ABS(${columns.amount})) = CAST(? AS INTEGER) AND ${columns.date} < ?)"
        val groupArgs = args.toMutableList()
        if (after != null) {
            groupArgs += after.maxAmountMinor.toString()
            groupArgs += after.maxAmountMinor.toString()
            groupArgs += after.date
        }
        val groupKeys = readableDatabase().rawQuery(
            "SELECT ${columns.date}, MAX(ABS(${columns.amount})) AS group_amount " +
                "FROM ${columns.table} WHERE $selection GROUP BY ${columns.date}" +
                cursorHaving +
                " ORDER BY group_amount DESC, ${columns.date} DESC LIMIT ${limit + 1}",
            groupArgs.toTypedArray()
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getLong(1))
            }
        }
        val hasMore = groupKeys.size > limit
        val pageKeys = if (hasMore) groupKeys.dropLast(1) else groupKeys
        if (pageKeys.isEmpty()) return DatabaseHelper.SearchAmountPage(emptyList(), null)

        val dates = pageKeys.map { it.first }
        val datePlaceholders = dates.joinToString(",") { "?" }
        val dateOrder = dates.joinToString(" ") { "WHEN ${columns.date} = ? THEN ?" }
        val recordArgs = args.toMutableList().apply {
            addAll(dates)
            dates.forEachIndexed { index, date ->
                add(date)
                add(index.toString())
            }
        }
        val records = query(
            "SELECT * FROM ${columns.table} WHERE $selection AND ${columns.date} IN ($datePlaceholders) " +
                "ORDER BY CASE $dateOrder ELSE ${dates.size} END, " +
                "ABS(${columns.amount}) DESC, ${columns.sortOrder} DESC, ${columns.id} DESC",
            recordArgs.toTypedArray()
        )
        val next = if (hasMore) {
            pageKeys.last().let { (date, amount) ->
                DatabaseHelper.SearchAmountCursor(amount, date)
            }
        } else {
            null
        }
        return DatabaseHelper.SearchAmountPage(records, next)
    }

    fun assetPage(
        assetId: Long?, assetSource: String?, after: DatabaseHelper.RecordListCursor?
    ): DatabaseHelper.RecordListPage {
        val selection: String
        val args: MutableList<String>
        if (assetId != null) {
            selection = "(${columns.sourceAssetId} = ? OR ${columns.destinationAssetId} = ?)"
            args = mutableListOf(assetId.toString(), assetId.toString())
        } else {
            selection = "${columns.ledgerId} = ? AND ${columns.assetSource} = ?"
            args = mutableListOf(currentLedgerId().toString(), assetSource.orEmpty())
        }
        return pagedQuery(selection, args, after)
    }

    private fun pagedQuery(
        selection: String, args: MutableList<String>, after: DatabaseHelper.RecordListCursor?,
        descendingWithinDate: Boolean = false,
        limit: Int = pageLimit
    ): DatabaseHelper.RecordListPage {
        require(limit in 1..pageLimit)
        val comparison = if (descendingWithinDate) "<" else ">"
        val direction = if (descendingWithinDate) "DESC" else "ASC"
        val cursorClause = if (after == null) "" else
            " AND (${columns.date} < ? OR (${columns.date} = ? AND " +
                "(${columns.sortOrder} $comparison ? OR " +
                "(${columns.sortOrder} = ? AND ${columns.id} > ?))))"
        if (after != null) args.addAll(listOf(
            after.date, after.date, after.sortOrder.toString(), after.sortOrder.toString(), after.recordId.toString()
        ))
        val records = query(
            "SELECT * FROM ${columns.table} WHERE $selection$cursorClause " +
                "ORDER BY ${columns.date} DESC, ${columns.sortOrder} $direction, ${columns.id} ASC " +
                "LIMIT ${limit + 1}",
            args.toTypedArray()
        )
        val hasMore = records.size > limit
        val page = if (hasMore) records.dropLast(1) else records
        val next = if (hasMore) page.last().let { DatabaseHelper.RecordListCursor(it.date, it.sortOrder, it.id) } else null
        return DatabaseHelper.RecordListPage(page, next)
    }

    fun searchTotals(
        startDate: String?, endDate: String?, keyword: String?, categoryId: Long?
    ): DatabaseHelper.RecordSearchTotals {
        val (selection, args) = selection(startDate, endDate, keyword, categoryId)
        return readableDatabase().rawQuery(
            "SELECT COALESCE(SUM(CASE WHEN ${columns.type} = 0 THEN ${columns.amount} " +
                "WHEN ${columns.type} = 2 THEN ${columns.fee} ELSE 0 END), 0), " +
                "COALESCE(SUM(CASE WHEN ${columns.type} = 1 THEN ${columns.amount} ELSE 0 END), 0) " +
                "FROM ${columns.table} WHERE $selection",
            args.toTypedArray()
        ).use { cursor ->
            if (cursor.moveToFirst()) DatabaseHelper.RecordSearchTotals(cursor.getLong(0), cursor.getLong(1))
            else DatabaseHelper.RecordSearchTotals(0L, 0L)
        }
    }

    private fun selection(
        startDate: String?, endDate: String?, keyword: String?, categoryId: Long?
    ): Pair<String, MutableList<String>> {
        val clauses = mutableListOf("${columns.ledgerId} = ?")
        val args = mutableListOf(currentLedgerId().toString())
        if (startDate != null) { clauses += "${columns.date} >= ?"; args += startDate }
        if (endDate != null) { clauses += "${columns.date} <= ?"; args += endDate }
        if (categoryId != null) {
            clauses += "${columns.categoryId} = ?"
            args += categoryId.toString()
        }
        if (!keyword.isNullOrBlank()) {
            clauses += "(instr(lower(COALESCE(${columns.categoryPathSnapshot}, ${columns.category}, '')), lower(?)) > 0 " +
                "OR instr(lower(COALESCE(${columns.description}, '')), lower(?)) > 0 " +
                "OR instr(printf('%d.%02d', ${columns.amount} / 100, ABS(${columns.amount} % 100)), ?) > 0 " +
                "OR instr(lower(COALESCE(${columns.assetSource}, '')), lower(?)) > 0 " +
                "OR instr(${columns.date}, ?) > 0)"
            repeat(5) { args += keyword }
        }
        return clauses.joinToString(" AND ") to args
    }

    fun todayPage(todayDate: String, after: DatabaseHelper.RecordPageCursor?): DatabaseHelper.RecordPage {
        val query: String
        val args: Array<String>
        if (after == null) {
            query = "SELECT * FROM ${columns.table} WHERE ${columns.ledgerId} = ? AND ${columns.date} = ? " +
                "ORDER BY ${columns.sortOrder} ASC, ${columns.id} ASC LIMIT $pageLimit"
            args = arrayOf(currentLedgerId().toString(), todayDate)
        } else {
            query = "SELECT * FROM ${columns.table} WHERE ${columns.ledgerId} = ? AND ${columns.date} = ? " +
                "AND (${columns.sortOrder} > ? OR (${columns.sortOrder} = ? AND ${columns.id} > ?)) " +
                "ORDER BY ${columns.sortOrder} ASC, ${columns.id} ASC LIMIT $pageLimit"
            args = arrayOf(
                currentLedgerId().toString(), todayDate,
                after.sortOrder.toString(), after.sortOrder.toString(), after.recordId.toString()
            )
        }
        val records = query(query, args)
        val next = records.lastOrNull()?.takeIf { records.size == pageLimit }
            ?.let { DatabaseHelper.RecordPageCursor(it.sortOrder, it.id) }
        return DatabaseHelper.RecordPage(records, next)
    }

    fun byAssetSource(assetSource: String): List<Record> = query(
        "SELECT * FROM ${columns.table} WHERE ${columns.ledgerId} = ? AND ${columns.assetSource} = ? " +
            "ORDER BY ${columns.date} DESC, ${columns.sortOrder} ASC",
        arrayOf(currentLedgerId().toString(), assetSource)
    )

    fun byAssetId(assetId: Long): List<Record> = query(
        "SELECT * FROM ${columns.table} WHERE ${columns.ledgerId} = ? " +
            "AND (${columns.sourceAssetId} = ? OR ${columns.destinationAssetId} = ?) " +
            "ORDER BY ${columns.date} DESC, ${columns.sortOrder} ASC",
        arrayOf(currentLedgerId().toString(), assetId.toString(), assetId.toString())
    )

    fun allByAssetId(assetId: Long): List<Record> = query(
        "SELECT * FROM ${columns.table} WHERE ${columns.sourceAssetId} = ? OR ${columns.destinationAssetId} = ? " +
            "ORDER BY ${columns.date} DESC, ${columns.sortOrder} ASC, ${columns.id} ASC",
        arrayOf(assetId.toString(), assetId.toString())
    )

    private fun query(sql: String, args: Array<String>): List<Record> =
        readableDatabase().rawQuery(sql, args).use { cursor ->
            buildList { while (cursor.moveToNext()) add(fromCursor(cursor)) }
        }
}
