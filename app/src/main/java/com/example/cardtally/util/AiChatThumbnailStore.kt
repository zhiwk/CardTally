package com.example.cardtally.util

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.example.cardtally.ai.AiVisionImageProcessor
import java.io.File
import java.util.UUID

/** App-private, bounded, opaque display images for locally sent AI chat images. */
internal object AiChatThumbnailStore {
    private const val DIRECTORY_NAME = "ai_chat_thumbnails"
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    private val TOKEN_PATTERN = Regex("[0-9a-f]{32}")

    fun isValidToken(token: String?): Boolean =
        token != null && TOKEN_PATTERN.matches(token)

    fun directory(context: Context): File = File(context.filesDir, DIRECTORY_NAME)

    fun save(context: Context, jpeg: ByteArray): String? {
        if (jpeg.isEmpty() || jpeg.size > MAX_IMAGE_BYTES) return null
        val dir = directory(context)
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val token = UUID.randomUUID().toString().replace("-", "")
        val temp = File(dir, ".tmp-$token")
        val target = File(dir, "$token.jpg")
        return try {
            temp.outputStream().use { output -> output.write(jpeg) }
            if (!temp.renameTo(target)) {
                temp.delete()
                null
            } else token
        } catch (_: Exception) {
            temp.delete()
            target.delete()
            null
        }
    }

    fun createDisplayImage(
        context: Context,
        resolver: ContentResolver,
        uri: Uri,
        isCancelled: () -> Boolean = { false }
    ): ByteArray? = try {
        AiVisionImageProcessor.toProcessedJpeg(resolver, uri, isCancelled)
    } catch (_: Exception) {
        null
    }

    fun file(context: Context, token: String?): File? {
        if (!isValidToken(token)) return null
        val file = File(directory(context), "$token.jpg")
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun delete(context: Context, token: String?) {
        if (!isValidToken(token)) return
        runCatching { File(directory(context), "$token.jpg").delete() }
        if (token != null) AiChatThumbnailLoader.evict(token)
    }

    fun cleanupOrphans(context: Context, referencedTokens: Set<String>) {
        val dir = directory(context)
        val files = dir.listFiles() ?: return
        files.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            val token = name.removeSuffix(".jpg").takeIf { name.endsWith(".jpg") }
            val orphan = if (name.startsWith(".tmp-")) true else {
                token == null || !isValidToken(token) || token !in referencedTokens
            }
            if (orphan) {
                if (token != null && isValidToken(token)) AiChatThumbnailLoader.evict(token)
                runCatching { file.delete() }
            }
        }
    }
}
