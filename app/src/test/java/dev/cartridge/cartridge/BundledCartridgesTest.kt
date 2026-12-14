package dev.cartridge.cartridge

import dev.cartridge.data.catalog.CapabilityCatalog
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class BundledCartridgesTest {
    @get:Rule val temp = TemporaryFolder()
    private val base = requireNotNull(CapabilityCatalog.artifact("qwen25-3b-q4km")).sha256

    @Test
    fun onlyOffersMissingCardsForTheExactBase() {
        assertTrue(BundledCartridges.available("", emptyList()).isEmpty())
        assertTrue(BundledCartridges.available("0".repeat(64), emptyList()).isEmpty())
        assertEquals(listOf("sentiment"), BundledCartridges.available(base.uppercase(), listOf("issue-triage")))
        assertTrue(BundledCartridges.available(base, BundledCartridges.ids).isEmpty())
    }

    @Test
    fun bundledArchivesInstallWithDistinctWeightsAndSurviveRescan() {
        val root = temp.newFolder("cartridges")
        val hashes = BundledCartridges.ids.map { id ->
            val archive = File("src/main/assets/cartridges/$id.cartridge")
            ZipFile(archive).use { zip ->
                assertNotNull(zip.getEntry("Notice"))
                assertNotNull(zip.getEntry("QWEN-LICENSE.txt"))
            }
            val card = CartridgeArchive.install(archive, root)
            assertEquals(id, card.manifest.id)
            assertEquals(1, card.manifest.schemaVersion)
            assertEquals("classification", card.manifest.interfaceType)
            assertEquals(3, card.manifest.labels.size)
            assertEquals(base, card.manifest.baseModelSha256)
            assertTrue(card.manifest.scale > 0)
            assertTrue(File(requireNotNull(card.grammarPath)).length() > 0)
            val adapter = File(card.adapterPath)
            val legacy = card.manifest.copy(
                version = "1.0.0", schemaVersion = null, interfaceType = null, labels = emptyList(),
            )
            val upgraded = BundledCartridges.upgradeLegacy(legacy, adapter)
            assertEquals(card.manifest.labels, upgraded.labels)
            val different = temp.newFile().apply { writeText("different adapter") }
            assertEquals(legacy, BundledCartridges.upgradeLegacy(legacy, different))
            assertEquals("GGUF", adapter.inputStream().use { String(it.readNBytes(4), Charsets.US_ASCII) })
            sha256(adapter)
        }
        assertEquals(2, hashes.distinct().size)
        val restored = CartridgeArchive.listInstalled(root, base)
        assertEquals(BundledCartridges.ids, restored.map { it.manifest.id })
        assertTrue(restored.all { it.manifest.labels.size == 3 && it.manifest.schemaVersion == 1 })
    }
}
