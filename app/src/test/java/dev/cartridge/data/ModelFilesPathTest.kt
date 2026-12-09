package dev.cartridge.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFilesPathTest {
    private val root: File = Files.createTempDirectory("cartridge-models").toFile()
    private val models = File(root, "models")

    @After
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun detectsLocalImportCopies() {
        val imported = File(File(models, "import-123"), "model.gguf")
        imported.parentFile.mkdirs()
        imported.writeText("x")

        assertTrue(isImportCopy(models, imported.absolutePath))
    }

    @Test
    fun rejectsTopLevelCatalogFiles() {
        val catalog = File(models, "qwen.gguf")
        models.mkdirs()
        catalog.writeText("x")

        assertFalse(isImportCopy(models, catalog.absolutePath))
    }

    @Test
    fun rejectsRemoteImportFolders() {
        val remote = File(File(models, "imports/abc"), "model.gguf")
        remote.parentFile.mkdirs()
        remote.writeText("x")

        assertFalse(isImportCopy(models, remote.absolutePath))
    }

    @Test
    fun rejectsFilesOutsideTheModelsFolder() {
        assertFalse(isImportCopy(models, File(root, "import-123/model.gguf").absolutePath))
    }
}
