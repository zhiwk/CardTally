package com.example.cardtally.database

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import com.example.cardtally.model.Record
import com.example.cardtally.model.RecurringRecord
import com.example.cardtally.util.Money
import com.example.cardtally.util.RecurringScheduleCalculator

internal sealed interface RecurringSaveResult {
    data class Saved(val id: Long) : RecurringSaveResult
    data object DateChanged : RecurringSaveResult
    data class ChooseStart(
        val today: String,
        val firstIfSkipped: String?,
        val original: RecurringRecord
    ) : RecurringSaveResult
}

internal data class RecurringStartChoice(val prompt: RecurringSaveResult.ChooseStart, val includeToday: Boolean)

internal data class RecurringRunResult(
    val generated: Int,
    val failedTemplateIds: Set<Long>
) {
    val hasFailures: Boolean get() = failedTemplateIds.isNotEmpty()
}

internal data class RecurringSchedulePlan(
    val earliestHealthyDueDate: String?,
    val hasPendingFailures: Boolean
)

/** SQLite persistence and occurrence transactions for recurring templates. */
internal class RecurringRecordRepository(
    private val readableDatabase: () -> SQLiteDatabase,
    private val writableDatabase: () -> SQLiteDatabase,
    private val currentLedgerId: () -> Long,
    private val validateCategory: (SQLiteDatabase, RecurringRecord) -> Unit,
    private val isAssetAvailable: (SQLiteDatabase, Long, Long, Int) -> Boolean,
    private val columns: Columns
) {
    data class Columns(
        val table: String,
        val ledgersTable: String,
        val ledgerPrimaryKey: String,
        val ledgerArchivedAt: String,
        val id: String,
        val ledgerId: String,
        val type: String,
        val name: String,
        val amount: String,
        val categoryId: String,
        val categoryName: String,
        val categoryPath: String,
        val assetId: String,
        val assetSource: String,
        val destinationAssetId: String,
        val destinationAssetSource: String,
        val note: String,
        val frequency: String,
        val weeklyDay: String,
        val monthlyDay: String,
        val yearlyMonth: String,
        val yearlyDay: String,
        val intervalDays: String,
        val startDate: String,
        val endDate: String,
        val enabled: String,
        val nextDueDate: String
    )

    fun getForCurrentLedger(): List<RecurringRecord> = getAll(
        "${columns.ledgerId} = ?",
        arrayOf(currentLedgerId().toString())
    )

    fun getAll(): List<RecurringRecord> = getAll(null, null)

    private fun getAll(selection: String?, args: Array<String>?): List<RecurringRecord> {
        val result = mutableListOf<RecurringRecord>()
        val where = selection?.let { " WHERE $it" }.orEmpty()
        readableDatabase().rawQuery(
            "SELECT * FROM ${columns.table}$where ORDER BY ${columns.enabled} DESC, " +
                "${columns.nextDueDate}, ${columns.id}",
            args
        ).use { cursor -> while (cursor.moveToNext()) result += fromCursor(cursor) }
        return result
    }

    fun getForCurrentLedger(id: Long): RecurringRecord? = findTemplate(
        readableDatabase(),
        "${columns.id} = ? AND ${columns.ledgerId} = ?",
        arrayOf(id.toString(), currentLedgerId().toString())
    )

    fun getById(id: Long): RecurringRecord? = findTemplate(
        readableDatabase(),
        "${columns.id} = ?",
        arrayOf(id.toString())
    )

    private fun findTemplate(db: SQLiteDatabase, selection: String, args: Array<String>): RecurringRecord? =
        db.rawQuery(
            "SELECT * FROM ${columns.table} WHERE $selection",
            args
        ).use { cursor -> if (cursor.moveToFirst()) fromCursor(cursor) else null }

    fun save(
        recurring: RecurringRecord,
        choice: RecurringStartChoice?,
        today: () -> String
    ): RecurringSaveResult {
        require(recurring.type in 0..2)
        require(recurring.name.isNotBlank())
        require(recurring.amountMinor > 0L)
        require(recurring.frequency in setOf(
            RecurringRecord.DAILY,
            RecurringRecord.WEEKLY,
            RecurringRecord.MONTHLY,
            RecurringRecord.YEARLY,
            RecurringRecord.INTERVAL
        ))
        require(recurring.startDate.isNotBlank())
        val db = writableDatabase()
        val ledgerId = recurring.ledgerId.takeIf { it > 0L } ?: currentLedgerId()
        db.beginTransaction()
        try {
            require(ledgerExists(db, ledgerId)) { "Ledger unavailable" }
            recurring.categoryId?.let { validateCategory(db, recurring) }
            recurring.assetId?.let { require(isAssetAvailable(db, ledgerId, it, recurring.type)) { "Asset unavailable" } }
            recurring.destinationAssetId?.let {
                require(recurring.type == 2 && it != recurring.assetId)
                require(isAssetAvailable(db, ledgerId, it, recurring.type)) { "Asset unavailable" }
            }
            if (recurring.type == 2) require(recurring.assetId != null && recurring.destinationAssetId != null)
            val values = toContentValues(recurring, ledgerId)
            val id = if (recurring.id == 0L) {
                if (recurring.nextDueDate.isBlank()) {
                    values.put(columns.nextDueDate, RecurringScheduleCalculator.initialDueDate(recurring.startDate, recurring))
                }
                db.insertOrThrow(columns.table, null, values).also { RecurringProgress().write(db, it) }
            } else {
                val args = arrayOf(recurring.id.toString())
                val existing = checkNotNull(findTemplate(db, "${columns.id} = ?", args))
                if (choice != null) {
                    // A worker may advance or finish the original task while the dialog is open.
                    check(choice.prompt.original.copy(nextDueDate = existing.nextDueDate, enabled = existing.enabled) == existing)
                }
                val progress = RecurringProgress.read(db, existing.id)
                val date = today()
                val oldEnd = existing.endDate
                val newEnd = recurring.endDate
                // An extension can reopen elapsed dates even if the new end is still in the past.
                val reopensLegacyDates = progress == null && oldEnd != null && oldEnd < date &&
                    (newEnd == null || newEnd > oldEnd)
                if (sameSchedule(existing, recurring) && !reopensLegacyDates) {
                    values.put(columns.nextDueDate, existing.nextDueDate)
                } else {
                    val confirmed = choice?.takeIf { it.prompt.today == date }
                    val calendar = RecurringScheduleCalculator
                    var lowerBound = maxOf(
                        progress?.lastCompleted?.let(calendar::dayAfter) ?: recurring.startDate,
                        progress?.effectiveFrom ?: if (progress == null) date else recurring.startDate
                    )
                    if (confirmed != null) {
                        val effectiveFrom = if (confirmed.includeToday) date else calendar.dayAfter(date)
                        lowerBound = maxOf(lowerBound, effectiveFrom)
                        if (progress?.lastCompleted?.let { it < date } != false) {
                            RecurringProgress(progress?.lastCompleted, lowerBound).write(db, existing.id)
                        }
                    }
                    var next = calendar.firstOnOrAfter(recurring, lowerBound)
                    if (progress == null && confirmed == null && next == date && (newEnd == null || date <= newEnd)) {
                        val later = calendar.nextDate(date, recurring)
                        if (recurring.enabled) {
                            // No writes and no lock held while waiting for a human decision.
                            return RecurringSaveResult.ChooseStart(date, later.takeIf { newEnd == null || it <= newEnd }, existing)
                        }
                        // A paused legacy template must not silently catch up today's ambiguous bill on re-enable.
                        next = later
                    }
                    values.put(columns.nextDueDate, next)
                    if (newEnd != null && next > newEnd) values.put(columns.enabled, 0)
                }
                // A fresh prompt may already have returned above. Otherwise a stale decision
                // must not silently save a different first date or disable the task.
                if (choice != null && choice.prompt.today != date) return RecurringSaveResult.DateChanged
                check(db.update(columns.table, values, "${columns.id} = ?", args) == 1)
                recurring.id
            }
            db.setTransactionSuccessful()
            return RecurringSaveResult.Saved(id)
        } finally {
            db.endTransaction()
        }
    }

    private fun sameSchedule(old: RecurringRecord, new: RecurringRecord): Boolean =
        old.startDate == new.startDate && old.frequency == new.frequency && when (new.frequency) {
            RecurringRecord.WEEKLY -> old.weeklyDay == new.weeklyDay
            RecurringRecord.MONTHLY -> old.monthlyDay == new.monthlyDay
            RecurringRecord.YEARLY -> old.yearlyMonth == new.yearlyMonth && old.yearlyDay == new.yearlyDay
            RecurringRecord.INTERVAL -> old.intervalDays == new.intervalDays
            else -> true
        }

    fun setEnabled(id: Long, enabled: Boolean): Boolean = writableDatabase().update(
        columns.table,
        ContentValues().apply { put(columns.enabled, if (enabled) 1 else 0) },
        "${columns.id} = ? AND ${columns.ledgerId} IN (" +
            "SELECT ${columns.ledgerPrimaryKey} FROM ${columns.ledgersTable} " +
            "WHERE ${columns.ledgerArchivedAt} IS NULL)",
        arrayOf(id.toString())
    ) == 1

    fun delete(id: Long): Boolean {
        val db = writableDatabase()
        return db.delete(
            columns.table,
            "${columns.id} = ? AND ${columns.ledgerId} IN (" +
                "SELECT ${columns.ledgerPrimaryKey} FROM ${columns.ledgersTable} " +
                "WHERE ${columns.ledgerArchivedAt} IS NULL)",
            arrayOf(id.toString())
        ) == 1
    }

    fun getEarliestDueDate(excludingIds: Set<Long> = emptySet()): String? {
        val exclude = if (excludingIds.isEmpty()) "" else
            " AND template.${columns.id} NOT IN (${excludingIds.joinToString(",") { "?" }})"
        return readableDatabase().rawQuery(
            "SELECT MIN(template.${columns.nextDueDate}) FROM ${columns.table} template " +
                "$ledgerJoin WHERE template.${columns.enabled} = 1$exclude",
            excludingIds.map { it.toString() }.toTypedArray()
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }

    fun getSchedulePlan(failedTemplateIds: Set<Long>, today: String): RecurringSchedulePlan {
        val pendingFailureIds = pendingFailureIds(failedTemplateIds, today)
        return RecurringSchedulePlan(
            earliestHealthyDueDate = getEarliestDueDate(excludingIds = pendingFailureIds),
            hasPendingFailures = pendingFailureIds.isNotEmpty()
        )
    }

    private fun pendingFailureIds(failedTemplateIds: Set<Long>, today: String): Set<Long> {
        if (failedTemplateIds.isEmpty()) return emptySet()
        val placeholders = failedTemplateIds.joinToString(",") { "?" }
        val args = arrayOf(today) + failedTemplateIds.map { it.toString() }
        return readableDatabase().rawQuery(
            "SELECT template.${columns.id} FROM ${columns.table} template $ledgerJoin " +
                "WHERE template.${columns.enabled} = 1 AND " +
                "(template.${columns.nextDueDate} <= ? OR template.${columns.endDate} < template.${columns.nextDueDate}) " +
                "AND template.${columns.id} IN ($placeholders)",
            args
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }
    }

    fun processDueRecords(
        today: String,
        ledgerId: Long?,
        writerForLedger: (Long) -> (Record) -> Boolean
    ): RecurringRunResult {
        val filters = buildList {
            add("template.${columns.enabled} = 1")
            add("(template.${columns.nextDueDate} <= ? OR template.${columns.endDate} < template.${columns.nextDueDate})")
            if (ledgerId != null) add("template.${columns.ledgerId} = ?")
        }
        val targets = findTargets(filters.joinToString(" AND "), listOfNotNull(today, ledgerId?.toString()).toTypedArray())
        val db = writableDatabase()
        var generated = 0
        val failedTemplateIds = mutableSetOf<Long>()
        targets.groupBy { it.ledgerId }.forEach { (targetLedgerId, tasks) ->
            val insertRecord = writerForLedger(targetLedgerId)
            tasks.forEach { target ->
                var outcome: Occurrence
                do {
                    outcome = try {
                        processOccurrence(db, target, today, insertRecord)
                    } catch (error: Exception) {
                        AppDiagnostics.event(DiagnosticEvent.RECURRING_RUN, DiagnosticOutcome.FAILED, error = error)
                        Occurrence.FAILED
                    }
                    if (outcome == Occurrence.GENERATED) generated++
                    if (outcome == Occurrence.FAILED) failedTemplateIds += target.id
                } while (outcome == Occurrence.GENERATED)
            }
        }
        return RecurringRunResult(generated, failedTemplateIds)
    }

    private enum class Occurrence { GENERATED, FINISHED, FAILED }

    private fun processOccurrence(
        db: SQLiteDatabase,
        target: Target,
        today: String,
        insertRecord: (Record) -> Boolean
    ): Occurrence {
        // Read the cursor only after SQLite has acquired the writer lock, including
        // when another process is running this or the template is edited meanwhile.
        db.beginTransaction()
        try {
            val template = findLiveTemplate(db, target)?.takeIf { it.enabled } ?: return Occurrence.FINISHED
            val due = normalizedDueDate(template)
            val endDate = template.endDate
            val generate = due <= today && (endDate == null || due <= endDate)
            val nextDueDate = if (generate) RecurringScheduleCalculator.nextDate(due, template) else due
            if (generate) {
                require(nextDueDate > due) { "Recurring date did not advance" }
                // Account scope can change after a template was saved (archive or
                // either side of the ledger/account availability relation changed).
                // Keep the due date untouched so this task can be repaired by its owner.
                val sourceAvailable = template.assetId?.let {
                    isAssetAvailable(db, template.ledgerId, it, template.type)
                } ?: (template.type != 2)
                val destinationAvailable = template.destinationAssetId?.let {
                    template.type == 2 && isAssetAvailable(db, template.ledgerId, it, template.type)
                } ?: (template.type != 2)
                if (!sourceAvailable || !destinationAvailable) return Occurrence.FAILED
                // The record writer uses a nested transaction on this thread and database.
                // Neither its insert nor its balance updates commit until this transaction does.
                if (!insertRecord(template.toRecord(due))) return Occurrence.FAILED
                RecurringProgress(lastCompleted = due).write(db, template.id)
            }
            val expired = endDate != null && nextDueDate > endDate
            if (nextDueDate != template.nextDueDate || expired) {
                if (!updateProgress(db, template, nextDueDate, enabled = !expired)) return Occurrence.FAILED
            }
            db.setTransactionSuccessful()
            return if (generate) Occurrence.GENERATED else Occurrence.FINISHED
        } finally {
            db.endTransaction()
        }
    }

    fun repairInvalidNextDueDates(): Int {
        val targets = findTargets()
        val db = writableDatabase()
        return targets.count { target ->
            db.beginTransaction()
            try {
                val template = findLiveTemplate(db, target)
                val normalized = template?.let { runCatching { normalizedDueDate(it) }.getOrNull() }
                val repaired = template != null && normalized != null && normalized != template.nextDueDate &&
                    updateProgress(db, template, normalized, enabled = template.enabled)
                db.setTransactionSuccessful()
                repaired
            } finally {
                db.endTransaction()
            }
        }
    }

    private data class Target(val id: Long, val ledgerId: Long)

    private val ledgerJoin =
        "INNER JOIN ${columns.ledgersTable} ledger ON ledger.${columns.ledgerPrimaryKey} = template.${columns.ledgerId} " +
            "AND ledger.${columns.ledgerArchivedAt} IS NULL"

    private fun findTargets(selection: String? = null, args: Array<String>? = null): List<Target> =
        readableDatabase().rawQuery(
            "SELECT template.${columns.id}, template.${columns.ledgerId} FROM ${columns.table} template $ledgerJoin " +
                (selection?.let { "WHERE $it " } ?: "") +
                "ORDER BY template.${columns.nextDueDate}, template.${columns.id}",
            args
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(Target(cursor.getLong(0), cursor.getLong(1))) }
        }

    private fun ledgerExists(db: SQLiteDatabase, id: Long): Boolean = db.rawQuery(
        "SELECT 1 FROM ${columns.ledgersTable} WHERE ${columns.ledgerPrimaryKey} = ? " +
            "AND ${columns.ledgerArchivedAt} IS NULL",
        arrayOf(id.toString())
    ).use { it.moveToFirst() }

    private fun findLiveTemplate(db: SQLiteDatabase, target: Target): RecurringRecord? {
        if (!ledgerExists(db, target.ledgerId)) return null
        return findTemplate(
            db,
            "${columns.id} = ? AND ${columns.ledgerId} = ?",
            arrayOf(target.id.toString(), target.ledgerId.toString())
        )
    }

    private fun normalizedDueDate(template: RecurringRecord): String =
        RecurringScheduleCalculator.normalizeDueDate(maxOf(template.startDate, template.nextDueDate), template)

    private fun updateProgress(
        db: SQLiteDatabase,
        template: RecurringRecord,
        dueDate: String,
        enabled: Boolean
    ): Boolean =
        db.update(
            columns.table,
            ContentValues().apply {
                put(columns.nextDueDate, dueDate)
                put(columns.enabled, if (enabled) 1 else 0)
            },
            "${columns.id} = ? AND ${columns.ledgerId} = ? AND ${columns.nextDueDate} = ? AND ${columns.enabled} = ?",
            arrayOf(
                template.id.toString(), template.ledgerId.toString(), template.nextDueDate,
                if (template.enabled) "1" else "0"
            )
        ) == 1

    private fun RecurringRecord.toRecord(dueDate: String) = Record(
        date = dueDate,
        amount = Money.toMajorDouble(amountMinor),
        category = categoryName,
        categoryId = categoryId,
        categoryNameSnapshot = categoryName,
        categoryPathSnapshot = categoryPath,
        type = type,
        description = note,
        assetId = assetId,
        assetSource = assetSource,
        destinationAssetId = destinationAssetId,
        destinationAssetSource = destinationAssetSource,
        ledgerId = ledgerId
    )

    private fun toContentValues(item: RecurringRecord, ledgerId: Long) = ContentValues().apply {
        put(columns.ledgerId, ledgerId)
        put(columns.type, item.type)
        put(columns.name, item.name.trim())
        put(columns.amount, item.amountMinor)
        putNullable(columns.categoryId, item.categoryId)
        put(columns.categoryName, item.categoryName)
        put(columns.categoryPath, item.categoryPath)
        putNullable(columns.assetId, item.assetId)
        put(columns.assetSource, item.assetSource)
        putNullable(columns.destinationAssetId, item.destinationAssetId)
        put(columns.destinationAssetSource, item.destinationAssetSource)
        put(columns.note, item.note)
        put(columns.frequency, item.frequency)
        putNullable(columns.weeklyDay, item.weeklyDay?.toLong())
        putNullable(columns.monthlyDay, item.monthlyDay?.toLong())
        putNullable(columns.yearlyMonth, item.yearlyMonth?.toLong())
        putNullable(columns.yearlyDay, item.yearlyDay?.toLong())
        putNullable(columns.intervalDays, item.intervalDays?.toLong())
        put(columns.startDate, item.startDate)
        put(columns.endDate, item.endDate)
        put(columns.enabled, if (item.enabled) 1 else 0)
        put(columns.nextDueDate, item.nextDueDate)
    }

    private fun fromCursor(cursor: Cursor) = RecurringRecord(
        id = cursor.getLong(cursor.column(columns.id)),
        ledgerId = cursor.getLong(cursor.column(columns.ledgerId)),
        type = cursor.getInt(cursor.column(columns.type)),
        name = cursor.getString(cursor.column(columns.name)),
        amountMinor = cursor.getLong(cursor.column(columns.amount)),
        categoryId = cursor.nullableLong(columns.categoryId),
        categoryName = cursor.getString(cursor.column(columns.categoryName)),
        categoryPath = cursor.nullableString(columns.categoryPath),
        assetId = cursor.nullableLong(columns.assetId),
        assetSource = cursor.nullableString(columns.assetSource),
        destinationAssetId = cursor.nullableLong(columns.destinationAssetId),
        destinationAssetSource = cursor.nullableString(columns.destinationAssetSource),
        note = cursor.nullableString(columns.note),
        frequency = cursor.getString(cursor.column(columns.frequency)),
        weeklyDay = cursor.nullableInt(columns.weeklyDay),
        monthlyDay = cursor.nullableInt(columns.monthlyDay),
        yearlyMonth = cursor.nullableInt(columns.yearlyMonth),
        yearlyDay = cursor.nullableInt(columns.yearlyDay),
        intervalDays = cursor.nullableInt(columns.intervalDays),
        startDate = cursor.getString(cursor.column(columns.startDate)),
        endDate = cursor.nullableString(columns.endDate),
        enabled = cursor.getInt(cursor.column(columns.enabled)) == 1,
        nextDueDate = cursor.getString(cursor.column(columns.nextDueDate))
    )

    private fun ContentValues.putNullable(column: String, value: Long?) {
        if (value == null) putNull(column) else put(column, value)
    }

    private fun Cursor.column(name: String) = getColumnIndexOrThrow(name)
    private fun Cursor.nullableString(name: String): String? = getString(column(name))
    private fun Cursor.nullableLong(name: String): Long? {
        val index = column(name)
        return if (isNull(index)) null else getLong(index)
    }
    private fun Cursor.nullableInt(name: String): Int? {
        val index = column(name)
        return if (isNull(index)) null else getInt(index)
    }
}
