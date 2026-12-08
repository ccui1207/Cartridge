package dev.cartridge.data.modality

import java.io.File
import java.io.RandomAccessFile

internal data class GgufHeader(
    val valid: Boolean,
    val architecture: String? = null,
    val name: String? = null,
    val hasVisionEncoder: Boolean? = null,
    val hasAudioEncoder: Boolean? = null,
)

/**
 * Reads only the GGUF metadata header. Weight tensors sit after the KV table, so they
 * are never mapped. Oversized arrays and strings stop the scan and keep keys already seen.
 */
internal object GgufHeaderInspector {
    const val MAX_BYTES = 256 * 1024
    const val MAX_KEYS = 256
    const val MAX_ARRAY = 32
    private const val MAX_STRING = 8 * 1024
    private const val MAGIC = 0x46554747

    fun inspect(file: File): GgufHeader {
        if (!file.isFile) return GgufHeader(false)
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val length = raf.length().coerceAtMost(MAX_BYTES.toLong()).toInt()
                if (length < 24) return GgufHeader(false)
                val bytes = ByteArray(length)
                val read = raf.read(bytes)
                if (read < 24) return GgufHeader(false)
                inspect(if (read == bytes.size) bytes else bytes.copyOf(read))
            }
        } catch (_: Exception) {
            GgufHeader(false)
        }
    }

    fun inspect(bytes: ByteArray): GgufHeader = try {
        parse(bytes)
    } catch (_: Exception) {
        GgufHeader(false)
    }

    private fun parse(bytes: ByteArray): GgufHeader {
        val cursor = Cursor(bytes)
        val magic = cursor.u32() ?: return GgufHeader(false)
        if (magic != MAGIC) return GgufHeader(false)
        val version = cursor.u32() ?: return GgufHeader(false)
        if (version != 3) return GgufHeader(false)
        if (cursor.u64() == null) return GgufHeader(false)
        val kvCount = cursor.u64() ?: return GgufHeader(false)
        if (kvCount < 0L) return GgufHeader(false)
        var architecture: String? = null
        var name: String? = null
        var vision: Boolean? = null
        var audio: Boolean? = null
        val limit = minOf(kvCount, MAX_KEYS.toLong())
        var index = 0L
        while (index < limit) {
            val keyLen = cursor.u64() ?: break
            if (keyLen < 0L || keyLen > MAX_STRING) break
            val keyBytes = cursor.bytes(keyLen.toInt()) ?: break
            val key = keyBytes.toString(Charsets.UTF_8)
            val type = cursor.u32() ?: break
            val value = cursor.payload(type) ?: break
            when (key) {
                "general.architecture" -> if (value is String) architecture = value
                "general.name" -> if (value is String) name = value
                "clip.has_vision_encoder" -> if (value is Boolean) vision = value
                "clip.has_audio_encoder" -> if (value is Boolean) audio = value
            }
            index += 1
        }
        return GgufHeader(true, architecture, name, vision, audio)
    }

    private class Cursor(private val bytes: ByteArray) {
        private var pos = 0

        fun u32(): Int? {
            if (pos + 4 > bytes.size) return null
            val value = (bytes[pos].toInt() and 0xFF) or
                ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return value
        }

        fun u64(): Long? {
            if (pos + 8 > bytes.size) return null
            var value = 0L
            for (shift in 0 until 8) {
                value = value or ((bytes[pos + shift].toLong() and 0xFF) shl (shift * 8))
            }
            pos += 8
            return value
        }

        fun bytes(count: Int): ByteArray? {
            if (count < 0 || pos + count > bytes.size) return null
            val slice = bytes.copyOfRange(pos, pos + count)
            pos += count
            return slice
        }

        fun payload(type: Int): Any? = when (type) {
            0, 1, 7 -> {
                if (pos >= bytes.size) null else {
                    val raw = bytes[pos].toInt() and 0xFF
                    pos += 1
                    if (type == 7) raw != 0 else raw
                }
            }
            2, 3 -> if (skip(2)) 0 else null
            4, 5, 6 -> if (skip(4)) 0 else null
            10, 11, 12 -> if (skip(8)) 0 else null
            8 -> string()
            9 -> array()
            else -> null
        }

        private fun string(): String? {
            val length = u64() ?: return null
            if (length < 0L || length > MAX_STRING) return null
            val raw = bytes(length.toInt()) ?: return null
            return raw.toString(Charsets.UTF_8)
        }

        private fun array(): Any? {
            val element = u32() ?: return null
            val count = u64() ?: return null
            if (count < 0L || count > MAX_ARRAY) return null
            var index = 0L
            while (index < count) {
                if (payload(element) == null) return null
                index += 1
            }
            return count
        }

        private fun skip(count: Int): Boolean {
            if (pos + count > bytes.size) return false
            pos += count
            return true
        }
    }
}
