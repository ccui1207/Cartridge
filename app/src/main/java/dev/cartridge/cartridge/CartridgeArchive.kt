package dev.cartridge.cartridge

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
)

data class InstalledCartridge(
    val manifest: CartridgeManifest,
    val adapterPath: String,
    val grammarPath: String?,
)

class CartridgeFormatException(message: String) : IllegalArgumentException(message)

object CartridgeArchive {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseManifest(text: String): CartridgeManifest {
        val root = try {
            json.parseToJsonElement(text).jsonObject
        } catch (ex: Exception) {
            throw CartridgeFormatException("manifest.json 不是合法 JSON")
        }
        return try {
            readManifest(root)
        } catch (ex: CartridgeFormatException) {
            throw ex
        } catch (ex: Exception) {
            throw CartridgeFormatException(ex.message ?: "manifest.json 无法解析")
        }
    }

    private fun readManifest(root: JsonObject): CartridgeManifest {
        val sampling = root.obj("sampling")
        val grammar = root.optionalString("grammar_file")
        return CartridgeManifest(
            id = root.requiredString("id").also(::requireId),
            name = root.requiredString("name"),
            version = root.requiredString("version"),
            baseModelSha256 = root.requiredString("base_model_sha256").lowercase(),
            adapterFile = safeRelativePath(root.requiredString("adapter_file")),
            scale = root.requiredFloat("scale").also {
                if (!(it > 0f)) throw CartridgeFormatException("scale 必须大于 0")
            },
            systemPrompt = root.optionalString("system_prompt").orEmpty(),
            sampling = SamplingSpec(
                temperature = sampling.requiredFloat("temperature").also {
                    if (it < 0f || it > 5f) throw CartridgeFormatException("temperature 必须在 [0, 5]")
                },
                topP = sampling.requiredFloat("top_p").also {
                    if (!(it > 0f) || it > 1f) throw CartridgeFormatException("top_p 必须在 (0, 1]")
                },
            ),
            grammarFile = grammar?.let(::safeRelativePath),
        )
    }

    fun peekManifest(zipFile: File): CartridgeManifest {
        if (!zipFile.isFile) {
            throw CartridgeFormatException("找不到卡带文件")
        }
        ZipFile(zipFile).use { zip ->
            val manifestEntry = zip.find("manifest.json")
                ?: throw CartridgeFormatException("卡带里没有 manifest.json")
            return zip.getInputStream(manifestEntry).bufferedReader().use { reader ->
                parseManifest(reader.readText())
            }
        }
    }

    fun install(zipFile: File, destRoot: File): InstalledCartridge {
        if (!zipFile.isFile) {
            throw CartridgeFormatException("找不到卡带文件")
        }
        ZipFile(zipFile).use { zip ->
            val manifestEntry = zip.find("manifest.json")
                ?: throw CartridgeFormatException("卡带里没有 manifest.json")
            val manifestText = zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() }
            val manifest = parseManifest(manifestText)
            val names = listOfNotNull("manifest.json", manifest.adapterFile, manifest.grammarFile)
                .map { File(it).name.lowercase() }
            if (names.distinct().size != names.size) {
                throw CartridgeFormatException("适配器、语法和清单必须使用不同的文件名")
            }
            val dest = File(destRoot, manifest.id)
            if (dest.exists()) {
                dest.deleteRecursively()
            }
            if (!dest.mkdirs() && !dest.isDirectory) {
                throw CartridgeFormatException("无法创建卡带目录")
            }
            try {
                val adapter = extract(zip, manifest.adapterFile, dest)
                val grammar = manifest.grammarFile?.let { extract(zip, it, dest) }
                File(dest, "manifest.json").writeText(manifestText)
                return InstalledCartridge(manifest, adapter.absolutePath, grammar?.absolutePath)
            } catch (ex: Exception) {
                dest.deleteRecursively()
                throw ex
            }
        }
    }

    fun listInstalled(root: File, baseSha256: String): List<InstalledCartridge> =
        root.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.mapNotNull { directory ->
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

    private fun extract(zip: ZipFile, name: String, dest: File): File {
        val entry = zip.find(name) ?: throw CartridgeFormatException("卡带里没有 $name")
        if (entry.isDirectory) {
            throw CartridgeFormatException("$name 不是文件")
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
        throw CartridgeFormatException("非法路径: $raw")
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
        throw CartridgeFormatException("id 不能使用保留的目录名")
    }
    if (!id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) {
        throw CartridgeFormatException("id 只能包含字母、数字、点、下划线和短横线")
    }
}

private fun JsonObject.requiredString(name: String): String =
    optionalString(name) ?: throw CartridgeFormatException("manifest 缺少 $name")

private fun JsonObject.optionalString(name: String): String? {
    val value = this[name] ?: return null
    val text = value.jsonPrimitive.contentOrNull?.trim().orEmpty()
    return text.ifEmpty { null }
}

private fun JsonObject.obj(name: String): JsonObject =
    this[name]?.jsonObject ?: throw CartridgeFormatException("manifest 缺少 $name")

private fun JsonObject.requiredFloat(name: String): Float {
    val primitive = this[name] as? JsonPrimitive ?: throw CartridgeFormatException("manifest 缺少 $name")
    return primitive.content.toFloatOrNull()
        ?: throw CartridgeFormatException("$name 不是数字")
}
