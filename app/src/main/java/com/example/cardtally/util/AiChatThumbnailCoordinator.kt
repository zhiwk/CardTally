package com.example.cardtally.util

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide serial owner for sent-image thumbnail writes and orphan cleanup.
 *
 * Thumbnail file generation/save, DB token binding and startup/entry orphan cleanup all run
 * through one queue so cleanup can never observe an in-progress temp file or delete a just-saved
 * token before its DB commit. Pending memory previews are published to the current/new view
 * without holding any Context or Activity; listeners are explicitly removed with the view.
 */
internal object AiChatThumbnailCoordinator {
    interface Listener {
        fun onPendingChanged(sessionId: Long, messageId: Long) {}
        fun onTokenBound(sessionId: Long, messageId: Long, token: String) {}
        fun onPendingFailed(sessionId: Long, messageId: Long) {}
    }

    private data class Key(val sessionId: Long, val messageId: Long)

    private class PendingEntry(
        val key: Key,
        val generation: Long,
        var bitmap: Bitmap?,
        var token: String? = null
    )

    private sealed interface BindOutcome {
        data class Bound(val token: String) : BindOutcome
        data class Existing(val token: String) : BindOutcome
        data object Failed : BindOutcome
        data object Cancelled : BindOutcome
    }

    private const val MAX_RETAINED_ENTRIES = 16
    private const val MAX_RETAINED_BITMAP_BYTES = 8 * 1024 * 1024L
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "cardtally-ai-thumbnail").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val lock = Any()
    private val bindLock = Any()
    private val generation = AtomicLong(0L)
    private val entries = LinkedHashMap<Key, PendingEntry>()

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    /**
     * Confirmed sent image hook. Registers its memory preview immediately and queues the bounded
     * file/DB work on the global serial queue; the task captures only application context data.
     */
    fun enqueueSentImage(
        context: Context,
        imageUri: Uri,
        userMessage: AiChatMessage,
        sessionId: Long,
        ledgerId: Long,
        previewBitmap: Bitmap?,
        onProcessedJpeg: ((ByteArray?) -> Unit)? = null
    ) {
        if (userMessage.id <= 0L || userMessage.role != AiChatRole.USER ||
            userMessage.sessionId != sessionId || sessionId <= 0L
        ) {
            onProcessedJpeg?.invoke(null)
            return
        }
        if (!userMessage.localThumbnail.isNullOrBlank()) {
            onProcessedJpeg?.invoke(null)
            return
        }
        val appContext = context.applicationContext
        val key = Key(sessionId, userMessage.id)
        val entryGeneration = synchronized(lock) {
            val value = generation.incrementAndGet()
            entries[key] = PendingEntry(
                key = key,
                generation = value,
                bitmap = retainedBitmap(previewBitmap)
            )
            trimRetainedEntriesLocked()
            value
        }
        notifyPending(key)
        executor.execute {
            var delivered = false
            val deliverProcessed: (ByteArray?) -> Unit = { jpeg ->
                if (!delivered) {
                    delivered = true
                    onProcessedJpeg?.invoke(jpeg)
                }
            }
            try {
                persistSentThumbnail(
                    appContext, appContext.contentResolver, imageUri,
                    key, entryGeneration, ledgerId, deliverProcessed
                )
            } catch (_: Exception) {
                failPending(key, entryGeneration)
            } finally {
                deliverProcessed(null)
            }
        }
    }

    /** Queues orphan cleanup behind every already-submitted thumbnail write on the same queue. */
    fun enqueueOrphanCleanup(context: Context) {
        val appContext = context.applicationContext
        executor.execute {
            runCatching {
                DatabaseHelper(appContext).use { helper ->
                    helper.cleanupAiChatThumbnailOrphans()
                }
            }
        }
    }

    /**
     * Cancels only unbound pending work for a session (for example before deleting it).
     * Existing bound/committed image tokens are never touched.
     */
    fun cancelPendingForSession(sessionId: Long) {
        if (sessionId <= 0L) return
        val cancelled = synchronized(bindLock) {
            synchronized(lock) {
                val keys = entries.values
                    .filter { it.key.sessionId == sessionId && it.token == null }
                    .map { it.key }
                keys.forEach { entries.remove(it) }
                keys
            }
        }
        cancelled.forEach { key -> notifyPending(key) }
    }

    /** Returns the in-memory pending/loading preview for a user message, if still retained. */
    fun pendingBitmap(sessionId: Long, messageId: Long, knownToken: String? = null): Bitmap? {
        if (sessionId <= 0L || messageId <= 0L) return null
        return synchronized(lock) {
            val entry = entries[Key(sessionId, messageId)] ?: return null
            if (knownToken != null && entry.token != knownToken) return null
            entry.bitmap?.takeIf { !it.isRecycled }
        }
    }

    /**
     * Releases a bound entry only when the requested token matches (or no token was requested).
     * An in-flight unbound write is never cancelled by another message's image load.
     */
    fun releasePending(sessionId: Long, messageId: Long, token: String?) {
        if (sessionId <= 0L || messageId <= 0L) return
        synchronized(lock) {
            val key = Key(sessionId, messageId)
            val entry = entries[key] ?: return
            val boundToken = entry.token ?: return
            if (token != null && token != boundToken) return
            entries.remove(key)
        }
    }

    /** Test-only reset avoiding stale previews/listeners when a test database is recreated. */
    internal fun clearPendingForTest() {
        synchronized(bindLock) {
            synchronized(lock) { entries.clear() }
        }
        listeners.clear()
    }

    /** Seeds a display preview for a sent image; production flow reaches this via enqueueSentImage. */
    internal fun rememberPendingPreview(sessionId: Long, messageId: Long, bitmap: Bitmap?) {
        if (sessionId <= 0L || messageId <= 0L) return
        val key = Key(sessionId, messageId)
        synchronized(lock) {
            val value = generation.incrementAndGet()
            entries[key] = PendingEntry(key, value, retainedBitmap(bitmap))
            trimRetainedEntriesLocked()
        }
        notifyPending(key)
    }

    private fun persistSentThumbnail(
        context: Context,
        resolver: ContentResolver,
        imageUri: Uri,
        key: Key,
        entryGeneration: Long,
        ledgerId: Long,
        onProcessedJpeg: (ByteArray?) -> Unit
    ) {
        if (!isPendingCurrent(key, entryGeneration)) return
        val jpeg = AiChatThumbnailStore.createDisplayImage(
            context, resolver, imageUri,
            isCancelled = { !isPendingCurrent(key, entryGeneration) }
        )
        if (jpeg == null) {
            failPending(key, entryGeneration)
            return
        }
        if (!isPendingCurrent(key, entryGeneration)) return
        val token = AiChatThumbnailStore.save(context, jpeg)
        if (token == null) {
            deliverIfCurrent(key, entryGeneration, jpeg, onProcessedJpeg)
            failPending(key, entryGeneration)
            return
        }
        var outcome: BindOutcome = BindOutcome.Cancelled
        // bindLock serializes only the short DB bind with session cancellation; the global
        // state lock stays free so UI preview reads never wait on SQLite.
        synchronized(bindLock) {
            if (isPendingCurrent(key, entryGeneration)) {
                val result = bindTokenToMessage(context, ledgerId, key, token)
                outcome = result
                when (result) {
                    is BindOutcome.Bound,
                    is BindOutcome.Existing,
                    is BindOutcome.Failed -> {
                        deliverIfCurrent(key, entryGeneration, jpeg, onProcessedJpeg)
                        removeEntryLocked(key, entryGeneration)
                    }
                    is BindOutcome.Cancelled -> Unit
                }
            }
        }
        if (outcome !is BindOutcome.Bound) {
            AiChatThumbnailStore.delete(context, token)
        }
        when (outcome) {
            is BindOutcome.Bound -> notifyBound(key, outcome.token)
            is BindOutcome.Existing -> notifyBound(key, outcome.token)
            is BindOutcome.Failed -> notifyFailed(key)
            is BindOutcome.Cancelled -> Unit
        }
    }

    /** Runs under [bindLock] (never the global state lock) so UI reads do not wait on SQLite. */
    private fun bindTokenToMessage(
        context: Context,
        ledgerId: Long,
        key: Key,
        token: String
    ): BindOutcome {
        return try {
            DatabaseHelper(context, ledgerId).use { helper ->
                val existing = helper.getAiChatMessages(key.sessionId)
                    .firstOrNull { it.id == key.messageId && it.role == AiChatRole.USER }
                    ?: return@use BindOutcome.Failed
                val existingToken = existing.localThumbnail?.takeIf { it.isNotBlank() }
                if (existingToken != null) return@use BindOutcome.Existing(existingToken)
                val rows = helper.updateAiChatMessage(existing.copy(localThumbnail = token))
                if (rows > 0) BindOutcome.Bound(token) else BindOutcome.Failed
            }
        } catch (_: Exception) {
            BindOutcome.Failed
        }
    }

    /** Delivers the processed JPEG only while the pending entry still belongs to this request. */
    private fun deliverIfCurrent(
        key: Key,
        entryGeneration: Long,
        jpeg: ByteArray,
        onProcessedJpeg: (ByteArray?) -> Unit
    ): Boolean = synchronized(lock) {
        val entry = entries[key]
        if (entry != null && entry.generation == entryGeneration && entry.token == null) {
            onProcessedJpeg(jpeg)
            true
        } else false
    }

    private fun removeEntryLocked(key: Key, entryGeneration: Long) {
        synchronized(lock) {
            val entry = entries[key]
            if (entry != null && entry.generation == entryGeneration) {
                entries.remove(key)
            }
        }
    }

    private fun retainedBitmap(bitmap: Bitmap?): Bitmap? {
        if (bitmap == null || bitmap.isRecycled) return null
        return bitmap.takeIf { it.allocationByteCount.toLong() <= MAX_RETAINED_BITMAP_BYTES }
    }

    private fun failPending(key: Key, entryGeneration: Long) {
        val removed = synchronized(lock) {
            val entry = entries[key]
            if (entry != null && entry.generation == entryGeneration && entry.token == null) {
                entries.remove(key)
                true
            } else false
        }
        if (removed) notifyFailed(key)
    }

    private fun isPendingCurrent(key: Key, entryGeneration: Long): Boolean =
        synchronized(lock) {
            val entry = entries[key]
            entry != null && entry.generation == entryGeneration && entry.token == null
        }

    private fun trimRetainedEntriesLocked() {
        if (entries.size > MAX_RETAINED_ENTRIES) {
            val iterator = entries.entries.iterator()
            while (entries.size > MAX_RETAINED_ENTRIES && iterator.hasNext()) {
                if (iterator.next().value.token != null) iterator.remove()
            }
        }
        var totalBytes = 0L
        for (entry in entries.values) {
            val bitmap = entry.bitmap ?: continue
            if (bitmap.isRecycled) {
                entry.bitmap = null
            } else {
                totalBytes += bitmap.allocationByteCount.toLong()
            }
        }
        if (totalBytes <= MAX_RETAINED_BITMAP_BYTES) return
        val iterator = entries.entries.iterator()
        while (totalBytes > MAX_RETAINED_BITMAP_BYTES && iterator.hasNext()) {
            val entry = iterator.next().value
            val bitmap = entry.bitmap ?: continue
            totalBytes -= bitmap.allocationByteCount.toLong()
            entry.bitmap = null
        }
    }

    private fun notifyPending(key: Key) {
        mainHandler.post {
            listeners.forEach { it.onPendingChanged(key.sessionId, key.messageId) }
        }
    }

    private fun notifyBound(key: Key, token: String) {
        mainHandler.post {
            listeners.forEach { it.onTokenBound(key.sessionId, key.messageId, token) }
        }
    }

    private fun notifyFailed(key: Key) {
        mainHandler.post {
            listeners.forEach { it.onPendingFailed(key.sessionId, key.messageId) }
        }
    }
}
