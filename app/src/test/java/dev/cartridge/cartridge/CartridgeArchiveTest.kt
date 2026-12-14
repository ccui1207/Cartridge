package dev.cartridge.cartridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CartridgeArchiveTest {
    @Test
    fun preservesUnversionedInterfaceHintsWithoutAddingSchemaFields() {
        val legacy = CartridgeArchive.parseManifest(manifestJson(grammar = "null"))
            .copy(interfaceType = "legacy-ui")
        val encoded = CartridgeManifestCodec.encode(legacy)
        val keys = Json.parseToJsonElement(encoded).jsonObject.keys
        assertFalse(keys.any { it in setOf("schema_version", "grammar_file", "labels") })
        assertEquals(legacy, CartridgeArchive.parseManifest(encoded))
    }

    @Test
    fun roundTripsClassificationLabelsAndEscapedPrompt() {
        val original = CartridgeArchive.parseManifest(manifestJson()).copy(
            name = "Demo \"A\"",
            systemPrompt = "First line\nSecond line\tC:\\examples",
            schemaVersion = 1,
            interfaceType = "classification",
            labels = listOf("a\"b", "c\\d", "🚀".repeat(32)),
        )
        val encoded = CartridgeManifestCodec.encode(original)
        assertEquals(original, CartridgeArchive.parseManifest(encoded))
    }

    @Test
    fun rejectsUnsupportedWireVersionsAndNonFiniteNumbersBeforeStaging() {
        for (version in listOf("2", "\"1\"", "1.0", "null")) {
            assertThrows(CartridgeFormatException::class.java) {
                CartridgeArchive.parseManifest(manifestJson().replaceFirst("{", "{\"schema_version\":$version,"))
            }
        }
        for (scale in listOf("1e500", "\"Infinity\"")) {
            assertThrows(CartridgeFormatException::class.java) {
                CartridgeArchive.parseManifest(manifestJson(scale = scale))
            }
        }
    }

    @Test
    fun parsesScaleWrittenAsAnInteger() {
        val manifest = CartridgeArchive.parseManifest(manifestJson(scale = "1", grammar = "\"grammar.gbnf\""))
        assertEquals(1f, manifest.scale)
        assertEquals("json-mode", manifest.id)
        assertEquals(0.2f, manifest.sampling.temperature)
        assertEquals("grammar.gbnf", manifest.grammarFile)
    }

    @Test(expected = CartridgeFormatException::class)
    fun rejectsParentPathInAdapter() {
        CartridgeArchive.parseManifest(manifestJson(adapter = "../adapter.gguf"))
    }

    @Test
    fun rejectsReservedDirectoryNamesAsIds() {
        for (id in listOf(".", "..")) {
            assertThrows(CartridgeFormatException::class.java) {
                CartridgeArchive.parseManifest(manifestJson(id = id))
            }
        }
    }

    @Test
    fun installExtractsOnlyManifestFiles() {
        val root = Files.createTempDirectory("cartridge-test").toFile()
        val zip = File(root, "demo.cartridge")
        ZipOutputStream(zip.outputStream()).use { out ->
            fun put(name: String, text: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
            put("manifest.json", manifestJson())
            put("adapter.gguf", "GGUF-BYTES")
            put("grammar.gbnf", "root ::= \"ok\"")
            put("notes.txt", "ignore me")
        }

        val installed = CartridgeArchive.install(zip, File(root, "out"))
        assertEquals("json-mode", installed.manifest.id)
        assertEquals("GGUF-BYTES", File(installed.adapterPath).readText())
        assertEquals("root ::= \"ok\"", File(installed.grammarPath!!).readText())
        val directory = requireNotNull(File(installed.adapterPath).parentFile)
        assertFalse(File(directory, "notes.txt").exists())
        assertEquals("json-mode", directory.name)
    }

    @Test
    fun sha256MatchesKnownVector() {
        val file = Files.createTempFile("sha", ".bin").toFile()
        file.writeText("abc")
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sha256(file),
        )
    }

    private fun manifestJson(
        scale: String = "1.0",
        adapter: String = "adapter.gguf",
        grammar: String = "\"grammar.gbnf\"",
        id: String = "json-mode",
    ): String = """
        {
          "id": "$id",
          "name": "JSON",
          "version": "1.0.0",
          "base_model_sha256": "ABCDEF",
          "adapter_file": "$adapter",
          "scale": $scale,
          "system_prompt": "Reply with JSON.",
          "sampling": { "temperature": 0.2, "top_p": 0.9 },
          "grammar_file": $grammar
        }
    """.trimIndent()
}
