package dev.cartridge.cartridge

import dev.cartridge.data.SavedSession
import dev.cartridge.data.resolveSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CartridgeReplacementTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val hash = "a".repeat(64)

    @Test
    fun invalidUpdateKeepsTheMountedCartridge() {
        val root = temp.newFolder()
        val old = install(root, version = "1", adapter = "OLD")
        val oldBytes = File(old.adapterPath).readText()
        var mountCalls = 0
        val invalid = archive(root, "bad.cartridge", version = "2", adapter = "NEW", valid = false)

        val error = runCatching {
            CartridgeReplacement.replace(
                archive = invalid,
                destRoot = File(root, "cartridges"),
                baseHash = hash,
                previouslyMounted = old,
                mount = { mountCalls++ },
            )
        }.exceptionOrNull()

        assertTrue(error is CartridgeFormatException)
        assertEquals(0, mountCalls)
        val listed = CartridgeArchive.listInstalled(File(root, "cartridges"), hash).single()
        assertEquals(old.adapterPath, listed.adapterPath)
        assertEquals(oldBytes, File(listed.adapterPath).readText())
        assertEquals("1", listed.manifest.version)
    }

    @Test
    fun rejectedMountKeepsThePreviousAdapter() {
        val root = temp.newFolder()
        val old = install(root, version = "1", adapter = "OLD")
        val incoming = archive(root, "next.cartridge", version = "2", adapter = "BAD")
        var restored = false

        val error = runCatching {
            CartridgeReplacement.replace(
                archive = incoming,
                destRoot = File(root, "cartridges"),
                baseHash = hash,
                previouslyMounted = old,
                mount = { cartridge ->
                    if (cartridge == old) restored = true
                    if (cartridge != null && File(cartridge.adapterPath).readText() == "BAD") {
                        throw IllegalStateException("新卡内容无效")
                    }
                },
            )
        }.exceptionOrNull()

        assertEquals("新卡内容无效", error?.message)
        assertTrue(restored)
        val listed = CartridgeArchive.listInstalled(File(root, "cartridges"), hash).single()
        assertEquals("OLD", File(listed.adapterPath).readText())
        assertEquals("1", listed.manifest.version)
    }

    @Test
    fun rejectedFinalMountRestoresTheBaseAndOldPackage() {
        assertRejectedFinalMountRestoresPrevious(mountOtherCard = false)
    }

    @Test
    fun rejectedFinalMountRestoresAnotherMountedCartridgeAndOldPackage() {
        assertRejectedFinalMountRestoresPrevious(mountOtherCard = true)
    }

    private fun assertRejectedFinalMountRestoresPrevious(mountOtherCard: Boolean) {
        val root = temp.newFolder()
        val dest = File(root, "cartridges")
        val old = install(root, version = "1", adapter = "OLD")
        val other = if (mountOtherCard) {
            CartridgeArchive.install(archive(root, "other.cartridge", "1", "OTHER", id = "handover"), dest)
        } else {
            null
        }
        val incoming = archive(root, "next.cartridge", "2", "NEW")
        var mounted = other

        val error = runCatching {
            CartridgeReplacement.replace(
                archive = incoming,
                destRoot = dest,
                baseHash = hash,
                previouslyMounted = other,
                mount = { cartridge ->
                    mounted = cartridge
                    if (cartridge?.manifest?.version == "2" && File(cartridge.adapterPath).parentFile?.name == "patrol") {
                        throw IllegalStateException("最终挂载失败")
                    }
                },
            )
        }.exceptionOrNull()

        assertEquals("最终挂载失败", error?.message)
        assertEquals(other, mounted)
        assertEquals(old, CartridgeArchive.listInstalled(dest, hash).single { it.manifest.id == "patrol" })
        assertEquals("OLD", File(old.adapterPath).readText())
        assertTrue(dest.listFiles().orEmpty().none { it.name.startsWith(".") })
    }

    @Test
    fun successfulUpdateUsesANewAdapterPathAndRestoresThatVersion() {
        val root = temp.newFolder()
        val base = File(root, "models/base.gguf").apply {
            parentFile!!.mkdirs()
            writeText("abc")
        }
        val old = install(root, version = "1", adapter = "OLD")
        val incoming = archive(root, "next.cartridge", version = "2", adapter = "NEW")
        val seen = mutableListOf<String>()

        val replaced = CartridgeReplacement.replace(
            archive = incoming,
            destRoot = File(root, "cartridges"),
            baseHash = hash,
            previouslyMounted = old,
            mount = { seen += requireNotNull(it).adapterPath },
        )

        assertEquals("2", replaced.manifest.version)
        assertEquals("NEW", File(replaced.adapterPath).readText())
        assertNotEquals(old.adapterPath, replaced.adapterPath)
        assertEquals(2, seen.size)
        assertNotEquals(seen[0], seen[1])
        assertTrue(seen[0].contains(".stage-"))
        assertEquals(replaced.adapterPath, seen[1])
        val restored = resolveSession(root, SavedSession(base.path, hash, "patrol"))!!
        assertEquals("2", restored.lastCartridge?.manifest?.version)
        assertEquals(replaced.adapterPath, restored.lastCartridge?.adapterPath)
        assertEquals("NEW", File(restored.lastCartridge!!.adapterPath).readText())
    }

    private fun install(root: File, version: String, adapter: String): InstalledCartridge =
        CartridgeArchive.install(archive(root, "$version.cartridge", version, adapter, valid = true), File(root, "cartridges"))

    private fun archive(
        root: File,
        name: String,
        version: String,
        adapter: String,
        valid: Boolean = true,
        id: String = "patrol",
    ): File {
        val file = File(root, name)
        if (!valid) {
            file.writeText("not-a-zip")
            return file
        }
        ZipOutputStream(file.outputStream()).use { zip ->
            val manifest = """
                {
                  "id":"$id","name":"巡检","version":"$version","base_model_sha256":"$hash",
                  "adapter_file":"adapter.gguf","scale":1,
                  "system_prompt":"只输出 JSON",
                  "sampling":{"temperature":0.2,"top_p":0.9}
                }
            """.trimIndent()
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("adapter.gguf"))
            zip.write(adapter.toByteArray())
            zip.closeEntry()
        }
        return file
    }
}
