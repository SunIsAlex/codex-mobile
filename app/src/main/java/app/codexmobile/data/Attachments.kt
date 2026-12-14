package app.codexmobile.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class PendingAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val bytes: ByteArray,
    val isImage: Boolean,
) {
    val sizeBytes: Int get() = bytes.size
}

object Attachments {
    const val MAX_ATTACHMENTS = 8
    const val MAX_FILE_BYTES = 16 * 1024 * 1024
    private const val MAX_IMAGE_DIM = 1600

    fun readFromUri(context: Context, uri: Uri): Result<PendingAttachment> = runCatching {
        val cr = context.contentResolver
        val mime = cr.getType(uri) ?: "application/octet-stream"
        val isImage = mime.startsWith("image/")
        var name = "attachment"
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx)?.takeIf { it.isNotBlank() } ?: name
            }
        }
        val raw = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read selected file")
        if (raw.size > MAX_FILE_BYTES) {
            error("File exceeds ${MAX_FILE_BYTES / (1024 * 1024)} MB limit")
        }
        val finalBytes = if (isImage) downscaleImageIfNeeded(raw) else raw
        val finalMime = if (isImage && finalBytes !== raw) "image/jpeg" else mime
        val finalName = if (isImage && finalBytes !== raw && !name.endsWith(".jpg", true)) {
            name.substringBeforeLast('.') + ".jpg"
        } else {
            name
        }
        PendingAttachment(
            id = java.util.UUID.randomUUID().toString(),
            name = finalName.replace(Regex("[^A-Za-z0-9._-]"), "_"),
            mimeType = finalMime,
            bytes = finalBytes,
            isImage = isImage,
        )
    }

    private fun downscaleImageIfNeeded(raw: ByteArray): ByteArray {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return raw
        if (max(w, h) <= MAX_IMAGE_DIM && raw.size <= 2 * 1024 * 1024) return raw

        var sample = 1
        while (max(w / sample, h / sample) > MAX_IMAGE_DIM * 2) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts) ?: return raw
        val scale = MAX_IMAGE_DIM.toFloat() / max(decoded.width, decoded.height).coerceAtLeast(1)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).roundToInt().coerceAtLeast(1),
                (decoded.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        } else {
            decoded
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 86, baos)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        return baos.toByteArray()
    }
}
