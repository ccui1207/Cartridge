package dev.cartridge.data.modality

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GgufHeaderInspectorTest {
    @Test
    fun readsArchitectureNameAndClipFlags() {
        val bytes = gguf(
            string("general.architecture", "qwen2vl"),
            array("tokenizer.ggml.tokens", 4, 2),
            string("general.name", "Qwen2.5-VL"),
            bool("clip.has_vision_encoder", true),
            bool("clip.has_audio_encoder", false),
        )
        val header = GgufHeaderInspector.inspect(bytes)
        assertTrue(header.valid)
        assertEquals("qwen2vl", header.architecture)
        assertEquals("Qwen2.5-VL", header.name)
        assertEquals(true, header.hasVisionEncoder)
        assertEquals(false, header.hasAudioEncoder)
    }

    @Test
    fun stopsOnAnOversizedArrayWithoutThrowing() {
        val bytes = gguf(
            string("general.architecture", "qwen2"),
            array("tokenizer.ggml.tokens", 4, GgufHeaderInspector.MAX_ARRAY + 8),
            string("general.name", "should-not-be-required"),
        )
        val header = GgufHeaderInspector.inspect(bytes)
        assertTrue(header.valid)
        assertEquals("qwen2", header.architecture)
        assertNull(header.name)
    }

    @Test
    fun readsContextTemplateSplitAndFileType() {
        val bytes = gguf(
            string("general.architecture", "qwen2"),
            uint32("qwen2.context_length", 32768),
            string("tokenizer.chat_template", "{% for message in messages %}"),
            uint32("split.count", 4),
            uint32("general.file_type", 15),
            string("clip.projector_type", "qwen25vl"),
        )
        val header = GgufHeaderInspector.inspect(bytes)
        assertTrue(header.valid)
        assertEquals(32768, header.contextLength)
        assertTrue(header.hasChatTemplate)
        assertEquals(4, header.splitCount)
        assertEquals(15, header.fileType)
        assertEquals("qwen25vl", header.projectorType)
    }

    @Test
    fun acceptsGgufV2AndRejectsV1OrNewerVersions() {
        assertTrue(GgufHeaderInspector.inspect(gguf(2, string("general.architecture", "llama"))).valid)

        val v1 = GgufHeaderInspector.inspect(gguf(1, string("general.architecture", "llama")))
        assertFalse(v1.valid)
        assertEquals(1, v1.version)

        val v4 = GgufHeaderInspector.inspect(gguf(4, string("general.architecture", "llama")))
        assertFalse(v4.valid)
        assertEquals(4, v4.version)
    }

    @Test
    fun rejectsAForeignMagicAndATruncatedHeader() {
        assertFalse(GgufHeaderInspector.inspect("not-a-gguf".toByteArray()).valid)
        assertFalse(GgufHeaderInspector.inspect(byteArrayOf(0x47, 0x47, 0x55, 0x46, 3, 0, 0, 0)).valid)
        val file = File.createTempFile("broken", ".gguf")
        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertFalse(GgufHeaderInspector.inspect(file).valid)
        file.delete()
    }

    private fun string(key: String, value: String): ByteArray {
        val out = ByteArrayOutputStream()
        writeString(out, key)
        writeU32(out, 8)
        writeString(out, value)
        return out.toByteArray()
    }

    private fun bool(key: String, value: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        writeString(out, key)
        writeU32(out, 7)
        out.write(if (value) 1 else 0)
        return out.toByteArray()
    }

    private fun array(key: String, elementType: Int, count: Int): ByteArray {
        val out = ByteArrayOutputStream()
        writeString(out, key)
        writeU32(out, 9)
        writeU32(out, elementType)
        writeU64(out, count.toLong())
        repeat(count) { writeU32(out, it) }
        return out.toByteArray()
    }

    private fun uint32(key: String, value: Int): ByteArray {
        val out = ByteArrayOutputStream()
        writeString(out, key)
        writeU32(out, 4)
        writeU32(out, value)
        return out.toByteArray()
    }

    private fun gguf(vararg entries: ByteArray): ByteArray = gguf(3, *entries)

    private fun gguf(version: Int, vararg entries: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeU32(out, 0x46554747)
        writeU32(out, version)
        writeU64(out, 0)
        writeU64(out, entries.size.toLong())
        entries.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun writeString(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeU64(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeU64(out: ByteArrayOutputStream, value: Long) {
        var rest = value
        repeat(8) {
            out.write((rest and 0xFF).toInt())
            rest = rest ushr 8
        }
    }
}
