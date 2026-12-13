package dev.cartridge.data

import dev.cartridge.localized
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.util.UUID

internal class ChatImageStore(private val files: File, private val resolver: ContentResolver) {
    private val directory = File(files, CHAT_IMAGES)

    fun prepare(uri: Uri): String {
        directory.mkdirs()
        val destination = File(directory, "pending.jpg")
        compress(uri, destination)
        return destination.absolutePath
    }

    fun keep(path: String): String {
        directory.mkdirs()
        val destination = File(directory, "${UUID.randomUUID()}.jpg")
        val source = File(path)
        if (!source.renameTo(destination)) source.copyTo(destination, overwrite = true)
        return destination.absolutePath
    }

    fun removePending(path: String) {
        File(path).delete()
    }

    fun relativePath(path: String): String = File(path).relativeTo(files).invariantSeparatorsPath

    fun resolve(relative: String?): String? = resolveChatImage(files, relative)?.absolutePath

    private fun compress(uri: Uri, destination: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw IllegalStateException(localized("无法读取图片", "Could not read image"))
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException(localized("无法解码图片", "Could not decode image"))
        val options = BitmapFactory.Options().apply {
            inSampleSize = decodeSampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalStateException(localized("无法解码图片", "Could not decode image"))
        val (width, height) = scaledSize(decoded.width, decoded.height)
        val scaled = if (width == decoded.width && height == decoded.height) {
            decoded
        } else {
            Bitmap.createScaledBitmap(decoded, width, height, true)
        }
        try {
            destination.outputStream().use { stream ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, kJpegQuality, stream)) {
                    throw IllegalStateException(localized("图片压缩失败", "Image compression failed"))
                }
            }
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }
}

internal fun decodeChatImage(path: String): Bitmap? = BitmapFactory.decodeFile(path)
