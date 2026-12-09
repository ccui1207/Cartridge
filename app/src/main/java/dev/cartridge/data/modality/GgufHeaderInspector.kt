package dev.cartridge.data.modality

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

internal data class GgufHeader(
    val valid: Boolean,
    val version: Int = 0,
    val architecture: String? = null,
    val name: String? = null,
    val hasVisionEncoder: Boolean? = null,
    val hasAudioEncoder: Boolean? = null,
    val hasChatTemplate: Boolean = false,
    val contextLength: Int? = null,
    val splitCount: Int? = null,
    val fileType: Int? = null,
    val projectorType: String? = null,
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

    /** Reads the header from a content URI without copying the whole model first. */
    fun inspect(input: InputStream): GgufHeader {
        val buffer = ByteArray(MAX_BYTES)
        var read = 0
        try {
            while (read < buffer.size) {
                val count = input.read(buffer, read, buffer.size - read)
                if (count < 0) break
                read += count
            }
        } catch (_: Exception) {
            return GgufHeader(false)
        }
        if (read < 24) return GgufHeader(false)
        return inspect(if (read == buffer.size) buffer else buffer.copyOf(read))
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
        // llama.cpp supports v2 and v3; v1 was dropped and v4+ does not exist yet.
        if (version != 2 && version != 3) return GgufHeader(valid = false, version = version)
        if (cursor.u64() == null) return GgufHeader(false)
        val kvCount = cursor.u64() ?: return GgufHeader(false)
        if (kvCount < 0L) return GgufHeader(false)
        var architecture: String? = null
        var name: String? = null
        var vision: Boolean? = null
        var audio: Boolean? = null
        var template = false
        var context: Int? = null
        var split: Int? = null
        var fileType: Int? = null
        var projector: String? = null
        val limit = minOf(kvCount, MAX_KEYS.toLong())
        var index = 0L
        while (index < limit) {
            val keyLen = cursor.u64() ?: break
            if (keyLen < 0L || keyLen > MAX_STRING) break
            val keyBytes = cursor.bytes(keyLen.toInt()) ?: break
            val key = keyBytes.toString(Charsets.UTF_8)
            val type = cursor.u32() ?: break
            val value = cursor.payload(type) ?: break
            when {
                key == "general.architecture" -> architecture = value as? String
                key == "general.name" -> name = value as? String
                key == "clip.has_vision_encoder" -> vision = value as? Boolean
                key == "clip.has_audio_encoder" -> audio = value as? Boolean
                key == "tokenizer.chat_template" -> template = (value as? String)?.isNotBlank() == true
                key == "split.count" -> split = value.asInt()
                key == "general.file_type" -> fileType = value.asInt()
                key == "clip.projector_type" -> projector = value as? String
                architecture != null && key == "$architecture.context_length" -> context = value.asInt()
            }
            index += 1
        }
        return GgufHeader(
            valid = true,
            version = version,
            architecture = architecture,
            name = name,
            hasVisionEncoder = vision,
            hasAudioEncoder = audio,
            hasChatTemplate = template,
            contextLength = context,
            splitCount = split,
            fileType = fileType,
            projectorType = projector,
        )
    }

    private fun Any?.asInt(): Int? = when (this) {
        is Int -> this
        is Long -> takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
        else -> null
    }

    private class Cursor(private val bytes: ByteArray) {
        private var pos = 0

        fun u16(): Int? {
            if (pos + 2 > bytes.size) return null
            val value = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
            pos += 2
            return value
        }

        fun i16(): Int? = u16()?.let { if (it >= 0x8000) it - 0x10000 else it }

        fun u32(): Int? {
            if (pos + 4 > bytes.size) return null
            val value = (bytes[pos].toInt() and 0xFF) or
                ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return value
        }

        fun i32(): Int? = u32()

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
            0 -> u8Unsigned()
            1 -> u8Unsigned()?.let { if (it >= 0x80) it - 0x100 else it }
            2 -> u16()
            3 -> i16()
            4 -> u32()
            5 -> i32()
            6 -> skip(4)?.let { 0f }
            7 -> {
                val raw = u8Unsigned() ?: return null
                raw != 0
            }
            8 -> string()
            9 -> array()
            10 -> u64()
            11 -> u64()
            12 -> skip(8)?.let { 0.0 }
            else -> null
        }

        private fun u8Unsigned(): Int? {
            if (pos >= bytes.size) return null
            return bytes[pos++].toInt() and 0xFF
        }

        private fun skip(count: Int): Boolean? {
            if (pos + count > bytes.size) return null
            pos += count
            return true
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
    }
}
