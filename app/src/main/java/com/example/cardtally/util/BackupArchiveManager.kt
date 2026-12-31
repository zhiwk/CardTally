package com.example.cardtally.util

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.database.AssetAvailabilityRepository
import com.example.cardtally.database.DefaultCategoryCatalog
import com.example.cardtally.database.RecurringProgress
import com.example.cardtally.model.AssetBalanceEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable, additive backup. A source installation and its original row ID identify an imported
 * item; matching amounts, dates or names alone never make two rows the same item.
 */
class BackupArchiveManager internal constructor(
    private val context: Context,
    private val restoreHooks: RestoreHooks? = null
) {
    internal data class RestoreHooks(
        val restoreWallpapers: ((Context, List<Pair<String, File>>, String, Boolean) -> Unit)? = null,
        val replayPendingPreferencesAfterCommit: (() -> Unit)? = null,
        val deleteUnreferencedPhoto: ((File) -> Boolean)? = null
    )

    enum class PostCommitStage { PREFERENCES, WALLPAPER, PHOTO_CLEANUP }

    data class PostCommitFailure(val stage: PostCommitStage, val cause: Exception)

    class PendingPreferencesReplayException(cause: Exception) :
        IllegalStateException("A previously committed backup still has unapplied preferences", cause)

    class AssetBalanceConflictException : IllegalStateException("Asset balance conflict")
    class RecordBalanceConflictException : IllegalStateException("Backup and retained records disagree on asset history")
    class PreviewChangedException : IllegalStateException("Backup preview changed")
    // Opaque, in-memory only. Never persist, log, or send preview details.
    class PreviewApproval internal constructor(private val archive: ByteArray, private val conflicts: ByteArray) {
        internal fun checkArchive(actual: ByteArray) {
            if (!archive.contentEquals(actual)) throw PreviewChangedException()
        }
        internal fun checkConflicts(actual: ByteArray) {
            if (!conflicts.contentEquals(actual)) throw PreviewChangedException()
        }
    }
    class BackupIntegrityException : IllegalArgumentException("Incorrect password or damaged backup")
    data class MergeResult(
        val ledgers: Int, val categories: Int, val assets: Int, val records: Int,
        val recurring: Int, val sessions: Int, val messages: Int,
        val legacy: Boolean = false, val skipped: Int = 0, val different: Int = 0,
        val balanceConflicts: Int = 0, val balanceEvents: Int = 0, val approval: PreviewApproval? = null,
        val postCommitFailures: List<PostCommitFailure> = emptyList()
    )

    fun exportTo(output: OutputStream, password: CharArray) {
        require(password.size >= 8) { "Backup password is too short" }
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val nonce = ByteArray(16).also(SecureRandom()::nextBytes)
        val header = ENCRYPTED_MAGIC + salt + nonce
        output.write(header)
        val keys = backupKeys(password, salt)
        val cipher = backupCipher(Cipher.ENCRYPT_MODE, keys, nonce)
        val mac = backupMac(keys, header)
        keys.fill(0)
        exportZipTo(CipherOutputStream(MacOutputStream(output, mac), cipher))
    }

    internal fun exportZipTo(output: OutputStream) {
        val tables = DataTransferManager(context).use { it.exportTables(includeRecurringProgress = true) }
        // Keep v5's row shape and alias namespace intact for older readers.
        val recurringProgress = tables.remove(RecurringProgress.TABLE)
        val sessionArchive = extractSessionArchive(tables)
        tables.remove("record_deletion_undo")
        normalizeExportedCategoryLedgers(tables)
        val source = sourceId()
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("sourceId", source)
            .put("exportedAt", System.currentTimeMillis())
            .put("tables", tables)
            .put("recurringProgress", recurringProgress)
            .put("sessionArchive", sessionArchive)
            .put("aliases", exportAliases(tables))
            .put("preferences", typedPreferences())

        val photoUris = referencedPhotoUris(tables)
        val photoEntries = JSONArray()
        photoUris.forEachIndexed { index, uri ->
            photoEntries.put(JSONObject().put("uri", uri).put("entry", "photos/" + index + ".jpg"))
        }
        root.put("photos", photoEntries)

        val wallpapers = WallpaperHelper.backupFiles(context)
        root.put("wallpapers", JSONArray().apply { wallpapers.forEachIndexed { index, pair ->
            put(JSONObject().put("id", pair.first).put("entry", "wallpapers/$index.webp"))
        } }).put("selectedWallpaper", WallpaperHelper.currentImageId(context))
        val manifestBytes = root.toString().toByteArray(Charsets.UTF_8)
        require(manifestBytes.size <= MAX_MANIFEST_BYTES) { "Backup manifest is too large" }
        var totalPhotoBytes = 0L
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestBytes)
            zip.closeEntry()
            for (index in 0 until photoEntries.length()) {
                val photo = photoEntries.getJSONObject(index)
                zip.putNextEntry(ZipEntry(photo.getString("entry")))
                context.contentResolver.openInputStream(Uri.parse(photo.getString("uri")))
                    ?.use { photoInput ->
                        val buffer = ByteArray(8192)
                        var photoBytes = 0L
                        while (true) {
                            val bytes = photoInput.read(buffer)
                            if (bytes < 0) break
                            photoBytes += bytes
                            totalPhotoBytes += bytes
                            require(photoBytes <= MAX_PHOTO_BYTES &&
                                totalPhotoBytes <= MAX_TOTAL_PHOTO_BYTES) {
                                "Backup photos exceed limit"
                            }
                            zip.write(buffer, 0, bytes)
                        }
                    }
                    ?: throw IllegalStateException("A record photo cannot be read")
                zip.closeEntry()
            }
            wallpapers.forEachIndexed { index, pair ->
                require(pair.second.length() <= 32L * 1024 * 1024)
                totalPhotoBytes += pair.second.length()
                require(totalPhotoBytes <= MAX_TOTAL_PHOTO_BYTES)
                zip.putNextEntry(ZipEntry("wallpapers/$index.webp"))
                pair.second.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        seedSelfMappings(source, tables)
    }

    /** Keeps archive timestamps out of the old v5 session row shape; old readers ignore this top-level field. */
    private fun extractSessionArchive(tables: JSONObject): JSONArray {
        val archive = JSONArray()
        rows(tables, "ai_chat_sessions").forEach { row ->
            val archivedAt = row.optLong("archived_at", 0L)
            val restoredAt = row.optLong("restored_at", 0L)
            row.remove("archived_at")
            row.remove("restored_at")
            if (archivedAt > 0L || restoredAt > 0L) {
                archive.put(JSONObject()
                    .put("session_id", row.getLong("id"))
                    .put("archived_at", archivedAt)
                    .put("restored_at", restoredAt))
            }
        }
        return archive
    }

    private data class SessionArchiveState(val archivedAt: Long, val restoredAt: Long)

    private fun readSessionArchive(root: JSONObject, tables: JSONObject): Map<Long, SessionArchiveState> {
        if (!root.has("sessionArchive")) return emptyMap()
        val sessions = rows(tables, "ai_chat_sessions").mapTo(mutableSetOf()) { it.getLong("id") }
        val array = root.getJSONArray("sessionArchive")
        return buildMap {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val id = item.getLong("session_id")
                require(id > 0L && id in sessions) { "Unknown archive session" }
                require(!containsKey(id) && item.get("session_id").toString() == id.toString()) {
                    "Duplicate archive session"
                }
                val archivedAt = item.getLong("archived_at")
                val restoredAt = item.getLong("restored_at")
                require(archivedAt >= 0L && restoredAt >= 0L) { "Invalid archive timestamp" }
                put(id, SessionArchiveState(archivedAt, restoredAt))
            }
        }
    }

    private fun normalizeExportedCategoryLedgers(tables: JSONObject) {
        val ledgers = rows(tables, "ledgers")
        val defaultLedger = ledgers
            .filter { !it.has("archived_at") || it.isNull("archived_at") }
            .minWithOrNull(compareBy<JSONObject> { it.getInt("sort_order") }.thenBy { it.getLong("id") })
            ?: throw IllegalStateException("Backup requires an active ledger")
        val ids = ledgers.mapTo(HashSet()) { it.getLong("id") }
        val defaultLedgerId = defaultLedger.getLong("id")
        // Categories are global. Keep the legacy column valid for readers of older app versions.
        rows(tables, "categories").forEach { category ->
            if (category.optLong("ledger_id") !in ids) category.put("ledger_id", defaultLedgerId)
        }
    }

    private fun referencedPhotoUris(tables: JSONObject): Set<String> {
        val photoUris = linkedSetOf<String>()
        val records = tables.getJSONArray("records")
        for (index in 0 until records.length()) {
            val row = records.getJSONObject(index)
            if (!row.isNull("photo_uri")) {
                row.getString("photo_uri").takeIf(String::isNotBlank)?.let(photoUris::add)
            }
            if (!row.isNull("photo_uris")) {
                row.getString("photo_uris").split('|').filter(String::isNotBlank).forEach(photoUris::add)
            }
        }
        return photoUris
    }

    private fun seedSelfMappings(source: String, tables: JSONObject) {
        DatabaseHelper(context).use { helper ->
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                ID_TABLES.forEach { table ->
                    rows(tables, table).forEach { row ->
                        val id = row.getLong("id")
                        db.execSQL(
                            "INSERT OR IGNORE INTO backup_import_map(source_id, table_name, source_row_id, local_row_id) VALUES (?, ?, ?, ?)",
                            arrayOf(source, table, id.toString(), id)
                        )
                    }
                }
                rows(tables, "assets").forEach { row ->
                    db.execSQL(
                        "INSERT OR REPLACE INTO backup_asset_snapshot(source_id, source_row_id, local_row_id, source_amount) VALUES (?, ?, ?, ?)",
                        arrayOf(source, row.getLong("id").toString(), row.getLong("id"), row.getLong("amount"))
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private data class Identity(val source: String, val table: String, val rowId: Long)

    private data class AssetAmountMerge(
        val identities: List<Identity>, val localId: Long, val localAmount: Long,
        val sourceAmount: Long, val previousAmount: Long?, val added: Boolean
    ) {
        val snapshotChanged: Boolean get() = previousAmount != sourceAmount
        val updatesBalance: Boolean get() = !added && snapshotChanged && localAmount != sourceAmount
        val conflict: Boolean get() = updatesBalance && localAmount != previousAmount
    }

    private data class RecordBalanceEffect(val assetId: Long, val amount: Long, val fee: Long = 0) {
        val delta: BigInteger get() = BigInteger.valueOf(amount) - BigInteger.valueOf(fee)
    }

    private fun exportAliases(tables: JSONObject): JSONArray {
        val included = ID_TABLES.associateWith { table ->
            rows(tables, table).mapTo(mutableSetOf()) { it.getLong("id") }
        }
        val aliases = JSONArray()
        DatabaseHelper(context).use { helper ->
            helper.readableDatabase.rawQuery(
                "SELECT source_id, table_name, source_row_id, local_row_id FROM backup_import_map",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val table = cursor.getString(1)
                    val localId = cursor.getLong(3)
                    if (localId !in included[table].orEmpty()) continue
                    aliases.put(
                        JSONObject()
                            .put("sourceId", cursor.getString(0))
                            .put("table", table)
                            .put("sourceRowId", cursor.getString(2))
                            .put("localRowId", localId)
                    )
                }
            }
        }
        return aliases
    }

    private fun readAliases(root: JSONObject): Map<Pair<String, Long>, List<Identity>> {
        val byRow = mutableMapOf<Pair<String, Long>, MutableList<Identity>>()
        val tables = root.getJSONObject("tables")
        val rowIds = ID_TABLES.associateWith { table ->
            val sourceRows = rows(tables, table)
            val ids = sourceRows.mapTo(mutableSetOf()) { it.getLong("id") }
            require(ids.size == sourceRows.size && ids.all { it > 0L }) {
                "Duplicate or invalid backup row ID"
            }
            ids
        }
        val owners = mutableMapOf<Identity, Pair<String, Long>>()
        ID_TABLES.forEach { table ->
            rowIds.getValue(table).forEach { id ->
                owners[Identity(root.getString("sourceId"), table, id)] = table to id
            }
        }
        if (!root.has("aliases")) return emptyMap()
        val aliases = root.getJSONArray("aliases")
        for (index in 0 until aliases.length()) {
            val row = aliases.getJSONObject(index)
            val table = row.getString("table")
            val localId = row.getLong("localRowId")
            val source = row.getString("sourceId")
            val sourceRowId = row.getString("sourceRowId").toLong()
            require(table in ID_TABLES && localId in rowIds[table].orEmpty() &&
                source.isNotBlank() && sourceRowId > 0) {
                "Invalid backup identity"
            }
            val identity = Identity(source, table, sourceRowId)
            val owner = table to localId
            require(owners[identity] == null || owners[identity] == owner) {
                "Conflicting backup identity"
            }
            owners[identity] = owner
            byRow.getOrPut(table to localId) { mutableListOf() }
                .add(identity)
        }
        return byRow
    }

    internal sealed class LocalBackup {
        object Encrypted : LocalBackup()
        object Zip : LocalBackup()
        class Legacy(val root: JSONObject) : LocalBackup()
    }

    internal fun inspectLocal(input: java.io.BufferedInputStream): LocalBackup {
        input.mark(4)
        val signature = ByteArray(4)
        java.io.DataInputStream(input).readFully(signature)
        input.reset()
        if (signature.contentEquals(ENCRYPTED_MAGIC)) return LocalBackup.Encrypted
        if (signature[0] == 'P'.code.toByte() && signature[1] == 'K'.code.toByte()) return LocalBackup.Zip
        return readLegacy(input)
    }

    private fun readLegacy(input: InputStream): LocalBackup.Legacy {
        val bytes = readLimited(input, MAX_MANIFEST_BYTES)
        val json = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        return LocalBackup.Legacy(DataTransferManager.parseLegacyBackup(json))
    }

    internal fun mergeLegacy(backup: LocalBackup.Legacy): MergeResult {
        val legacy = DataTransferManager(context).use { it.importLegacy(backup.root) }
        return MergeResult(
            legacy.ledgers, legacy.categories, legacy.assets, legacy.records,
            legacy.recurring, legacy.sessions, 0, true
        )
    }

    fun importFrom(
        input: InputStream, password: CharArray? = null, dryRun: Boolean = false,
        useBackupBalances: Boolean = false, approval: PreviewApproval? = null, beforeMerge: () -> Unit = {}
    ): MergeResult {
        require(!dryRun || approval == null)
        val digest = MessageDigest.getInstance("SHA-256")
        val stream = PushbackInputStream(java.security.DigestInputStream(input, digest), 4)
        fun archiveHash(): ByteArray = digest.digest().also { approval?.checkArchive(it) }
        val signature = ByteArray(4)
        var count = 0
        while (count < signature.size) {
            val next = stream.read(signature, count, signature.size - count)
            if (next < 0) break
            count += next
        }
        if (count > 0) stream.unread(signature, 0, count)
        if (count == 4 && signature.contentEquals(ENCRYPTED_MAGIC)) {
            require(password != null) { "Backup password required" }
            val header = ByteArray(ENCRYPTED_MAGIC.size + 16 + 16)
            var headerCount = 0
            while (headerCount < header.size) {
                val next = stream.read(header, headerCount, header.size - headerCount)
                require(next > 0) { "Invalid encrypted backup" }
                headerCount += next
            }
            require(header.copyOfRange(0, 4).contentEquals(ENCRYPTED_MAGIC)) { "Invalid encrypted backup" }
            val salt = header.copyOfRange(4, 20)
            val nonce = header.copyOfRange(20, 36)
            val staged = File.createTempFile("cardtally_import_", ".ctb", context.cacheDir)
            try {
                staged.outputStream().use { output ->
                    output.write(header)
                    val buffer = ByteArray(8192)
                    var total = header.size.toLong()
                    while (true) {
                        val next = stream.read(buffer)
                        if (next < 0) break
                        total += next
                        require(total <= MAX_ENCRYPTED_BYTES) { "Backup is too large" }
                        output.write(buffer, 0, next)
                    }
                }
                val hash = archiveHash()
                val keys = backupKeys(password, salt)
                try {
                    verifyEncryptedFile(staged, keys, header)
                    val cipher = backupCipher(Cipher.DECRYPT_MODE, keys, nonce)
                    val ciphertextLength = staged.length() - header.size - 32
                    val encrypted = FileInputStream(staged)
                    encrypted.skip(header.size.toLong())
                    return importZip(CipherInputStream(LimitedInputStream(encrypted, ciphertextLength), cipher),
                        dryRun, useBackupBalances, approval, beforeMerge) { hash }
                } finally {
                    keys.fill(0)
                }
            } finally {
                staged.delete()
            }
        }
        if (count < 4 || signature[0] != 'P'.code.toByte() || signature[1] != 'K'.code.toByte()) {
            if (approval != null) throw PreviewChangedException()
            require(!dryRun) { "Legacy JSON preview is unavailable" }
            return mergeLegacy(readLegacy(stream))
        }
        return importZip(stream, dryRun, useBackupBalances, approval, beforeMerge) {
            // ZipInputStream may stop at the start of the central directory. Include all raw
            // bytes, including its read-ahead, without reopening a potentially mutable URI.
            val buffer = ByteArray(8192)
            var remaining = 0L
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                remaining += n
                require(remaining <= MAX_MANIFEST_BYTES)
            }
            archiveHash()
        }
    }

    private fun importZip(
        input: InputStream, dryRun: Boolean, useBackupBalances: Boolean, approval: PreviewApproval?,
        beforeMerge: () -> Unit, archiveHash: () -> ByteArray
    ): MergeResult {
        val newFiles = mutableListOf<File>()
        val wallpaperStages = mutableListOf<File>()
        try {
            ZipInputStream(input).use { zip ->
                require(zip.nextEntry?.name == "manifest.json") { "Missing backup manifest" }
                val manifest = readLimited(zip, MAX_MANIFEST_BYTES).toString(Charsets.UTF_8)
                zip.closeEntry()
                val root = JSONObject(manifest)
                require(root.optString("format") == FORMAT && root.optInt("version") in 2..VERSION) {
                    "Unsupported backup version"
                }
                require(root.optString("sourceId").isNotBlank()) { "Missing backup source" }
                val tables = root.getJSONObject("tables")
                val version = root.getInt("version")
                val requiredTables = when {
                    version >= 7 -> ROW_TABLES
                    version >= 6 -> ROW_TABLES - setOf("ledger_asset_override")
                    version >= 4 -> ROW_TABLES - POLICY_TABLES
                    else -> ROW_TABLES - POLICY_TABLES - "asset_balance_events"
                }
                requiredTables.forEach { require(tables.optJSONArray(it) != null) { "Missing table: " + it } }
                val ledgerRows = tables.getJSONArray("ledgers")
                require(ledgerRows.length() > 0) { "Backup has no ledger" }
                if (version >= 9) {
                    require((0 until ledgerRows.length()).all {
                        ledgerRows.getJSONObject(it).has("archived_at")
                    }) { "Missing ledger archive state" }
                    require((0 until tables.getJSONArray("recurring_records").length()).all {
                        tables.getJSONArray("recurring_records").getJSONObject(it).has("archive_was_enabled")
                    }) { "Missing recurring archive state" }
                }
                require((0 until ledgerRows.length()).any { index ->
                    val row = ledgerRows.getJSONObject(index)
                    !row.has("archived_at") || row.isNull("archived_at")
                }) { "Backup has no active ledger" }
                val photos = root.getJSONArray("photos")
                val photoUris = mutableMapOf<String, String>()
                val photoDirectory = File(context.filesDir, "record_photos").apply { mkdirs() }
                var totalPhotoBytes = 0L
                for (index in 0 until photos.length()) {
                    val photo = photos.getJSONObject(index)
                    require(photo.getString("entry") == "photos/" + index + ".jpg") { "Invalid photo entry" }
                    require(zip.nextEntry?.name == photo.getString("entry")) { "Missing record photo" }
                    val file = File(photoDirectory, "backup_" + UUID.randomUUID() + ".jpg")
                    newFiles += file
                    file.outputStream().use { destination ->
                        val buffer = ByteArray(8192)
                        var photoBytes = 0L
                        while (true) {
                            val bytes = zip.read(buffer)
                            if (bytes < 0) break
                            photoBytes += bytes
                            totalPhotoBytes += bytes
                            require(photoBytes <= MAX_PHOTO_BYTES && totalPhotoBytes <= MAX_TOTAL_PHOTO_BYTES) {
                                "Backup photos exceed limit"
                            }
                            destination.write(buffer, 0, bytes)
                        }
                    }
                    zip.closeEntry()
                    val oldUri = photo.getString("uri")
                    require(oldUri.isNotBlank() && oldUri !in photoUris) { "Duplicate record photo" }
                    photoUris[oldUri] = FileProvider.getUriForFile(
                        context, context.packageName + ".fileprovider", file
                    ).toString()
                }
                val wallpaperFiles = mutableListOf<Pair<String, File>>()
                val wallpapers = root.optJSONArray("wallpapers") ?: JSONArray()
                val ids = mutableSetOf<String>()
                for (index in 0 until wallpapers.length()) {
                    val image = wallpapers.getJSONObject(index)
                    val id = image.getString("id")
                    require(ids.add(id) && (id == "legacy" || Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}").matches(id)))
                    require(WallpaperHelper.defaultImageNumber(id) == null)
                    require(image.getString("entry") == "wallpapers/$index.webp" && zip.nextEntry?.name == image.getString("entry"))
                    val file = File.createTempFile("wallpaper_import_", ".webp", context.cacheDir)
                    wallpaperStages += file
                    file.outputStream().use { destination ->
                        val bytes = readLimited(zip, 32 * 1024 * 1024)
                        totalPhotoBytes += bytes.size
                        require(totalPhotoBytes <= MAX_TOTAL_PHOTO_BYTES)
                        destination.write(bytes)
                    }
                    val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.path, options)
                    require(options.outWidth > 0 && options.outHeight > 0)
                    wallpaperFiles += id to file
                    zip.closeEntry()
                }
                require(zip.nextEntry == null) { "Unexpected backup entry" }
                require(photoUris.keys == referencedPhotoUris(tables)) { "Incomplete record photos" }
                val adoptWallpaper = !context.getSharedPreferences("theme_prefs", Context.MODE_PRIVATE).contains("theme_mode") &&
                    WallpaperHelper.backupFiles(context).isEmpty() && WallpaperHelper.currentImageId(context) == WallpaperHelper.DEFAULT_IMAGE_ID
                val hash = archiveHash()
                beforeMerge()
                var result = merge(root, photoUris, dryRun, useBackupBalances, approval, hash)
                try {
                    if (!dryRun && root.has("wallpapers")) {
                        try {
                            (restoreHooks?.restoreWallpapers ?: WallpaperHelper::restoreBackupFiles)(
                                context, wallpaperFiles,
                                root.optString("selectedWallpaper", WallpaperHelper.DEFAULT_IMAGE_ID), adoptWallpaper
                            )
                        } catch (error: Exception) {
                            result = result.copy(postCommitFailures = result.postCommitFailures +
                                PostCommitFailure(PostCommitStage.WALLPAPER, error))
                        }
                    }
                } finally { wallpaperFiles.forEach { it.second.delete() } }
                if (dryRun) {
                    cleanupUnreferenced(newFiles)
                } else {
                    try {
                        cleanupUnreferenced(newFiles)
                    } catch (error: Exception) {
                        result = result.copy(postCommitFailures = result.postCommitFailures +
                            PostCommitFailure(PostCommitStage.PHOTO_CLEANUP, error))
                    }
                }
                return result
            }
        } catch (error: Exception) {
            // Earlier preference replay may refer to a backup committed before this attempt.
            runCatching { cleanupUnreferenced(newFiles) }
            throw error
        } finally { wallpaperStages.forEach { it.delete() } }
    }

    private fun backupKeys(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, 210_000, 512)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun backupCipher(mode: Int, keys: ByteArray, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(mode, SecretKeySpec(keys.copyOfRange(0, 32), "AES"), IvParameterSpec(nonce))
        }

    private fun backupMac(keys: ByteArray, header: ByteArray): Mac =
        Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(keys.copyOfRange(32, 64), "HmacSHA256"))
            update(header)
        }

    private fun verifyEncryptedFile(file: File, keys: ByteArray, header: ByteArray) {
        val ciphertextLength = file.length() - header.size - 32
        require(ciphertextLength >= 0) { "Incomplete encrypted backup" }
        val mac = backupMac(keys, header)
        FileInputStream(file).use { input ->
            require(input.skip(header.size.toLong()) == header.size.toLong())
            val buffer = ByteArray(8192)
            var remaining = ciphertextLength
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                require(count > 0) { "Incomplete encrypted backup" }
                mac.update(buffer, 0, count)
                remaining -= count
            }
            val expected = ByteArray(32)
            var offset = 0
            while (offset < expected.size) {
                val count = input.read(expected, offset, expected.size - offset)
                require(count > 0) { "Incomplete encrypted backup" }
                offset += count
            }
            if (!MessageDigest.isEqual(mac.doFinal(), expected)) throw BackupIntegrityException()
        }
    }

    private class MacOutputStream(private val output: OutputStream, private val mac: Mac) : OutputStream() {
        override fun write(value: Int) {
            output.write(value)
            mac.update(value.toByte())
        }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            output.write(bytes, offset, length)
            mac.update(bytes, offset, length)
        }
        override fun close() {
            output.write(mac.doFinal())
            output.close()
        }
    }

    private class LimitedInputStream(private val input: InputStream, private var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val value = input.read()
            if (value >= 0) remaining--
            return value
        }
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return -1
            val count = input.read(bytes, offset, minOf(length.toLong(), remaining).toInt())
            if (count > 0) remaining -= count
            return count
        }
        override fun close() = input.close()
    }

    private fun cleanupUnreferenced(files: List<File>) {
        DatabaseHelper(context).use { helper ->
            val db = helper.readableDatabase
            files.forEach { file ->
                val uri = FileProvider.getUriForFile(
                    context, context.packageName + ".fileprovider", file
                ).toString()
                val referenced = db.rawQuery(
                    "SELECT 1 FROM records WHERE photo_uri = ? OR photo_uris LIKE ? LIMIT 1",
                    arrayOf(uri, "%" + uri + "%")
                ).use { it.moveToFirst() }
                if (!referenced && file.exists()) {
                    val deleted = restoreHooks?.deleteUnreferencedPhoto?.invoke(file) ?: file.delete()
                    check(deleted || !file.exists()) { "Could not delete an unreferenced imported photo" }
                }
            }
        }
    }

    private fun merge(
        root: JSONObject, photos: Map<String, String>, dryRun: Boolean, useBackupBalances: Boolean,
        approval: PreviewApproval?, archiveHash: ByteArray
    ): MergeResult {
        if (!dryRun) {
            try {
                replayPendingPreferences()
            } catch (error: Exception) {
                throw PendingPreferencesReplayException(error)
            }
        }
        val source = root.getString("sourceId")
        val tables = root.getJSONObject("tables")
        val aliases = readAliases(root)
        val recurringProgress = readRecurringProgress(root, tables)
        val sessionArchive = readSessionArchive(root, tables)
        val preferences = root.getJSONObject("preferences")
        validatePreferences(preferences)
        val ids = mutableMapOf<String, MutableMap<Long, Long>>()
        var ledgers = 0
        var categories = 0
        var assets = 0
        var balanceEvents = 0
        var records = 0
        var recurring = 0
        var sessions = 0
        var messages = 0
        var skipped = 0
        var different = 0
        var balanceConflicts = 0
        var previewApproval: PreviewApproval? = null
        var emptyTarget = false
        DatabaseHelper(context).use { helper ->
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                emptyTarget = removePristineSeed(db)
                fun mapped(table: String, oldId: Long): Long? = ids[table]?.get(oldId)
                fun insert(
                    table: String, row: JSONObject, beforeInsert: (hadMapping: Boolean) -> Unit = {},
                    adjust: (ContentValues) -> Unit = {}
                ): Boolean {
                    val oldId = row.getLong("id")
                    require(oldId > 0L) { "Invalid backup row ID" }
                    val map = ids.getOrPut(table) { mutableMapOf() }
                    val identities = (listOf(Identity(source, table, oldId)) +
                        aliases[table to oldId].orEmpty()).distinct()
                    val candidates = identities.mapNotNull { identity ->
                        db.rawQuery(
                            "SELECT local_row_id FROM backup_import_map WHERE source_id = ? AND table_name = ? AND source_row_id = ?",
                            arrayOf(identity.source, identity.table, identity.rowId.toString())
                        ).use { if (it.moveToFirst()) it.getLong(0) else null }
                    }.distinct()
                    val existing = candidates.filter { candidate ->
                        val exists = db.rawQuery(
                            "SELECT 1 FROM " + table + " WHERE id = ? LIMIT 1",
                            arrayOf(candidate.toString())
                        ).use { it.moveToFirst() }
                        exists
                    }
                    require(existing.size <= 1) { "Conflicting backup identities" }
                    val localId = if (existing.isNotEmpty()) existing.single() else {
                        val content = rowValues(row)
                        content.remove("id")
                        adjust(content)
                        beforeInsert(candidates.isNotEmpty())
                        db.insertOrThrow(table, null, content)
                    }
                    if (existing.isNotEmpty()) {
                        skipped++
                        val expected = rowValues(row).apply { remove("id"); adjust(this) }
                        val ignored = when (table) {
                            "assets" -> setOf("amount")
                            "records" -> setOf("photo_uri", "photo_uris")
                            "categories" -> setOf("parent_id", "ledger_id")
                            else -> emptySet()
                        }
                        if (rowDiffers(db, table, localId, expected, ignored)) different++
                    }
                    require(localId !in map.values) { "Distinct backup rows resolve to one local row" }
                    identities.forEach { identity ->
                        db.execSQL(
                            "INSERT OR REPLACE INTO backup_import_map(source_id, table_name, source_row_id, local_row_id) VALUES (?, ?, ?, ?)",
                            arrayOf(identity.source, table, identity.rowId.toString(), localId)
                        )
                    }
                    map[oldId] = localId
                    return existing.isEmpty()
                }
                val addedLedgerIds = mutableSetOf<Long>()
                rows(tables, "ledgers").forEach { row ->
                    if (insert("ledgers", row) { it.put("shared_asset_ids", "") }) {
                        ledgers++
                        addedLedgerIds += requiredId(mapped("ledgers", row.getLong("id")))
                    }
                }
                val localDefaultLedgerId by lazy { helper.getDefaultLedgerId() }
                val addedCategories = mutableSetOf<Long>()
                rows(tables, "categories").forEach { row ->
                    if (insert("categories", row) {
                            it.putNull("parent_id")
                            // Older writers used a fixed 1 even after a restore changed the master ID.
                            it.put("ledger_id", mapped("ledgers", row.getLong("ledger_id")) ?: localDefaultLedgerId)
                        }) {
                        categories++
                        addedCategories += row.getLong("id")
                    }
                }
                rows(tables, "categories").forEach { row ->
                    if (row.getLong("id") !in addedCategories) return@forEach
                    val parent = row.optLong("parent_id").takeIf { it > 0 }
                        ?.let { requiredId(mapped("categories", it)) }
                    db.execSQL(
                        "UPDATE categories SET parent_id = ? WHERE id = ?",
                        arrayOf(parent, mapped("categories", row.getLong("id")))
                    )
                }
                val assetAmounts = rows(tables, "assets").map { row ->
                    require(mapped("ledgers", row.optLong("ledger_id", 0L)) != null) {
                        "Missing source ledger for global asset scope"
                    }
                    val added = insert("assets", row) {
                            it.put("ledger_id", localDefaultLedgerId)
                        }
                    val localId = requiredId(mapped("assets", row.getLong("id")))
                    if (added) assets++
                    planAssetAmount(db, source, row, aliases["assets" to row.getLong("id")].orEmpty(),
                        localId, added)
                }
                val addedAssetIds = assetAmounts.filter { it.added }.mapTo(HashSet()) { it.localId }
                // Older backups encoded asset-group isolation. Only new-format backups carry
                // deliberate post-global-default restrictions; old policies and group scopes
                // must restore as the dynamic all-ledgers default instead of re-restricting.
                if (root.getInt("version") >= GLOBAL_AVAILABILITY_DEFAULT_VERSION) {
                    rows(tables, "ledger_asset_policy").forEach { row ->
                        val ledgerId = mapped("ledgers", row.optLong("ledger_id")) ?: return@forEach
                        if (ledgerId !in addedLedgerIds) return@forEach
                        db.execSQL(
                            "INSERT OR REPLACE INTO ledger_asset_policy(ledger_id, mode) VALUES (?, ?)",
                            arrayOf(ledgerId, row.optInt("mode", 1))
                        )
                    }
                    rows(tables, "ledger_asset_allow").forEach { row ->
                        val ledgerId = mapped("ledgers", row.optLong("ledger_id")) ?: return@forEach
                        val assetId = mapped("assets", row.optLong("asset_id")) ?: return@forEach
                        if (ledgerId in addedLedgerIds) db.execSQL(
                            "INSERT OR IGNORE INTO ledger_asset_allow(ledger_id, asset_id) VALUES (?, ?)",
                            arrayOf(ledgerId, assetId)
                        )
                    }
                    rows(tables, "asset_ledger_policy").forEach { row ->
                        val assetId = mapped("assets", row.optLong("asset_id")) ?: return@forEach
                        if (assetId !in addedAssetIds) return@forEach
                        db.execSQL(
                            "INSERT OR REPLACE INTO asset_ledger_policy(asset_id, mode) VALUES (?, ?)",
                            arrayOf(assetId, row.optInt("mode", 1))
                        )
                    }
                    rows(tables, "asset_ledger_allow").forEach { row ->
                        val assetId = mapped("assets", row.optLong("asset_id")) ?: return@forEach
                        val ledgerId = mapped("ledgers", row.optLong("ledger_id")) ?: return@forEach
                        if (assetId in addedAssetIds) db.execSQL(
                            "INSERT OR IGNORE INTO asset_ledger_allow(asset_id, ledger_id) VALUES (?, ?)",
                            arrayOf(assetId, ledgerId)
                        )
                    }
                    rows(tables, "ledger_asset_override").forEach { row ->
                        val ledgerId = mapped("ledgers", row.optLong("ledger_id")) ?: return@forEach
                        val assetId = mapped("assets", row.optLong("asset_id")) ?: return@forEach
                        if (ledgerId in addedLedgerIds || assetId in addedAssetIds) db.execSQL(
                            "INSERT OR IGNORE INTO ledger_asset_override(ledger_id, asset_id, allowed) VALUES (?, ?, ?)",
                            arrayOf(ledgerId, assetId, row.optInt("allowed", 0).coerceIn(0, 1))
                        )
                    }
                }
                val newBalanceEffects = mutableMapOf<Long, BigInteger>()
                rows(tables, "asset_balance_events").forEach { row ->
                    val assetId = requiredId(mapped("assets", row.getLong("asset_id")))
                    // Validate the signed delta without applying it: the backup already contains the balance.
                    val event = AssetBalanceEvent(assetId = assetId, kind = row.getInt("kind"),
                        date = row.getString("date"), createdAt = row.getLong("created_at"),
                        balanceBeforeMinor = row.getLong("balance_before"), balanceAfterMinor = row.getLong("balance_after"))
                    if (insert("asset_balance_events", row) { it.put("asset_id", assetId) }) {
                        // An initial event describes the starting balance, including when backfilled
                        // from a newer backup for an already restored asset.
                        val delta = if (event.kind == AssetBalanceEvent.ADJUSTMENT) event.deltaMinor else 0L
                        newBalanceEffects.addBalanceEffect(assetId, BigInteger.valueOf(delta))
                        balanceEvents++
                    }
                }
                val backupRecords = rows(tables, "records")
                val assetIds = ids["assets"].orEmpty()
                backupRecords.forEach { row ->
                    val added = insert("records", row, beforeInsert = { hadMapping ->
                        val effects = recordBalanceEffects(row, assetIds)
                        // A local deletion has already taken effect. An old mapped row cannot
                        // be recreated on a retained account just by copying a source snapshot.
                        if (hadMapping && effects.any { it.assetId !in addedAssetIds }) {
                            throw RecordBalanceConflictException()
                        }
                        effects.forEach { effect ->
                            newBalanceEffects.addBalanceEffect(effect.assetId, effect.delta)
                        }
                    }) { content ->
                        content.put("ledger_id", requiredId(mapped("ledgers", row.getLong("ledger_id"))))
                        remapOptional(content, "category_id", row, mapped("categories", row.optLong("category_id")))
                        remapOptional(content, "asset_id", row, mapped("assets", row.optLong("asset_id")))
                        remapOptional(content, "destination_asset_id", row, mapped("assets", row.optLong("destination_asset_id")))
                        if (!row.isNull("photo_uri")) {
                            row.getString("photo_uri").takeIf(String::isNotBlank)?.let {
                                content.put("photo_uri", photos[it] ?: error("Missing record photo"))
                            }
                        }
                        if (!row.isNull("photo_uris")) {
                            row.getString("photo_uris").takeIf(String::isNotBlank)?.let { originals ->
                                content.put(
                                    "photo_uris",
                                    originals.split('|').filter(String::isNotBlank).joinToString("|") {
                                        photos[it] ?: error("Missing record photo")
                                    }
                                )
                            }
                        }
                    }
                    if (added) records++
                    else repairMissingRecordPhotos(
                        db, requiredId(mapped("records", row.getLong("id"))), row, photos
                    )
                }
                validateRetainedRecordBalances(
                    db, source, backupRecords, ids["records"].orEmpty(), assetIds, assetAmounts, newBalanceEffects
                )
                // Rebuild the exact authorized set inside this transaction, after the independent
                // retained-record guard. Source installation and aliases are bound by archiveHash.
                val digest = MessageDigest.getInstance("SHA-256")
                assetAmounts.filter { it.conflict }.sortedBy { it.localId }.forEach { plan ->
                    balanceConflicts++
                    digest.update("${plan.identities.first().rowId}:${plan.localId}:${plan.localAmount}:${plan.sourceAmount}:${plan.previousAmount};".toByteArray())
                }
                val conflicts = digest.digest()
                approval?.checkConflicts(conflicts)
                if (balanceConflicts > 0 && !(dryRun && useBackupBalances) && approval == null)
                    throw AssetBalanceConflictException()
                if (dryRun) previewApproval = PreviewApproval(archiveHash, conflicts)
                assetAmounts.forEach { reconcileAssetAmount(db, it) }
                rows(tables, "recurring_records").forEach { row ->
                    if (insert("recurring_records", row) { content ->
                            content.put("ledger_id", requiredId(mapped("ledgers", row.getLong("ledger_id"))))
                            remapOptional(content, "category_id", row, mapped("categories", row.optLong("category_id")))
                            remapOptional(content, "asset_id", row, mapped("assets", row.optLong("asset_id")))
                            remapOptional(content, "destination_asset_id", row, mapped("assets", row.optLong("destination_asset_id")))
                        }) {
                        val sourceId = row.getLong("id")
                        recurringProgress[sourceId]?.write(db, requiredId(mapped("recurring_records", sourceId)))
                        recurring++
                    }
                }
                rows(tables, "ai_chat_sessions").forEach { row ->
                    require(root.getInt("version") < 5 || row.has("ledger_id")) { "Missing session ledger scope" }
                    val oldId = row.getLong("id")
                    if (insert("ai_chat_sessions", row) { content ->
                            if (row.has("ledger_id") && !row.isNull("ledger_id")) {
                                content.put("ledger_id", requiredId(mapped("ledgers", row.getLong("ledger_id"))))
                            } else content.putNull("ledger_id")
                        }) {
                        sessions++
                        sessionArchive[oldId]?.let { state ->
                            val localId = requiredId(mapped("ai_chat_sessions", oldId))
                            db.update(
                                "ai_chat_sessions",
                                ContentValues().apply {
                                    put("archived_at", state.archivedAt)
                                    put("restored_at", state.restoredAt)
                                },
                                "id = ?",
                                arrayOf(localId.toString())
                            )
                        }
                    }
                }
                rows(tables, "ai_chat_messages").forEach { rawRow ->
                    val row = com.example.cardtally.database.AiChatRepository
                        .sanitizeBackupChatMessageRow(rawRow)
                    if (insert("ai_chat_messages", row) {
                            it.put("session_id", requiredId(mapped("ai_chat_sessions", row.getLong("session_id"))))
                        }) messages++
                }
                rows(tables, "ledger_shared_ledgers").forEach { row ->
                    val ledger = requiredId(mapped("ledgers", row.optLong("shared_ledger_id", row.optLong("ledger_id"))))
                    val sourceLedger = requiredId(mapped("ledgers", row.optLong("shared_source_ledger_id", row.optLong("source_ledger_id"))))
                    db.execSQL(
                        "INSERT OR IGNORE INTO ledger_shared_ledgers(shared_ledger_id, shared_source_ledger_id) VALUES (?, ?)",
                        arrayOf(ledger, sourceLedger)
                    )
                }
                rows(tables, "ledger_shared_assets").forEach { row ->
                    val ledger = requiredId(mapped("ledgers", row.optLong("shared_ledger_id", row.optLong("ledger_id"))))
                    val asset = requiredId(mapped("assets", row.optLong("shared_asset_id", row.optLong("asset_id"))))
                    db.execSQL(
                        "INSERT OR IGNORE INTO ledger_shared_assets(shared_ledger_id, shared_asset_id) VALUES (?, ?)",
                        arrayOf(ledger, asset)
                    )
                }
                disableUnavailableRecurringTasks(db)
                if (!dryRun) {
                    db.execSQL(
                        "INSERT OR REPLACE INTO backup_pending_settings(id, payload) VALUES (1, ?)",
                        arrayOf(encodePendingPreferences(preferences, ids, overwriteExisting = emptyTarget).toString())
                    )
                }
                if (!dryRun) db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        var result = MergeResult(ledgers, categories, assets, records, recurring, sessions, messages,
            skipped = skipped, different = different, balanceConflicts = balanceConflicts,
            balanceEvents = balanceEvents, approval = previewApproval)
        if (!dryRun) {
            try {
                restoreHooks?.replayPendingPreferencesAfterCommit?.invoke() ?: replayPendingPreferences()
            } catch (error: Exception) {
                result = result.copy(postCommitFailures = result.postCommitFailures +
                    PostCommitFailure(PostCommitStage.PREFERENCES, error))
            }
        }
        return result
    }

    private fun disableUnavailableRecurringTasks(db: SQLiteDatabase) {
        val availability = AssetAvailabilityRepository({ db }, { db })
        val incompatible = db.rawQuery(
            "SELECT id, ledger_id, asset_id FROM recurring_records " +
                "WHERE enabled = 1 AND type != 2 AND asset_id IS NOT NULL",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    if (!availability.isAvailable(db, cursor.getLong(1), cursor.getLong(2))) add(id)
                }
            }
        }
        incompatible.forEach { id ->
            db.execSQL("UPDATE recurring_records SET enabled = 0 WHERE id = ?", arrayOf(id))
        }
    }

    private fun rowDiffers(
        db: SQLiteDatabase, table: String, id: Long, expected: ContentValues, ignored: Set<String>
    ): Boolean = db.rawQuery("SELECT * FROM $table WHERE id = ?", arrayOf(id.toString())).use { cursor ->
        if (!cursor.moveToFirst()) return@use true
        expected.valueSet().any { item ->
            if (item.key in ignored) return@any false
            val index = cursor.getColumnIndex(item.key)
            if (index < 0) return@any true
            val current = if (cursor.isNull(index)) null else cursor.getString(index)
            val value = item.value?.toString()
            current != value
        }
    }

    private fun remapOptional(
        content: ContentValues, column: String, row: JSONObject, target: Long?
    ) {
        if (row.isNull(column) || row.optLong(column) <= 0L) content.putNull(column)
        else content.put(column, requiredId(target))
    }

    private fun recordBalanceEffects(row: JSONObject, assetIds: Map<Long, Long>): Set<RecordBalanceEffect> =
        recordBalanceEffects(
            row.getInt("type"), row.getLong("amount"), row.optLong("fee"),
            assetIds[row.optLong("asset_id")], assetIds[row.optLong("destination_asset_id")]
        )

    private fun recordBalanceEffects(
        type: Int, amount: Long, fee: Long, assetId: Long?, destinationId: Long?
    ): Set<RecordBalanceEffect> = buildSet {
        if (assetId != null) add(RecordBalanceEffect(
            assetId, if (type == 1) amount else -amount, if (type == 2) fee else 0
        ))
        if (type == 2 && destinationId != null) add(RecordBalanceEffect(destinationId, amount))
    }

    private fun MutableMap<Long, BigInteger>.addBalanceEffect(assetId: Long, delta: BigInteger) {
        this[assetId] = getOrDefault(assetId, BigInteger.ZERO) + delta
    }

    private fun validateRetainedRecordBalances(
        db: SQLiteDatabase, source: String, backupRecords: List<JSONObject>, recordIds: Map<Long, Long>,
        assetIds: Map<Long, Long>, assetAmounts: List<AssetAmountMerge>, newBalanceEffects: Map<Long, BigInteger>
    ) {
        val sourceHistoryAssets = assetAmounts.filter { it.snapshotChanged || it.added }
            .mapTo(newBalanceEffects.keys.toMutableSet()) { it.localId }
        if (sourceHistoryAssets.isEmpty()) return
        val localHistoryAssets = assetAmounts.filter { it.updatesBalance || it.added }
            .mapTo(mutableSetOf()) { it.localId }
        newBalanceEffects.forEach { (assetId, delta) ->
            if (delta.signum() != 0) localHistoryAssets += assetId
        }
        val backupByLocalId = backupRecords.associateBy { recordIds.getValue(it.getLong("id")) }
        // A missing record with this source's identity is a possible source deletion, not
        // part of the local-only total, even if the deletion has a net-zero balance effect.
        val missingSourceRecordIds = db.rawQuery(
            "SELECT local_row_id FROM backup_import_map WHERE source_id = ? AND table_name = 'records'",
            arrayOf(source)
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    val localId = cursor.getLong(0)
                    if (localId !in backupByLocalId) add(localId)
                }
            }
        }
        val localOnlyEffects = mutableMapOf<Long, BigInteger>()
        db.rawQuery("SELECT id, type, amount, fee, asset_id, destination_asset_id FROM records", null).use { cursor ->
            while (cursor.moveToNext()) {
                val localId = cursor.getLong(0)
                val backupRecord = backupByLocalId[localId]
                val localEffects = recordBalanceEffects(
                    cursor.getInt(1), cursor.getLong(2), cursor.getLong(3),
                    cursor.getLong(4).takeIf { it > 0 }, cursor.getLong(5).takeIf { it > 0 }
                )
                if (backupRecord == null && localId !in missingSourceRecordIds) {
                    localEffects.forEach { effect ->
                        if (effect.assetId in localHistoryAssets) {
                            localOnlyEffects.addBalanceEffect(effect.assetId, effect.delta)
                        }
                    }
                    continue
                }
                val backupEffects = backupRecord?.let { recordBalanceEffects(it, assetIds) }.orEmpty()
                if (localEffects.any { it.assetId in sourceHistoryAssets && it !in backupEffects } ||
                    backupEffects.any { it.assetId in sourceHistoryAssets && it !in localEffects }) {
                    throw RecordBalanceConflictException()
                }
            }
        }
        if (localOnlyEffects.values.any { it.signum() != 0 }) throw RecordBalanceConflictException()
    }

    private fun planAssetAmount(
        db: SQLiteDatabase, source: String, row: JSONObject, aliases: List<Identity>,
        localId: Long, added: Boolean
    ): AssetAmountMerge {
        val sourceAmount = row.getLong("amount")
        val identities = (listOf(Identity(source, "assets", row.getLong("id"))) + aliases).distinct()
        val previous = identities.firstNotNullOfOrNull { identity ->
            db.rawQuery(
                "SELECT source_amount FROM backup_asset_snapshot WHERE source_id = ? AND source_row_id = ? AND local_row_id = ?",
                arrayOf(identity.source, identity.rowId.toString(), localId.toString())
            ).use { if (it.moveToFirst()) it.getLong(0) else null }
        }
        val localAmount = db.rawQuery(
            "SELECT amount FROM assets WHERE id = ?", arrayOf(localId.toString())
        ).use { check(it.moveToFirst()); it.getLong(0) }
        return AssetAmountMerge(identities, localId, localAmount, sourceAmount, previous, added)
    }

    private fun reconcileAssetAmount(db: SQLiteDatabase, plan: AssetAmountMerge) {
        if (plan.updatesBalance) {
            db.execSQL("UPDATE assets SET amount = ? WHERE id = ?", arrayOf(plan.sourceAmount, plan.localId))
        }
        plan.identities.forEach { identity ->
            db.execSQL(
                "INSERT OR REPLACE INTO backup_asset_snapshot(source_id, source_row_id, local_row_id, source_amount) VALUES (?, ?, ?, ?)",
                arrayOf(identity.source, identity.rowId.toString(), plan.localId, plan.sourceAmount)
            )
        }
    }

    private fun removePristineSeed(db: SQLiteDatabase): Boolean {
        val seedLedger = db.rawQuery(
            "SELECT id, name, subtitle, shared_asset_ids, sort_order, icon_name FROM ledgers", null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return false
            val row = listOf(cursor.getString(1), cursor.getString(2), cursor.getString(3),
                cursor.getString(4), cursor.getString(5))
            if (cursor.moveToNext() || row != listOf("日常", "日常账本", "", "0", "tabler_book")) return false
            cursor.moveToFirst()
            cursor.getLong(0)
        }
        val dependentTables = listOf(
            "assets", "asset_balance_events", "records", "recurring_records", "ai_chat_sessions", "ai_chat_messages",
            "ledger_shared_assets", "ledger_shared_ledgers", "backup_import_map", "backup_asset_snapshot"
        )
        if (dependentTables.any { table ->
                db.rawQuery("SELECT 1 FROM $table LIMIT 1", null).use { it.moveToFirst() }
            }) return false
        val actual = mutableMapOf<String, String>()
        val actualOrders = mutableMapOf<String, Int>()
        val matches = db.rawQuery(
            "SELECT c.type, COALESCE(p.name, ''), c.name, c.icon, c.ledger_id, c.color, c.sort_order " +
                "FROM categories c LEFT JOIN categories p ON p.id = c.parent_id", null
        ).use { cursor ->
            var count = 0
            while (cursor.moveToNext()) {
                count++
                if (cursor.getLong(4) != seedLedger) return@use false
                val key = "${cursor.getInt(0)}|${cursor.getString(1)}|${cursor.getString(2)}"
                if (cursor.getString(5) != "#F5F5F5") return@use false
                actualOrders[key] = cursor.getInt(6)
                if (actual.put(key, cursor.getString(3)) != null) return@use false
            }
            val currentEntries = DefaultCategoryCatalog.entries
            val currentIcons = currentEntries.associate { it.pathKey to it.icon }
            val currentOrders = currentEntries.associate { it.pathKey to it.sortOrder }
            val legacy19 = com.example.cardtally.database.LegacyCategoryCatalog19.entries
            val matchesLegacy19 = actual == legacy19.associate { it.pathKey to it.icon } &&
                actualOrders == legacy19.associate { it.pathKey to it.sortOrder }
            val priorDefault = com.example.cardtally.database.CategoryCatalogV2.entries
            val matchesPriorDefault = actual == priorDefault.associate { it.pathKey to it.icon } &&
                actualOrders == priorDefault.associate { it.pathKey to it.sortOrder }
            val referenced = com.example.cardtally.database.ReferencedCategoryCatalog.entries
            val matchesReferenced = actual == referenced.associate { it.pathKey to it.icon } &&
                actualOrders == referenced.associate { it.pathKey to it.sortOrder }
            count == actual.size && ((actual == currentIcons && actualOrders == currentOrders) || matchesPriorDefault ||
                matchesReferenced || matchesLegacy19)
        }
        if (!matches) return false
        db.delete("categories", null, null)
        db.delete("ledgers", "id = ?", arrayOf(seedLedger.toString()))
        return true
    }

    private fun repairMissingRecordPhotos(
        db: SQLiteDatabase, localId: Long, source: JSONObject, photos: Map<String, String>
    ) {
        val currentUris = db.rawQuery(
            "SELECT photo_uri, photo_uris FROM records WHERE id = ?",
            arrayOf(localId.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) return
            cursor.getString(1).orEmpty().split('|').filter(String::isNotBlank)
                .ifEmpty { cursor.getString(0)?.let { listOf(it) }.orEmpty() }
        }
        if (currentUris.isEmpty()) return
        val hasMissingFile = currentUris.any { uri ->
            !runCatching {
                context.contentResolver.openInputStream(Uri.parse(uri))?.use { true } == true
            }.getOrDefault(false)
        }
        if (!hasMissingFile) return
        val originals = if (!source.isNull("photo_uris")) {
            source.getString("photo_uris").split('|').filter(String::isNotBlank)
        } else emptyList()
        val sourceUris = originals.ifEmpty {
            if (source.isNull("photo_uri")) emptyList()
            else listOf(source.getString("photo_uri"))
        }
        if (sourceUris.isEmpty()) return
        val restored = sourceUris.map { photos[it] ?: error("Missing record photo") }
        db.update(
            "records",
            ContentValues().apply {
                put("photo_uri", restored.first())
                put("photo_uris", restored.joinToString("|"))
            },
            "id = ?",
            arrayOf(localId.toString())
        )
    }

    private fun requiredId(value: Long?): Long = value ?: error("Missing referenced backup row")

    private fun rows(tables: JSONObject, table: String): List<JSONObject> {
        if (table == "asset_balance_events" && !tables.has(table)) return emptyList()
        val array = tables.getJSONArray(table)
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    private fun readRecurringProgress(root: JSONObject, tables: JSONObject): Map<Long, RecurringProgress> {
        if (!root.has("recurringProgress")) return emptyMap()
        val templates = rows(tables, "recurring_records").associateBy { it.getLong("id") }
        val progress = root.getJSONArray("recurringProgress")
        return buildMap {
            for (index in 0 until progress.length()) {
                val item = progress.getJSONObject(index)
                val id = item.getLong("template_id")
                val template = requireNotNull(templates[id]) { "Unknown recurring template" }
                require(!containsKey(id) && item.get("template_id").toString() == id.toString())
                fun date(key: String): String? {
                    require(item.has(key))
                    if (item.isNull(key)) return null
                    val value = item.getString(key)
                    RecurringScheduleCalculator.dayAfter(value) // Strict canonical date parsing.
                    return value
                }
                val completed = date("last_completed")
                val effective = date("effective_from")
                val next = template.getString("next_due_date")
                RecurringScheduleCalculator.dayAfter(next)
                require(completed == null || (completed < next && (effective == null || completed < effective)))
                require(effective == null || effective <= next)
                put(id, RecurringProgress(completed, effective))
            }
        }
    }

    private fun rowValues(row: JSONObject): ContentValues = ContentValues().apply {
        row.keys().forEach { key ->
            when (val value = row.get(key)) {
                JSONObject.NULL -> putNull(key)
                is Boolean -> put(key, if (value) 1 else 0)
                is Int -> put(key, value)
                is Long -> put(key, value)
                is Double -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    private fun typedPreferences(): JSONObject {
        val all = JSONObject()
        val names = KNOWN_PREFS + File(context.applicationInfo.dataDir, "shared_prefs")
            .listFiles().orEmpty().filter { it.extension == "xml" }.map { it.nameWithoutExtension }
        names.filterNot { it in EXCLUDED_PREFS }.forEach { name ->
                val values = JSONObject()
                context.getSharedPreferences(name, Context.MODE_PRIVATE)
                    .all.forEach preference@ { (key, value) ->
                        if (isNonRestorablePreferenceKey(name, key)) return@preference
                        val type = when (value) {
                            is Boolean -> "boolean"
                            is Int -> "int"
                            is Long -> "long"
                            is Float -> "float"
                            is Set<*> -> "string_set"
                            else -> "string"
                        }
                        val encoded = if (value is Set<*>) JSONArray(value.map { it.toString() })
                        else value ?: JSONObject.NULL
                        values.put(key, JSONObject().put("type", type).put("value", encoded))
                    }
                all.put(name, values)
            }
        return all
    }

    private fun validatePreferences(all: JSONObject) {
        all.keys().forEach { name ->
            require(name !in EXCLUDED_PREFS && name.isNotBlank() && name != "." &&
                name != ".." && !name.contains('/') && !name.contains('\\')) {
                "Invalid preference file"
            }
            val values = all.getJSONObject(name)
            values.keys().forEach { key ->
                require(!isNonRestorablePreferenceKey(name, key)) {
                    "Authorization state is not restorable"
                }
                val item = values.getJSONObject(key)
                val type = item.getString("type")
                require(type in PREF_TYPES) { "Invalid preference type" }
                val expectedType = expectedPreferenceType(name, key)
                require(expectedType == null || expectedType == type) {
                    "Incompatible preference type"
                }
                require(item.has("value")) { "Missing preference value" }
                val value = item.get("value")
                require(
                    when (type) {
                        "boolean" -> value is Boolean
                        "int", "long", "float" -> value is Number
                        "string" -> value is String
                        "string_set" -> value is JSONArray &&
                            (0 until value.length()).all { value.opt(it) is String }
                        else -> false
                    }
                ) { "Invalid preference value" }
            }
        }
    }

    private fun writePreferences(
        all: JSONObject, ids: Map<String, Map<Long, Long>>, overwriteExisting: Boolean
    ) {
        all.keys().forEach { name ->
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            val values = all.getJSONObject(name)
            values.keys().forEach preference@ { key ->
                if (isNonRestorablePreferenceKey(name, key)) return@preference
                val restoredKey = if (name == "default_record_asset_prefs" && key.startsWith("ledger_")) {
                    val sourceLedgerId = key.removePrefix("ledger_").substringBefore("_default_").toLongOrNull()
                        ?: return@preference
                    val localLedgerId = ids["ledgers"]?.get(sourceLedgerId) ?: return@preference
                    "ledger_${localLedgerId}_default_${key.substringAfter("_default_")}"
                } else key
                if (!overwriteExisting && prefs.contains(restoredKey)) return@preference
                val item = values.getJSONObject(key)
                val value = item.get("value")
                val type = item.getString("type")
                val targetTable = when {
                    name == "ledger_session" && key == "current_ledger_id" -> "ledgers"
                    name == "default_record_asset_prefs" && key.endsWith("_asset_id") -> "assets"
                    name == "ai_assistant_settings_prefs" && key == "active_session_id" -> "ai_chat_sessions"
                    else -> null
                }
                val remapped = if (targetTable != null && value is Number && value.toLong() > 0L) {
                    ids[targetTable]?.get(value.toLong()) ?: 0L
                } else null
                when (type) {
                    "boolean" -> editor.putBoolean(restoredKey, value as Boolean)
                    "int" -> editor.putInt(restoredKey, (remapped ?: (value as Number).toLong()).toInt())
                    "long" -> editor.putLong(restoredKey, remapped ?: (value as Number).toLong())
                    "float" -> editor.putFloat(restoredKey, (value as Number).toFloat())
                    "string" -> {
                        val restored = if (name == "record_category_order_prefs") {
                            value.toString().split(',').mapNotNull { it.toLongOrNull() }
                                .mapNotNull { ids["categories"]?.get(it) }.joinToString(",")
                        } else value.toString()
                        editor.putString(restoredKey, restored)
                    }
                    "string_set" -> {
                        val array = value as JSONArray
                        editor.putStringSet(restoredKey, (0 until array.length()).map { array.getString(it) }.toSet())
                    }
                }
            }
            check(editor.commit()) { "Could not restore preferences" }
        }
    }

    private fun encodePendingPreferences(
        preferences: JSONObject,
        ids: Map<String, Map<Long, Long>>,
        overwriteExisting: Boolean
    ): JSONObject = JSONObject().apply {
        put("preferences", preferences)
        put("overwriteExisting", overwriteExisting)
        put("ids", JSONObject().apply {
            ids.forEach { (table, mapping) ->
                put(table, JSONObject().apply {
                    mapping.forEach { (sourceId, localId) -> put(sourceId.toString(), localId) }
                })
            }
        })
    }

    /** Replays settings left pending when a previous import stopped after its DB commit. */
    private fun replayPendingPreferences() {
        val payload = DatabaseHelper(context).use { helper ->
            helper.readableDatabase.rawQuery(
                "SELECT payload FROM backup_pending_settings WHERE id = 1", null
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        } ?: return
        val pending = JSONObject(payload)
        val ids = mutableMapOf<String, Map<Long, Long>>()
        val encodedIds = pending.getJSONObject("ids")
        encodedIds.keys().forEach { table ->
            val tableIds = encodedIds.getJSONObject(table)
            ids[table] = buildMap {
                tableIds.keys().forEach { sourceId ->
                    put(sourceId.toLong(), tableIds.getLong(sourceId))
                }
            }
        }
        writePreferences(
            pending.getJSONObject("preferences"),
            ids,
            overwriteExisting = pending.getBoolean("overwriteExisting")
        )
        AiAssistantSettingsHelper.clearLegacyTextDirectoryConsent(context)
        DatabaseHelper(context).use { helper ->
            helper.writableDatabase.delete("backup_pending_settings", "id = 1", null)
        }
    }

    private fun sourceId(): String {
        val preferences = context.getSharedPreferences("backup_internal", Context.MODE_PRIVATE)
        val existing = preferences.getString("source_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        check(preferences.edit().putString("source_id", created).commit())
        return created
    }

    private fun readLimited(input: InputStream, maxBytes: Int): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= maxBytes) { "Backup manifest is too large" }
            bytes.write(buffer, 0, count)
        }
        return bytes.toByteArray()
    }

    companion object {
        private val ENCRYPTED_MAGIC = byteArrayOf('C'.code.toByte(), 'T'.code.toByte(), 'B'.code.toByte(), '3'.code.toByte())
        private const val FORMAT = "cardtally-backup"
        private const val VERSION = 9
        private const val GLOBAL_AVAILABILITY_DEFAULT_VERSION = 8
        private const val MAX_MANIFEST_BYTES = 128 * 1024 * 1024
        private const val MAX_PHOTO_BYTES = 50L * 1024 * 1024
        private const val MAX_TOTAL_PHOTO_BYTES = 1024L * 1024 * 1024
        private const val MAX_ENCRYPTED_BYTES = 1200L * 1024 * 1024
        private val EXCLUDED_PREFS = setOf("beta_reset_control", "backup_internal", "launch_analytics",
            com.example.cardtally.diagnostics.AppDiagnostics.PREFERENCE_FILE)
        private val KNOWN_PREFS = setOf(
            "ai_assistant_settings_prefs", "asset_display_prefs", "quick_add_prefs",
            "record_photo_settings", "record_entry_mode_prefs", "ledger_ux_prefs",
            "category_hierarchy_settings_prefs", "ledger_session", "theme_prefs",
            "default_record_asset_prefs", "cardtally_preferences", "language_prefs",
            "statistics_ranking_mode_prefs", "scroll_top_fab_prefs",
            "record_category_order_prefs", "bottom_navigation_prefs"
        )
        private val PREF_TYPES = setOf("boolean", "int", "long", "float", "string", "string_set")
        private val ROW_TABLES = listOf(
            "ledgers", "ledger_shared_assets", "ledger_shared_ledgers", "categories", "assets",
            "records", "recurring_records", "ai_chat_sessions", "ai_chat_messages", "asset_balance_events",
            "ledger_asset_policy", "ledger_asset_allow", "asset_ledger_policy", "asset_ledger_allow",
            "ledger_asset_override"
        )
        private val POLICY_TABLES = setOf(
            "ledger_asset_policy", "ledger_asset_allow", "asset_ledger_policy", "asset_ledger_allow",
            "ledger_asset_override"
        )
        private val ID_TABLES = listOf(
            "ledgers", "categories", "assets", "records", "recurring_records",
            "ai_chat_sessions", "ai_chat_messages", "asset_balance_events"
        )
    }
}
