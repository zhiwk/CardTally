package com.example.cardtally.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/** Bounded cache and background decoder for local chat display images. */
internal object AiChatThumbnailLoader {
    const val CHAT_MAX_DIMENSION = 1_280
    const val VIEWER_MAX_DIMENSION = 1_600
    private const val MAX_DECODE_PIXELS = 2_400_000L

    private class TokenState(
        var generation: Long = 0L,
        var activeLoads: Int = 0
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cacheMaxKb = (Runtime.getRuntime().maxMemory() / 1024L / 16L)
        .coerceIn(1024L, 16384L).toInt()
    private val cache = object : LruCache<String, Bitmap>(cacheMaxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    // Only tokens with an in-flight decode keep state, so invalidating a token is always visible
    // to its pending decode without retaining unbounded token history.
    private val tokenStates = HashMap<String, TokenState>()

    fun loadInto(
        context: Context,
        token: String,
        imageView: ImageView,
        maxDimension: Int = CHAT_MAX_DIMENSION,
        onUnavailable: () -> Unit = {},
        onLoaded: (Bitmap) -> Unit = {}
    ) {
        imageView.tag = token
        val file = AiChatThumbnailStore.file(context, token)
        if (file == null) {
            imageView.setImageDrawable(null)
            onUnavailable()
            return
        }
        val cacheKey = cacheKey(token, maxDimension)
        val cached = synchronized(cache) { cache.get(cacheKey) }
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
            onLoaded(cached)
            return
        }
        val appContext = context.applicationContext
        val startedGeneration = beginLoad(token)
        executor.execute {
            val bitmap = decode(appContext, token, file, maxDimension)
            val fileAvailable = AiChatThumbnailStore.file(appContext, token) != null
            val cachedResult = finishLoad(
                token, startedGeneration, cacheKey, bitmap.takeIf { fileAvailable }
            )
            mainHandler.post {
                if (imageView.tag != token) return@post
                val deliverable = cachedResult &&
                    bitmap != null && !bitmap.isRecycled &&
                    AiChatThumbnailStore.file(appContext, token) != null
                if (deliverable) {
                    imageView.setImageBitmap(bitmap)
                    onLoaded(bitmap)
                } else {
                    imageView.setImageDrawable(null)
                    onUnavailable()
                }
            }
        }
    }

    fun loadBitmap(
        context: Context,
        token: String,
        maxDimension: Int = CHAT_MAX_DIMENSION,
        callback: (Bitmap?) -> Unit
    ) {
        val cacheKey = cacheKey(token, maxDimension)
        val cached = synchronized(cache) { cache.get(cacheKey) }
        if (cached != null && !cached.isRecycled) {
            callback(cached)
            return
        }
        val file = AiChatThumbnailStore.file(context, token)
        if (file == null) {
            callback(null)
            return
        }
        val appContext = context.applicationContext
        val startedGeneration = beginLoad(token)
        executor.execute {
            val bitmap = decode(appContext, token, file, maxDimension)
            val fileAvailable = AiChatThumbnailStore.file(appContext, token) != null
            val deliverable = finishLoad(
                token, startedGeneration, cacheKey, bitmap.takeIf { fileAvailable }
            )
            mainHandler.post {
                val valid = deliverable && bitmap != null && !bitmap.isRecycled &&
                    AiChatThumbnailStore.file(appContext, token) != null
                callback(if (valid) bitmap else null)
            }
        }
    }

    fun evict(token: String) {
        if (token.isBlank()) return
        synchronized(cache) {
            tokenStates[token]?.let { state ->
                state.generation++
                if (state.activeLoads <= 0) tokenStates.remove(token)
            }
            cache.snapshot().keys
                .filter { it.startsWith("$token@") }
                .forEach { key -> cache.remove(key) }
        }
    }

    fun clear() {
        synchronized(cache) {
            val iterator = tokenStates.entries.iterator()
            while (iterator.hasNext()) {
                val state = iterator.next().value
                state.generation++
                if (state.activeLoads <= 0) iterator.remove()
            }
            cache.evictAll()
        }
    }

    private fun beginLoad(token: String): Long = synchronized(cache) {
        val state = tokenStates.getOrPut(token) { TokenState() }
        state.activeLoads++
        state.generation
    }

    private fun finishLoad(
        token: String,
        startedGeneration: Long,
        cacheKey: String,
        bitmap: Bitmap?
    ): Boolean = synchronized(cache) {
        val state = tokenStates[token]
        val valid = state != null && state.generation == startedGeneration
        if (state != null) {
            state.activeLoads--
            if (state.activeLoads <= 0) tokenStates.remove(token)
        }
        val usable = valid && bitmap != null && !bitmap.isRecycled
        if (usable) cache.put(cacheKey, bitmap!!)
        usable
    }

    private fun cacheKey(token: String, maxDimension: Int): String =
        "$token@${maxDimension.coerceIn(64, VIEWER_MAX_DIMENSION)}"

    private fun decode(context: Context, token: String, file: File, maxDimension: Int): Bitmap? {
        val actual = AiChatThumbnailStore.file(context, token) ?: return null
        if (actual.absolutePath != file.absolutePath) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(actual.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val limit = maxDimension.coerceIn(64, VIEWER_MAX_DIMENSION)
            var sample = 1
            while (true) {
                val width = (bounds.outWidth + sample - 1) / sample
                val height = (bounds.outHeight + sample - 1) / sample
                if (width <= limit && height <= limit &&
                    width.toLong() * height <= MAX_DECODE_PIXELS
                ) break
                sample *= 2
            }
            BitmapFactory.decodeFile(
                actual.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            )
        } catch (_: Exception) {
            null
        }
    }
}
