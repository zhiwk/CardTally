package com.example.cardtally.database

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.CancellationSignal
import com.example.cardtally.BuildConfig
import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiChatSession
import com.example.cardtally.model.AiChatSessionPreview
import com.example.cardtally.model.Asset
import com.example.cardtally.model.AssetHistoryEntry
import com.example.cardtally.model.Category
import com.example.cardtally.model.Record
import com.example.cardtally.model.RecurringRecord
import com.example.cardtally.util.AiChatThumbnailCoordinator
import com.example.cardtally.util.AiChatThumbnailStore
import com.example.cardtally.util.CategoryHierarchySettingsHelper
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.Money
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DatabaseHelper(
    private val appContext: Context,
    // Page-local scope for cross-ledger record details/editing; never changes LedgerSession.
    private val ledgerIdOverride: Long? = null
) : SQLiteOpenHelper(appContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private val recurringRepository by lazy {
        RecurringRecordRepository(
            readableDatabase = { readableDatabase },
            writableDatabase = { writableDatabase },
            currentLedgerId = ::currentLedgerId,
            validateCategory = { db, recurring ->
                val categoryId = requireNotNull(recurring.categoryId)
                val category = getCategoryByIdInternal(db, categoryId) ?: error("Category missing")
                require(recurring.type != 2 && category.type == recurring.type && !categoryHasChildren(db, categoryId))
            },
            isAssetAvailable = { db, ledgerId, assetId, type ->
                val scope = if (type == 2) "1=1" else assetAvailabilityRepository.sqlPredicate(ledgerId)
                db.rawQuery(
                    "SELECT 1 FROM $TABLE_ASSETS WHERE $scope " +
                        "AND $COLUMN_ASSET_ID = ? AND $COLUMN_ASSET_IS_ARCHIVED = 0",
                    arrayOf(assetId.toString())
                ).use { it.moveToFirst() }
            },
            columns = RECURRING_RECORD_COLUMNS
        )
    }
    private val categoryHierarchyValidator by lazy {
        CategoryHierarchyValidator(
            findCategory = ::getCategoryByIdInternal,
            configuredMaxDepth = { CategoryHierarchySettingsHelper.getCategoryMaxDepth(appContext) },
            throwError = { throw CategoryOperationException(it) }
        )
    }
    private val categoryReadRepository by lazy {
        CategoryReadRepository(
            readableDatabase = { readableDatabase },
            columns = CATEGORY_READ_COLUMNS
        )
    }
    private val categoryWriteRepository by lazy {
        CategoryWriteRepository(
            writableDatabase = { writableDatabase },
            validateParent = ::validateParentAssignment,
            findExistingId = { db, category ->
                findCategoryId(db, category.name, category.type, category.parentId)
            },
            hasChildren = ::categoryHasChildren,
            isReferencedByRecord = ::categoryIsReferencedByRecordId,
            findCategory = ::getCategoryByIdInternal,
            canUseAsRecordParent = { db, id ->
                !categoryIsReferencedByRecordId(db, id) && !db.rawQuery(
                    "SELECT 1 FROM $TABLE_RECURRING_RECORDS WHERE $COLUMN_RECURRING_CATEGORY_ID = ? LIMIT 1",
                    arrayOf(id.toString())
                ).use { it.moveToFirst() }
            },
            throwError = { throw CategoryOperationException(it) },
            columns = CATEGORY_WRITE_COLUMNS
        )
    }
    private val aiChatRepository by lazy {
        AiChatRepository(
            readableDatabase = { readableDatabase },
            writableDatabase = { writableDatabase },
            columns = AI_CHAT_COLUMNS
        )
    }
    private val recordStatisticsRepository by lazy {
        RecordStatisticsRepository(
            readableDatabase = { readableDatabase },
            currentLedgerId = ::currentLedgerId,
            columns = RECORD_STATISTICS_COLUMNS
        )
    }
    private val recordReadRepository by lazy {
        RecordReadRepository(
            readableDatabase = { readableDatabase },
            currentLedgerId = ::currentLedgerId,
            fromCursor = ::createRecordFromCursor,
            columns = RECORD_READ_COLUMNS,
            pageLimit = MAX_RECORD_QUERY_LIMIT
        )
    }
    private val recordWriteRepository by lazy { recordWriter(::currentLedgerId) }

    private fun recordWriter(ledgerId: () -> Long): RecordWriteRepository {
        val balanceRepository = RecordAssetBalanceRepository(
            assetScope = { assetScope(ledgerId()) },
            columns = RECORD_ASSET_BALANCE_COLUMNS
        )
        val validator = RecordWriteValidator(
            findCategory = ::getCategoryByIdInternal,
            categoryHasChildren = ::categoryHasChildren,
            isAvailableAsset = { db, assetId ->
                db.rawQuery(
                    "SELECT 1 FROM $TABLE_ASSETS WHERE ${assetAvailabilityRepository.sqlPredicate(ledgerId())} " +
                        "AND $COLUMN_ASSET_ID = ? AND $COLUMN_ASSET_IS_ARCHIVED = 0 LIMIT 1",
                    arrayOf(assetId.toString())
                ).use { it.moveToFirst() }
            },
            isActiveAsset = { db, assetId ->
                db.rawQuery(
                    "SELECT 1 FROM $TABLE_ASSETS WHERE $COLUMN_ASSET_ID = ? " +
                        "AND $COLUMN_ASSET_IS_ARCHIVED = 0 LIMIT 1",
                    arrayOf(assetId.toString())
                ).use { it.moveToFirst() }
            }
        )
        return RecordWriteRepository(
            writableDatabase = { writableDatabase },
            currentLedgerId = ledgerId,
            validateRecord = { db, record, preservedAssetIds ->
                require(ledgerReadRepository.containsLedger(ledgerId())) { "Ledger unavailable" }
                validator.validate(db, record, preservedAssetIds)
            },
            findRecord = ::getRecordByIdInternal,
            findRecordForDeletion = recordReadRepository::getByIdForDeletion,
            recordFromCursor = ::createRecordFromCursor,
            recordValues = { record -> RecordSqlMapper.toContentValues(record, ledgerId(), RECORD_SQL_COLUMNS) },
            undoValues = ::createRecordDeletionUndoValues,
            applyAssetEffect = balanceRepository::applyRecordEffect,
            adjustAssetBalance = balanceRepository::adjustBalance,
            assetAvailability = balanceRepository::availability,
            deleteRecordPhotos = ::deleteRecordPhotoUrisIfUnreferenced,
            columns = RECORD_WRITE_COLUMNS
        )
    }
    private val assetReadRepository by lazy {
        AssetReadRepository(
            readableDatabase = { readableDatabase },
            activeAssetScope = ::assetScope,
            availableAssetsScope = { ledgerId -> assetAvailabilityRepository.sqlPredicate(ledgerId) },
            columns = ASSET_READ_COLUMNS
        )
    }
    private val assetAvailabilityRepository by lazy {
        AssetAvailabilityRepository(
            readableDatabase = { readableDatabase },
            writableDatabase = { writableDatabase }
        )
    }
    private val assetHistoryRepository by lazy {
        AssetHistoryRepository({ readableDatabase }, ::currentLedgerId, ::createRecordFromCursor)
    }
    private val assetWriteRepository by lazy {
        AssetWriteRepository(
            writableDatabase = { writableDatabase },
            globalAssetLedgerId = ::getDefaultLedgerId,
            activeAssetScope = ::assetScope,
            isAssetNameReferenced = ::assetNameIsReferenced,
            isArchivedAssetReferenced = ::archivedAssetIsReferenced,
            clearAvailabilityLinks = ::clearAssetAvailabilityLinks,
            throwError = { throw AssetOperationException(it) },
            columns = ASSET_WRITE_COLUMNS
        )
    }
    private val ledgerReadRepository by lazy {
        LedgerReadRepository(
            readableDatabase = { readableDatabase },
            columns = LEDGER_READ_COLUMNS
        )
    }
    private val ledgerWriteRepository by lazy {
        LedgerWriteRepository(
            writableDatabase = { writableDatabase },
            currentLedgerId = ::currentLedgerId,
            getLedgers = ::getLedgers,
            getDefaultLedgerId = ::getDefaultLedgerId,
            getSharedSourceLedgerId = ::getSharedSourceLedgerId,
            isAssetAvailable = { db, ledgerId, assetId ->
                db.rawQuery(
                    "SELECT 1 FROM $TABLE_ASSETS WHERE ${assetAvailabilityRepository.sqlPredicate(ledgerId)} " +
                        "AND $COLUMN_ASSET_ID = ? AND $COLUMN_ASSET_IS_ARCHIVED = 0",
                    arrayOf(assetId.toString())
                ).use { it.moveToFirst() }
            },
            columns = LEDGER_WRITE_COLUMNS
        )
    }
    private val schemaUpgradeManager by lazy {
        DatabaseSchemaUpgradeManager(
            isVerificationBuild = BuildConfig.APPLICATION_ID.endsWith(".verification"),
            resetVerificationDatabase = ::resetAllDataForVerification,
            ensureColumn = ::ensureColumn,
            initializeAssetSortOrders = ::initializeAssetSortOrders,
            createRecurringTableAndIndex = { db ->
                db.execSQL(CREATE_TABLE_RECURRING_RECORDS)
                db.execSQL(CREATE_INDEX_RECURRING_DUE)
            },
            normalizeLegacyAssetCategory = { db ->
                db.execSQL(
                    "UPDATE $TABLE_ASSETS SET $COLUMN_ASSET_CATEGORY_LABEL = ?, " +
                        "$COLUMN_ASSET_CATEGORY_ICON_NAME = ? WHERE $COLUMN_ASSET_CATEGORY_LABEL = ?",
                    arrayOf("其他信用", "tabler_credit_card", "借呗 / 其他信用")
                )
            },
            normalizeLegacyCardBank = { db ->
                db.execSQL(
                    "UPDATE $TABLE_ASSETS SET $COLUMN_ASSET_CATEGORY_ICON_NAME = ? " +
                        "WHERE $COLUMN_ASSET_CATEGORY_LABEL IN (?, ?, ?) " +
                        "OR ($COLUMN_ASSET_TYPE = 1 AND TRIM($COLUMN_ASSET_CATEGORY_LABEL) = '')",
                    arrayOf(com.example.cardtally.util.BankIconCatalog.OTHER_ICON_NAME, "储蓄卡", "银行卡", "信用卡")
                )
            },
            recurringScheduleColumns = listOf(
                DatabaseSchemaUpgradeManager.ColumnMigration(
                    TABLE_RECURRING_RECORDS,
                    COLUMN_RECURRING_WEEKLY_DAY,
                    "ALTER TABLE $TABLE_RECURRING_RECORDS ADD COLUMN $COLUMN_RECURRING_WEEKLY_DAY INTEGER"
                ),
                DatabaseSchemaUpgradeManager.ColumnMigration(
                    TABLE_RECURRING_RECORDS,
                    COLUMN_RECURRING_MONTHLY_DAY,
                    "ALTER TABLE $TABLE_RECURRING_RECORDS ADD COLUMN $COLUMN_RECURRING_MONTHLY_DAY INTEGER"
                ),
                DatabaseSchemaUpgradeManager.ColumnMigration(
                    TABLE_RECURRING_RECORDS,
                    COLUMN_RECURRING_YEARLY_MONTH,
                    "ALTER TABLE $TABLE_RECURRING_RECORDS ADD COLUMN $COLUMN_RECURRING_YEARLY_MONTH INTEGER"
                ),
                DatabaseSchemaUpgradeManager.ColumnMigration(
                    TABLE_RECURRING_RECORDS,
                    COLUMN_RECURRING_YEARLY_DAY,
                    "ALTER TABLE $TABLE_RECURRING_RECORDS ADD COLUMN $COLUMN_RECURRING_YEARLY_DAY INTEGER"
                ),
                DatabaseSchemaUpgradeManager.ColumnMigration(
                    TABLE_RECURRING_RECORDS,
                    COLUMN_RECURRING_INTERVAL_DAYS,
                    "ALTER TABLE $TABLE_RECURRING_RECORDS ADD COLUMN $COLUMN_RECURRING_INTERVAL_DAYS INTEGER"
                )
            ),
            recurringArchiveEnabledColumn = DatabaseSchemaUpgradeManager.ColumnMigration(
                TABLE_RECURRING_RECORDS,
                COLUMN_RECURRING_ARCHIVE_ENABLED,
                "ALTER TABLE $TABLE_RECURRING_RECORDS ADD COLUMN $COLUMN_RECURRING_ARCHIVE_ENABLED INTEGER"
            ),
            ledgerArchivedAtColumn = DatabaseSchemaUpgradeManager.ColumnMigration(
                TABLE_LEDGERS,
                COLUMN_LEDGER_ARCHIVED_AT,
                "ALTER TABLE $TABLE_LEDGERS ADD COLUMN $COLUMN_LEDGER_ARCHIVED_AT INTEGER"
            ),
            recurringTableRebuild = DatabaseSchemaUpgradeManager.TableRebuildMigration(
                table = TABLE_RECURRING_RECORDS,
                createTableSql = CREATE_TABLE_RECURRING_RECORDS,
                copiedColumns = listOf(
                    COLUMN_RECURRING_ID,
                    COLUMN_LEDGER_ID,
                    COLUMN_RECURRING_TYPE,
                    COLUMN_RECURRING_NAME,
                    COLUMN_RECURRING_AMOUNT,
                    COLUMN_RECURRING_CATEGORY_ID,
                    COLUMN_RECURRING_CATEGORY_NAME,
                    COLUMN_RECURRING_CATEGORY_PATH,
                    COLUMN_RECURRING_ASSET_ID,
                    COLUMN_RECURRING_ASSET_SOURCE,
                    COLUMN_RECURRING_NOTE,
                    COLUMN_RECURRING_FREQUENCY,
                    COLUMN_RECURRING_START_DATE,
                    COLUMN_RECURRING_END_DATE,
                    COLUMN_RECURRING_ENABLED,
                    COLUMN_RECURRING_NEXT_DUE_DATE
                )
            ),
            createPerformanceIndices = ::createPerformanceIndices,
            config = DatabaseSchemaUpgradeManager.Config(
                assetTable = TABLE_ASSETS,
                assetSortOrderColumn = COLUMN_ASSET_SORT_ORDER,
                assetSortOrderSql = "ALTER TABLE $TABLE_ASSETS ADD COLUMN $COLUMN_ASSET_SORT_ORDER INTEGER NOT NULL DEFAULT 0",
                recurringDueIndexSql = CREATE_INDEX_RECURRING_DUE
            )
        )
    }
    private val schemaCreator by lazy {
        DatabaseSchemaCreator(
            createTablesBeforeDefaultLedger = listOf(
                CREATE_TABLE_LEDGERS,
                CREATE_TABLE_LEDGER_SHARED_ASSETS,
                CREATE_TABLE_LEDGER_SHARED_LEDGERS
            ),
            defaultLedgerTable = TABLE_LEDGERS,
            defaultLedgerNameColumn = COLUMN_LEDGER_NAME,
            defaultLedgerSubtitleColumn = COLUMN_LEDGER_SUBTITLE,
            defaultLedgerOrderColumn = COLUMN_LEDGER_SORT_ORDER,
            createTablesAfterDefaultLedger = listOf(
                CREATE_TABLE_RECORDS,
                CREATE_TABLE_CATEGORIES,
                CREATE_TABLE_ASSETS,
                AssetAvailabilityRepository.CREATE_TABLE_LEDGER_POLICY,
                AssetAvailabilityRepository.CREATE_TABLE_LEDGER_ALLOW,
                AssetAvailabilityRepository.CREATE_TABLE_ASSET_POLICY,
                AssetAvailabilityRepository.CREATE_TABLE_ASSET_ALLOW,
                AssetAvailabilityRepository.CREATE_TABLE_PAIR_OVERRIDE,
                AssetHistoryRepository.CREATE_TABLE_SQL,
                CREATE_TABLE_RECORD_DELETION_UNDO,
                CREATE_TABLE_AI_CHAT_SESSIONS,
                CREATE_TABLE_AI_CHAT_MESSAGES,
                CREATE_TABLE_RECURRING_RECORDS,
                RecurringProgress.CREATE_TABLE_SQL,
                CREATE_TABLE_BACKUP_IMPORT_MAP,
                CREATE_TABLE_BACKUP_ASSET_SNAPSHOT,
                CREATE_TABLE_BACKUP_PENDING_SETTINGS
            ),
            createIndices = listOf(
                CREATE_INDEX_RECORDS_LEDGER_DATE,
                CREATE_INDEX_RECORDS_LEDGER_TYPE_DATE,
                CREATE_INDEX_RECORDS_SOURCE_ASSET,
                CREATE_INDEX_RECORDS_DESTINATION_ASSET,
                CREATE_INDEX_CATEGORIES_TYPE_PARENT,
                CREATE_INDEX_ASSETS_LEDGER_ARCHIVED,
                CREATE_INDEX_ASSETS_LEDGER_ARCHIVED_ORDER,
                CREATE_INDEX_AI_CHAT_SESSIONS_UPDATED_AT,
                CREATE_INDEX_AI_CHAT_MESSAGES_SESSION_CREATED_AT,
                CREATE_INDEX_RECURRING_DUE,
                AssetHistoryRepository.CREATE_INDEX_SQL
            ),
            insertDefaultCategories = categoryDefaultsSeeder::seed
        )
    }
    private val categoryDefaultsSeeder by lazy {
        CategoryDefaultsSeeder(CATEGORY_DEFAULTS_COLUMNS)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    enum class CategoryOperationError {
        PARENT_NOT_FOUND,
        PARENT_TYPE_MISMATCH,
        SELF_PARENT,
        DESCENDANT_CYCLE,
        MAX_DEPTH_EXCEEDED,
        HAS_CHILDREN,
        IN_USE_BY_RECORDS
    }

    class CategoryOperationException(
        val error: CategoryOperationError
    ) : IllegalArgumentException(error.name)

    enum class AssetOperationError {
        NOT_ARCHIVED,
        IN_USE_BY_RECORDS
    }

    enum class AssetAvailabilityBlockReason {
        LEDGER_SCOPE,
        ASSET_SCOPE,
        EXPLICIT_PAIR
    }

    enum class AssetDeletionBlockReason {
        MISSING,
        NOT_ARCHIVED,
        REFERENCED_BY_BILLS,
        REFERENCED_BY_UNDO,
        REFERENCED_BY_RECURRING,
        USED_AS_DEFAULT
    }

    data class AssetReferenceSummary(
        val assetId: Long,
        val billReferenceCount: Int,
        val validUndoReferenceCount: Int,
        val recurringReferenceCount: Int,
        val defaultExpenseLedgerIds: Set<Long>,
        val defaultIncomeLedgerIds: Set<Long>,
        val availableLedgerIds: Set<Long>,
        val historicalLedgerIds: Set<Long>,
        val archived: Boolean,
        val deletionBlockReason: AssetDeletionBlockReason?
    ) {
        val relatedLedgerIds: Set<Long>
            get() = availableLedgerIds + historicalLedgerIds +
                defaultExpenseLedgerIds + defaultIncomeLedgerIds
        val relatedLedgerCount: Int get() = relatedLedgerIds.size
        val canDelete: Boolean get() = deletionBlockReason == null
    }

    data class AssetAvailabilityChangePreview internal constructor(
        val ledgerId: Long?,
        val assetId: Long?,
        val targetAll: Boolean,
        val addedNames: List<String>,
        val removedNames: List<String>,
        val explicitOverrideNames: List<String>,
        val explicitOverrideAllowedNames: List<String>,
        val explicitOverrideDeniedNames: List<String>,
        val hasChanges: Boolean,
        internal val selectedIds: Set<Long>,
        internal val expectedRevision: String,
        internal val targetIncludeFuture: Boolean = targetAll,
        internal val forceExplicitRange: Boolean = false
    )

    data class NewLedgerAvailabilityPreview internal constructor(
        val addedNames: List<String>,
        val removedNames: List<String>,
        val includeFuture: Boolean,
        val hasChanges: Boolean,
        internal val selectedIds: Set<Long>,
        internal val expectedRevision: String
    )

    data class LedgerDeletionLedgerImpact(
        val ledgerId: Long,
        val ledgerName: String,
        val recordCount: Int,
        val recurringCount: Int,
        val futureAssetsAutomaticallyIncluded: Boolean,
        val futureAssetSettingExplicit: Boolean
    )

    data class LedgerDeletionLedgerReference(
        val ledgerId: Long,
        val ledgerName: String?,
        val recordCount: Int,
        val archived: Boolean?
    )

    data class LedgerDeletionScopeReference(
        val ledgerId: Long,
        val ledgerName: String,
        val ruleCount: Int
    )

    data class LedgerDeletionAssetImpact(
        val assetId: Long,
        val assetName: String?,
        val assetExists: Boolean,
        val archived: Boolean,
        val removedScopeReferences: List<LedgerDeletionScopeReference>,
        val deletedRecordReferences: List<LedgerDeletionLedgerReference>,
        val retainedRecordReferences: List<LedgerDeletionLedgerReference>
    )

    data class LedgerDeletionLegacyAssetReference(
        val ledgerId: Long,
        val ledgerName: String,
        val snapshotName: String,
        val recordReferenceCount: Int
    )

    data class LedgerDeletionSharedPoolLink(
        val sourceLedgerId: Long,
        val sourceLedgerName: String?,
        val memberLedgerId: Long,
        val memberLedgerName: String?,
        val sourceWillBeDeleted: Boolean,
        val memberWillBeDeleted: Boolean
    )

    data class LedgerDeletionLegacyAssetLinkReference(
        val ledgerId: Long,
        val ledgerName: String?,
        val linkCount: Int,
        val archived: Boolean?
    )

    data class LedgerDeletionLegacyAssetLink(
        val selectedLedgerId: Long,
        val selectedLedgerName: String,
        val assetId: Long,
        val assetName: String?,
        val retainedLedgerLinks: List<LedgerDeletionLegacyAssetLinkReference>
    )

    data class LedgerDeletionPreview internal constructor(
        val selectedLedgers: List<LedgerDeletionLedgerImpact>,
        val survivingActiveLedgers: List<LedgerDeletionLedgerImpact>,
        val assets: List<LedgerDeletionAssetImpact>,
        val legacyAssetReferences: List<LedgerDeletionLegacyAssetReference>,
        val sharedPoolLinks: List<LedgerDeletionSharedPoolLink>,
        val retainedLegacyAssetLinks: List<LedgerDeletionLegacyAssetLink>,
        internal val fingerprint: String
    ) {
        val totalRecordCount: Int get() = selectedLedgers.sumOf { it.recordCount }
        val totalRecurringCount: Int get() = selectedLedgers.sumOf { it.recurringCount }
    }

    class AssetOperationException(
        val error: AssetOperationError
    ) : IllegalArgumentException(error.name)

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
        /**
          * v52 adds ledger archive state; v51 clears legacy availability restrictions;
         * v50 stores synchronized explicit pairs; v49 timestamps archives, v48 globalizes assets.
         */
        private const val DATABASE_VERSION = 52
        const val MAX_RECORD_QUERY_LIMIT = 200
        const val RECORD_UNDO_WINDOW_MS = 10_000L

        private const val TABLE_RECORDS = "records"
        private const val COLUMN_ID = "id"
        private const val COLUMN_DATE = "date"
        private const val COLUMN_AMOUNT = "amount"
        private const val COLUMN_CATEGORY = "category"
        private const val COLUMN_RECORD_CATEGORY_ID = "category_id"
        private const val COLUMN_RECORD_CATEGORY_NAME_SNAPSHOT = "category_name_snapshot"
        private const val COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT = "category_path_snapshot"
        private const val COLUMN_TYPE = "type"
        private const val COLUMN_DESCRIPTION = "description"
        private const val COLUMN_RECORD_FEE = "fee"
        private const val COLUMN_RECORD_ASSET_ID = "asset_id"
        private const val COLUMN_RECORD_DESTINATION_ASSET_ID = "destination_asset_id"
        private const val COLUMN_ASSET_SOURCE = "asset_source"
        private const val COLUMN_DESTINATION_ASSET_SOURCE = "destination_asset_source"
        private const val COLUMN_PHOTO_URI = "photo_uri"
        private const val COLUMN_PHOTO_URIS = "photo_uris"
        private const val PHOTO_URI_SEPARATOR = "|"
        private const val COLUMN_SORT_ORDER = "sort_order"
        private const val COLUMN_LEDGER_ID = "ledger_id"
        private val RECORD_SQL_COLUMNS = RecordSqlMapper.Columns(
            id = COLUMN_ID,
            ledgerId = COLUMN_LEDGER_ID,
            date = COLUMN_DATE,
            amount = COLUMN_AMOUNT,
            category = COLUMN_CATEGORY,
            categoryId = COLUMN_RECORD_CATEGORY_ID,
            categoryNameSnapshot = COLUMN_RECORD_CATEGORY_NAME_SNAPSHOT,
            categoryPathSnapshot = COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT,
            type = COLUMN_TYPE,
            description = COLUMN_DESCRIPTION,
            fee = COLUMN_RECORD_FEE,
            assetId = COLUMN_RECORD_ASSET_ID,
            destinationAssetId = COLUMN_RECORD_DESTINATION_ASSET_ID,
            assetSource = COLUMN_ASSET_SOURCE,
            destinationAssetSource = COLUMN_DESTINATION_ASSET_SOURCE,
            photoUri = COLUMN_PHOTO_URI,
            photoUris = COLUMN_PHOTO_URIS,
            sortOrder = COLUMN_SORT_ORDER,
            photoUriSeparator = PHOTO_URI_SEPARATOR
        )
        private val RECORD_READ_COLUMNS = RecordReadRepository.Columns(
            table = TABLE_RECORDS,
            id = COLUMN_ID,
            ledgerId = COLUMN_LEDGER_ID,
            date = COLUMN_DATE,
            sortOrder = COLUMN_SORT_ORDER,
            amount = COLUMN_AMOUNT,
            categoryId = COLUMN_RECORD_CATEGORY_ID,
            category = COLUMN_CATEGORY,
            categoryPathSnapshot = COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT,
            description = COLUMN_DESCRIPTION,
            type = COLUMN_TYPE,
            fee = COLUMN_RECORD_FEE,
            sourceAssetId = COLUMN_RECORD_ASSET_ID,
            destinationAssetId = COLUMN_RECORD_DESTINATION_ASSET_ID,
            assetSource = COLUMN_ASSET_SOURCE
        )
        private val RECORD_WRITE_COLUMNS = RecordWriteRepository.Columns(
            recordsTable = TABLE_RECORDS,
            recordId = COLUMN_ID,
            recordLedgerId = COLUMN_LEDGER_ID,
            ledgersTable = TABLE_LEDGERS,
            ledgerPrimaryKey = COLUMN_ID,
            ledgerArchivedAt = COLUMN_LEDGER_ARCHIVED_AT,
            recordDate = COLUMN_DATE,
            recordSortOrder = COLUMN_SORT_ORDER,
            categoryNameSnapshot = COLUMN_RECORD_CATEGORY_NAME_SNAPSHOT,
            categoryPathSnapshot = COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT,
            undoTable = TABLE_RECORD_DELETION_UNDO,
            undoToken = COLUMN_UNDO_TOKEN,
            undoExpiresAt = COLUMN_UNDO_EXPIRES_AT,
            undoBalanceDelta = COLUMN_UNDO_BALANCE_DELTA
        )

        private const val TABLE_RECURRING_RECORDS = "recurring_records"
        private const val COLUMN_RECURRING_ID = "id"
        private const val COLUMN_RECURRING_TYPE = "type"
        private const val COLUMN_RECURRING_NAME = "name"
        private const val COLUMN_RECURRING_AMOUNT = "amount"
        private const val COLUMN_RECURRING_CATEGORY_ID = "category_id"
        private const val COLUMN_RECURRING_CATEGORY_NAME = "category_name"
        private const val COLUMN_RECURRING_CATEGORY_PATH = "category_path"
        private const val COLUMN_RECURRING_ASSET_ID = "asset_id"
        private const val COLUMN_RECURRING_ASSET_SOURCE = "asset_source"
        private const val COLUMN_RECURRING_DESTINATION_ASSET_ID = "destination_asset_id"
        private const val COLUMN_RECURRING_DESTINATION_ASSET_SOURCE = "destination_asset_source"
        private const val COLUMN_RECURRING_NOTE = "note"
        private const val COLUMN_RECURRING_FREQUENCY = "frequency"
        private const val COLUMN_RECURRING_WEEKLY_DAY = "weekly_day"
        private const val COLUMN_RECURRING_MONTHLY_DAY = "monthly_day"
        private const val COLUMN_RECURRING_YEARLY_MONTH = "yearly_month"
        private const val COLUMN_RECURRING_YEARLY_DAY = "yearly_day"
        private const val COLUMN_RECURRING_INTERVAL_DAYS = "interval_days"
        private const val COLUMN_RECURRING_START_DATE = "start_date"
        private const val COLUMN_RECURRING_END_DATE = "end_date"
        private const val COLUMN_RECURRING_ENABLED = "enabled"
        private const val COLUMN_RECURRING_ARCHIVE_ENABLED = "archive_was_enabled"
        private const val COLUMN_RECURRING_NEXT_DUE_DATE = "next_due_date"
        private val RECURRING_RECORD_COLUMNS = RecurringRecordRepository.Columns(
            table = TABLE_RECURRING_RECORDS,
            ledgersTable = TABLE_LEDGERS,
            ledgerPrimaryKey = COLUMN_ID,
            ledgerArchivedAt = COLUMN_LEDGER_ARCHIVED_AT,
            id = COLUMN_RECURRING_ID,
            ledgerId = COLUMN_LEDGER_ID,
            type = COLUMN_RECURRING_TYPE,
            name = COLUMN_RECURRING_NAME,
            amount = COLUMN_RECURRING_AMOUNT,
            categoryId = COLUMN_RECURRING_CATEGORY_ID,
            categoryName = COLUMN_RECURRING_CATEGORY_NAME,
            categoryPath = COLUMN_RECURRING_CATEGORY_PATH,
            assetId = COLUMN_RECURRING_ASSET_ID,
            assetSource = COLUMN_RECURRING_ASSET_SOURCE,
            destinationAssetId = COLUMN_RECURRING_DESTINATION_ASSET_ID,
            destinationAssetSource = COLUMN_RECURRING_DESTINATION_ASSET_SOURCE,
            note = COLUMN_RECURRING_NOTE,
            frequency = COLUMN_RECURRING_FREQUENCY,
            weeklyDay = COLUMN_RECURRING_WEEKLY_DAY,
            monthlyDay = COLUMN_RECURRING_MONTHLY_DAY,
            yearlyMonth = COLUMN_RECURRING_YEARLY_MONTH,
            yearlyDay = COLUMN_RECURRING_YEARLY_DAY,
            intervalDays = COLUMN_RECURRING_INTERVAL_DAYS,
            startDate = COLUMN_RECURRING_START_DATE,
            endDate = COLUMN_RECURRING_END_DATE,
            enabled = COLUMN_RECURRING_ENABLED,
            nextDueDate = COLUMN_RECURRING_NEXT_DUE_DATE
        )

        private const val TABLE_LEDGERS = "ledgers"
        private const val COLUMN_LEDGER_NAME = "name"
        private const val COLUMN_LEDGER_SUBTITLE = "subtitle"
        private const val COLUMN_LEDGER_SORT_ORDER = "sort_order"
        private const val COLUMN_LEDGER_ICON_NAME = "icon_name"
        private const val COLUMN_LEDGER_ARCHIVED_AT = "archived_at"
        private const val COLUMN_LEDGER_SHARED_ASSET_IDS = "shared_asset_ids"
        private const val TABLE_LEDGER_SHARED_ASSETS = "ledger_shared_assets"
        private const val COLUMN_SHARED_LEDGER_ID = "ledger_id"
        private const val COLUMN_SHARED_ASSET_ID = "asset_id"
        private const val TABLE_LEDGER_SHARED_LEDGERS = "ledger_shared_ledgers"
        private const val COLUMN_SHARED_SOURCE_LEDGER_ID = "source_ledger_id"

        private const val TABLE_RECORD_DELETION_UNDO = "record_deletion_undo"
        private const val COLUMN_UNDO_TOKEN = "undo_token"
        private const val COLUMN_UNDO_EXPIRES_AT = "expires_at"
        private const val COLUMN_UNDO_BALANCE_DELTA = "balance_delta"

        private const val TABLE_CATEGORIES = "categories"
        private const val COLUMN_CATEGORY_ID = "id"
        private const val COLUMN_CATEGORY_NAME = "name"
        private const val COLUMN_CATEGORY_TYPE = "type"
        private const val COLUMN_CATEGORY_ICON = "icon"
        private const val COLUMN_CATEGORY_PARENT_ID = "parent_id"
        private const val COLUMN_CATEGORY_SORT_ORDER = "sort_order"
        private const val COLUMN_CATEGORY_COLOR = "color"
        private val CATEGORY_READ_COLUMNS = CategoryReadRepository.Columns(
            table = TABLE_CATEGORIES,
            id = COLUMN_CATEGORY_ID,
            name = COLUMN_CATEGORY_NAME,
            type = COLUMN_CATEGORY_TYPE,
            icon = COLUMN_CATEGORY_ICON,
            color = COLUMN_CATEGORY_COLOR,
            parentId = COLUMN_CATEGORY_PARENT_ID,
            sortOrder = COLUMN_CATEGORY_SORT_ORDER
        )
        private val CATEGORY_WRITE_COLUMNS = CategoryWriteRepository.Columns(
            table = TABLE_CATEGORIES,
            id = COLUMN_CATEGORY_ID,
            name = COLUMN_CATEGORY_NAME,
            type = COLUMN_CATEGORY_TYPE,
            icon = COLUMN_CATEGORY_ICON,
            color = COLUMN_CATEGORY_COLOR,
            parentId = COLUMN_CATEGORY_PARENT_ID,
            sortOrder = COLUMN_CATEGORY_SORT_ORDER,
            ledgerId = COLUMN_LEDGER_ID
        )
        private val CATEGORY_DEFAULTS_COLUMNS = CategoryDefaultsSeeder.Columns(
            table = TABLE_CATEGORIES,
            id = COLUMN_CATEGORY_ID,
            name = COLUMN_CATEGORY_NAME,
            type = COLUMN_CATEGORY_TYPE,
            icon = COLUMN_CATEGORY_ICON,
            parentId = COLUMN_CATEGORY_PARENT_ID,
            sortOrder = COLUMN_CATEGORY_SORT_ORDER,
            ledgerId = COLUMN_LEDGER_ID
        )
        private val LEDGER_READ_COLUMNS = LedgerReadRepository.Columns(
            ledgersTable = TABLE_LEDGERS,
            ledgerId = COLUMN_ID,
            ledgerName = COLUMN_LEDGER_NAME,
            ledgerSubtitle = COLUMN_LEDGER_SUBTITLE,
            ledgerSortOrder = COLUMN_LEDGER_SORT_ORDER,
            ledgerIcon = COLUMN_LEDGER_ICON_NAME,
            ledgerArchivedAt = COLUMN_LEDGER_ARCHIVED_AT,
            sharedLedgersTable = TABLE_LEDGER_SHARED_LEDGERS,
            sharedLedgerId = COLUMN_SHARED_LEDGER_ID,
            sharedSourceLedgerId = COLUMN_SHARED_SOURCE_LEDGER_ID,
            sharedAssetsTable = TABLE_LEDGER_SHARED_ASSETS,
            sharedAssetId = COLUMN_SHARED_ASSET_ID,
            assetsTable = TABLE_ASSETS,
            assetId = COLUMN_ASSET_ID,
            assetLedgerId = COLUMN_LEDGER_ID,
            assetAmount = COLUMN_ASSET_AMOUNT,
            assetArchived = COLUMN_ASSET_IS_ARCHIVED,
            assetIncludeInTotal = COLUMN_ASSET_INCLUDE_IN_TOTAL,
            recordsTable = TABLE_RECORDS,
            recordId = COLUMN_ID,
            recordLedgerId = COLUMN_LEDGER_ID
        )
        private val LEDGER_WRITE_COLUMNS = LedgerWriteRepository.Columns(
            ledgersTable = TABLE_LEDGERS,
            ledgerId = COLUMN_ID,
            ledgerName = COLUMN_LEDGER_NAME,
            ledgerSubtitle = COLUMN_LEDGER_SUBTITLE,
            ledgerSortOrder = COLUMN_LEDGER_SORT_ORDER,
            ledgerIcon = COLUMN_LEDGER_ICON_NAME,
            ledgerArchivedAt = COLUMN_LEDGER_ARCHIVED_AT,
            sharedLedgersTable = TABLE_LEDGER_SHARED_LEDGERS,
            sharedLedgerId = COLUMN_SHARED_LEDGER_ID,
            sharedSourceLedgerId = COLUMN_SHARED_SOURCE_LEDGER_ID,
            sharedAssetsTable = TABLE_LEDGER_SHARED_ASSETS,
            sharedAssetId = COLUMN_SHARED_ASSET_ID,
            assetsTable = TABLE_ASSETS,
            assetId = COLUMN_ASSET_ID,
            assetLedgerId = COLUMN_LEDGER_ID,
            assetName = COLUMN_ASSET_NAME,
            assetAmount = COLUMN_ASSET_AMOUNT,
            assetType = COLUMN_ASSET_TYPE,
            assetCategoryLabel = COLUMN_ASSET_CATEGORY_LABEL,
            assetCategoryIcon = COLUMN_ASSET_CATEGORY_ICON_NAME,
            assetArchived = COLUMN_ASSET_IS_ARCHIVED,
            assetPinned = COLUMN_ASSET_IS_PINNED,
            assetIncludeInTotal = COLUMN_ASSET_INCLUDE_IN_TOTAL,
            recordsTable = TABLE_RECORDS,
            recordId = COLUMN_ID,
            recordLedgerId = COLUMN_LEDGER_ID,
            recordAssetId = COLUMN_RECORD_ASSET_ID,
            recordDestinationAssetId = COLUMN_RECORD_DESTINATION_ASSET_ID,
            recordAssetSource = COLUMN_ASSET_SOURCE,
            recordDestinationAssetSource = COLUMN_DESTINATION_ASSET_SOURCE,
            recurringTable = TABLE_RECURRING_RECORDS,
            recurringId = COLUMN_RECURRING_ID,
            recurringLedgerId = COLUMN_LEDGER_ID,
            recurringType = COLUMN_RECURRING_TYPE,
            recurringAssetId = COLUMN_RECURRING_ASSET_ID,
            recurringEnabled = COLUMN_RECURRING_ENABLED,
            recurringArchiveEnabled = COLUMN_RECURRING_ARCHIVE_ENABLED
        )

        private const val TABLE_ASSETS = "assets"
        private const val COLUMN_ASSET_ID = "id"
        private const val COLUMN_ASSET_NAME = "name"
        private const val COLUMN_ASSET_AMOUNT = "amount"
        private const val COLUMN_ASSET_TYPE = "type"
        private const val COLUMN_ASSET_CATEGORY_LABEL = "category_label"
        private const val COLUMN_ASSET_CATEGORY_ICON_NAME = "category_icon_name"
        private const val COLUMN_ASSET_IS_ARCHIVED = "is_archived"
        private const val COLUMN_ASSET_ARCHIVED_AT = "archived_at"
        private const val COLUMN_ASSET_IS_PINNED = "is_pinned"
        private const val COLUMN_ASSET_INCLUDE_IN_TOTAL = "include_in_total"
        private const val COLUMN_ASSET_SORT_ORDER = "sort_order"
        private val ASSET_READ_COLUMNS = AssetReadRepository.Columns(
            table = TABLE_ASSETS,
            id = COLUMN_ASSET_ID,
            ledgerId = COLUMN_LEDGER_ID,
            name = COLUMN_ASSET_NAME,
            amount = COLUMN_ASSET_AMOUNT,
            type = COLUMN_ASSET_TYPE,
            categoryLabel = COLUMN_ASSET_CATEGORY_LABEL,
            categoryIcon = COLUMN_ASSET_CATEGORY_ICON_NAME,
            archived = COLUMN_ASSET_IS_ARCHIVED,
            archivedAt = COLUMN_ASSET_ARCHIVED_AT,
            pinned = COLUMN_ASSET_IS_PINNED,
            includeInTotal = COLUMN_ASSET_INCLUDE_IN_TOTAL,
            sortOrder = COLUMN_ASSET_SORT_ORDER
        )
        private val ASSET_WRITE_COLUMNS = AssetWriteRepository.Columns(
            table = TABLE_ASSETS,
            id = COLUMN_ASSET_ID,
            ledgerId = COLUMN_LEDGER_ID,
            name = COLUMN_ASSET_NAME,
            amount = COLUMN_ASSET_AMOUNT,
            type = COLUMN_ASSET_TYPE,
            categoryLabel = COLUMN_ASSET_CATEGORY_LABEL,
            categoryIcon = COLUMN_ASSET_CATEGORY_ICON_NAME,
            archived = COLUMN_ASSET_IS_ARCHIVED,
            archivedAt = COLUMN_ASSET_ARCHIVED_AT,
            pinned = COLUMN_ASSET_IS_PINNED,
            includeInTotal = COLUMN_ASSET_INCLUDE_IN_TOTAL,
            sortOrder = COLUMN_ASSET_SORT_ORDER
        )
        private val RECORD_ASSET_BALANCE_COLUMNS = RecordAssetBalanceRepository.Columns(
            assetsTable = TABLE_ASSETS,
            assetId = COLUMN_ASSET_ID,
            assetName = COLUMN_ASSET_NAME,
            assetAmount = COLUMN_ASSET_AMOUNT,
            assetArchived = COLUMN_ASSET_IS_ARCHIVED
        )

        private const val TABLE_AI_CHAT_SESSIONS = "ai_chat_sessions"
        private const val COLUMN_AI_CHAT_SESSION_ID = "id"
        private const val COLUMN_AI_CHAT_SESSION_TITLE = "title"
        private const val COLUMN_AI_CHAT_SESSION_CREATED_AT = "created_at"
        private const val COLUMN_AI_CHAT_SESSION_UPDATED_AT = "updated_at"

        private const val TABLE_AI_CHAT_MESSAGES = "ai_chat_messages"
        private const val COLUMN_AI_CHAT_MESSAGE_ID = "id"
        private const val COLUMN_AI_CHAT_MESSAGE_SESSION_ID = "session_id"
        private const val COLUMN_AI_CHAT_MESSAGE_ROLE = "role"
        private const val COLUMN_AI_CHAT_MESSAGE_CONTENT = "content"
        private const val COLUMN_AI_CHAT_MESSAGE_REASONING = "reasoning_content"
        private const val COLUMN_AI_CHAT_MESSAGE_IS_ERROR = "is_error"
        private const val COLUMN_AI_CHAT_MESSAGE_CREATED_AT = "created_at"
        private val AI_CHAT_COLUMNS = AiChatRepository.Columns(
            sessionsTable = TABLE_AI_CHAT_SESSIONS,
            sessionId = COLUMN_AI_CHAT_SESSION_ID,
            sessionTitle = COLUMN_AI_CHAT_SESSION_TITLE,
            sessionCreatedAt = COLUMN_AI_CHAT_SESSION_CREATED_AT,
            sessionUpdatedAt = COLUMN_AI_CHAT_SESSION_UPDATED_AT,
            messagesTable = TABLE_AI_CHAT_MESSAGES,
            messageId = COLUMN_AI_CHAT_MESSAGE_ID,
            messageSessionId = COLUMN_AI_CHAT_MESSAGE_SESSION_ID,
            messageRole = COLUMN_AI_CHAT_MESSAGE_ROLE,
            messageContent = COLUMN_AI_CHAT_MESSAGE_CONTENT,
            messageReasoning = COLUMN_AI_CHAT_MESSAGE_REASONING,
            messageIsError = COLUMN_AI_CHAT_MESSAGE_IS_ERROR,
            messageCreatedAt = COLUMN_AI_CHAT_MESSAGE_CREATED_AT
        )
        private val RECORD_STATISTICS_COLUMNS = RecordStatisticsRepository.Columns(
            table = TABLE_RECORDS,
            ledgerId = COLUMN_LEDGER_ID,
            date = COLUMN_DATE,
            amount = COLUMN_AMOUNT,
            category = COLUMN_CATEGORY,
            categoryId = COLUMN_RECORD_CATEGORY_ID,
            categoryPathSnapshot = COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT,
            type = COLUMN_TYPE,
            fee = COLUMN_RECORD_FEE
        )

        private const val CREATE_TABLE_RECORDS =
            "CREATE TABLE $TABLE_RECORDS (" +
            "$COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT, " +
            "$COLUMN_DATE TEXT NOT NULL, " +
            "$COLUMN_AMOUNT INTEGER NOT NULL CHECK ($COLUMN_AMOUNT > 0), " +
            "$COLUMN_CATEGORY TEXT NOT NULL, " +
            "$COLUMN_RECORD_CATEGORY_ID INTEGER, " +
            "$COLUMN_RECORD_CATEGORY_NAME_SNAPSHOT TEXT, " +
            "$COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT TEXT, " +
            "$COLUMN_TYPE INTEGER NOT NULL CHECK ($COLUMN_TYPE IN (0, 1, 2)), " +
            "$COLUMN_DESCRIPTION TEXT, " +
            "$COLUMN_RECORD_FEE INTEGER NOT NULL DEFAULT 0 CHECK ($COLUMN_RECORD_FEE >= 0), " +
            "$COLUMN_RECORD_ASSET_ID INTEGER, " +
            "$COLUMN_RECORD_DESTINATION_ASSET_ID INTEGER, " +
            "$COLUMN_ASSET_SOURCE TEXT, " +
            "$COLUMN_DESTINATION_ASSET_SOURCE TEXT, " +
            "$COLUMN_PHOTO_URI TEXT, " +
            "$COLUMN_PHOTO_URIS TEXT, " +
            "$COLUMN_LEDGER_ID INTEGER NOT NULL DEFAULT 1, " +
            "$COLUMN_SORT_ORDER INTEGER NOT NULL DEFAULT 0, " +
            "CHECK ($COLUMN_TYPE != 2 OR ($COLUMN_RECORD_ASSET_ID IS NOT NULL AND $COLUMN_RECORD_DESTINATION_ASSET_ID IS NOT NULL AND $COLUMN_RECORD_ASSET_ID != $COLUMN_RECORD_DESTINATION_ASSET_ID)))"

        private const val CREATE_TABLE_CATEGORIES =
            "CREATE TABLE $TABLE_CATEGORIES (" +
            "$COLUMN_CATEGORY_ID INTEGER PRIMARY KEY AUTOINCREMENT, " +
            "$COLUMN_CATEGORY_NAME TEXT NOT NULL, " +
            "$COLUMN_CATEGORY_TYPE INTEGER NOT NULL, " +
            "$COLUMN_CATEGORY_ICON TEXT, " +
            "$COLUMN_CATEGORY_COLOR TEXT NOT NULL DEFAULT '#F5F5F5', " +
            "$COLUMN_CATEGORY_PARENT_ID INTEGER, " +
            "$COLUMN_LEDGER_ID INTEGER NOT NULL DEFAULT 1, " +
            "$COLUMN_CATEGORY_SORT_ORDER INTEGER NOT NULL DEFAULT 0)"

        private const val CREATE_TABLE_ASSETS =
            "CREATE TABLE $TABLE_ASSETS (" +
            "$COLUMN_ASSET_ID INTEGER PRIMARY KEY AUTOINCREMENT, " +
            "$COLUMN_ASSET_NAME TEXT NOT NULL, " +
            "$COLUMN_ASSET_AMOUNT INTEGER NOT NULL, " +
            "$COLUMN_ASSET_TYPE INTEGER NOT NULL, " +
            "$COLUMN_ASSET_CATEGORY_LABEL TEXT NOT NULL DEFAULT '', " +
            "$COLUMN_ASSET_CATEGORY_ICON_NAME TEXT NOT NULL DEFAULT '', " +
            "$COLUMN_ASSET_IS_ARCHIVED INTEGER DEFAULT 0, " +
            "$COLUMN_ASSET_ARCHIVED_AT INTEGER NOT NULL DEFAULT 0, " +
            "$COLUMN_ASSET_IS_PINNED INTEGER DEFAULT 0, " +
            "$COLUMN_ASSET_INCLUDE_IN_TOTAL INTEGER DEFAULT 1, " +
            "$COLUMN_ASSET_SORT_ORDER INTEGER NOT NULL DEFAULT 0, " +
            "$COLUMN_LEDGER_ID INTEGER NOT NULL)"

        private const val CREATE_TABLE_RECORD_DELETION_UNDO =
            "CREATE TABLE $TABLE_RECORD_DELETION_UNDO (" +
            "$COLUMN_UNDO_TOKEN TEXT PRIMARY KEY, " +
            "$COLUMN_UNDO_EXPIRES_AT INTEGER NOT NULL, " +
            "$COLUMN_UNDO_BALANCE_DELTA INTEGER NOT NULL, " +
            "$COLUMN_ID INTEGER NOT NULL, " +
            "$COLUMN_DATE TEXT NOT NULL, " +
            "$COLUMN_AMOUNT INTEGER NOT NULL, " +
            "$COLUMN_CATEGORY TEXT NOT NULL, " +
            "$COLUMN_RECORD_CATEGORY_ID INTEGER, " +
            "$COLUMN_RECORD_CATEGORY_NAME_SNAPSHOT TEXT, " +
            "$COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT TEXT, " +
            "$COLUMN_TYPE INTEGER NOT NULL, " +
            "$COLUMN_DESCRIPTION TEXT, " +
            "$COLUMN_RECORD_FEE INTEGER NOT NULL DEFAULT 0, " +
            "$COLUMN_RECORD_ASSET_ID INTEGER, " +
            "$COLUMN_RECORD_DESTINATION_ASSET_ID INTEGER, " +
            "$COLUMN_ASSET_SOURCE TEXT, " +
            "$COLUMN_DESTINATION_ASSET_SOURCE TEXT, " +
            "$COLUMN_PHOTO_URI TEXT, " +
            "$COLUMN_PHOTO_URIS TEXT, " +
            "$COLUMN_LEDGER_ID INTEGER NOT NULL DEFAULT 1, " +
            "$COLUMN_SORT_ORDER INTEGER NOT NULL)"

        private const val CREATE_TABLE_BACKUP_IMPORT_MAP =
            "CREATE TABLE IF NOT EXISTS backup_import_map (" +
                "source_id TEXT NOT NULL, table_name TEXT NOT NULL, source_row_id TEXT NOT NULL, " +
                "local_row_id INTEGER NOT NULL, " +
                "PRIMARY KEY (source_id, table_name, source_row_id))"
        private const val CREATE_TABLE_BACKUP_ASSET_SNAPSHOT =
            "CREATE TABLE IF NOT EXISTS backup_asset_snapshot (" +
                "source_id TEXT NOT NULL, source_row_id TEXT NOT NULL, " +
                "local_row_id INTEGER NOT NULL, source_amount INTEGER NOT NULL, " +
                "PRIMARY KEY (source_id, source_row_id))"
        private const val CREATE_TABLE_BACKUP_PENDING_SETTINGS =
            "CREATE TABLE IF NOT EXISTS backup_pending_settings (" +
                "id INTEGER PRIMARY KEY CHECK(id = 1), payload TEXT NOT NULL)"

        private const val CREATE_TABLE_LEDGERS =
            "CREATE TABLE $TABLE_LEDGERS (" +
            "$COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT, " +
            "$COLUMN_LEDGER_NAME TEXT NOT NULL, " +
            "$COLUMN_LEDGER_SUBTITLE TEXT NOT NULL DEFAULT '', " +
            "$COLUMN_LEDGER_SHARED_ASSET_IDS TEXT NOT NULL DEFAULT '', " +
            "$COLUMN_LEDGER_SORT_ORDER INTEGER NOT NULL DEFAULT 0, " +
            "$COLUMN_LEDGER_ICON_NAME TEXT NOT NULL DEFAULT 'tabler_book', " +
            "$COLUMN_LEDGER_ARCHIVED_AT INTEGER)"

        private const val CREATE_TABLE_LEDGER_SHARED_ASSETS =
            "CREATE TABLE $TABLE_LEDGER_SHARED_ASSETS (" +
            "$COLUMN_SHARED_LEDGER_ID INTEGER NOT NULL, " +
            "$COLUMN_SHARED_ASSET_ID INTEGER NOT NULL, " +
            "PRIMARY KEY ($COLUMN_SHARED_LEDGER_ID, $COLUMN_SHARED_ASSET_ID))"

        private const val CREATE_TABLE_LEDGER_SHARED_LEDGERS =
            "CREATE TABLE $TABLE_LEDGER_SHARED_LEDGERS (" +
            "$COLUMN_SHARED_LEDGER_ID INTEGER PRIMARY KEY, " +
            "$COLUMN_SHARED_SOURCE_LEDGER_ID INTEGER NOT NULL)"

        private const val CREATE_TABLE_AI_CHAT_SESSIONS =
            "CREATE TABLE $TABLE_AI_CHAT_SESSIONS (" +
            "$COLUMN_AI_CHAT_SESSION_ID INTEGER PRIMARY KEY AUTOINCREMENT, " +
            "$COLUMN_AI_CHAT_SESSION_TITLE TEXT NOT NULL, " +
            "$COLUMN_AI_CHAT_SESSION_CREATED_AT INTEGER NOT NULL, " +
            "$COLUMN_AI_CHAT_SESSION_UPDATED_AT INTEGER NOT NULL, ledger_id INTEGER, " +
            "archived_at INTEGER NOT NULL DEFAULT 0, restored_at INTEGER NOT NULL DEFAULT 0)"

        private const val CREATE_TABLE_AI_CHAT_MESSAGES =
            "CREATE TABLE $TABLE_AI_CHAT_MESSAGES (" +
            "$COLUMN_AI_CHAT_MESSAGE_ID INTEGER PRIMARY KEY AUTOINCREMENT, " +
            "$COLUMN_AI_CHAT_MESSAGE_SESSION_ID INTEGER NOT NULL, " +
            "$COLUMN_AI_CHAT_MESSAGE_ROLE TEXT NOT NULL, " +
            "$COLUMN_AI_CHAT_MESSAGE_CONTENT TEXT NOT NULL, " +
            "$COLUMN_AI_CHAT_MESSAGE_REASONING TEXT, " +
            "$COLUMN_AI_CHAT_MESSAGE_IS_ERROR INTEGER DEFAULT 0, " +
            "local_only INTEGER NOT NULL DEFAULT 0, " +
            "$COLUMN_AI_CHAT_MESSAGE_CREATED_AT INTEGER NOT NULL)"

        private const val CREATE_TABLE_RECURRING_RECORDS =
            "CREATE TABLE $TABLE_RECURRING_RECORDS (" +
                "$COLUMN_RECURRING_ID INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "$COLUMN_LEDGER_ID INTEGER NOT NULL, " +
                 "$COLUMN_RECURRING_TYPE INTEGER NOT NULL CHECK ($COLUMN_RECURRING_TYPE IN (0, 1, 2)), " +
                "$COLUMN_RECURRING_NAME TEXT NOT NULL, " +
                "$COLUMN_RECURRING_AMOUNT INTEGER NOT NULL CHECK ($COLUMN_RECURRING_AMOUNT > 0), " +
                "$COLUMN_RECURRING_CATEGORY_ID INTEGER, " +
                "$COLUMN_RECURRING_CATEGORY_NAME TEXT NOT NULL, " +
                "$COLUMN_RECURRING_CATEGORY_PATH TEXT, " +
                "$COLUMN_RECURRING_ASSET_ID INTEGER, " +
                 "$COLUMN_RECURRING_ASSET_SOURCE TEXT, " +
                 "$COLUMN_RECURRING_DESTINATION_ASSET_ID INTEGER, " +
                 "$COLUMN_RECURRING_DESTINATION_ASSET_SOURCE TEXT, " +
                "$COLUMN_RECURRING_NOTE TEXT, " +
                 "$COLUMN_RECURRING_FREQUENCY TEXT NOT NULL, " +
                 "$COLUMN_RECURRING_WEEKLY_DAY INTEGER, " +
                 "$COLUMN_RECURRING_MONTHLY_DAY INTEGER, " +
                 "$COLUMN_RECURRING_YEARLY_MONTH INTEGER, " +
                 "$COLUMN_RECURRING_YEARLY_DAY INTEGER, " +
                 "$COLUMN_RECURRING_INTERVAL_DAYS INTEGER, " +
                "$COLUMN_RECURRING_START_DATE TEXT NOT NULL, " +
                "$COLUMN_RECURRING_END_DATE TEXT, " +
                 "$COLUMN_RECURRING_ENABLED INTEGER NOT NULL DEFAULT 1, " +
                 "$COLUMN_RECURRING_ARCHIVE_ENABLED INTEGER, " +
                "$COLUMN_RECURRING_NEXT_DUE_DATE TEXT NOT NULL)"

        private const val CREATE_INDEX_RECURRING_DUE =
            "CREATE INDEX IF NOT EXISTS idx_recurring_ledger_due ON $TABLE_RECURRING_RECORDS($COLUMN_LEDGER_ID, $COLUMN_RECURRING_ENABLED, $COLUMN_RECURRING_NEXT_DUE_DATE)"

        private const val CREATE_INDEX_AI_CHAT_SESSIONS_UPDATED_AT =
            "CREATE INDEX IF NOT EXISTS idx_ai_chat_sessions_updated_at ON $TABLE_AI_CHAT_SESSIONS($COLUMN_AI_CHAT_SESSION_UPDATED_AT DESC)"

        private const val CREATE_INDEX_AI_CHAT_MESSAGES_SESSION_CREATED_AT =
            "CREATE INDEX IF NOT EXISTS idx_ai_chat_messages_session_created_at ON $TABLE_AI_CHAT_MESSAGES($COLUMN_AI_CHAT_MESSAGE_SESSION_ID, $COLUMN_AI_CHAT_MESSAGE_CREATED_AT ASC)"

        private const val CREATE_INDEX_RECORDS_LEDGER_DATE =
            "CREATE INDEX IF NOT EXISTS idx_records_ledger_date_sort ON $TABLE_RECORDS($COLUMN_LEDGER_ID, $COLUMN_DATE DESC, $COLUMN_SORT_ORDER ASC, $COLUMN_ID ASC)"
        private const val CREATE_INDEX_RECORDS_LEDGER_TYPE_DATE =
            "CREATE INDEX IF NOT EXISTS idx_records_ledger_type_date ON $TABLE_RECORDS($COLUMN_LEDGER_ID, $COLUMN_TYPE, $COLUMN_DATE DESC)"
        private const val CREATE_INDEX_RECORDS_SOURCE_ASSET =
            "CREATE INDEX IF NOT EXISTS idx_records_source_asset_date ON $TABLE_RECORDS($COLUMN_RECORD_ASSET_ID, $COLUMN_DATE DESC, $COLUMN_SORT_ORDER ASC, $COLUMN_ID ASC)"
        private const val CREATE_INDEX_RECORDS_DESTINATION_ASSET =
            "CREATE INDEX IF NOT EXISTS idx_records_destination_asset_date ON $TABLE_RECORDS($COLUMN_RECORD_DESTINATION_ASSET_ID, $COLUMN_DATE DESC, $COLUMN_SORT_ORDER ASC, $COLUMN_ID ASC)"
        private const val CREATE_INDEX_CATEGORIES_TYPE_PARENT =
            "CREATE INDEX IF NOT EXISTS idx_categories_type_parent_sort ON $TABLE_CATEGORIES($COLUMN_CATEGORY_TYPE, $COLUMN_CATEGORY_PARENT_ID, $COLUMN_CATEGORY_SORT_ORDER, $COLUMN_CATEGORY_ID)"
        private const val CREATE_INDEX_ASSETS_LEDGER_ARCHIVED =
            "CREATE INDEX IF NOT EXISTS idx_assets_ledger_archived_name ON $TABLE_ASSETS($COLUMN_LEDGER_ID, $COLUMN_ASSET_IS_ARCHIVED, $COLUMN_ASSET_NAME)"
        private const val CREATE_INDEX_ASSETS_LEDGER_ARCHIVED_ORDER =
            "CREATE INDEX IF NOT EXISTS idx_assets_ledger_archived_order ON $TABLE_ASSETS($COLUMN_LEDGER_ID, $COLUMN_ASSET_IS_ARCHIVED, $COLUMN_ASSET_SORT_ORDER, $COLUMN_ASSET_ID)"
    }

    data class RecordPageCursor(
        val sortOrder: Int,
        val recordId: Long
    )

    data class RecordPage(
        val records: List<Record>,
        val nextCursor: RecordPageCursor?
    )

    data class RecordListCursor(val date: String, val sortOrder: Int, val recordId: Long)

    data class RecordListPage(val records: List<Record>, val nextCursor: RecordListCursor?)

    data class SearchAmountCursor(val maxAmountMinor: Long, val date: String)

    data class SearchAmountPage(val records: List<Record>, val nextCursor: SearchAmountCursor?)

    data class AssetHistoryCursor(val date: String, val kind: Int, val orderKey: Long, val tieKey: Long)

    data class AssetHistoryPage(val entries: List<AssetHistoryEntry>, val nextCursor: AssetHistoryCursor?)

    data class AssetHistoryBatch(
        val entries: List<AssetHistoryEntry>,
        val nextCursor: AssetHistoryCursor?,
        val pagesLoaded: Int
    )

    data class RecordSearchTotals(val expenseMinor: Long, val incomeMinor: Long)

    data class CategoryTotal(
        val categoryId: Long,
        val amountMinor: Long,
        val entryCount: Int,
        val categoryPathSnapshot: String
    )

    data class DailyTotals(val incomeMinor: Long, val expenseMinor: Long)

    data class RecordDeletionToken(
        val value: String,
        val expiresAtEpochMs: Long
    )

    sealed interface RecordDeletionResult {
        val isSuccess: Boolean

        data class Undoable(val token: RecordDeletionToken) : RecordDeletionResult {
            override val isSuccess: Boolean get() = true
        }

        data object Deleted : RecordDeletionResult {
            override val isSuccess: Boolean get() = true
        }

        data object NotFound : RecordDeletionResult {
            override val isSuccess: Boolean get() = false
        }

        data class Blocked(val reason: RecordDeletionBlockReason) : RecordDeletionResult {
            override val isSuccess: Boolean get() = false
        }

        data object Failed : RecordDeletionResult {
            override val isSuccess: Boolean get() = false
        }
    }

    enum class RecordDeletionBlockReason {
        ARCHIVED_LEDGER,
        ARCHIVED_ASSET,
        UNAVAILABLE_ASSET
    }

    private fun currentLedgerId(): Long {
        ledgerIdOverride?.let { return it }
        val saved = LedgerSession.getCurrentId(appContext)
        if (saved != null && ledgerReadRepository.containsLedger(saved)) return saved
        val id = ledgerReadRepository.getDefaultLedgerId()
        LedgerSession.setCurrentId(appContext, id)
        return id
    }

    private fun assetPoolRootId(ledgerId: Long): Long {
        val visited = mutableSetOf<Long>()
        var root = ledgerId
        while (visited.add(root)) root = getSharedSourceLedgerId(root) ?: break
        return root
    }

    /** Assets are global; account availability is checked separately against both policy sides. */
    private fun assetScope(): String = assetScope(currentLedgerId())

    private fun assetScope(@Suppress("UNUSED_PARAMETER") ledgerId: Long): String = "1=1"

    fun isAssetAvailable(ledgerId: Long, assetId: Long): Boolean {
        if (!ledgerReadRepository.containsLedger(ledgerId)) return false
        val assetExists = readableDatabase.rawQuery(
            "SELECT 1 FROM $TABLE_ASSETS WHERE $COLUMN_ASSET_ID = ?",
            arrayOf(assetId.toString())
        ).use { it.moveToFirst() }
        return assetExists && assetAvailabilityRepository.isAvailable(ledgerId, assetId)
    }

    fun getAssetAvailabilityBlockReasons(ledgerId: Long, assetId: Long): Set<AssetAvailabilityBlockReason> =
        assetAvailabilityRepository.blockReasons(ledgerId, assetId).mapTo(mutableSetOf()) {
            when (it) {
                AssetAvailabilityRepository.BlockReason.LEDGER_SCOPE -> AssetAvailabilityBlockReason.LEDGER_SCOPE
                AssetAvailabilityRepository.BlockReason.ASSET_SCOPE -> AssetAvailabilityBlockReason.ASSET_SCOPE
                AssetAvailabilityRepository.BlockReason.EXPLICIT_PAIR -> AssetAvailabilityBlockReason.EXPLICIT_PAIR
            }
        }

    fun getLedgers(): List<com.example.cardtally.model.Ledger> = ledgerReadRepository.getLedgers()

    /** The first currently active ledger, used only as a safe fallback. */
    fun getDefaultLedgerId(): Long = ledgerReadRepository.getDefaultLedgerId()

    /** Legacy compatibility alias; ledgers no longer have a user-visible master role. */
    fun getMasterLedgerId(): Long = getDefaultLedgerId()

    fun getArchivedLedgers(): List<com.example.cardtally.model.Ledger> =
        ledgerReadRepository.getArchivedLedgers()

    /** Includes archived ledgers for historical attribution and asset-history filters only. */
    fun getLedgersIncludingArchived(): List<com.example.cardtally.model.Ledger> =
        (getLedgers() + getArchivedLedgers()).sortedWith(compareBy({ it.sortOrder }, { it.id }))

    fun addLedger(name: String, subtitle: String = "", iconName: String = "tabler_book"): Long =
        ledgerWriteRepository.addLedger(name, subtitle, iconName)

    fun addLedger(name: String, subtitle: String = "", sharedAssetIds: List<Long>): Long =
        ledgerWriteRepository.addLedgerWithAssetLinks(name, subtitle, sharedAssetIds, emptyList())

    fun addLedgerWithAssetPool(
        name: String,
        sharedSourceLedgerId: Long? = null,
        copyFromLedgerId: Long? = null,
        iconName: String = "tabler_book"
    ): Long = AppDiagnostics.operation(DiagnosticEvent.LEDGER_ADD, { it > 0 }) {
        ledgerWriteRepository.addLedgerWithAssetPool(name, sharedSourceLedgerId, copyFromLedgerId, iconName)
    }

    fun getSharedSourceLedgerId(ledgerId: Long): Long? =
        ledgerReadRepository.getSharedSourceLedgerId(ledgerId)

    /** Copies a shared pool to one ledger and normalizes a one-ledger remainder to independent pools. */
    fun forkLedgerAssetPool(ledgerId: Long): Boolean = ledgerWriteRepository.forkAssetPool(ledgerId)

    fun getLedgerAssetPoolSummary(ledgerId: Long): Pair<Int, Double> =
        ledgerReadRepository.getAssetPoolSummary(assetPoolRootId(ledgerId))

    fun updateLedgerAssetPool(ledgerId: Long, sharedSourceLedgerId: Long?, iconName: String? = null, name: String? = null): Boolean =
        ledgerWriteRepository.updateAssetPool(ledgerId, sharedSourceLedgerId, iconName, name)

    fun updateLedgerDetails(ledgerId: Long, iconName: String? = null, name: String? = null): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.LEDGER_EDIT, { it }) {
            ledgerWriteRepository.updateLedgerDetails(ledgerId, iconName, name)
        }

    fun addLedger(name: String, subtitle: String = "", sharedAssetIds: List<Long>, copiedAssetIds: List<Long>): Long =
        ledgerWriteRepository.addLedgerWithAssetLinks(name, subtitle, sharedAssetIds, copiedAssetIds)

    fun copyAssetToLedger(assetId: Long, targetLedgerId: Long): Long =
        ledgerWriteRepository.copyAssetToLedger(assetId, targetLedgerId)

    fun updateLedger(ledgerId: Long, name: String, sharedAssetIds: List<Long>): Boolean =
        ledgerWriteRepository.updateLegacyLedger(ledgerId, name, sharedAssetIds)

    fun getSharedAssetIds(ledgerId: Long): Set<Long> = ledgerReadRepository.getSharedAssetIds(ledgerId)

    fun canManageAsset(assetId: Long): Boolean =
        readableDatabase.rawQuery(
            "SELECT 1 FROM $TABLE_ASSETS WHERE $COLUMN_ASSET_ID = ?",
            arrayOf(assetId.toString())
        ).use { it.moveToFirst() }

    fun getLedgerRecordCount(ledgerId: Long): Int = ledgerReadRepository.getLedgerRecordCount(ledgerId)

    fun getLedgerRecurringRecordCount(ledgerId: Long): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_RECURRING_RECORDS WHERE ledger_id = ?",
            arrayOf(ledgerId.toString())
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    fun previewLedgerDeletion(ledgerIds: Set<Long>): LedgerDeletionPreview? =
        ledgerWriteRepository.previewLedgerDeletion(ledgerIds)

    fun archiveLedger(ledgerId: Long): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.LEDGER_ARCHIVE, { it }) {
            ledgerWriteRepository.archiveLedger(ledgerId)
        }

    fun archiveLedgers(
        ledgerIds: Set<Long>,
        expectedRecordCounts: Map<Long, Int>? = null,
        expectedRecurringCounts: Map<Long, Int>? = null
    ): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.LEDGER_ARCHIVE, { it }) {
            ledgerWriteRepository.archiveLedgers(ledgerIds, expectedRecordCounts, expectedRecurringCounts)
        }

    fun restoreLedger(ledgerId: Long): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.LEDGER_RESTORE, { it }) {
            ledgerWriteRepository.restoreLedger(ledgerId)
        }

    /** Deletes selected ledgers and their records while preserving global asset rows and balances. */
    fun deleteLedgers(
        ledgerIds: Set<Long>,
        expectedRecordCounts: Map<Long, Int>? = null,
        expectedRecurringCounts: Map<Long, Int>? = null,
        expectedImpactFingerprint: String? = null
    ): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.LEDGER_DELETE, { it }) {
            ledgerWriteRepository.deleteLedgers(
                ledgerIds,
                expectedRecordCounts,
                expectedRecurringCounts,
                expectedImpactFingerprint
            ).also { deleted ->
                if (deleted) ledgerIds.forEach {
                    com.example.cardtally.util.DefaultRecordAssetPreferences.clearLedger(appContext, it)
                }
            }
        }

    fun getCurrentLedger(): com.example.cardtally.model.Ledger? = getLedgers().firstOrNull { it.id == currentLedgerId() }

    override fun onCreate(db: SQLiteDatabase) {
        AppDiagnostics.operation(DiagnosticEvent.DATABASE_CREATE, { true }) {
            schemaCreator.create(db)
            db.execSQL(com.example.cardtally.ai.AiRecordAuditStore.CREATE_TABLE_SQL)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        AppDiagnostics.event(DiagnosticEvent.DATABASE_UPGRADE, DiagnosticOutcome.STARTED)
        upgradeSchema(db, oldVersion, preserveVerificationData = false)
    }

    /**
     * Test-only entry for a synthetic old database in the verification app sandbox.
     * It runs the same retained-data migration sequence as a non-verification upgrade.
     */
    internal fun upgradeSyntheticDatabasePreservingDataForVerification(
        db: SQLiteDatabase,
        oldVersion: Int
    ) {
        check(BuildConfig.APPLICATION_ID.endsWith(".verification")) {
            "Synthetic preserving upgrade is restricted to the verification sandbox"
        }
        check(db.isOpen)
        check(db.path == appContext.getDatabasePath(DATABASE_NAME).absolutePath) {
            "Synthetic database must be inside this verification app sandbox"
        }
        require(oldVersion in 1 until DATABASE_VERSION)
        require(db.version == oldVersion) { "Synthetic database version must match the supplied old version" }
        upgradeSchema(db, oldVersion, preserveVerificationData = true)
    }

    private fun upgradeSchema(
        db: SQLiteDatabase,
        oldVersion: Int,
        preserveVerificationData: Boolean
    ) {
        if (preserveVerificationData) {
            schemaUpgradeManager.upgradePreservingData(db, oldVersion)
        } else {
            schemaUpgradeManager.upgrade(db, oldVersion)
        }
        if (oldVersion < 42) {
            ensureColumn(db, TABLE_AI_CHAT_MESSAGES, "local_only",
                "ALTER TABLE $TABLE_AI_CHAT_MESSAGES ADD COLUMN local_only INTEGER NOT NULL DEFAULT 0")
            db.execSQL(com.example.cardtally.ai.AiRecordAuditStore.CREATE_TABLE_SQL)
        }
        if (oldVersion < 43) {
            appendV2CategoryCatalogForSchemaUpgrade(db)
        }
        if (oldVersion < 44) {
            db.execSQL(AssetHistoryRepository.CREATE_TABLE_SQL)
            db.execSQL(AssetHistoryRepository.CREATE_INDEX_SQL)
        }
        if (oldVersion < 45) {
            ensureColumn(db, TABLE_AI_CHAT_SESSIONS, "ledger_id",
                "ALTER TABLE $TABLE_AI_CHAT_SESSIONS ADD COLUMN ledger_id INTEGER")
        }
        // Old cursors do not prove that an occurrence was actually generated.
        if (oldVersion < 46) db.execSQL(RecurringProgress.CREATE_TABLE_SQL)
        if (oldVersion < 47) {
            ensureColumn(db, TABLE_AI_CHAT_SESSIONS, "archived_at",
                "ALTER TABLE $TABLE_AI_CHAT_SESSIONS ADD COLUMN archived_at INTEGER NOT NULL DEFAULT 0")
            ensureColumn(db, TABLE_AI_CHAT_SESSIONS, "restored_at",
                "ALTER TABLE $TABLE_AI_CHAT_SESSIONS ADD COLUMN restored_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 48) {
            migrateAssetsToGlobalScope(db)
            val savedLedgerId = LedgerSession.getCurrentId(appContext)
            val migrationLedgerId = if (tableExists(db, TABLE_LEDGERS)) {
                savedLedgerId?.takeIf { id ->
                    db.rawQuery("SELECT 1 FROM $TABLE_LEDGERS WHERE $COLUMN_ID = ?", arrayOf(id.toString()))
                        .use { it.moveToFirst() }
                } ?: db.rawQuery(
                    "SELECT $COLUMN_ID FROM $TABLE_LEDGERS ORDER BY $COLUMN_ID LIMIT 1",
                    null
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 1L }
            } else {
                1L
            }
            com.example.cardtally.util.DefaultRecordAssetPreferences
                .migrateLegacyDefaultToLedger(appContext, migrationLedgerId)
        }
        if (oldVersion < 49) {
            ensureColumn(
                db,
                TABLE_ASSETS,
                COLUMN_ASSET_ARCHIVED_AT,
                "ALTER TABLE $TABLE_ASSETS ADD COLUMN $COLUMN_ASSET_ARCHIVED_AT INTEGER NOT NULL DEFAULT 0"
            )
        }
        if (oldVersion < 50) {
            db.execSQL(AssetAvailabilityRepository.CREATE_TABLE_PAIR_OVERRIDE)
        }
        if (oldVersion < 51) {
            // Global default: all active assets are available to every ledger. Upgrades from
            // v47-v50 (including the old pool migration) drop both policy sides and overrides.
            AssetAvailabilityRepository.clearAllPolicies(db)
        }
    }

    /**
     * Preserve each old pool as the intersection of explicit ledger and asset allow-lists, then
     * normalize the legacy owner column. No asset, record, balance or history row is copied.
     */
    private fun migrateAssetsToGlobalScope(db: SQLiteDatabase) {
        db.execSQL(AssetAvailabilityRepository.CREATE_TABLE_LEDGER_POLICY)
        db.execSQL(AssetAvailabilityRepository.CREATE_TABLE_LEDGER_ALLOW)
        db.execSQL(AssetAvailabilityRepository.CREATE_TABLE_ASSET_POLICY)
        db.execSQL(AssetAvailabilityRepository.CREATE_TABLE_ASSET_ALLOW)

        val ledgers = if (tableExists(db, TABLE_LEDGERS)) {
            db.rawQuery("SELECT $COLUMN_ID FROM $TABLE_LEDGERS ORDER BY $COLUMN_ID", null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
            }
        } else emptyList()
        val sharedSources = mutableMapOf<Long, Long>()
        if (tableExists(db, TABLE_LEDGER_SHARED_LEDGERS)) {
            db.rawQuery(
                "SELECT $COLUMN_SHARED_LEDGER_ID, $COLUMN_SHARED_SOURCE_LEDGER_ID FROM $TABLE_LEDGER_SHARED_LEDGERS",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) sharedSources[cursor.getLong(0)] = cursor.getLong(1)
            }
        }
        fun rootOf(ledgerId: Long): Long {
            var root = ledgerId
            val visited = mutableSetOf<Long>()
            while (visited.add(root)) root = sharedSources[root] ?: return root
            return root
        }
        val assetsByRoot = mutableMapOf<Long, MutableSet<Long>>()
        if (tableExists(db, TABLE_ASSETS)) {
            db.rawQuery("SELECT $COLUMN_ASSET_ID, $COLUMN_LEDGER_ID FROM $TABLE_ASSETS", null).use { cursor ->
                while (cursor.moveToNext()) {
                    assetsByRoot.getOrPut(rootOf(cursor.getLong(1))) { linkedSetOf() }.add(cursor.getLong(0))
                }
            }
        }
        ledgers.forEach { ledgerId ->
            val oldAssetIds = assetsByRoot[rootOf(ledgerId)].orEmpty()
            db.execSQL(
                "INSERT INTO ledger_asset_policy(ledger_id, mode) VALUES(?, 1)",
                arrayOf(ledgerId)
            )
            oldAssetIds.forEach { assetId ->
                db.execSQL(
                    "INSERT OR IGNORE INTO ledger_asset_allow(ledger_id, asset_id) VALUES(?, ?)",
                    arrayOf(ledgerId, assetId)
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO asset_ledger_policy(asset_id, mode) VALUES(?, 1)",
                    arrayOf(assetId)
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO asset_ledger_allow(asset_id, ledger_id) VALUES(?, ?)",
                    arrayOf(assetId, ledgerId)
                )
            }
        }
        val masterId = ledgers.firstOrNull() ?: return
        if (tableExists(db, TABLE_ASSETS)) {
            db.execSQL("UPDATE $TABLE_ASSETS SET $COLUMN_LEDGER_ID = ?", arrayOf(masterId))
        }
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf(table)
        ).use { it.moveToFirst() }

    override fun onOpen(db: SQLiteDatabase) {
        try {
            super.onOpen(db)
            if (!db.isReadOnly) {
                try {
                    categoryDefaultsSeeder.completeOnce(db, 1L)
                } catch (error: Exception) {
                    // Directory completion is transactional and can safely retry on a later open.
                    // Keep ordinary database startup available when only this optional repair fails.
                    AppDiagnostics.event(DiagnosticEvent.DATABASE_OPEN, DiagnosticOutcome.FAILED, error = error)
                }
                // Replay durable aliases after commit, including after a process death before preference saving.
                val aliasesExist = db.rawQuery(
                    "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
                    arrayOf(MergedCategoryMigration.ALIASES)
                ).use { it.moveToFirst() }
                if (aliasesExist) {
                    val aliases = db.rawQuery("SELECT old_id, new_id FROM ${MergedCategoryMigration.ALIASES}", null).use { cursor ->
                        buildMap { while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getLong(1)) }
                    }
                    com.example.cardtally.util.RecordCategoryOrderPreferences.remapMergedIds(appContext, aliases)
                }
                try {
                    recordWriteRepository.cleanupExpiredUndoAttachments(db, System.currentTimeMillis())
                } catch (error: Exception) {
                    // Expired attachment cleanup is best effort and can retry on a later open.
                    AppDiagnostics.event(DiagnosticEvent.DATABASE_OPEN, DiagnosticOutcome.FAILED, error = error)
                }
            }
        } catch (error: Exception) {
            AppDiagnostics.event(DiagnosticEvent.DATABASE_OPEN, DiagnosticOutcome.FAILED, error = error)
            throw error
        }
    }

    private fun resetAllDataForVerification(db: SQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS ${RecurringProgress.TABLE}")
        db.execSQL("DROP TABLE IF EXISTS ${AssetHistoryRepository.TABLE}")
        db.execSQL("DROP TABLE IF EXISTS ${CategoryDefaultsSeeder.COMPLETION_TABLE}")
        db.execSQL("DROP TABLE IF EXISTS ${MergedCategoryMigration.ALIASES}")
        db.execSQL("DROP TABLE IF EXISTS ai_record_audit")
        db.execSQL("DROP TABLE IF EXISTS backup_pending_settings")
        db.execSQL("DROP TABLE IF EXISTS backup_asset_snapshot")
        db.execSQL("DROP TABLE IF EXISTS backup_import_map")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_RECORD_DELETION_UNDO")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_RECORDS")
        db.execSQL("DROP TABLE IF EXISTS asset_ledger_allow")
        db.execSQL("DROP TABLE IF EXISTS asset_ledger_policy")
        db.execSQL("DROP TABLE IF EXISTS ledger_asset_override")
        db.execSQL("DROP TABLE IF EXISTS ledger_asset_allow")
        db.execSQL("DROP TABLE IF EXISTS ledger_asset_policy")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_LEDGER_SHARED_ASSETS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_LEDGER_SHARED_LEDGERS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_ASSETS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_CATEGORIES")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_AI_CHAT_MESSAGES")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_AI_CHAT_SESSIONS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_RECURRING_RECORDS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_LEDGERS")
        onCreate(db)
        LedgerSession.setCurrentId(appContext, 1L)
    }

    private fun createPerformanceIndices(db: SQLiteDatabase) {
        db.execSQL(CREATE_INDEX_RECORDS_LEDGER_DATE)
        db.execSQL(CREATE_INDEX_RECORDS_LEDGER_TYPE_DATE)
        db.execSQL(CREATE_INDEX_RECORDS_SOURCE_ASSET)
        db.execSQL(CREATE_INDEX_RECORDS_DESTINATION_ASSET)
        db.execSQL(CREATE_INDEX_CATEGORIES_TYPE_PARENT)
        db.execSQL(CREATE_INDEX_ASSETS_LEDGER_ARCHIVED)
        db.execSQL(CREATE_INDEX_ASSETS_LEDGER_ARCHIVED_ORDER)
        db.execSQL(CREATE_INDEX_AI_CHAT_SESSIONS_UPDATED_AT)
        db.execSQL(CREATE_INDEX_AI_CHAT_MESSAGES_SESSION_CREATED_AT)
        db.execSQL(CREATE_INDEX_RECURRING_DUE)
    }

    private fun ensureColumn(
        db: SQLiteDatabase,
        tableName: String,
        columnName: String,
        alterStatement: String
    ) {
        if (!tableHasColumn(db, tableName, columnName)) {
            db.execSQL(alterStatement)
        }
    }

    private fun tableHasColumn(db: SQLiteDatabase, tableName: String, columnName: String): Boolean {
        val cursor = db.rawQuery("PRAGMA table_info($tableName)", null)
        cursor.use {
            while (it.moveToNext()) {
                if (it.getString(it.getColumnIndexOrThrow("name")) == columnName) {
                    return true
                }
            }
        }
        return false
    }

    private fun createRecordFromCursor(cursor: Cursor): Record =
        RecordSqlMapper.fromCursor(cursor, RECORD_SQL_COLUMNS)

    private fun getNullableString(cursor: Cursor, columnName: String): String? {
        val columnIndex = cursor.getColumnIndex(columnName)
        if (columnIndex == -1 || cursor.isNull(columnIndex)) {
            return null
        }
        return cursor.getString(columnIndex)
    }

    private fun getNullableLong(cursor: Cursor, columnName: String): Long? {
        val columnIndex = cursor.getColumnIndex(columnName)
        if (columnIndex == -1 || cursor.isNull(columnIndex)) {
            return null
        }
        return cursor.getLong(columnIndex)
    }

    private fun getNullableInt(cursor: Cursor, columnName: String): Int? {
        val columnIndex = cursor.getColumnIndex(columnName)
        if (columnIndex == -1 || cursor.isNull(columnIndex)) return null
        return cursor.getInt(columnIndex)
    }

    private fun getCategoryByIdInternal(db: SQLiteDatabase, id: Long): Category? =
        categoryReadRepository.getById(db, id)

    private fun getCategoriesByTypeInternal(db: SQLiteDatabase, type: Int): List<Category> =
        categoryReadRepository.getByType(db, type)

    private fun validateParentAssignment(db: SQLiteDatabase, category: Category) {
        categoryHierarchyValidator.validateParentAssignment(db, category)
    }

    private fun categoryHasChildren(db: SQLiteDatabase, id: Long): Boolean {
        val cursor = db.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_CATEGORIES WHERE $COLUMN_CATEGORY_PARENT_ID = ?",
            arrayOf(id.toString())
        )

        cursor.use {
            return it.moveToFirst() && it.getInt(0) > 0
        }
    }

    private fun categoryIsReferencedByRecordId(db: SQLiteDatabase, id: Long): Boolean {
        val cursor = db.rawQuery(
            "SELECT 1 FROM (" +
                "SELECT $COLUMN_RECORD_CATEGORY_ID FROM $TABLE_RECORDS " +
                "WHERE $COLUMN_RECORD_CATEGORY_ID = ? " +
                "UNION ALL " +
                "SELECT $COLUMN_RECORD_CATEGORY_ID FROM $TABLE_RECORD_DELETION_UNDO " +
                "WHERE $COLUMN_RECORD_CATEGORY_ID = ? AND $COLUMN_UNDO_EXPIRES_AT > ? " +
                "UNION ALL " +
                "SELECT $COLUMN_RECURRING_CATEGORY_ID FROM $TABLE_RECURRING_RECORDS " +
                "WHERE $COLUMN_RECURRING_CATEGORY_ID = ?" +
                ") LIMIT 1",
            arrayOf(id.toString(), id.toString(), System.currentTimeMillis().toString(), id.toString())
        )

        cursor.use {
            return it.moveToFirst()
        }
    }

    fun addRecord(record: Record): Long =
        AppDiagnostics.operation(DiagnosticEvent.RECORD_ADD, { it > 0 }) {
            val ledgerId = currentLedgerId()
            recordWriter { ledgerId }.add(record)
        }

    fun getAllRecords(): List<Record> = recordReadRepository.getAll()

    fun updateRecord(record: Record): Int =
        AppDiagnostics.operation(DiagnosticEvent.RECORD_EDIT, { it > 0 }) { recordWriteRepository.update(record) }

    fun getRecurringRecords(): List<RecurringRecord> = recurringRepository.getForCurrentLedger()

    fun getAllRecurringRecords(): List<RecurringRecord> = recurringRepository.getAll()

    fun getRecurringRecord(id: Long): RecurringRecord? = recurringRepository.getForCurrentLedger(id)

    fun getRecurringRecordById(id: Long): RecurringRecord? = recurringRepository.getById(id)

    fun saveRecurringRecord(recurring: RecurringRecord): Long =
        (saveRecurringEdit(recurring) as? RecurringSaveResult.Saved)?.id
            ?: error("Recurring start decision required")

    internal fun saveRecurringEdit(
        recurring: RecurringRecord,
        choice: RecurringStartChoice? = null,
        today: () -> String = { getCurrentDate() }
    ): RecurringSaveResult = recurringRepository.save(recurring, choice, today)

    fun setRecurringEnabled(id: Long, enabled: Boolean): Boolean = recurringRepository.setEnabled(id, enabled)

    fun deleteRecurringRecord(id: Long): Boolean = recurringRepository.delete(id)

    fun getEarliestRecurringDueDate(): String? = recurringRepository.getEarliestDueDate()

    internal fun getRecurringSchedulePlan(
        failedTemplateIds: Set<Long>,
        today: String = getCurrentDate()
    ): RecurringSchedulePlan = recurringRepository.getSchedulePlan(failedTemplateIds, today)

    /** Repairs stale due dates left behind when a recurring rule was changed. */
    @Suppress("UNUSED_PARAMETER")
    fun repairInvalidRecurringNextDueDates(today: String = getCurrentDate()): Int =
        recurringRepository.repairInvalidNextDueDates()

    /** Processes every ledger without changing which ledger the user has selected. */
    fun processDueRecurringRecordsForAllLedgers(today: String = getCurrentDate()): Int =
        processRecurringRecords(today, ledgerId = null).generated

    /** Generates all missed occurrences for the active ledger when the app returns to the foreground. */
    fun processDueRecurringRecords(today: String = getCurrentDate()): Int =
        processRecurringRecords(today, ledgerId = currentLedgerId()).generated

    internal fun processDueRecurringRecordsForWorker(today: String = getCurrentDate()): RecurringRunResult =
        processRecurringRecords(today, ledgerId = null)

    private fun processRecurringRecords(today: String, ledgerId: Long?): RecurringRunResult =
        recurringRepository.processDueRecords(today, ledgerId) { targetLedgerId ->
            val writer = recordWriter { targetLedgerId }
            return@processDueRecords { record -> writer.add(record) > 0L }
        }

    fun getRecordById(id: Long): Record? {
        val db = readableDatabase
        val record = getRecordByIdInternal(db, id)
        return record
    }

    private fun getRecordByIdInternal(db: SQLiteDatabase, id: Long): Record? =
        recordReadRepository.getById(db, id)

    fun deleteRecord(
        id: Long,
        deletedAtEpochMs: Long = System.currentTimeMillis(),
        expectedLedgerId: Long? = null
    ): RecordDeletionResult =
        AppDiagnostics.operation(DiagnosticEvent.RECORD_DELETE, { it.isSuccess }) {
            recordWriteRepository.delete(id, deletedAtEpochMs, RECORD_UNDO_WINDOW_MS, expectedLedgerId)
        }

    internal fun cleanupExpiredRecordAttachments() {
        val db = writableDatabase
        if (!db.inTransaction()) {
            recordWriteRepository.cleanupExpiredUndoAttachments(db, System.currentTimeMillis())
        }
    }

    private fun findCategoryId(
        db: SQLiteDatabase,
        name: String,
        type: Int,
        parentId: Long?,
        ledgerId: Long = 1L
    ): Long? {
        val selection = if (parentId == null) {
            "$COLUMN_CATEGORY_NAME = ? AND $COLUMN_CATEGORY_TYPE = ? AND $COLUMN_CATEGORY_PARENT_ID IS NULL"
        } else {
            "$COLUMN_CATEGORY_NAME = ? AND $COLUMN_CATEGORY_TYPE = ? AND $COLUMN_CATEGORY_PARENT_ID = ?"
        }
        val args = if (parentId == null) {
            arrayOf(name, type.toString())
        } else {
            arrayOf(name, type.toString(), parentId.toString())
        }
        return db.query(
            TABLE_CATEGORIES,
            arrayOf(COLUMN_CATEGORY_ID),
            selection,
            args,
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun undoRecordDeletion(
        token: RecordDeletionToken,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.RECORD_UNDO, { it }) { recordWriteRepository.undoDeletion(token, nowEpochMs) }

    private fun createRecordDeletionUndoValues(
        record: Record,
        token: RecordDeletionToken,
        balanceDelta: Double
    ): ContentValues {
        return ContentValues().apply {
            put(COLUMN_LEDGER_ID, requireNotNull(record.ledgerId))
            put(COLUMN_UNDO_TOKEN, token.value)
            put(COLUMN_UNDO_EXPIRES_AT, token.expiresAtEpochMs)
            put(COLUMN_UNDO_BALANCE_DELTA, requireNotNull(Money.toMinor(balanceDelta)))
            put(COLUMN_ID, record.id)
            put(COLUMN_DATE, record.date)
            put(COLUMN_AMOUNT, requireNotNull(Money.toMinor(record.amount)))
            put(COLUMN_CATEGORY, record.category)
            putNullable(COLUMN_RECORD_CATEGORY_ID, record.categoryId)
            putNullable(COLUMN_RECORD_CATEGORY_NAME_SNAPSHOT, record.categoryNameSnapshot)
            putNullable(COLUMN_RECORD_CATEGORY_PATH_SNAPSHOT, record.categoryPathSnapshot)
            put(COLUMN_TYPE, record.type)
            putNullable(COLUMN_DESCRIPTION, record.description)
            put(COLUMN_RECORD_FEE, requireNotNull(Money.toMinor(record.fee)))
            putNullable(COLUMN_RECORD_ASSET_ID, record.assetId)
            putNullable(COLUMN_RECORD_DESTINATION_ASSET_ID, record.destinationAssetId)
            putNullable(COLUMN_ASSET_SOURCE, record.assetSource)
            putNullable(COLUMN_PHOTO_URI, record.photoUri)
            putNullable(COLUMN_PHOTO_URIS, record.photoUris.joinToString(PHOTO_URI_SEPARATOR))
            put(COLUMN_SORT_ORDER, record.sortOrder)
        }
    }

    private fun deleteRecordPhotoUrisIfUnreferenced(
        db: SQLiteDatabase,
        record: Record,
        nowEpochMs: Long
    ): Boolean {
        var cleanupCompleted = true
        (record.photoUris + listOfNotNull(record.photoUri))
            .distinct()
            .filter(::isOwnedRecordPhotoUri)
            .forEach { photoUri ->
                val photoReference = "(photo_uri = ? OR instr('|' || COALESCE(photo_uris, '') || '|', " +
                    "'|' || ? || '|') > 0)"
                val stillReferenced = db.rawQuery(
                    "SELECT 1 FROM $TABLE_RECORDS WHERE $photoReference " +
                        "UNION ALL SELECT 1 FROM $TABLE_RECORD_DELETION_UNDO " +
                        "WHERE $COLUMN_UNDO_EXPIRES_AT > ? AND $photoReference LIMIT 1",
                    arrayOf(
                        photoUri, photoUri, nowEpochMs.toString(), photoUri, photoUri
                    )
                ).use { it.moveToFirst() }
                if (!stillReferenced) {
                    val uri = android.net.Uri.parse(photoUri)
                    val photoFile = ownedRecordPhotoFile(uri)
                    val deleted = photoFile != null && runCatching {
                        appContext.contentResolver.delete(uri, null, null) > 0 || !photoFile.exists()
                    }.getOrDefault(false)
                    if (!deleted) cleanupCompleted = false
                }
            }
        return cleanupCompleted
    }

    private fun isOwnedRecordPhotoUri(photoUri: String): Boolean =
        runCatching { ownedRecordPhotoFile(android.net.Uri.parse(photoUri)) != null }.getOrDefault(false)

    private fun ownedRecordPhotoFile(uri: android.net.Uri): java.io.File? {
        if (uri.scheme != "content" || uri.authority != "${appContext.packageName}.fileprovider") return null
        val pathSegments = uri.pathSegments
        if (pathSegments.size < 2 || pathSegments.first() != "record_photos") return null
        val root = java.io.File(appContext.filesDir, "record_photos").canonicalFile
        val file = java.io.File(root, pathSegments.drop(1).joinToString(java.io.File.separator)).canonicalFile
        return file.takeIf { it.path.startsWith(root.path + java.io.File.separator) }
    }

    private fun ContentValues.putNullable(columnName: String, value: String?) {
        if (value == null) putNull(columnName) else put(columnName, value)
    }

    private fun ContentValues.putNullable(columnName: String, value: Long?) {
        if (value == null) putNull(columnName) else put(columnName, value)
    }

    fun updateRecordSortOrder(recordId: Long, newSortOrder: Int) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COLUMN_SORT_ORDER, newSortOrder)
        }
        db.update(TABLE_RECORDS, values, "$COLUMN_ID = ?", arrayOf(recordId.toString()))
    }

    fun updateRecordsSortOrder(records: List<Record>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (record in records) {
                val values = ContentValues().apply {
                    put(COLUMN_SORT_ORDER, record.sortOrder)
                }
                db.update(TABLE_RECORDS, values, "$COLUMN_ID = ?", arrayOf(record.id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getCurrentDate(nowMillis: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return sdf.format(Date(nowMillis))
    }

    fun addCategory(category: Category): Long =
        AppDiagnostics.operation(DiagnosticEvent.CATEGORY_ADD, { it > 0 }) { categoryWriteRepository.add(category) }

    fun getRecordCategoryParents(type: Int): List<Category> =
        categoryWriteRepository.recordParents(getCategoriesByTypeInternal(readableDatabase, type))

    fun addLeafCategoryForRecord(category: Category, newParentName: String? = null, newParentIcon: String = "tabler_category"): Category =
        categoryWriteRepository.addForRecord(category, newParentName, newParentIcon)

    private fun categoryMergeRepository() = CategoryMergeRepository({ writableDatabase }) {
        CategoryHierarchySettingsHelper.getCategoryMaxDepth(appContext)
    }

    fun previewCategoryMerge(sourceId: Long, targetId: Long): CategoryMergePreview =
        categoryMergeRepository().preview(sourceId, targetId)

    fun mergeCategories(preview: CategoryMergePreview) {
        AppDiagnostics.operation(DiagnosticEvent.CATEGORY_MERGE, { true }) {
            categoryMergeRepository().merge(preview)
            com.example.cardtally.util.RecordCategoryOrderPreferences.remapMergedIds(appContext, preview.plan.aliases)
        }
    }

    fun previewLegacyCategoryMerge(): LegacyCategoryMergePreview =
        categoryMergeRepository().previewLegacyCategoryMerge()

    fun mergeLegacyCategories(expected: LegacyCategoryMergePreview) {
        AppDiagnostics.operation(DiagnosticEvent.CATEGORY_MERGE, { true }) {
            val aliases = categoryMergeRepository().mergeLegacyCategories(expected, ensureCurrentCatalog = { db ->
                categoryDefaultsSeeder.appendMissing(db, 1L, DefaultCategoryCatalog.entries)
            })
            try {
                com.example.cardtally.util.RecordCategoryOrderPreferences.remapMergedIds(appContext, aliases)
            } catch (error: Exception) {
                // SQLite aliases are durable and will replay on the next open.
                AppDiagnostics.event(DiagnosticEvent.DATABASE_OPEN, DiagnosticOutcome.FAILED, error = error)
            }
        }
    }

    internal fun appendV2CategoryCatalogForSchemaUpgrade(db: SQLiteDatabase) {
        categoryDefaultsSeeder.appendMissing(db, 1L, CategoryCatalogV2.entries)
    }

    fun updateCategorySortOrders(categoryIds: List<Long>) =
        categoryWriteRepository.updateSortOrders(categoryIds)

    private fun initializeCategorySortOrders(db: SQLiteDatabase) =
        categoryWriteRepository.initializeSortOrders(db)

    private fun initializeAssetSortOrders(db: SQLiteDatabase) {
        db.rawQuery(
            "SELECT $COLUMN_ASSET_ID FROM $TABLE_ASSETS ORDER BY $COLUMN_ASSET_NAME COLLATE NOCASE, $COLUMN_ASSET_ID",
            null
        ).use { cursor ->
            var order = 0
            while (cursor.moveToNext()) {
                db.update(
                    TABLE_ASSETS,
                    ContentValues().apply { put(COLUMN_ASSET_SORT_ORDER, order++) },
                    "$COLUMN_ASSET_ID = ?",
                    arrayOf(cursor.getLong(0).toString())
                )
            }
        }
    }

    fun getCategoriesByType(type: Int): List<Category> = categoryReadRepository.getByType(type)

    fun getCategoryTreeByType(type: Int): List<Category> {
        val db = readableDatabase
        ensureDefaultCategoriesForCurrentLedger(db)
        val categories = getCategoriesByTypeInternal(db, type)

        return CategoryTreeOrdering.order(categories)
    }

    private fun ensureDefaultCategoriesForCurrentLedger(db: SQLiteDatabase) {
        val hasCategories = db.rawQuery("SELECT 1 FROM $TABLE_CATEGORIES LIMIT 1", null).use { it.moveToFirst() }
        if (!hasCategories) {
            categoryDefaultsSeeder.seed(db, 1L)
        }
    }

    fun getLeafCategoriesByType(type: Int): List<Category> =
        categoryReadRepository.getLeavesByType(type)

    fun buildCategoryPathLabel(categoryId: Long): String? =
        categoryReadRepository.buildPathLabel(categoryId)

    fun getCategoryById(id: Long): Category? =
        categoryReadRepository.getById(readableDatabase, id)

    fun getAllCategories(): List<Category> {
        val db = readableDatabase
        val categories = mutableListOf<Category>()
        categories += getCategoriesByTypeInternal(db, 0)
        categories += getCategoriesByTypeInternal(db, 1)
        return categories
    }

    fun updateCategory(category: Category): Int =
        AppDiagnostics.operation(DiagnosticEvent.CATEGORY_EDIT, { it > 0 }) { categoryWriteRepository.update(category) }

    fun deleteCategory(id: Long) =
        AppDiagnostics.operation(DiagnosticEvent.CATEGORY_DELETE, { true }) { categoryWriteRepository.delete(id) }

    fun getTotalByType(type: Int): Double = Money.toMajorDouble(getTotalByTypeMinor(type))

    fun getTotalByTypeMinor(type: Int): Long = recordStatisticsRepository.totalByTypeMinor(type)

    fun getTotalByTypeAndDateRange(type: Int, startDate: String, endDate: String): Double =
        Money.toMajorDouble(getTotalByTypeAndDateRangeMinor(type, startDate, endDate))

    fun getTotalByTypeAndDateRangeMinor(type: Int, startDate: String, endDate: String): Long =
        recordStatisticsRepository.totalByTypeAndDateRangeMinor(type, startDate, endDate)

    fun getRecordsByDateRange(startDate: String, endDate: String): List<Record> =
        recordReadRepository.byDateRange(startDate, endDate)

    fun getRecordDateBounds(): Pair<String, String>? = recordReadRepository.dateBounds()

    fun getRecordsPage(
        startDate: String? = null,
        endDate: String? = null,
        keyword: String? = null,
        categoryId: Long? = null,
        after: RecordListCursor? = null,
        descendingWithinDate: Boolean = false,
        limit: Int = MAX_RECORD_QUERY_LIMIT
    ): RecordListPage = recordReadRepository.listPage(
        startDate, endDate, keyword, categoryId, after, descendingWithinDate, limit
    )

    fun getSearchAmountPage(
        startDate: String? = null,
        endDate: String? = null,
        keyword: String? = null,
        categoryId: Long? = null,
        after: SearchAmountCursor? = null,
        limit: Int = MAX_RECORD_QUERY_LIMIT
    ): SearchAmountPage = recordReadRepository.searchAmountPage(
        startDate, endDate, keyword, categoryId, after, limit
    )

    internal fun analyzeRecords(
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
    ): RecordReadRepository.AnalysisOutput = recordReadRepository.analyze(
        operation, measure, recordType, direction, startDate, endDate,
        compareStartDate, compareEndDate, categoryIds, assetIds, keyword,
        minAmountMinor, maxAmountMinor, scanLimit, resultLimit, cancellationSignal
    )

    fun getSearchTotals(
        startDate: String?, endDate: String?, keyword: String?, categoryId: Long?
    ): RecordSearchTotals = recordReadRepository.searchTotals(startDate, endDate, keyword, categoryId)

    /** Asset ID queries span every ledger that references the asset; name fallback stays ledger-scoped. */
    fun getAssetRecordsPage(
        assetId: Long?, assetSource: String?, after: RecordListCursor? = null
    ): RecordListPage = recordReadRepository.assetPage(assetId, assetSource, after)

    fun getTodayRecordsPage(
        todayDate: String = getCurrentDate(),
        after: RecordPageCursor? = null
    ): RecordPage = recordReadRepository.todayPage(todayDate, after)

    fun getRecordsByAssetSource(assetSource: String): List<Record> =
        recordReadRepository.byAssetSource(assetSource)

    fun getRecordsByAssetId(assetId: Long): List<Record> = recordReadRepository.byAssetId(assetId)

    /**
     * Every ledger that references [assetId], in every ledger — the asset-detail
     * history is a property of the asset id, not of the currently selected ledger.
     * Each row appears once even when the same asset is both source and
     * destination (a transfer to itself is still a single record).
     */
    fun getAllRecordsByAssetId(assetId: Long): List<Record> = recordReadRepository.allByAssetId(assetId)

    /** Ledger names keyed by id, for bulk provenance labels (one query, no N+1). */
    fun getLedgerNamesByIds(ledgerIds: Set<Long>): Map<Long, String> =
        ledgerReadRepository.getLedgerNamesByIds(ledgerIds)

    /** A ledger's ledger-row id, needed to flag "this row belongs to this ledger". */
    fun getLedgerIdForRecord(recordId: Long): Long? = ledgerReadRepository.getLedgerIdForRecord(recordId)

    /**
     * One row per distinct asset group (pool root). [rootLedgerId] and
     * [rootLedgerName] describe the owner; [memberLedgerIds] are the ledgers that
     * share the same pool, and [sameNameGroupCount] distinguishes identically
     * named groups without forcing the user to maintain group names.
     */
    data class AssetGroupDescriptor(
        val rootLedgerId: Long,
        val rootLedgerName: String,
        val memberLedgerIds: List<Long>,
        val memberLedgerNames: List<String>,
        val isMaster: Boolean,
        val assetCount: Int,
        val sameNameGroupCount: Int
    )

    /** Stable pool root of a ledger (follows shared-source chains, cycle-safe). */
    fun getAssetGroupRootId(ledgerId: Long): Long = assetPoolRootId(ledgerId)

    /** Ledgers that resolve to the same asset pool as [ledgerId], including itself. */
    fun getAssetGroupMemberIds(ledgerId: Long): List<Long> {
        val root = assetPoolRootId(ledgerId)
        return getLedgers().map { it.id }.filter { assetPoolRootId(it) == root }
    }

    /** Whether [ledgerId] owns the permanent master asset pool. */
    fun isMasterAssetGroup(ledgerId: Long): Boolean =
        assetPoolRootId(ledgerId) == getDefaultLedgerId()

    fun getAssetGroups(): List<AssetGroupDescriptor> {
        val ledgers = getLedgers()
        val masterId = getDefaultLedgerId()
        val grouped = ledgers.groupBy { assetPoolRootId(it.id) }
        // How many distinct groups share the same owner name; used only to tell
        // otherwise identical group labels apart in the picker.
        val groupNameCounts = HashMap<String, Int>()
        grouped.forEach { (rootId, members) ->
            val name = members.firstOrNull { it.id == rootId }?.name.orEmpty()
            groupNameCounts[name] = (groupNameCounts[name] ?: 0) + 1
        }
        return grouped
            .map { (rootId, members) ->
                val ordered = members.sortedBy { it.id }
                val rootName = ordered.firstOrNull { it.id == rootId }?.name.orEmpty()
                AssetGroupDescriptor(
                    rootLedgerId = rootId,
                    rootLedgerName = rootName,
                    memberLedgerIds = ordered.map { it.id },
                    memberLedgerNames = ordered.map { it.name },
                    isMaster = rootId == masterId,
                    assetCount = getLedgerAssetPoolAssetCount(rootId),
                    sameNameGroupCount = groupNameCounts[rootName] ?: 1
                )
            }
            .sortedWith(compareBy({ !it.isMaster }, { it.rootLedgerId }))
    }

    private fun getLedgerAssetPoolAssetCount(rootId: Long): Int {
        return readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_ASSETS WHERE $COLUMN_LEDGER_ID = ? AND $COLUMN_ASSET_IS_ARCHIVED = 0",
            arrayOf(rootId.toString())
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /**
     * Creates a ledger that either starts an empty independent asset group
     * ([sharedSourceLedgerId] null) or joins an existing group. Joining stores no
     * asset copies: the ledger references the group root, so the same asset ids
     * and balances are shared. The whole operation is one transaction, so a
     * failure leaves neither a ledger nor a half-written relationship behind.
     */
    fun createLedgerInAssetGroup(
        name: String,
        sharedSourceLedgerId: Long?,
        iconName: String = "tabler_book"
    ): Long? = ledgerWriteRepository.createLedgerInAssetGroup(name, sharedSourceLedgerId, iconName)

    enum class LedgerMergeFailure {
        NONE,
        SAME_LEDGER,
        MISSING_LEDGER,
        CROSS_GROUP,
        MASTER_AS_SOURCE
    }

    /** Validates an explicit source → target merge without writing anything. */
    fun validateLedgerMerge(sourceLedgerId: Long, targetLedgerId: Long): LedgerMergeFailure =
        ledgerWriteRepository.validateMerge(sourceLedgerId, targetLedgerId)

    fun mergeLedgerInto(sourceLedgerId: Long, targetLedgerId: Long): Boolean =
        ledgerWriteRepository.mergeLedgerInto(sourceLedgerId, targetLedgerId)

    /** Atomically merges all source ledgers into the retained target. */
    fun mergeLedgersInto(
        sourceLedgerIds: Set<Long>,
        targetLedgerId: Long,
        expectedRecordCounts: Map<Long, Int>? = null,
        expectedRecurringCounts: Map<Long, Int>? = null
    ): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.LEDGER_MERGE, { it }) {
            ledgerWriteRepository.mergeLedgersInto(
                sourceLedgerIds,
                targetLedgerId,
                expectedRecordCounts,
                expectedRecurringCounts
            ).also { merged ->
                if (merged) sourceLedgerIds.forEach {
                    com.example.cardtally.util.DefaultRecordAssetPreferences.clearLedger(appContext, it)
                }
            }
        }

    /** Legacy name-keyed query retained for callers that still need its old contract; ranking uses IDs. */
    fun getCategoryStatistics(type: Int): Map<String, Double> =
        recordStatisticsRepository.categoryStatistics(type)

    fun getCategoryStatisticsByDateRange(type: Int, startDate: String, endDate: String): Map<String, Double> =
        recordStatisticsRepository.categoryStatisticsByDateRange(type, startDate, endDate)

    fun getCategoryTotalsById(type: Int, startDate: String?, endDate: String?):
        List<CategoryTotal> =
        recordStatisticsRepository.categoryTotalsById(type, startDate, endDate)

    fun getTrendByDate(type: Int, startDate: String, endDate: String, byMonth: Boolean): Map<String, Long> =
        recordStatisticsRepository.trendByDate(type, startDate, endDate, byMonth)

    fun getDailyTotals(startDate: String, endDate: String): Map<String, DailyTotals> =
        recordStatisticsRepository.dailyTotals(startDate, endDate)

    fun getMonthlyStatistics(type: Int, year: Int): Map<String, Double> =
        recordStatisticsRepository.monthlyStatistics(type, year)

    fun addAsset(asset: Asset): Long =
        AppDiagnostics.operation(DiagnosticEvent.ASSET_ADD, { it > 0 }) { assetWriteRepository.add(asset) }

    /** Includes account-only balance events; ordinary bill queries/statistics remain unchanged. */
    fun getAssetHistoryPage(
        assetId: Long?, assetSource: String?, after: AssetHistoryCursor? = null,
        limit: Int = MAX_RECORD_QUERY_LIMIT,
        ledgerId: Long? = null
    ): AssetHistoryPage = assetHistoryRepository.page(assetId, assetSource, after, limit, ledgerId)

    /** Reads the requested restore pages consistently in one SQLite transaction. */
    fun getAssetHistoryPages(
        assetId: Long?, assetSource: String?, maxPages: Int,
        after: AssetHistoryCursor? = null,
        limit: Int = MAX_RECORD_QUERY_LIMIT,
        ledgerId: Long? = null
    ): AssetHistoryBatch = assetHistoryRepository.pages(assetId, assetSource, maxPages, after, limit, ledgerId)

    /** Includes historical ledger references even when today's effective account scope excludes them. */
    fun getAssetHistoryLedgers(assetId: Long): List<com.example.cardtally.model.Ledger> {
        if (assetId <= 0L) return emptyList()
        val name = (assetReadRepository.getActive(null) + assetReadRepository.getArchived())
            .firstOrNull { it.id == assetId }?.name ?: return emptyList()
        val ledgerIds = readableDatabase.rawQuery(
            "SELECT DISTINCT $COLUMN_LEDGER_ID FROM $TABLE_RECORDS WHERE " +
                "$COLUMN_RECORD_ASSET_ID = ? OR $COLUMN_RECORD_DESTINATION_ASSET_ID = ? OR " +
                "$COLUMN_ASSET_SOURCE = ? OR (COALESCE($COLUMN_RECORD_DESTINATION_ASSET_ID, 0) = 0 " +
                "AND $COLUMN_DESTINATION_ASSET_SOURCE = ?)",
            arrayOf(assetId.toString(), assetId.toString(), name, name)
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }
        return getLedgersIncludingArchived().filter { it.id in ledgerIds }
    }

    fun getAllAssets(ledgerId: Long? = null): List<Asset> =
        if (ledgerId == null || ledgerReadRepository.containsLedger(ledgerId)) {
            assetReadRepository.getActive(ledgerId)
        } else emptyList()

    fun getLedgerAvailableAssets(ledgerId: Long = currentLedgerId()): List<Asset> =
        if (ledgerReadRepository.containsLedger(ledgerId)) assetReadRepository.getActive(ledgerId) else emptyList()

    fun getLedgerAssetAllowList(ledgerId: Long): Set<Long>? =
        assetAvailabilityRepository.getLedgerAllowList(ledgerId)

    fun getAssetLedgerAllowList(assetId: Long): Set<Long>? =
        assetAvailabilityRepository.getAssetAllowList(assetId)

    fun isLedgerAssetScopeAll(ledgerId: Long): Boolean =
        assetAvailabilityRepository.isLedgerScopeAll(ledgerId)

    fun isAssetLedgerScopeAll(assetId: Long): Boolean =
        assetAvailabilityRepository.isAssetScopeAll(assetId)

    fun updateLedgerAssetAvailability(ledgerId: Long, allAssets: Boolean, assetIds: Set<Long>) {
        if (!ledgerReadRepository.containsLedger(ledgerId)) return
        assetAvailabilityRepository.updateLedgerPolicy(
            ledgerId,
            allAssets,
            assetIds,
            (getAllAssets() + getArchivedAssets()).mapTo(mutableSetOf()) { it.id }
        )
    }

    fun getLedgerIncludesFutureAssets(ledgerId: Long): Boolean =
        assetAvailabilityRepository.ledgerIncludesFutureAssets(ledgerId)

    fun getNewLedgerDefaultAssetIds(): Set<Long> =
        assetAvailabilityRepository.newLedgerDefaultAssetIds()

    fun previewLedgerAssetScope(
        ledgerId: Long,
        assetIds: Set<Long>,
        includeFuture: Boolean
    ): AssetAvailabilityChangePreview =
        assetAvailabilityRepository.previewLedgerScope(ledgerId, assetIds, includeFuture)

    fun previewNewLedgerAssetScope(
        assetIds: Set<Long>,
        includeFuture: Boolean
    ): NewLedgerAvailabilityPreview =
        assetAvailabilityRepository.previewNewLedgerScope(assetIds, includeFuture)

    /** Saves ledger identity and availability policy together after revision revalidation. */
    fun saveLedgerSettings(
        ledgerId: Long,
        name: String,
        iconName: String,
        preview: AssetAvailabilityChangePreview
    ): Boolean = AppDiagnostics.operation(DiagnosticEvent.LEDGER_EDIT, { it }) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (preview.ledgerId != ledgerId || preview.assetId != null ||
                !assetAvailabilityRepository.revisionMatches(db, preview.expectedRevision)
            ) return@operation false
            if (!ledgerWriteRepository.updateLedgerDetails(db, ledgerId, iconName, name.trim())) return@operation false
            if (!assetAvailabilityRepository.applyLedgerSettings(db, preview)) return@operation false
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    /** Creates the ledger and applies its optional scope in one transaction; creation never copies assets. */
    fun createLedgerWithSettings(
        name: String,
        iconName: String,
        preview: NewLedgerAvailabilityPreview
    ): Long? = AppDiagnostics.operation(DiagnosticEvent.LEDGER_ADD, { (it ?: 0L) > 0L }) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (!assetAvailabilityRepository.revisionMatches(db, preview.expectedRevision)) return@operation null
            val id = ledgerWriteRepository.addLedger(db, name.trim(), iconName = iconName)
            if (preview.hasChanges) {
                assetAvailabilityRepository.applyNewLedgerScope(db, id, preview.selectedIds, preview.includeFuture)
            }
            db.setTransactionSuccessful()
            id
        } finally {
            db.endTransaction()
        }
    }

    fun updateAssetLedgerAvailability(assetId: Long, allLedgers: Boolean, ledgerIds: Set<Long>) =
        assetAvailabilityRepository.updateAssetPolicy(
            assetId,
            allLedgers,
            ledgerIds,
            getLedgers().mapTo(mutableSetOf()) { it.id }
        )

    fun previewLedgerAssetAvailability(
        ledgerId: Long,
        allAssets: Boolean,
        assetIds: Set<Long>
    ): AssetAvailabilityChangePreview =
        assetAvailabilityRepository.previewLedgerChange(ledgerId, allAssets, assetIds)

    fun previewAssetLedgerAvailability(
        assetId: Long,
        allLedgers: Boolean,
        ledgerIds: Set<Long>
    ): AssetAvailabilityChangePreview =
        assetAvailabilityRepository.previewAssetChange(assetId, allLedgers, ledgerIds)

    /** The editor chooses existing ledgers separately from the default for new ones. */
    fun previewAssetLedgerScope(assetId: Long, ledgerIds: Set<Long>, includeFuture: Boolean) =
        assetAvailabilityRepository.previewAssetChange(assetId, false, ledgerIds, includeFuture)

    /** Returns false when any relevant policy/object changed after the preview was shown. */
    fun applyAssetAvailabilityChange(preview: AssetAvailabilityChangePreview): Boolean =
        assetAvailabilityRepository.applyChange(preview)

    fun getArchivedAssets(): List<Asset> = assetReadRepository.getArchived()

    fun archiveAsset(id: Long) =
        AppDiagnostics.operation(DiagnosticEvent.ASSET_ARCHIVE, { true }) { assetWriteRepository.archive(id) }

    fun unarchiveAsset(id: Long) =
        AppDiagnostics.operation(DiagnosticEvent.ASSET_UNARCHIVE, { it }) { assetWriteRepository.unarchive(id) }

    fun updateAsset(asset: Asset): Int =
        AppDiagnostics.operation(DiagnosticEvent.ASSET_EDIT, { it > 0 }) { assetWriteRepository.update(asset) }

    enum class AssetEditResult { SAVED, CONFLICT, FAILED }

    fun saveAssetEdit(asset: Asset, expectedBalanceMinor: Long): AssetEditResult =
        AppDiagnostics.operation(DiagnosticEvent.ASSET_EDIT, { it == AssetEditResult.SAVED }) {
            assetWriteRepository.update(asset, expectedBalanceMinor)
        }

    fun adjustAssetBalance(assetId: Long, newBalanceYuan: Double): Boolean {
        val minor = Money.toMinor(newBalanceYuan) ?: return false
        return AppDiagnostics.operation(DiagnosticEvent.ASSET_EDIT, { it }) {
            assetWriteRepository.adjustBalance(assetId, minor)
        }
    }

    fun setAssetPinned(id: Long, pinned: Boolean): Int = assetWriteRepository.setPinned(id, pinned)

    fun updateAssetSortOrder(assetIds: List<Long>): Boolean = assetWriteRepository.updateSortOrder(assetIds)

    fun deleteArchivedAsset(id: Long): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.ASSET_DELETE, { it }) { assetWriteRepository.deleteArchived(id) }

    fun deleteAsset(id: Long): Boolean =
        AppDiagnostics.operation(DiagnosticEvent.ASSET_DELETE, { it }) { assetWriteRepository.delete(id) }

    fun getAssetReferenceSummary(assetId: Long): AssetReferenceSummary {
        val db = readableDatabase
        val asset = (assetReadRepository.getActive(null) + assetReadRepository.getArchived())
            .firstOrNull { it.id == assetId }
        if (asset == null) {
            return AssetReferenceSummary(
                assetId, 0, 0, 0, emptySet(), emptySet(), emptySet(), emptySet(),
                archived = false, deletionBlockReason = AssetDeletionBlockReason.MISSING
            )
        }
        val now = System.currentTimeMillis()
        val billCount = db.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_RECORDS WHERE $COLUMN_RECORD_ASSET_ID = ? OR " +
                "$COLUMN_RECORD_DESTINATION_ASSET_ID = ? OR $COLUMN_ASSET_SOURCE = ? OR " +
                "(COALESCE($COLUMN_RECORD_DESTINATION_ASSET_ID, 0) = 0 AND $COLUMN_DESTINATION_ASSET_SOURCE = ?)",
            arrayOf(assetId.toString(), assetId.toString(), asset.name, asset.name)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val undoCount = db.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_RECORD_DELETION_UNDO WHERE " +
                "($COLUMN_RECORD_ASSET_ID = ? OR $COLUMN_RECORD_DESTINATION_ASSET_ID = ? OR " +
                "$COLUMN_ASSET_SOURCE = ? OR (COALESCE($COLUMN_RECORD_DESTINATION_ASSET_ID, 0) = 0 " +
                "AND $COLUMN_DESTINATION_ASSET_SOURCE = ?)) AND $COLUMN_UNDO_EXPIRES_AT > ?",
            arrayOf(assetId.toString(), assetId.toString(), asset.name, asset.name, now.toString())
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val recurringCount = db.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_RECURRING_RECORDS WHERE " +
                "$COLUMN_RECURRING_ASSET_ID = ? OR $COLUMN_RECURRING_DESTINATION_ASSET_ID = ? " +
                "OR $COLUMN_RECURRING_ASSET_SOURCE = ? OR $COLUMN_RECURRING_DESTINATION_ASSET_SOURCE = ?",
            arrayOf(assetId.toString(), assetId.toString(), asset.name, asset.name)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val defaultExpenseIds = com.example.cardtally.util.DefaultRecordAssetPreferences
            .referencingLedgerIds(appContext, assetId, forIncome = false)
        val defaultIncomeIds = com.example.cardtally.util.DefaultRecordAssetPreferences
            .referencingLedgerIds(appContext, assetId, forIncome = true)
        val availableLedgerIds = getLedgers().asSequence()
            .map { it.id }
            .filter { isAssetAvailable(it, assetId) }
            .toSet()
        val historicalLedgerIds = mutableSetOf<Long>()
        db.rawQuery(
            "SELECT $COLUMN_LEDGER_ID FROM $TABLE_RECORDS WHERE $COLUMN_RECORD_ASSET_ID = ? " +
                "OR $COLUMN_RECORD_DESTINATION_ASSET_ID = ? OR $COLUMN_ASSET_SOURCE = ? " +
                "OR (COALESCE($COLUMN_RECORD_DESTINATION_ASSET_ID, 0) = 0 AND $COLUMN_DESTINATION_ASSET_SOURCE = ?) UNION " +
                "SELECT $COLUMN_LEDGER_ID FROM $TABLE_RECORD_DELETION_UNDO WHERE " +
                "($COLUMN_RECORD_ASSET_ID = ? OR $COLUMN_RECORD_DESTINATION_ASSET_ID = ? OR " +
                "$COLUMN_ASSET_SOURCE = ? OR (COALESCE($COLUMN_RECORD_DESTINATION_ASSET_ID, 0) = 0 " +
                "AND $COLUMN_DESTINATION_ASSET_SOURCE = ?)) " +
                "AND $COLUMN_UNDO_EXPIRES_AT > ? UNION " +
                "SELECT $COLUMN_LEDGER_ID FROM $TABLE_RECURRING_RECORDS WHERE " +
                "$COLUMN_RECURRING_ASSET_ID = ? OR $COLUMN_RECURRING_DESTINATION_ASSET_ID = ? " +
                "OR $COLUMN_RECURRING_ASSET_SOURCE = ? OR $COLUMN_RECURRING_DESTINATION_ASSET_SOURCE = ?",
            arrayOf(
                assetId.toString(), assetId.toString(), asset.name, asset.name,
                assetId.toString(), assetId.toString(), asset.name, asset.name, now.toString(),
                assetId.toString(), assetId.toString(), asset.name, asset.name
            )
        ).use { cursor ->
            while (cursor.moveToNext()) cursor.getLong(0).takeIf { it > 0L }?.let(historicalLedgerIds::add)
        }
        val reason = when {
            !asset.isArchived -> AssetDeletionBlockReason.NOT_ARCHIVED
            billCount > 0 -> AssetDeletionBlockReason.REFERENCED_BY_BILLS
            undoCount > 0 -> AssetDeletionBlockReason.REFERENCED_BY_UNDO
            recurringCount > 0 -> AssetDeletionBlockReason.REFERENCED_BY_RECURRING
            defaultExpenseIds.isNotEmpty() || defaultIncomeIds.isNotEmpty() -> AssetDeletionBlockReason.USED_AS_DEFAULT
            else -> null
        }
        return AssetReferenceSummary(
            assetId = assetId,
            billReferenceCount = billCount,
            validUndoReferenceCount = undoCount,
            recurringReferenceCount = recurringCount,
            defaultExpenseLedgerIds = defaultExpenseIds,
            defaultIncomeLedgerIds = defaultIncomeIds,
            availableLedgerIds = availableLedgerIds,
            historicalLedgerIds = historicalLedgerIds,
            archived = asset.isArchived,
            deletionBlockReason = reason
        )
    }

    private fun clearAssetAvailabilityLinks(db: SQLiteDatabase, assetId: Long) {
        db.delete("ledger_asset_override", "asset_id = ?", arrayOf(assetId.toString()))
        db.delete("ledger_asset_allow", "asset_id = ?", arrayOf(assetId.toString()))
        db.delete("asset_ledger_allow", "asset_id = ?", arrayOf(assetId.toString()))
        db.delete("asset_ledger_policy", "asset_id = ?", arrayOf(assetId.toString()))
    }

    private fun archivedAssetIsReferenced(db: SQLiteDatabase, assetId: Long, assetName: String): Boolean {
        // Retain the legacy source-name protection while also covering both IDs and legacy destinations.
        val match = "$COLUMN_RECORD_ASSET_ID = ? OR $COLUMN_RECORD_DESTINATION_ASSET_ID = ? OR " +
            "$COLUMN_ASSET_SOURCE = ? OR (COALESCE($COLUMN_RECORD_DESTINATION_ASSET_ID, 0) = 0 " +
            "AND $COLUMN_DESTINATION_ASSET_SOURCE = ?)"
        val args = arrayOf(assetId.toString(), assetId.toString(), assetName, assetName)
        val referencedByRecordsOrUndo = db.rawQuery(
            "SELECT 1 FROM $TABLE_RECORDS WHERE $match UNION ALL " +
                "SELECT 1 FROM $TABLE_RECORD_DELETION_UNDO WHERE ($match) AND $COLUMN_UNDO_EXPIRES_AT > ? LIMIT 1",
            args + args + System.currentTimeMillis().toString()
        ).use { it.moveToFirst() }
        if (referencedByRecordsOrUndo) return true
        val referencedByRecurring = db.rawQuery(
            "SELECT 1 FROM $TABLE_RECURRING_RECORDS WHERE " +
                "$COLUMN_RECURRING_ASSET_ID = ? OR $COLUMN_RECURRING_DESTINATION_ASSET_ID = ? " +
                "OR $COLUMN_RECURRING_ASSET_SOURCE = ? OR $COLUMN_RECURRING_DESTINATION_ASSET_SOURCE = ? LIMIT 1",
            arrayOf(
                assetId.toString(), assetId.toString(), assetName, assetName
            )
        ).use { it.moveToFirst() }
        if (referencedByRecurring) return true
        return com.example.cardtally.util.DefaultRecordAssetPreferences
            .referencingLedgerIds(appContext, assetId, forIncome = false).isNotEmpty() ||
            com.example.cardtally.util.DefaultRecordAssetPreferences
                .referencingLedgerIds(appContext, assetId, forIncome = true).isNotEmpty()
    }

    private fun assetNameIsReferenced(db: SQLiteDatabase, assetName: String): Boolean {
        val cursor = db.rawQuery(
            "SELECT 1 FROM (" +
                "SELECT $COLUMN_ASSET_SOURCE FROM $TABLE_RECORDS WHERE $COLUMN_ASSET_SOURCE = ? " +
                "UNION ALL " +
                "SELECT $COLUMN_ASSET_SOURCE FROM $TABLE_RECORD_DELETION_UNDO " +
                "WHERE $COLUMN_ASSET_SOURCE = ? AND $COLUMN_UNDO_EXPIRES_AT > ?" +
                ") LIMIT 1",
            arrayOf(assetName, assetName, System.currentTimeMillis().toString())
        )
        return cursor.use { it.moveToFirst() }
    }

    fun getTotalAssets(): Double = Money.toMajorDouble(getTotalAssetsMinor())

    fun getTotalAssetsMinor(): Long {
        val db = readableDatabase
        val total = db.rawQuery(
            "SELECT COALESCE(SUM($COLUMN_ASSET_AMOUNT), 0) FROM $TABLE_ASSETS " +
                "WHERE ${assetScope()} AND $COLUMN_ASSET_IS_ARCHIVED = 0 AND $COLUMN_ASSET_INCLUDE_IN_TOTAL = 1",
            null
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
        db.close()
        return total
    }

    fun addAiChatSession(
        title: String,
        createdAt: Long = System.currentTimeMillis(),
        updatedAt: Long = 0L
    ): Long = aiChatRepository.addSession(title, createdAt, updatedAt, currentLedgerId())

    /** Creates a session and its first user message atomically; blank sessions never reach SQLite. */
    fun addAiChatSessionWithFirstMessage(title: String, message: AiChatMessage): AiChatMessage {
        require(title.isNotBlank())
        require(message.sessionId <= 0L && message.role == AiChatRole.USER)
        val targetLedgerId = currentLedgerId()
        require(
            LedgerSession.getCurrentId(appContext) == targetLedgerId &&
                getLedgers().any { it.id == targetLedgerId }
        )
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(
                currentLedgerId() == targetLedgerId &&
                    LedgerSession.getCurrentId(appContext) == targetLedgerId
            )
            val createdAt = message.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val sessionId = aiChatRepository.addSession(
                title.trim(),
                createdAt,
                0L,
                targetLedgerId
            )
            check(sessionId > 0L) { "Could not create AI chat session" }
            val scopedMessage = message.copy(sessionId = sessionId, createdAt = createdAt)
            val messageId = aiChatRepository.addMessage(scopedMessage)
            check(messageId > 0L) { "Could not persist first AI chat message" }
            db.setTransactionSuccessful()
            return scopedMessage.copy(id = messageId)
        } finally {
            db.endTransaction()
        }
    }

    fun getAiChatSessions(archived: Boolean = false): List<AiChatSession> =
        aiChatRepository.getSessions(archived)
            .filter { it.ledgerId == null || it.ledgerId == currentLedgerId() }

    /** Cross-ledger drawer read model; callers must still scope every mutation to its ledger. */
    fun getAiChatSessionPreviews(archived: Boolean = false): List<AiChatSessionPreview> =
        aiChatRepository.getSessionPreviews(archived)

    fun getAiChatSessionAcrossLedgers(sessionId: Long): AiChatSession? =
        aiChatRepository.getSessionById(sessionId)

    fun archiveAiChatSession(id: Long, archivedAt: Long = System.currentTimeMillis()): Boolean =
        aiChatRepository.archiveSession(id, currentLedgerId(), archivedAt)

    fun unarchiveAiChatSession(id: Long, restoredAt: Long = System.currentTimeMillis()): Boolean =
        aiChatRepository.unarchiveSession(id, currentLedgerId(), restoredAt)

    fun archiveEligibleAiChatSessions(
        nowMillis: Long,
        retentionDays: Int,
        protectedSessionIds: Set<Long>
    ): Int = aiChatRepository.archiveEligibleSessions(nowMillis, retentionDays, protectedSessionIds)

    fun bindAiChatSession(id: Long, ledgerId: Long): Boolean {
        require(getLedgers().any { it.id == ledgerId })
        return writableDatabase.update(TABLE_AI_CHAT_SESSIONS,
            ContentValues().apply { put("ledger_id", ledgerId) },
            "id = ? AND ledger_id IS NULL", arrayOf(id.toString())) == 1
    }

    fun getAiChatSessionById(id: Long): AiChatSession? = aiChatRepository.getSessionById(id)
        ?.takeIf { it.ledgerId == null || it.ledgerId == currentLedgerId() }

    fun updateAiChatSessionTitle(
        id: Long,
        title: String
    ): Int = if (getAiChatSessionById(id) != null) aiChatRepository.updateSessionTitle(id, title) else 0

    fun addAiChatMessage(message: AiChatMessage): Long {
        require(getAiChatSessionById(message.sessionId)?.ledgerId == currentLedgerId())
        return aiChatRepository.addMessage(message)
    }

    fun updateAiChatMessage(message: AiChatMessage): Int {
        require(getAiChatSessionById(message.sessionId)?.ledgerId == currentLedgerId())
        return aiChatRepository.updateMessage(message)
    }

    /** Same-connection update used inside the existing write transaction; never opens a nested transaction. */
    internal fun updateAiChatMessageInTransaction(db: SQLiteDatabase, message: AiChatMessage): Int {
        if (message.id <= 0L || message.sessionId <= 0L) return 0
        val sessionLedger = db.rawQuery(
            "SELECT ledger_id FROM $TABLE_AI_CHAT_SESSIONS WHERE id = ?",
            arrayOf(message.sessionId.toString())
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }
        if (sessionLedger != currentLedgerId()) return 0
        return aiChatRepository.updateMessage(db, message)
    }

    fun getAiChatMessages(sessionId: Long): List<AiChatMessage> =
        if (getAiChatSessionById(sessionId) != null) aiChatRepository.getMessages(sessionId) else emptyList()

    /** Deletes a session and its local-only sent-image thumbnails. */
    fun deleteAiChatSession(sessionId: Long): Boolean {
        if (getAiChatSessionById(sessionId) == null) return false
        // Wait out any in-flight DB bind under the coordinator lock, then cancel unbound writes
        // and read the final committed token set before deleting files.
        AiChatThumbnailCoordinator.cancelPendingForSession(sessionId)
        val tokens = aiChatRepository.getMessages(sessionId)
            .mapNotNull { it.localThumbnail }.distinct()
        val deleted = aiChatRepository.deleteSession(sessionId, currentLedgerId())
        if (deleted) tokens.forEach { AiChatThumbnailStore.delete(appContext, it) }
        return deleted
    }

    fun getAllAiChatLocalThumbnailTokens(): Set<String> =
        aiChatRepository.getLocalThumbnailTokens()

    fun cleanupAiChatThumbnailOrphans() {
        AiChatThumbnailStore.cleanupOrphans(appContext, aiChatRepository.getLocalThumbnailTokens())
    }
}
