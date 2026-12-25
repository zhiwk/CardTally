package com.example.cardtally.ai

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InterruptedIOException

/** Bounded in-memory processing for one system-picker image; the upload payload never creates a file. */
internal object AiVisionImageProcessor {
    private const val MAX_SOURCE_DIMENSION = 32_768
    private const val MAX_SOURCE_BYTES = 8 * 1024 * 1024
    private const val MAX_DIMENSION = 1_600
    private const val MAX_DECODE_PIXELS = 2_097_152L
    private const val MAX_ENCODED_BYTES = 2 * 1024 * 1024
    private const val MAX_PREVIEW_DIMENSION = 192

    fun previewBitmap(resolver: ContentResolver, uri: Uri): Bitmap? {
        val bytes = readSource(resolver, uri)
        val bounds = decodeBounds(bytes) ?: return null
        requireSupportedBounds(bounds)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, MAX_PREVIEW_DIMENSION)
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        ) ?: return null
        return orient(decoded, exifOrientation(bytes))
    }

    fun toDataUrl(resolver: ContentResolver, uri: Uri): String =
        toDataUrl(toProcessedJpeg(resolver, uri))

    fun toDataUrl(jpeg: ByteArray): String =
        "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)

    /**
     * One bounded, metadata-free JPEG used both for the current vision request and the private
     * on-device display copy. The original bytes/EXIF are never persisted.
     */
    fun toProcessedJpeg(
        resolver: ContentResolver,
        uri: Uri,
        isCancelled: () -> Boolean = { false }
    ): ByteArray {
        if (isCancelled()) throw InterruptedIOException("Image processing cancelled")
        val bytes = readSource(resolver, uri)
        if (isCancelled()) throw InterruptedIOException("Image processing cancelled")
        val bounds = decodeBounds(bytes) ?: throw IllegalArgumentException("Invalid image")
        requireSupportedBounds(bounds)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION)
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: throw IllegalArgumentException("Selected image cannot be decoded")
        if (isCancelled()) {
            decoded.recycle()
            throw InterruptedIOException("Image processing cancelled")
        }
        val oriented = orient(decoded, exifOrientation(bytes))
        val bitmap = resizeIfNeeded(oriented)

        try {
            if (isCancelled()) throw InterruptedIOException("Image processing cancelled")
            var quality = 86
            var output = encode(bitmap, quality)
            while (output.size > MAX_ENCODED_BYTES && quality > 58) {
                quality -= 7
                if (isCancelled()) throw InterruptedIOException("Image processing cancelled")
                output = encode(bitmap, quality)
            }
            require(output.size <= MAX_ENCODED_BYTES) { "Processed image exceeds limit" }
            return output
        } finally {
            bitmap.recycle()
        }
    }

    private fun readSource(resolver: ContentResolver, uri: Uri): ByteArray {
        val declaredSize = try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        } catch (_: FileNotFoundException) {
            null
        }
        require(declaredSize == null || declaredSize < 0L || declaredSize <= MAX_SOURCE_BYTES) {
            "Selected image exceeds input limit"
        }
        val input = resolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Selected image is unavailable")
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedIOException("Image processing cancelled")
                }
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                total += count
                require(total <= MAX_SOURCE_BYTES) { "Selected image exceeds input limit" }
                output.write(buffer, 0, count)
            }
            require(total > 0) { "Selected image is empty" }
            output.toByteArray()
        }
    }

    private fun decodeBounds(bytes: ByteArray): BitmapFactory.Options? =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { bounds ->
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        }

    private fun requireSupportedBounds(bounds: BitmapFactory.Options) {
        require(bounds.outWidth in 1..MAX_SOURCE_DIMENSION)
        require(bounds.outHeight in 1..MAX_SOURCE_DIMENSION)
    }

    private fun sampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        while (true) {
            val sampledWidth = (width + sample - 1) / sample
            val sampledHeight = (height + sample - 1) / sample
            if (sampledWidth <= maxDimension && sampledHeight <= maxDimension &&
                sampledWidth.toLong() * sampledHeight <= MAX_DECODE_PIXELS
            ) return sample
            sample *= 2
        }
    }

    private fun exifOrientation(bytes: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun orient(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            .also { if (it !== bitmap) bitmap.recycle() }
    }

    private fun resizeIfNeeded(bitmap: Bitmap): Bitmap = resizeToMax(bitmap, MAX_DIMENSION)

    private fun resizeToMax(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val scale = minOf(
            1f,
            maxDimension.toFloat() / bitmap.width,
            maxDimension.toFloat() / bitmap.height
        )
        if (scale >= 1f) return bitmap
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        ).also { if (it !== bitmap) bitmap.recycle() }
    }

    private fun encode(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output))
            output.toByteArray()
        }
}
