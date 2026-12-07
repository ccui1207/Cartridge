package dev.cartridge.ui

import dev.cartridge.cartridge.CartridgeArchive
import dev.cartridge.data.SavedSession
import dev.cartridge.data.resolveMmproj
import dev.cartridge.data.resolveSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SessionRestoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val hash = "a".repeat(64)

    @Test
    fun restoresStoredHashWithoutRehashingBaseAndFindsLastCartridge() {
        val files = temp.newFolder()
        val base = baseFile(files)
        install(files, "json", hash)
        install(files, "other", "b".repeat(64))

        val restored = resolveSession(files, SavedSession(base.path, hash, "json"))!!

        assertEquals(base, restored.base)
        assertEquals(hash, restored.sha256)
        assertEquals(listOf("json"), restored.cartridges.map { it.manifest.id })
        assertEquals("json", restored.lastCartridge?.manifest?.id)
    }

    @Test
    fun missingBaseCannotRestoreEvenWhenLegacyFileExists() {
        val files = temp.newFolder()
        baseFile(files)
        val missing = File(files, "models/moved.gguf")
        assertNull(resolveSession(files, SavedSession(missing.path, hash, "json")))
    }

    @Test
    fun missingGrammarFallsBackToBaseAndKeepsOtherCompatibleCards() {
        val files = temp.newFolder()
        val base = baseFile(files)
        install(files, "json", hash)
        install(files, "style", hash)
        File(files, "cartridges/json/json.gbnf").delete()

        val restored = resolveSession(files, SavedSession(base.path, hash, "json"))!!

        assertNull(restored.lastCartridge)
        assertEquals(listOf("style"), restored.cartridges.map { it.manifest.id })
    }

    @Test
    fun baseSelectionDoesNotAutoMountAnInstalledCard() {
        val files = temp.newFolder()
        val base = baseFile(files)
        install(files, "json", hash)

        val restored = resolveSession(files, SavedSession(base.path, hash, null))!!

        assertEquals(1, restored.cartridges.size)
        assertNull(restored.lastCartridge)
    }

    @Test
    fun restoresMmprojOnlyWhenItStillSitsBesideTheBase() {
        val files = temp.newFolder()
        val models = File(files, "models").apply { mkdirs() }
        val mmproj = File(models, "mmproj.gguf").apply { writeText("proj") }
        val outside = File(files, "mmproj.gguf").apply { writeText("proj") }

        assertEquals(mmproj.canonicalFile, resolveMmproj(files, mmproj.path)!!.canonicalFile)
        assertNull(resolveMmproj(files, outside.path))
        assertNull(resolveMmproj(files, null))
        assertNull(resolveMmproj(files, ""))
        mmproj.delete()
        assertNull(resolveMmproj(files, mmproj.path))
    }

    @Test
    fun migratesLegacyBaseOnlyWhenNoSelectionHasEverBeenRecorded() {
        val files = temp.newFolder()
        val base = baseFile(files)

        val restored = resolveSession(files, SavedSession(null, null, null))

        assertNotNull(restored)
        assertEquals(base, restored?.base)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", restored?.sha256)
        assertNull(resolveSession(files, SavedSession("", null, null)))
    }

    private fun baseFile(files: File): File =
        File(files, "models/base.gguf").apply {
            parentFile!!.mkdirs()
            writeText("abc")
        }

    private fun install(files: File, id: String, digest: String) {
        val archive = File(files, "$id.cartridge")
        ZipOutputStream(archive.outputStream()).use { zip ->
            for ((name, content) in mapOf(
                "manifest.json" to """
                    {
                      "id":"$id","name":"$id","version":"1","base_model_sha256":"$digest",
                      "adapter_file":"lora/adapter.gguf","grammar_file":"grammar/json.gbnf",
                      "scale":1,"sampling":{"temperature":0.2,"top_p":0.9}
                    }
                """.trimIndent(),
                "lora/adapter.gguf" to "adapter",
                "grammar/json.gbnf" to "grammar",
            )) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        CartridgeArchive.install(archive, File(files, "cartridges"))
    }
}
