package dev.cartridge.cartridge

import dev.cartridge.localized
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class SamplingSpec(
    val temperature: Float,
    val topP: Float,
)

data class CartridgeManifest(
    val id: String,
    val name: String,
    val version: String,
    val baseModelSha256: String,
    val adapterFile: String,
    val scale: Float,
    val systemPrompt: String,
    val sampling: SamplingSpec,
    val grammarFile: String?,
    val interfaceType: String? = null,
)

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
    private val json = Json { ignoreUnknownKeys = true }

    fun parseManifest(text: String): CartridgeManifest {
        val root = try {
            json.parseToJsonElement(text).jsonObject
        } catch (ex: Exception) {
            throw CartridgeFormatException(localized("manifest.json 不是合法 JSON", "Invalid manifest.json"))
        }
        return try {
            readManifest(root)
        } catch (ex: CartridgeFormatException) {
            throw ex
        } catch (ex: Exception) {
            throw CartridgeFormatException(ex.message ?: localized("manifest.json 无法解析", "Cannot parse manifest.json"))
        }
    }

    private fun readManifest(root: JsonObject): CartridgeManifest {
        val sampling = root.obj("sampling")
        val grammar = root.optionalString("grammar_file")
        return CartridgeManifest(
            interfaceType = root.optionalString("interface"),
            id = root.requiredString("id").also(::requireId),
            name = root.requiredString("name"),
            version = root.requiredString("version"),
            baseModelSha256 = root.requiredString("base_model_sha256").lowercase(),
            adapterFile = safeRelativePath(root.requiredString("adapter_file")),
            scale = root.requiredFloat("scale").also {
                if (!(it > 0f)) throw CartridgeFormatException(localized("scale 必须大于 0", "scale must be positive"))
            },
            systemPrompt = root.optionalString("system_prompt").orEmpty(),
            sampling = SamplingSpec(
                temperature = sampling.requiredFloat("temperature").also {
                    if (it < 0f || it > 5f) throw CartridgeFormatException(localized("temperature 必须在 [0, 5]", "temperature must be between 0 and 5"))
                },
                topP = sampling.requiredFloat("top_p").also {
                    if (!(it > 0f) || it > 1f) throw CartridgeFormatException(localized("top_p 必须在 (0, 1]", "top_p must be in (0, 1]"))
                },
            ),
            grammarFile = grammar?.let(::safeRelativePath),
        )
    }

    fun peekManifest(zipFile: File): CartridgeManifest {
        if (!zipFile.isFile) {
            throw CartridgeFormatException(localized("找不到卡带文件", "Cartridge file not found"))
        }
        ZipFile(zipFile).use { zip ->
            val manifestEntry = zip.find("manifest.json")
                ?: throw CartridgeFormatException(localized("卡带里没有 manifest.json", "Missing manifest.json"))
            return zip.getInputStream(manifestEntry).bufferedReader().use { reader ->
                parseManifest(reader.readText())
            }
        }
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
            val manifestFile = File(directory, "manifest.json")
            if (!manifestFile.isFile) return@mapNotNull null
            val manifest = runCatching { parseManifest(manifestFile.readText()) }.getOrNull()
                ?: return@mapNotNull null
            if (manifest.id != directory.name || !manifest.baseModelSha256.equals(baseSha256, ignoreCase = true)) {
                return@mapNotNull null
            }
            val adapter = File(directory, File(manifest.adapterFile).name)
            val grammar = manifest.grammarFile?.let { File(directory, File(it).name) }
            if (!adapter.isFile || (grammar != null && !grammar.isFile)) return@mapNotNull null
            InstalledCartridge(manifest, adapter.absolutePath, grammar?.absolutePath)
        }

    internal fun stage(zipFile: File, destRoot: File): StagedCartridge {
        if (!zipFile.isFile) throw CartridgeFormatException(localized("找不到卡带文件", "Cartridge file not found"))
        val zip = try {
            ZipFile(zipFile)
        } catch (ex: Exception) {
            throw CartridgeFormatException(ex.message ?: localized("卡带无法读取", "Could not read cartridge"))
        }
        zip.use { zip ->
            val manifestEntry = zip.find("manifest.json")
                ?: throw CartridgeFormatException(localized("卡带里没有 manifest.json", "Missing manifest.json"))
            val manifest = parseManifest(zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() })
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
                val grammar = manifest.grammarFile?.let { extract(zip, it, directory) }
                val rewritten = manifest.copy(adapterFile = unique.name)
                File(directory, "manifest.json").writeText(manifestText(rewritten))
                return StagedCartridge(directory, readInstalled(directory))
            } catch (ex: Exception) {
                directory.deleteRecursively()
                throw ex
            }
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

    private fun readInstalled(directory: File): InstalledCartridge {
        val manifest = parseManifest(File(directory, "manifest.json").readText())
        val adapter = File(directory, File(manifest.adapterFile).name)
        val grammar = manifest.grammarFile?.let { File(directory, File(it).name) }
        if (!adapter.isFile || (grammar != null && !grammar.isFile)) {
            throw CartridgeFormatException(localized("卡带暂存内容不完整", "Incomplete cartridge contents"))
        }
        return InstalledCartridge(manifest, adapter.absolutePath, grammar?.absolutePath)
    }

    private fun manifestText(manifest: CartridgeManifest): String {
        val interfaceField = manifest.interfaceType?.let { ",\n  \"interface\": ${jsonString(it)}" }.orEmpty()
        val grammar = manifest.grammarFile?.let { ",\n  \"grammar_file\": ${jsonString(it)}" }.orEmpty()
        return """
            {
              "id": ${jsonString(manifest.id)},
              "name": ${jsonString(manifest.name)},
              "version": ${jsonString(manifest.version)},
              "base_model_sha256": ${jsonString(manifest.baseModelSha256)},
              "adapter_file": ${jsonString(manifest.adapterFile)},
              "scale": ${manifest.scale},
              "system_prompt": ${jsonString(manifest.systemPrompt)},
              "sampling": { "temperature": ${manifest.sampling.temperature}, "top_p": ${manifest.sampling.topP} }$grammar$interfaceField
            }
        """.trimIndent()
    }

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(ch)
            }
        }
        append('"')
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

private fun requireId(id: String) {
    if (id == "." || id == "..") {
        throw CartridgeFormatException(localized("id 不能使用保留的目录名", "Reserved cartridge ID"))
    }
    if (!id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) {
        throw CartridgeFormatException(localized("id 只能包含字母、数字、点、下划线和短横线", "Use letters, digits, periods, underscores and hyphens for the ID"))
    }
}

private fun JsonObject.requiredString(name: String): String =
    optionalString(name) ?: throw CartridgeFormatException(localized("manifest 缺少 $name", "Missing $name in manifest"))

private fun JsonObject.optionalString(name: String): String? {
    val value = this[name] ?: return null
    val text = value.jsonPrimitive.contentOrNull?.trim().orEmpty()
    return text.ifEmpty { null }
}

private fun JsonObject.obj(name: String): JsonObject =
    this[name]?.jsonObject ?: throw CartridgeFormatException(localized("manifest 缺少 $name", "Missing $name in manifest"))

private fun JsonObject.requiredFloat(name: String): Float {
    val primitive = this[name] as? JsonPrimitive ?: throw CartridgeFormatException(localized("manifest 缺少 $name", "Missing $name in manifest"))
    return primitive.content.toFloatOrNull()
        ?: throw CartridgeFormatException(localized("$name 不是数字", "Expected a number for $name"))
}
