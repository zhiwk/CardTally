package com.example.cardtally.util

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.R
import com.example.cardtally.ai.AiContextPolicy
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.database.RecurringProgress
import com.example.cardtally.database.RecurringSaveResult
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import com.example.cardtally.model.Record
import com.example.cardtally.model.RecurringRecord
import com.example.cardtally.util.LedgerSession
import org.json.JSONObject
import com.example.cardtally.testing.ForegroundHostRule
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.testing.StageDiagnosticInputStream
import com.example.cardtally.testing.StageDiagnosticOutputStream
import com.example.cardtally.testing.TestLifecycleDiagnostics
import com.example.cardtally.testing.TestLifecycleDiagnosticsRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

@RunWith(AndroidJUnit4::class)
class BackupArchiveManagerTest {
    private val diagnosticsRule = TestLifecycleDiagnosticsRule("backup-archive-manager.log")
    private val foregroundHostRule = ForegroundHostRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(diagnosticsRule).around(foregroundHostRule)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val password = "test-backup-password".toCharArray()

    @Before fun setUp() {
        mark("before:start")
        IsolatedTestGuard.requireIsolatedBuild()
        resetInstallation()
        mark("before:done")
    }

    @After fun tearDown() {
        mark("after:start")
        if (IsolatedTestGuard.isIsolatedBuild) resetInstallation()
        mark("after:done")
    }

    @Test fun legacyInspectionCanBeDiscardedWithoutApplyingDataOrSettings() {
        val manager = BackupArchiveManager(context)
        val prefs = context.getSharedPreferences("legacy_inspection_test", 0)
        prefs.edit().putBoolean("enabled", false).commit()
        try {
            val json = """{"format":"cardtally-json","version":1,
                "tables":{"ledgers":[{"id":1,"name":"Legacy ledger"}],
                    "assets":[{"id":1,"ledger_id":1,"name":"Legacy wallet","amount":1234,"type":0}]},
                "preferences":{"legacy_inspection_test":{"enabled":true}}}"""
            fun inspect() = json.byteInputStream().buffered().use { manager.inspectLocal(it) }
            assertTrue(inspect() is BackupArchiveManager.LocalBackup.Legacy)
            assertTrue(!context.getDatabasePath("CardTally.db").exists())
            assertEquals(0, count("assets"))
            assertTrue(!prefs.getBoolean("enabled", false))
            val approved = inspect() as BackupArchiveManager.LocalBackup.Legacy
            assertEquals(1, manager.mergeLegacy(approved).assets)
            assertEquals(1, count("assets"))
            assertTrue(prefs.getBoolean("enabled", false))
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test fun unrelatedOrMalformedFilesNeverBecomeLegacyMergeCandidates() {
        val manager = BackupArchiveManager(context)
        val header = """"format":"cardtally-json","version":1"""
        val inputs = listOf("", "not a backup", "{}", """{"tables":{"assets":[]}}""",
            """{$header,"tables":{"assets":[]}}""",
            """{$header,"tables":{"ledgers":[]}}""",
            """{"format":"cardtally-json","version":2,"tables":{"assets":[]}}""",
            """{$header,"tables":{}}""", """{$header,"tables":{"unknown":[]}}""",
            """{$header,"tables":{"assets":{}}}""", """{$header,"tables":{"assets":[1]}}""",
            """{$header,"tables":{"assets":[]}} trailing""")
        inputs.forEachIndexed { index, input ->
            assertThrows("legacy input[$index] was accepted", Exception::class.java) {
                input.byteInputStream().buffered().use { manager.inspectLocal(it) }
            }
        }
    }

    @Test fun cloudPreviewAndConfirmationOnlyWarnForActualBalanceConflicts() {
        for (count in listOf(0, 1, 3)) {
            val result = BackupArchiveManager.MergeResult(0, 0, 5, 0, 0, 0, 0,
                skipped = 7, different = 2, balanceConflicts = count)
            val confirmation = context.getString(R.string.cloud_merge_confirmation)
            val notice = if (count == 0) "" else "\n" + context.resources.getQuantityString(
                R.plurals.backup_overwrite_notice, count, count)
            assertEquals(confirmation + notice, context.cloudRestoreText(result))
            val events = context.getString(R.string.settings_backup_balance_events, 0)
            assertTrue(context.backupPreviewText(result).endsWith(events + notice))
        }
    }

    @Test fun legacyPreferenceTypesAreCheckedBeforeInspectionAndBeforeAnyWrites() {
        val manager = BackupArchiveManager(context)
        val root = JSONObject("""{"format":"cardtally-json","version":1,
            "tables":{"ledgers":[{"id":1,"name":"Wallet ledger"}],
                "assets":[{"id":1,"ledger_id":1,"name":"Wallet","amount":1234,"type":0}]}}""")
        val invalid = listOf(
            Triple("ai_assistant_settings_prefs", "ai_assistant_enabled", "false"),
            Triple("ai_assistant_settings_prefs", "active_session_id", "1"),
            Triple("ai_assistant_settings_prefs", "compression_target_tokens", "20000"),
            Triple("ai_assistant_settings_prefs", "auto_archive_enabled", "false"),
            Triple("ai_assistant_settings_prefs", "auto_archive_days", "30"),
            Triple("ai_assistant_settings_prefs", "thinking_effort", false),
            Triple("ai_assistant_settings_prefs", "text_directory_consent_state", "granted"),
            Triple("ai_assistant_settings_prefs", "text_directory_consent_scope", "scope"),
            Triple("ledger_session", "current_ledger_id", 1.5),
            Triple("theme_prefs", "theme_mode", 2147483648L),
            Triple("language_prefs", "app_language", false),
            Triple("quick_add_prefs", "quick_add_enabled", 1),
            Triple("quick_add_prefs", "startup_destination", true),
            Triple("record_category_order_prefs", "order", org.json.JSONArray())
        )
        val approved = root.toString().byteInputStream().buffered().use {
            manager.inspectLocal(it) as BackupArchiveManager.LocalBackup.Legacy
        }
        invalid.forEach { (name, key, value) ->
            val preferences = JSONObject().put(name, JSONObject().put(key, value))
            root.put("preferences", preferences)
            assertThrows(IllegalArgumentException::class.java) {
                root.toString().byteInputStream().buffered().use { manager.inspectLocal(it) }
            }
            approved.root.put("preferences", preferences)
            assertThrows(IllegalArgumentException::class.java) { manager.mergeLegacy(approved) }
        }
        assertEquals(0, count("assets"))

        // Both the legacy boolean and the new startup string stay valid and restorable.
        val quickAddPrefs = context.getSharedPreferences("quick_add_prefs", 0)
        val oldStartup = quickAddPrefs.all["startup_destination"]
        val oldQuickAdd = quickAddPrefs.all["quick_add_enabled"]
        try {
            quickAddPrefs.edit().clear().commit()
            val validRoot = JSONObject("""{"format":"cardtally-json","version":1,
                "tables":{"ledgers":[{"id":1,"name":"Ledger"}],"assets":[]},
                "preferences":{"quick_add_prefs":{
                    "quick_add_enabled":true,"startup_destination":"add_record"}}}""")
            val validApproved = validRoot.toString().byteInputStream().buffered().use {
                manager.inspectLocal(it) as BackupArchiveManager.LocalBackup.Legacy
            }
            manager.mergeLegacy(validApproved)
            assertEquals(true, quickAddPrefs.getBoolean("quick_add_enabled", false))
            assertEquals("add_record", quickAddPrefs.getString("startup_destination", null))
        } finally {
            quickAddPrefs.edit().apply {
                if (oldStartup == null) remove("startup_destination") else putString("startup_destination", oldStartup as String)
                if (oldQuickAdd == null) remove("quick_add_enabled") else putBoolean("quick_add_enabled", oldQuickAdd as Boolean)
            }.commit()
        }
    }

    @Test fun legacyBackupWithOldRetainedTargetPreferenceRestoresAndAutoTargetIgnoresIt() {
        val manager = BackupArchiveManager(context)
        val root = JSONObject("""{"format":"cardtally-json","version":1,
            "tables":{"ledgers":[{"id":1,"name":"Ledger"}],"assets":[]},
            "preferences":{"ai_assistant_settings_prefs":{
                "context_window_tokens":64000,
                "compression_trigger_percent":70,
                "compression_target_tokens":20000}}}""")
        val approved = root.toString().byteInputStream().buffered().use {
            manager.inspectLocal(it) as BackupArchiveManager.LocalBackup.Legacy
        }
        manager.mergeLegacy(approved)
        val prefs = context.getSharedPreferences("ai_assistant_settings_prefs", 0)
        assertEquals(20_000, prefs.getInt("compression_target_tokens", 0))
        assertEquals(AiContextSettings(64_000, 70), AiAssistantSettingsHelper.getContextSettings(context))
        assertEquals(29_866L, AiContextPolicy.targetTokens(AiContextSettings(64_000, 70)))
    }

    @Test fun typedAndLegacyTransfersCannotRestoreDirectoryAuthorization() {
        val payload = """{"format":"cardtally-json","version":1,
            "tables":{"ledgers":[{"id":1,"name":"Ledger"}],"assets":[]},
            "preferences":{"ai_assistant_settings_prefs":{
                "text_directory_consent_state":"granted",
                "text_directory_consent_scope":"forged-scope"}}}"""
        assertThrows(IllegalArgumentException::class.java) {
            DataTransferManager.parseLegacyBackup(payload)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupArchiveManager(context).inspectLocal(java.io.BufferedInputStream(payload.byteInputStream()))
        }
    }

    @Test fun legacyIntegerLiteralsRestoreKnownIntAndLongTypesEvenOnFreshInstall() {
        val settings = context.getSharedPreferences("cardtally_preferences", 0)
        val ledger = context.getSharedPreferences("ledger_session", 0)
        val oldWeek = settings.all["week_start_day"] as? Int
        val oldLedger = ledger.all["current_ledger_id"] as? Long
        try {
            settings.edit().remove("week_start_day").commit()
            ledger.edit().remove("current_ledger_id").commit()
            DataTransferManager(context).use {
                it.importJson("""{"format":"cardtally-json","version":1,
                    "tables":{"ledgers":[{"id":1,"name":"Ledger"}],"assets":[]},
                    "preferences":{"cardtally_preferences":{"week_start_day":2},
                    "ledger_session":{"current_ledger_id":7}}}""")
            }
            assertEquals(2, settings.getInt("week_start_day", 0))
            assertEquals(7L, ledger.getLong("current_ledger_id", 0))
        } finally {
            settings.edit().apply {
                if (oldWeek == null) remove("week_start_day") else putInt("week_start_day", oldWeek)
            }.commit()
            ledger.edit().apply {
                if (oldLedger == null) remove("current_ledger_id") else putLong("current_ledger_id", oldLedger)
            }.commit()
        }
    }

    @Test fun swappedArchiveCannotUseZeroConflictApprovalForZipOrEncryptedBackup() {
        val manager = BackupArchiveManager(context)
        DatabaseHelper(context).use { it.addAsset(Asset(name = "Wallet", amount = 100.0)) }
        val zip = zipManifest { }
        val encrypted = backup()
        DatabaseHelper(context).use { it.addAsset(Asset(name = "Extra", amount = 5.0)) }
        val replacements = listOf(zip to zipManifest { }, encrypted to backup())
        replacements.forEach { (original, replacement) ->
            resetInstallation()
            val preview = manager.importFrom(original.inputStream(), password, dryRun = true)
            assertEquals(0, preview.balanceConflicts)
            val approval = requireNotNull(preview.approval)
            assertThrows(BackupArchiveManager.PreviewChangedException::class.java) {
                manager.importFrom(replacement.inputStream(), password, approval = approval)
            }
            assertEquals(0, count("assets"))
            assertEquals(1, manager.importFrom(original.inputStream(), password, approval = approval).assets)
        }
    }

    @Test fun freshRestoreAndIncrementalMergeKeepOneMasterLedgerAndCorrectBalance() {
        DatabaseHelper(context).use { db ->
            val asset = db.addAsset(Asset(name = "Wallet", amount = 1000.0))
            db.addRecord(Record(date = "2026-09-27", amount = 100.0,
                category = "餐饮", type = 0, assetId = asset, assetSource = "Wallet"))
        }
        val first = backup()

        resetInstallation()
        restore(first)
        assertEquals(1, count("ledgers"))
        assertEquals(1, count("assets"))
        assertEquals(1, count("records"))
        assertEquals(90_000L, balance())

        val leafId = DatabaseHelper(context).use { db ->
            val asset = db.writableDatabase.rawQuery("SELECT id FROM assets", null).use {
                it.moveToFirst()
                it.getLong(0)
            }
            val parent = db.addCategory(Category(name = "出行备份测试", type = 0))
            val leaf = db.addCategory(Category(name = "车费备份测试", type = 0, parentId = parent))
            assertTrue(db.addRecord(Record(date = "2026-09-28", amount = 50.0,
                category = "车费备份测试", categoryId = leaf, type = 0, assetId = asset, assetSource = "Wallet")) > 0)
            leaf
        }
        val second = zipManifest { root ->
            val tables = root.getJSONObject("tables")
            val masterId = tables.getJSONArray("ledgers").getJSONObject(0).getLong("id")
            assertTrue(masterId > 1)
            val categories = tables.getJSONArray("categories")
            val leaf = (0 until categories.length()).map(categories::getJSONObject).single { it.getLong("id") == leafId }
            assertEquals(masterId, leaf.getLong("ledger_id"))
            // Old versions exported the category's fixed ledger_id even though ledger 1 was gone.
            leaf.put("ledger_id", 1L)
        }

        resetInstallation()
        restore(first)
        restore(second)
        restore(second)
        assertEquals(1, count("ledgers"))
        assertEquals(2, count("records"))
        assertEquals(85_000L, balance())
        DatabaseHelper(context).use { db ->
            val restoredRecord = db.getAllRecords().single { it.date == "2026-09-28" }
            val restoredCategory = requireNotNull(restoredRecord.categoryId)
            assertEquals("出行备份测试 / 车费备份测试", db.buildCategoryPathLabel(restoredCategory))
            assertEquals(1, db.getAllCategories().count { it.name == "车费备份测试" })
        }

        val attachmentBytes = byteArrayOf(11, 22, 33, 44)
        val attachment = File(context.filesDir, "record_photos/restore-partial-fixture.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(attachmentBytes)
        }
        val attachmentUri = androidx.core.content.FileProvider.getUriForFile(
            context, context.packageName + ".fileprovider", attachment
        ).toString()
        DatabaseHelper(context).use { db ->
            assertTrue(db.addRecord(Record(date = "2026-09-29", amount = 2.0,
                category = "餐饮", type = 0, photoUri = attachmentUri,
                photoUris = listOf(attachmentUri))) > 0)
        }
        val (wallpaperArchive, wallpaperBytes) = zipWithWallpaper()
        resetInstallation()
        var wallpaperRestoreCalls = 0
        val partialManager = BackupArchiveManager(context, BackupArchiveManager.RestoreHooks(
            restoreWallpapers = { _, _, _, _ ->
                wallpaperRestoreCalls++
                throw java.io.IOException("injected wallpaper restore failure")
            }
        ))
        val preview = partialManager.importFrom(wallpaperArchive.inputStream(), dryRun = true)
        assertTrue(preview.postCommitFailures.isEmpty())
        assertEquals(0, wallpaperRestoreCalls)
        assertEquals(0, count("records"))

        val partial = partialManager.importFrom(wallpaperArchive.inputStream())
        assertEquals(listOf(BackupArchiveManager.PostCommitStage.WALLPAPER),
            partial.postCommitFailures.map { it.stage })
        assertEquals("injected wallpaper restore failure", partial.postCommitFailures.single().cause.message)
        assertEquals(3, count("records"))
        assertEquals(85_000L, balance())
        fun assertRestoredAttachment() {
            val uri = DatabaseHelper(context).use { db ->
                db.getAllRecords().single { it.date == "2026-09-29" }.photoUris.single()
            }
            val restoredBytes = context.contentResolver.openInputStream(android.net.Uri.parse(uri))!!.use { it.readBytes() }
            assertTrue(attachmentBytes.contentEquals(restoredBytes))
        }
        assertRestoredAttachment()

        var undeletedImportFile: File? = null
        val cleanupFailure = BackupArchiveManager(context, BackupArchiveManager.RestoreHooks(
            deleteUnreferencedPhoto = { file ->
                undeletedImportFile = file
                false
            }
        )).importFrom(wallpaperArchive.inputStream())
        assertEquals(listOf(BackupArchiveManager.PostCommitStage.PHOTO_CLEANUP),
            cleanupFailure.postCommitFailures.map { it.stage })
        assertTrue(requireNotNull(undeletedImportFile).isFile)
        assertEquals(3, count("records"))
        assertEquals(85_000L, balance())
        assertRestoredAttachment()
        fun matchingWallpapers() = WallpaperHelper.backupFiles(context).count {
            it.second.readBytes().contentEquals(wallpaperBytes)
        }
        assertEquals(1, matchingWallpapers())

        val retry = BackupArchiveManager(context).importFrom(wallpaperArchive.inputStream())
        assertTrue(retry.postCommitFailures.isEmpty())
        assertEquals(3, count("records"))
        assertTrue(requireNotNull(undeletedImportFile).isFile)
        assertEquals(1, matchingWallpapers())
        assertRestoredAttachment()

        resetInstallation()
        val preferenceFailure = BackupArchiveManager(context, BackupArchiveManager.RestoreHooks(
            replayPendingPreferencesAfterCommit = {
                throw java.io.IOException("injected preference commit failure")
            }
        )).importFrom(wallpaperArchive.inputStream())
        assertEquals(listOf(BackupArchiveManager.PostCommitStage.PREFERENCES),
            preferenceFailure.postCommitFailures.map { it.stage })
        assertEquals("injected preference commit failure", preferenceFailure.postCommitFailures.single().cause.message)
        assertEquals(3, count("records"))
        assertEquals(85_000L, balance())

        val preferenceRetry = BackupArchiveManager(context).importFrom(wallpaperArchive.inputStream())
        assertTrue(preferenceRetry.postCommitFailures.isEmpty())
        assertEquals(3, count("records"))
        assertEquals(85_000L, balance())
        assertRestoredAttachment()
    }

    @Test fun wrongPasswordCannotImportAnyRows() {
        val archive = backup()
        resetInstallation()
        assertThrows(BackupArchiveManager.BackupIntegrityException::class.java) {
            BackupArchiveManager(context).importFrom(ByteArrayInputStream(archive), "wrong-password".toCharArray())
        }
        assertEquals(1, count("ledgers"))
    }

    @Test fun changedLocalAndBackupBalancesRequireAnExplicitChoice() {
        mark("test:add-asset:start")
        DatabaseHelper(context).use { it.addAsset(Asset(name = "Wallet", amount = 1000.0)) }
        mark("test:add-asset:done")
        mark("test:first-backup:start")
        val first = backup()
        mark("test:first-backup:done")
        mark("test:add-record:start")
        DatabaseHelper(context).use { helper ->
            val asset = helper.readableDatabase.rawQuery("SELECT id FROM assets", null).use {
                it.moveToFirst(); it.getLong(0)
            }
            helper.addRecord(Record(date = "2026-09-28", amount = 50.0,
                category = "餐饮", type = 0, assetId = asset, assetSource = "Wallet"))
        }
        mark("test:add-record:done")
        mark("test:second-backup:start")
        val second = backup()
        mark("test:second-backup:done")
        mark("test:reset-before-restore:start")
        resetInstallation()
        mark("test:reset-before-restore:done")
        mark("test:restore-first:start")
        restore(first)
        mark("test:restore-first:done")
        mark("test:update-asset:start")
        DatabaseHelper(context).use { helper ->
            val asset = helper.readableDatabase.rawQuery("SELECT id FROM assets", null).use {
                it.moveToFirst(); it.getLong(0)
            }
            helper.updateAsset(Asset(id = asset, name = "Wallet", amount = 800.0))
        }
        mark("test:update-asset:done")
        mark("test:conflict-import:start")
        assertThrows(BackupArchiveManager.AssetBalanceConflictException::class.java) {
            importArchive(second)
        }
        mark("test:conflict-import:done")
        mark("test:verify-conflict:start")
        assertEquals(0, count("records"))
        assertEquals(80_000L, balance())
        mark("test:verify-conflict:done")
        mark("test:preview-import:start")
        val preview = importArchive(second, dryRun = true, useBackupBalances = true)
        mark("test:preview-import:done")
        assertEquals(1, preview.balanceConflicts)
        mark("test:approval-import:start")
        importArchive(second, approval = requireNotNull(preview.approval))
        mark("test:approval-import:done")
        mark("test:verify-final:start")
        assertEquals(1, count("records"))
        assertEquals(95_000L, balance())
        mark("test:verify-final:done")
    }

    @Test fun balanceEventsRoundTripIncrementallyWithoutReapplyingAmountsOrDuplicatingRows() {
        DatabaseHelper(context).use { helper ->
            helper.addAsset(Asset(name = "Wallet", amount = 500.0))
            helper.updateAsset(helper.getAllAssets().single().copy(amount = 600.0))
            val session = helper.addAiChatSession("Ledger history")
            helper.addAiChatMessage(com.example.cardtally.model.AiChatMessage(
                sessionId = session, role = com.example.cardtally.model.AiChatRole.USER,
                content = "Restored history", isLocalOnly = true))
        }
        val first = backup()
        DatabaseHelper(context).use { helper -> helper.updateAsset(helper.getAllAssets().single().copy(amount = 400.0)) }
        val second = backup()
        resetInstallation()
        // Force the restored asset to receive a different local ID.
        DatabaseHelper(context).use { it.addAsset(Asset(name = "Unrelated", amount = 10.0)) }
        val preview = BackupArchiveManager(context).importFrom(ByteArrayInputStream(first), password, dryRun = true)
        assertEquals(2, preview.balanceEvents)
        assertEquals(1, count("asset_balance_events"))
        restore(first)
        restore(second)
        restore(second)
        assertEquals(4, count("asset_balance_events")) // one unrelated event plus three imported ones
        DatabaseHelper(context).use { helper ->
            val ledger = helper.readableDatabase.rawQuery(
                "SELECT ledger_id FROM ai_chat_sessions WHERE title = 'Ledger history' ORDER BY id LIMIT 1",
                null
            ).use {
                check(it.moveToFirst()); it.getLong(0)
            }
            val wallet = DatabaseHelper(context, ledger).use { it.getAllAssets().single { asset -> asset.name == "Wallet" } }
            DatabaseHelper(context, ledger).use { scoped ->
                val session = scoped.getAiChatSessions().single { it.title == "Ledger history" }
                assertEquals(ledger, requireNotNull(session.ledgerId))
                assertEquals(listOf("Restored history"), scoped.getAiChatMessages(session.id).map { it.content })
            }
            org.junit.Assert.assertTrue(wallet.id != 1L)
            assertEquals(400.0, wallet.amount, 0.0)
            val history = helper.getAssetHistoryPage(wallet.id, wallet.name).entries
                .filterIsInstance<com.example.cardtally.model.AssetHistoryEntry.Balance>()
            assertEquals(listOf(-20_000L, 10_000L, 50_000L), history.map { it.event.deltaMinor })
            assertEquals(setOf(wallet.id), history.map { it.event.assetId }.toSet())
            assertTrueNoBills(helper)
        }
        // Export/import the merged installation too; forwarded aliases must still deduplicate events.
        restore(backup())
        assertEquals(4, count("asset_balance_events"))
    }

    @Test fun v3WithoutBalanceEventsRestoresWithoutInventingAnInitialization() {
        DatabaseHelper(context).use {
            it.addAsset(Asset(name = "Legacy wallet", amount = 500.0))
            it.addAiChatSession("Legacy session")
        }
        val archive = zipManifest { root ->
            root.put("version", 3)
            root.getJSONObject("tables").remove("asset_balance_events")
            root.getJSONObject("tables").getJSONArray("ai_chat_sessions").getJSONObject(0).remove("ledger_id")
            val aliases = root.getJSONArray("aliases")
            for (index in aliases.length() - 1 downTo 0) {
                if (aliases.getJSONObject(index).getString("table") == "asset_balance_events") aliases.remove(index)
            }
        }
        resetInstallation()
        restore(archive)
        assertEquals(50_000L, balance())
        assertEquals(0, count("asset_balance_events"))
        DatabaseHelper(context).use { helper ->
            org.junit.Assert.assertNull(helper.getAiChatSessions().single { it.title == "Legacy session" }.ledgerId)
        }
    }

    @Test fun v4MissingBalanceEventsTableFailsWithoutImportingAssets() {
        DatabaseHelper(context).use { it.addAsset(Asset(name = "Wallet", amount = 500.0)) }
        val archive = zipManifest {
            it.put("version", 4)
            it.getJSONObject("tables").remove("asset_balance_events")
        }
        resetInstallation()
        assertThrows(IllegalArgumentException::class.java) {
            BackupArchiveManager(context).importFrom(ByteArrayInputStream(archive), password)
        }
        assertEquals(0, count("assets"))
        assertEquals(0, count("asset_balance_events"))
    }

    @Test fun optionalProgressUsesRemappedTemplateIdsAndNeverRewindsExistingLocalTasks() {
        val sourceId = DatabaseHelper(context).use { db ->
            val id = db.saveRecurringRecord(recurring("Imported"))
            assertEquals(1, db.processDueRecurringRecordsForAllLedgers("2026-12-14"))
            db.saveRecurringRecord(recurring("Future").copy(startDate = "2027-01-01"))
            id
        }
        val archive = zipManifest { root ->
            assertTrue(root.getInt("version") >= 5)
            val tables = root.getJSONObject("tables")
            assertTrue(!tables.has("recurring_progress"))
            assertTrue(!tables.getJSONArray("recurring_records").getJSONObject(0).has("last_completed"))
            assertEquals(2, root.getJSONArray("recurringProgress").length())
        }
        resetInstallation()
        DatabaseHelper(context).use { it.saveRecurringRecord(recurring("Local").copy(enabled = false)) }
        BackupArchiveManager(context).importFrom(ByteArrayInputStream(archive), password, dryRun = true)
        assertEquals(1, count("recurring_progress"))
        restore(archive)
        DatabaseHelper(context).use { db ->
            val imported = db.getAllRecurringRecords().single { it.name == "Imported" }
            assertTrue(imported.id != sourceId)
            assertEquals(RecurringProgress(lastCompleted = "2026-12-14"), RecurringProgress.read(db.readableDatabase, imported.id))
            val future = db.getAllRecurringRecords().single { it.name == "Future" }
            assertEquals(RecurringProgress(), RecurringProgress.read(db.readableDatabase, future.id))
            assertEquals(1, db.processDueRecurringRecordsForAllLedgers("2026-12-15"))
        }
        BackupArchiveManager(context).importFrom(ByteArrayInputStream(archive), password)
        DatabaseHelper(context).use { db ->
            val imported = db.getAllRecurringRecords().single { it.name == "Imported" }
            assertEquals("2026-12-16", imported.nextDueDate)
            assertEquals("2026-12-15", RecurringProgress.read(db.readableDatabase, imported.id)?.lastCompleted)
            assertEquals(0, db.processDueRecurringRecordsForAllLedgers("2026-12-15"))
        }
    }

    @Test fun oldManifestWithoutProgressKeepsUnknownHistoryAndRequiresAnExplicitStart() {
        DatabaseHelper(context).use { it.saveRecurringRecord(recurring("Legacy")) }
        val archive = zipManifest { it.remove("recurringProgress") }
        resetInstallation()
        restore(archive)
        assertEquals(0, count("recurring_progress"))
        DatabaseHelper(context).use { db ->
            val item = db.getAllRecurringRecords().single()
            val result = db.saveRecurringEdit(item.copy(startDate = "2026-12-01")) { "2026-12-14" }
            assertTrue(result is RecurringSaveResult.ChooseStart)
        }
    }

    @Test fun sessionArchiveTimestampsStayOutsideV5SessionRowsAndRoundTrip() {
        DatabaseHelper(context).use { helper ->
            val archived = helper.addAiChatSession("Archived")
            helper.addAiChatMessage(AiChatMessage(
                sessionId = archived, role = AiChatRole.USER, content = "Quiet", createdAt = 500L
            ))
            assertTrue(helper.archiveAiChatSession(archived, 1_000L))
            assertTrue(helper.unarchiveAiChatSession(archived, 1_500L))
            assertTrue(helper.archiveAiChatSession(archived, 2_000L))
            val restored = helper.addAiChatSession("Restored")
            helper.addAiChatMessage(AiChatMessage(
                sessionId = restored, role = AiChatRole.USER, content = "Grace", createdAt = 600L
            ))
            assertTrue(helper.archiveAiChatSession(restored, 1_000L))
            assertTrue(helper.unarchiveAiChatSession(restored, 3_000L))
        }
        val archive = zipManifest { root ->
            val sessions = root.getJSONObject("tables").getJSONArray("ai_chat_sessions")
            for (index in 0 until sessions.length()) {
                val row = sessions.getJSONObject(index)
                assertFalse("old v5 row shape must not gain archive columns", row.has("archived_at"))
                assertFalse("old v5 row shape must not gain archive columns", row.has("restored_at"))
            }
            assertEquals(2, root.getJSONArray("sessionArchive").length())
        }
        val oldArchive = zipManifest { it.remove("sessionArchive") }
        resetInstallation()
        restore(archive)
        DatabaseHelper(context).use { helper ->
            val archived = helper.getAiChatSessions(archived = true).single { it.title == "Archived" }
            assertEquals(2_000L, archived.archivedAt)
            assertEquals(1_500L, archived.restoredAt)
            val restored = helper.getAiChatSessions().single { it.title == "Restored" }
            assertEquals(0L, restored.archivedAt)
            assertEquals(3_000L, restored.restoredAt)
        }
        resetInstallation()
        restore(oldArchive)
        DatabaseHelper(context).use { helper ->
            assertEquals(2, helper.getAiChatSessions().size)
            assertTrue(helper.getAiChatSessions(archived = true).isEmpty())
            assertTrue(helper.getAiChatSessions().all { it.archivedAt == 0L && it.restoredAt == 0L })
        }
    }

    @Test fun inconsistentProgressRejectsTheBackupBeforeImportingTasks() {
        DatabaseHelper(context).use { it.saveRecurringRecord(recurring("Invalid")) }
        val archive = zipManifest { root ->
            root.getJSONArray("recurringProgress").getJSONObject(0).put("last_completed", "2026-12-14")
        }
        resetInstallation()
        assertThrows(IllegalArgumentException::class.java) {
            BackupArchiveManager(context).importFrom(ByteArrayInputStream(archive), password)
        }
        assertEquals(0, count("recurring_records"))
        assertEquals(0, count("recurring_progress"))
    }

    private fun recurring(name: String) = RecurringRecord(
        name = name, categoryName = "Food", amountMinor = 500L, startDate = "2026-12-14"
    )

    private fun assertTrueNoBills(helper: DatabaseHelper) {
        assertEquals(0, helper.getAllRecords().size)
        assertEquals(0L, helper.getTotalByTypeMinor(0))
        assertEquals(0L, helper.getTotalByTypeMinor(1))
    }

    @Test fun backupRoundTripPreservesTwoSidedGlobalAssetAvailability() {
        val archive = DatabaseHelper(context).use { helper ->
            val master = helper.getMasterLedgerId()
            LedgerSession.setCurrentId(context, master)
            val business = helper.addLedger("Business")
            val restricted = helper.addAsset(Asset(name = "Business cash", amount = 120.0, type = 0, categoryLabel = "Cash"))
            val other = helper.addAsset(Asset(name = "Personal cash", amount = 80.0, type = 0, categoryLabel = "Cash"))
            helper.updateLedgerAssetAvailability(business, allAssets = false, assetIds = setOf(restricted))
            helper.updateAssetLedgerAvailability(other, allLedgers = false, ledgerIds = setOf(master))
            backup()
        }
        resetInstallation()
        importArchive(archive)
        DatabaseHelper(context).use { restored ->
            val business = restored.getLedgers().first { it.name == "Business" }
            assertEquals(listOf("Business cash"), restored.getAllAssets(business.id).map { it.name })
            assertEquals(20_000L, restored.getTotalAssetsMinor())
        }
    }

    @Test fun completeBackupRoundTripPreservesArchivedLedgerState() {
        DatabaseHelper(context).use { helper ->
            val id = helper.addLedger("Archived backup ledger")
            assertTrue(helper.archiveLedger(id))
        }
        val archive = zipManifest { root ->
            assertEquals(9, root.getInt("version"))
        }

        resetInstallation()
        restore(archive)
        DatabaseHelper(context).use { restored ->
            assertTrue(restored.getLedgers().isNotEmpty())
            assertEquals("Archived backup ledger", restored.getArchivedLedgers().single().name)
        }
    }

    @Test fun legacyZipPoliciesAndAssetGroupsDoNotRestoreIsolationRestrictions() {
        DatabaseHelper(context).use { helper ->
            val master = helper.getMasterLedgerId()
            LedgerSession.setCurrentId(context, master)
            val business = helper.addLedger("Business")
            val businessCash = helper.addAsset(
                Asset(name = "Business cash", amount = 120.0, type = 0, categoryLabel = "Cash")
            )
            val personalCash = helper.addAsset(
                Asset(name = "Personal cash", amount = 80.0, type = 0, categoryLabel = "Cash")
            )
            val archivedCash = helper.addAsset(
                Asset(name = "Archived cash", amount = 30.0, type = 0, categoryLabel = "Cash")
            )
            helper.updateLedgerAssetAvailability(business, allAssets = false, assetIds = setOf(businessCash))
            helper.updateAssetLedgerAvailability(personalCash, allLedgers = false, ledgerIds = setOf(master))
            helper.updateAssetLedgerAvailability(archivedCash, allLedgers = false, ledgerIds = setOf(master))
            helper.archiveAsset(archivedCash)
        }
        val v7Archive = zipManifest { root ->
            assertEquals(9, root.getInt("version"))
            root.put("version", 7)
        }
        val v5Archive = zipManifest { root ->
            root.put("version", 5)
            val tables = root.getJSONObject("tables")
            listOf(
                "ledger_asset_policy", "ledger_asset_allow", "asset_ledger_policy",
                "asset_ledger_allow", "ledger_asset_override"
            ).forEach { tables.remove(it) }
        }
        resetInstallation()
        restore(v7Archive)
        DatabaseHelper(context).use { restored ->
            val business = restored.getLedgers().first { it.name == "Business" }
            assertEquals(
                setOf("Business cash", "Personal cash"),
                restored.getAllAssets(business.id).map { it.name }.toSet()
            )
            assertEquals(20_000L, restored.getTotalAssetsMinor())
            val archived = restored.getArchivedAssets().single { it.name == "Archived cash" }
            assertTrue(restored.getAllAssets(business.id).none { it.id == archived.id })
            assertTrue(restored.unarchiveAsset(archived.id))
            assertTrue(restored.getAllAssets(business.id).any { it.id == archived.id })
            assertEquals(23_000L, restored.getTotalAssetsMinor())
        }
        resetInstallation()
        restore(v5Archive)
        DatabaseHelper(context).use { restored ->
            val business = restored.getLedgers().first { it.name == "Business" }
            assertEquals(
                setOf("Business cash", "Personal cash"),
                restored.getAllAssets(business.id).map { it.name }.toSet()
            )
            assertEquals(20_000L, restored.getTotalAssetsMinor())
            val archived = restored.getArchivedAssets().single { it.name == "Archived cash" }
            assertTrue(restored.getAllAssets(business.id).none { it.id == archived.id })
        }
    }

    private fun zipManifest(change: (JSONObject) -> Unit): ByteArray {
        mark("helper:zip-manifest:export-start")
        val zip = ByteArrayOutputStream().use { output ->
            BackupArchiveManager(context).exportZipTo(output)
            output.toByteArray()
        }
        mark("helper:zip-manifest:export-done")
        val entries = ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            buildList {
                while (true) {
                    val entry = input.nextEntry ?: break
                    add(entry.name to input.readBytes())
                    input.closeEntry()
                }
            }
        }
        check(entries.first().first == "manifest.json")
        val root = JSONObject(entries.first().second.toString(Charsets.UTF_8))
        mark("helper:zip-manifest:rebuild-start")
        change(root)
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { result ->
                entries.forEach { (name, bytes) ->
                    result.putNextEntry(ZipEntry(name))
                    result.write(if (name == "manifest.json") root.toString().toByteArray(Charsets.UTF_8) else bytes)
                    result.closeEntry()
                }
            }
            output.toByteArray()
        }.also { mark("helper:zip-manifest:rebuild-done") }
    }

    private fun zipWithWallpaper(): Pair<ByteArray, ByteArray> {
        val archive = ByteArrayOutputStream().use { output ->
            BackupArchiveManager(context).exportZipTo(output)
            output.toByteArray()
        }
        val entries = ZipInputStream(ByteArrayInputStream(archive)).use { input ->
            buildList {
                while (true) {
                    val entry = input.nextEntry ?: break
                    add(entry.name to input.readBytes())
                    input.closeEntry()
                }
            }
        }
        val manifest = JSONObject(entries.first { it.first == "manifest.json" }.second.toString(Charsets.UTF_8))
        val wallpaperEntries = manifest.optJSONArray("wallpapers") ?: org.json.JSONArray()
        val wallpaperIndex = wallpaperEntries.length()
        val wallpaperId = java.util.UUID.randomUUID().toString()
        wallpaperEntries.put(JSONObject().put("id", wallpaperId).put("entry", "wallpapers/$wallpaperIndex.webp"))
        manifest.put("wallpapers", wallpaperEntries)
        manifest.put("selectedWallpaper", wallpaperId)
        val imageBytes = ByteArrayOutputStream().use { output ->
            val bitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output))
            } finally {
                bitmap.recycle()
            }
            output.toByteArray()
        }
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(if (name == "manifest.json") manifest.toString().toByteArray(Charsets.UTF_8) else bytes)
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("wallpapers/$wallpaperIndex.webp"))
                zip.write(imageBytes)
                zip.closeEntry()
            }
            output.toByteArray() to imageBytes
        }
    }

    private fun backup(): ByteArray {
        mark("helper:backup:start")
        val manager = BackupArchiveManager(context)
        mark("helper:backup:manager-created")
        return ByteArrayOutputStream().use { raw ->
            mark("helper:backup:buffer-created")
            val output = StageDiagnosticOutputStream(raw)
            mark("helper:backup:stream-created")
            mark("helper:backup:call-export-to")
            manager.exportTo(output, password)
            mark("helper:backup:export-to-returned")
            val bytes = raw.toByteArray()
            mark("helper:backup:bytes-copied")
            bytes
        }.also { mark("helper:backup:done") }
    }

    private fun importArchive(
        archive: ByteArray,
        dryRun: Boolean = false,
        useBackupBalances: Boolean = false,
        approval: BackupArchiveManager.PreviewApproval? = null
    ): BackupArchiveManager.MergeResult {
        mark("helper:import:start")
        val manager = BackupArchiveManager(context)
        mark("helper:import:manager-created")
        val input = StageDiagnosticInputStream(ByteArrayInputStream(archive))
        mark("helper:import:stream-created")
        mark("helper:import:call-start")
        val result = manager.importFrom(
            input, password, dryRun = dryRun, useBackupBalances = useBackupBalances, approval = approval
        )
        mark("helper:import:call-done")
        return result.also { mark("helper:import:done") }
    }

    private fun restore(archive: ByteArray) {
        mark("helper:restore:preview-start")
        val preview = importArchive(archive, dryRun = true)
        mark("helper:restore:preview-done")
        assertEquals(0, preview.different)
        mark("helper:restore:commit-start")
        importArchive(archive)
        mark("helper:restore:commit-done")
    }

    private fun count(table: String): Int = DatabaseHelper(context).use { helper ->
        helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            it.moveToFirst()
            it.getInt(0)
        }
    }

    private fun balance(): Long = DatabaseHelper(context).use { helper ->
        helper.readableDatabase.rawQuery("SELECT amount FROM assets", null).use {
            it.moveToFirst()
            it.getLong(0)
        }
    }

    private fun resetInstallation() {
        mark("helper:reset:delete-db-start")
        context.deleteDatabase("CardTally.db")
        mark("helper:reset:delete-db-done")
        mark("helper:reset:clear-prefs-start")
        context.getSharedPreferences("backup_internal", 0).edit().clear().commit()
        mark("helper:reset:clear-prefs-done")
    }

    private fun mark(stage: String) = TestLifecycleDiagnostics.stage(stage)
}
