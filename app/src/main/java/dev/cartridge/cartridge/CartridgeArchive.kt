package dev.cartridge.cartridge

import dev.cartridge.localized
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class InstalledCartridge(
    val manifest: CartridgeManifest,
    val adapterPath: String,
    val grammarPath: String?,
)

internal data class StagedCartridge(
    val directory: File,
    val installed: InstalledCartridge,
)

internal data class PromotedCartridge(
    val installed: InstalledCartridge,
    val backup: File?,
)

class CartridgeFormatException(message: String) : IllegalArgumentException(message)

object CartridgeArchive {
    fun parseManifest(text: String): CartridgeManifest = CartridgeManifestCodec.decode(text)

    fun peekManifest(zipFile: File): CartridgeManifest = openArchive(zipFile).use { it.readManifest() }

    private fun openArchive(file: File): ZipFile {
        if (!file.isFile) throw CartridgeFormatException(localized("找不到卡带文件", "Cartridge file not found"))
        return try {
            ZipFile(file)
        } catch (ex: java.io.IOException) {
            throw CartridgeFormatException(ex.message ?: localized("卡带无法读取", "Could not read cartridge"))
        }
    }

    private fun ZipFile.readManifest(): CartridgeManifest {
        val entry = find("manifest.json")
            ?: throw CartridgeFormatException(localized("卡带里没有 manifest.json", "Missing manifest.json"))
        return getInputStream(entry).bufferedReader().use { parseManifest(it.readText()) }
    }

    fun install(zipFile: File, destRoot: File): InstalledCartridge =
        CartridgeReplacement.replace(
            archive = zipFile,
            destRoot = destRoot,
            baseHash = peekManifest(zipFile).baseModelSha256,
            previouslyMounted = null,
            mount = {},
        )

    fun listInstalled(root: File, baseSha256: String): List<InstalledCartridge> =
        root.listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedBy { it.name }
            .mapNotNull { directory ->
                runCatching {
                    val manifest = parseManifest(File(directory, "manifest.json").readText())
                    if (manifest.id != directory.name || !manifest.baseModelSha256.equals(baseSha256, ignoreCase = true)) {
                        return@mapNotNull null
                    }
                    readInstalled(directory, manifest)
                }.getOrNull()
            }

    internal fun stage(zipFile: File, destRoot: File): StagedCartridge =
        openArchive(zipFile).use { zip ->
            val manifest = zip.readManifest()
            val names = listOfNotNull("manifest.json", manifest.adapterFile, manifest.grammarFile)
                .map { File(it).name.lowercase() }
            if (names.distinct().size != names.size) {
                throw CartridgeFormatException(localized("适配器、语法和清单必须使用不同的文件名", "Use different file names for the adapter, grammar and manifest"))
            }
            val nonce = java.lang.Long.toHexString(System.nanoTime())
            val directory = File(destRoot, ".stage-${manifest.id}-$nonce")
            if (!directory.mkdirs() && !directory.isDirectory) {
                throw CartridgeFormatException(localized("无法创建卡带暂存目录", "Could not create staging folder"))
            }
            try {
                val adapter = extract(zip, manifest.adapterFile, directory)
                val marker = sha256(adapter).take(8)
                val unique = File(directory, "adapter-$marker-$nonce.gguf")
                if (adapter.absolutePath != unique.absolutePath && !adapter.renameTo(unique)) {
                    throw CartridgeFormatException(localized("无法写入新的适配器路径", "Could not write adapter file"))
                }
                manifest.grammarFile?.let { extract(zip, it, directory) }
                val rewritten = manifest.copy(adapterFile = unique.name)
                val stored = File(directory, "manifest.json")
                stored.writeText(CartridgeManifestCodec.encode(rewritten))
                // Verify the on-disk representation before replacing a working installation.
                StagedCartridge(directory, readInstalled(directory, parseManifest(stored.readText())))
            } catch (ex: Exception) {
                directory.deleteRecursively()
                throw ex
            }
        }

    internal fun promote(staged: StagedCartridge, destRoot: File): PromotedCartridge {
        val id = staged.installed.manifest.id
        val finalDir = File(destRoot, id)
        val backup = if (finalDir.exists()) {
            val holding = File(destRoot, ".backup-$id-${System.nanoTime()}")
            if (!finalDir.renameTo(holding)) throw CartridgeFormatException(localized("无法暂存旧卡带", "Could not stage existing cartridge"))
            holding
        } else {
            null
        }
        if (!staged.directory.renameTo(finalDir)) {
            if (backup != null && !backup.renameTo(finalDir)) {
                throw CartridgeFormatException(localized("无法恢复旧卡带", "Could not restore previous cartridge"))
            }
            throw CartridgeFormatException(localized("无法提交新卡带", "Could not install new cartridge"))
        }
        val installed = staged.installed
        return PromotedCartridge(
            installed.copy(
                adapterPath = File(finalDir, File(installed.adapterPath).name).absolutePath,
                grammarPath = installed.grammarPath?.let { File(finalDir, File(it).name).absolutePath },
            ),
            backup,
        )
    }

    internal fun rollback(promoted: PromotedCartridge, destRoot: File) {
        val id = promoted.installed.manifest.id
        val finalDir = File(destRoot, id)
        finalDir.deleteRecursively()
        val backup = promoted.backup ?: return
        if (!backup.renameTo(finalDir)) throw CartridgeFormatException(localized("无法恢复旧卡带", "Could not restore previous cartridge"))
    }

    internal fun discardStaged(staged: StagedCartridge) {
        if (staged.directory.name.startsWith(".stage-")) staged.directory.deleteRecursively()
    }

    internal fun discardBackup(backup: File?) {
        if (backup != null && backup.name.startsWith(".backup-")) backup.deleteRecursively()
    }

    private fun readInstalled(directory: File, manifest: CartridgeManifest): InstalledCartridge {
        val adapter = File(directory, File(manifest.adapterFile).name)
        val grammar = manifest.grammarFile?.let { File(directory, File(it).name) }
        if (!adapter.isFile || (grammar != null && !grammar.isFile)) {
            throw CartridgeFormatException(localized("卡带暂存内容不完整", "Incomplete cartridge contents"))
        }
        return InstalledCartridge(BundledCartridges.upgradeLegacy(manifest, adapter), adapter.absolutePath, grammar?.absolutePath)
    }

    private fun extract(zip: ZipFile, name: String, dest: File): File {
        val entry = zip.find(name) ?: throw CartridgeFormatException(localized("卡带里没有 $name", "Missing $name in cartridge"))
        if (entry.isDirectory) {
            throw CartridgeFormatException(localized("$name 不是文件", "$name is not a file"))
        }
        val out = File(dest, File(name).name)
        zip.getInputStream(entry).use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        return out
    }
}

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun safeRelativePath(raw: String): String {
    val name = raw.replace('\\', '/').trim().removePrefix("./")
    if (name.isEmpty() || name.startsWith("/") || name.contains("..") || name.contains(':')) {
        throw CartridgeFormatException(localized("非法路径: $raw", "Invalid path $raw"))
    }
    return name
}

private fun ZipFile.find(name: String): java.util.zip.ZipEntry? =
    entries().asSequence().firstOrNull { entryName(it.name) == name }

private fun entryName(raw: String): String = try {
    safeRelativePath(raw)
} catch (_: CartridgeFormatException) {
    raw
}
