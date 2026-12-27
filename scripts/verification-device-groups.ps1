# Every androidTest class must appear exactly once. The runner executes these
# groups serially against the isolated verification application.
$deviceTestGroups = @(
    @{ Name = 'agent'; Expected = 107; TimeoutSeconds = 120; Classes = @(
        'com.example.cardtally.AgentLayoutIsolationTest',
        'com.example.cardtally.AgentReasoningMessageTest',
        'com.example.cardtally.AgentSendLifecycleTest',
        'com.example.cardtally.AiSessionEntryTest'
    ) },
    @{ Name = 'amount-render'; Expected = 10; TimeoutSeconds = 120; Classes = @(
        'com.example.cardtally.AmountKeypadRenderTest',
        'com.example.cardtally.EntryAmountLayoutTest',
        'com.example.cardtally.AssetExclusionBadgeTest'
    ) },
    @{ Name = 'ledger-form'; Expected = 18; TimeoutSeconds = 210; Classes = @(
        'com.example.cardtally.LedgerSetupFormTest',
        'com.example.cardtally.LedgerManagementFragmentTest'
    ) },
    @{ Name = 'main-layout'; Expected = 45; TimeoutSeconds = 300; Classes = @(
        'com.example.cardtally.AiNavigationStyleTest',
        'com.example.cardtally.AppDialogsContractTest',
        'com.example.cardtally.AssetHistoryAdapterTest',
        'com.example.cardtally.AssetRecordsRefreshTest',
        'com.example.cardtally.MainActivityFabLayoutTest',
        'com.example.cardtally.MainActivityThemeApplicationTest',
        'com.example.cardtally.LedgerMonthPagerTest',
        'com.example.cardtally.RecordPresentationTest',
        'com.example.cardtally.StatisticsPeriodUiTest'
    ) },
    @{ Name = 'record-layout'; Expected = 12; TimeoutSeconds = 150; Classes = @('com.example.cardtally.QuickRecordLayoutTest') },
    @{ Name = 'record-sheets'; Expected = 5; TimeoutSeconds = 120; Classes = @(
        'com.example.cardtally.RecordAssetSelectionMemoryTest',
        'com.example.cardtally.RecordSheetInteractionTest',
        'com.example.cardtally.RecurringEntryLayoutTest'
    ) },
    @{ Name = 'screen-state'; Expected = 11; TimeoutSeconds = 150; Classes = @(
        'com.example.cardtally.RecordRowLayoutMeasurementTest',
        'com.example.cardtally.state.ScreenStateBundleTest'
    ) },
    @{ Name = 'asset-groups'; Expected = 42; TimeoutSeconds = 180; Classes = @(
        'com.example.cardtally.database.AssetBalanceHistoryTest',
        'com.example.cardtally.database.DatabaseHelperAssetGroupTest',
        'com.example.cardtally.database.DatabaseHelperLedgerArchiveTest',
        'com.example.cardtally.database.DatabaseHelperNegativeAssetTest'
    ) },
    @{ Name = 'category-db'; Expected = 24; TimeoutSeconds = 150; Classes = @(
        'com.example.cardtally.CategoryEditorSheetTest',
        'com.example.cardtally.database.CategoryManualMergeTest',
        'com.example.cardtally.database.CategoryLegacyMergeTest',
        'com.example.cardtally.database.CategoryDefaultsCompletionTest',
        'com.example.cardtally.database.DatabaseHelperCategoryTreeTest',
        'com.example.cardtally.database.DatabaseHelperRecursiveCategoryQueryTest',
        'com.example.cardtally.database.DatabaseHelperRecursiveCategoryMigrationTest',
        'com.example.cardtally.database.DatabaseHelperBetaSchemaTest',
        'com.example.cardtally.database.DatabaseSchemaUpgradeManagerTest'
    ) },
    @{ Name = 'record-db'; Expected = 39; TimeoutSeconds = 210; Classes = @(
        'com.example.cardtally.RecordArchivedAssetEditTest',
        'com.example.cardtally.database.DatabaseHelperRecordDeletionTest',
        'com.example.cardtally.database.DatabaseHelperTransferFeeTest',
        'com.example.cardtally.ai.AiRecordEngineTest'
    ) },
    @{ Name = 'session-recurring-db'; Expected = 44; TimeoutSeconds = 210; Classes = @(
        'com.example.cardtally.database.DatabaseHelperAgentChatSessionTest',
        'com.example.cardtally.database.DataTransferManagerTest',
        'com.example.cardtally.database.DatabaseHelperRecurringRecordTest',
        'com.example.cardtally.database.RecurringAccountAvailabilityTest'
    ) },
    @{ Name = 'ledger-db'; Expected = 10; TimeoutSeconds = 120; Classes = @(
        'com.example.cardtally.database.DatabaseHelperLedgerAggregationContractTest',
        'com.example.cardtally.database.DatabaseHelperTodayRecordsPagingTest'
    ) },
    @{ Name = 'backup-db'; Expected = 38; TimeoutSeconds = 240; Classes = @(
        'com.example.cardtally.util.BackupArchiveManagerTest',
        'com.example.cardtally.util.BackupRecordBalanceMergeTest'
    ) },
    @{ Name = 'preferences'; Expected = 22; TimeoutSeconds = 120; Classes = @(
        'com.example.cardtally.util.AiAssistantSettingsHelperTest',
        'com.example.cardtally.util.CategoryHierarchySettingsHelperTest',
        'com.example.cardtally.util.LedgerUxPreferencesTest',
        'com.example.cardtally.util.RecordEntryModePreferencesTest',
        'com.example.cardtally.util.ThemeHelperTest'
    ) }
)
