package dev.cartridge.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import dev.cartridge.cartridge.CartridgeArchive
import dev.cartridge.cartridge.CartridgeFormatException
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.sha256
import java.io.File
import java.nio.file.Files

internal class ModelFiles(private val files: File, private val resolver: ContentResolver) {
    private val models = File(files, "models")
    private val cartridges = File(files, "cartridges")

    fun newBase(uri: Uri): File {
        val name = resolver.displayName(uri).replace('\\', '/').substringAfterLast('/')
            .take(80).takeUnless { it.isBlank() || it == "." || it == ".." } ?: "base.gguf"
        models.mkdirs()
        val directory = Files.createTempDirectory(models.toPath(), "import-").toFile()
        return File(directory, name)
    }

    fun copy(uri: Uri, destination: File, onBytes: (Long) -> Unit = {}) {
        val input = resolver.openInputStream(uri) ?: throw IllegalStateException("无法读取所选文件")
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
        if (workspace != null || base == File(models, "base.gguf")) base.delete()
        workspace?.delete()
    }

    fun discardBase(candidate: File?) {
        candidate?.delete()
        candidate?.parentFile?.delete()
    }

    fun removeProjection(path: String?) {
        if (path == File(models, "mmproj.gguf").absolutePath) File(path).delete()
    }

    fun projectionImport(): ProjectionImport {
        models.mkdirs()
        return ProjectionImport(File(models, "mmproj.gguf"), File(models, "mmproj.gguf.partial"))
    }

    fun installedCartridges(baseHash: String): List<InstalledCartridge> =
        CartridgeArchive.listInstalled(cartridges, baseHash)

    fun withCartridgeImport(block: (File) -> Unit) {
        val archive = File(files, "imports/${System.currentTimeMillis()}.cartridge")
        try {
            block(archive)
        } finally {
            archive.delete()
        }
    }

    fun prepareCartridgeImport(uri: Uri, archive: File, baseHash: String): String {
        archive.parentFile?.mkdirs()
        copy(uri, archive)
        val manifest = CartridgeArchive.peekManifest(archive)
        if (!manifest.baseModelSha256.equals(baseHash, ignoreCase = true)) {
            throw CartridgeFormatException("卡带要求的基座 SHA-256 与当前模型不一致")
        }
        return manifest.id
    }

    fun installCartridge(archive: File): InstalledCartridge = CartridgeArchive.install(archive, cartridges)

    fun removeCartridge(id: String): Boolean {
        if (!id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) return false
        val dir = File(cartridges, id)
        val parent = dir.parentFile ?: return false
        if (parent.absolutePath != cartridges.absolutePath || !dir.isDirectory) return false
        return dir.deleteRecursively()
    }

    fun installLocalCartridge(archive: File, baseHash: String): InstalledCartridge {
        val manifest = CartridgeArchive.peekManifest(archive)
        if (!manifest.baseModelSha256.equals(baseHash, ignoreCase = true)) {
            throw CartridgeFormatException("卡带要求的基座 SHA-256 与当前模型不一致")
        }
        return CartridgeArchive.install(archive, cartridges)
    }
}

internal class ProjectionImport(val destination: File, val partial: File) {
    fun replace(): File {
        if (destination.exists() && !destination.delete()) throw IllegalStateException("无法替换视觉投影文件")
        if (!partial.renameTo(destination)) throw IllegalStateException("无法保存视觉投影文件")
        return destination
    }

    fun discard() {
        partial.delete()
    }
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
