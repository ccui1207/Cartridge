package dev.cartridge.data

import dev.cartridge.localized
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import dev.cartridge.cartridge.CartridgeArchive
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.sha256
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class ModelFiles(private val files: File, private val resolver: ContentResolver) {
    private val models = File(files, "models")
    private val cartridges = File(files, "cartridges")

    fun newBase(uri: Uri): File {
        val directory = newImportDirectory()
        return File(directory, displayName(uri))
    }

    /** Creates an empty `models/import-XXXX` workspace for a local copy. */
    fun newImportDirectory(): File {
        models.mkdirs()
        return Files.createTempDirectory(models.toPath(), "import-").toFile()
    }

    fun displayName(uri: Uri): String {
        val name = resolver.displayName(uri).replace('\\', '/').substringAfterLast('/')
            .take(80).takeUnless { it.isBlank() || it == "." || it == ".." } ?: "base.gguf"
        return name
    }

    fun copy(uri: Uri, destination: File, onBytes: (Long) -> Unit = {}) {
        val input = resolver.openInputStream(uri) ?: throw IllegalStateException(localized("无法读取所选文件", "Could not read the selected file"))
        input.use { source ->
            destination.outputStream().use { output ->
                val buffer = ByteArray(1024 * 1024)
                var copied = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    copied += count
                    onBytes(copied)
                }
            }
        }
    }

    fun checksum(base: File): String = sha256(base)

    fun restore(saved: SavedSession): RestoredSession? = resolveSession(files, saved)

    fun projectionAt(savedPath: String?): File? = resolveMmproj(files, savedPath)

    fun removeBase(base: File?) {
        if (base == null) return
        val workspace = base.parentFile?.takeIf { it.parentFile == models && it.name.startsWith("import-") }
        if (workspace != null || base == File(models, "base.gguf")) {
            (splitSiblings(base) ?: listOf(base)).forEach { it.delete() }
        }
        workspace?.delete()
    }

    fun discardBase(candidate: File?) {
        if (candidate == null) return
        val workspace = candidate.parentFile?.takeIf { it.parentFile == models && it.name.startsWith("import-") }
        if (workspace != null) workspace.deleteRecursively() else candidate.delete()
    }

    /** True for a transient copy made by a local import (`models/import-XXXX/<name>`). */
    fun isImportCopy(path: String): Boolean = isImportCopy(models, path)

    /**
     * Deletes a model file that lives under `models/` and the import directory that held it.
     * Paths outside `models/` are refused so a stale record cannot delete unrelated files.
     */
    fun deleteModelFile(path: String): Boolean {
        val root = models.canonicalFile
        val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
        if (target == root || !target.toPath().startsWith(root.toPath())) return false
        var deleted = false
        for (file in splitSiblings(target) ?: listOf(target)) {
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: continue
            if (!canonical.toPath().startsWith(root.toPath())) continue
            if (canonical.delete()) deleted = true
        }
        var directory = target.parentFile
        while (directory != null && directory != root && directory.toPath().startsWith(root.toPath())) {
            if (directory.list()?.isNotEmpty() == true || !directory.delete()) break
            directory = directory.parentFile
        }
        return deleted
    }

    /** Only delete a private import for this model. Catalog projectors can be shared. */
    fun removeProjection(baseHash: String, path: String?) {
        val file = projectionAt(path) ?: return
        if (file == File(models, "mmproj.gguf").canonicalFile ||
            file == projectionImport(baseHash).destination.canonicalFile
        ) file.delete()
    }

    fun projectionImport(baseHash: String): ProjectionImport = projectionImport(models, baseHash)

    fun installedCartridges(baseHash: String): List<InstalledCartridge> =
        CartridgeArchive.listInstalled(cartridges, baseHash)

    suspend fun withCartridgeImport(block: suspend (File) -> Unit) {
        val archive = File(files, "imports/${System.currentTimeMillis()}.cartridge")
        try {
            block(archive)
        } finally {
            archive.delete()
        }
    }

    fun copyCartridgeImport(uri: Uri, archive: File) {
        archive.parentFile?.mkdirs()
        copy(uri, archive)
    }

    fun removeCartridge(id: String): Boolean {
        if (!id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) return false
        val dir = File(cartridges, id)
        val parent = dir.parentFile ?: return false
        if (parent.absolutePath != cartridges.absolutePath || !dir.isDirectory) return false
        return dir.deleteRecursively()
    }

    fun replaceCartridge(
        archive: File,
        baseHash: String,
        previouslyMounted: InstalledCartridge?,
        mount: (InstalledCartridge?) -> Unit,
    ): InstalledCartridge = dev.cartridge.cartridge.CartridgeReplacement.replace(
        archive,
        cartridges,
        baseHash,
        previouslyMounted,
        mount,
    )
}

internal fun projectionImport(models: File, baseHash: String): ProjectionImport {
    require(baseHash.matches(Regex("[a-fA-F0-9]{64}")))
    val directory = File(models, "projectors").apply { mkdirs() }
    val name = "${baseHash.lowercase()}.gguf"
    return ProjectionImport(File(directory, name), File(directory, "$name.partial"))
}

internal class ProjectionImport(val destination: File, val partial: File) {
    fun replace(): File {
        // The native loader has already validated the staged file. Never unlink the
        // previous copy first, since a failed rename must leave a usable fallback.
        Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return destination
    }

    fun discard() {
        partial.delete()
    }
}

/**
 * True when [path] is a transient local-import copy. Both sides are canonicalized because
 * Android exposes the same file as `/data/user/0/...` and `/data/data/...`.
 */
internal fun isImportCopy(models: File, path: String): Boolean {
    val parent = File(path).parentFile ?: return false
    val root = runCatching { models.canonicalFile }.getOrDefault(models)
    val directory = runCatching { parent.canonicalFile }.getOrDefault(parent)
    return directory.parentFile == root && directory.name.startsWith("import-")
}

private fun ContentResolver.displayName(uri: Uri): String {
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) {
                val name = cursor.getString(index)
                if (!name.isNullOrBlank()) return name
            }
        }
    }
    return uri.lastPathSegment ?: "model.gguf"
}
