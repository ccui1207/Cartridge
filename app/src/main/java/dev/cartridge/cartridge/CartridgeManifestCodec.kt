package dev.cartridge.cartridge

import dev.cartridge.localized
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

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
    val schemaVersion: Int? = null,
    val labels: List<String> = emptyList(),
)

/** The same wire format is used inside a ZIP and in the installed directory. */
internal object CartridgeManifestCodec {
    fun encode(manifest: CartridgeManifest): String = buildJsonObject {
        manifest.schemaVersion?.let { put("schema_version", it) }
        put("id", manifest.id)
        put("name", manifest.name)
        put("version", manifest.version)
        put("base_model_sha256", manifest.baseModelSha256)
        put("adapter_file", manifest.adapterFile)
        put("scale", manifest.scale)
        put("system_prompt", manifest.systemPrompt)
        putJsonObject("sampling") {
            put("temperature", manifest.sampling.temperature)
            put("top_p", manifest.sampling.topP)
        }
        manifest.grammarFile?.let { put("grammar_file", it) }
        manifest.interfaceType?.let { put("interface", it) }
        if (manifest.labels.isNotEmpty()) put("labels", JsonArray(manifest.labels.map { JsonPrimitive(it) }))
    }.toString()

    fun decode(text: String): CartridgeManifest {
        val root = try {
            Json.parseToJsonElement(text).jsonObject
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
        val schema = root["schema_version"]?.let { version ->
            if (version != JsonPrimitive(1)) {
                throw CartridgeFormatException(localized("不支持此卡带协议版本", "Unsupported cartridge schema version"))
            }
            1
        }
        val page = root.optionalString("interface")
        // Unversioned cards may contain arbitrary interface hints without a label contract.
        val labels = if (schema == 1) readLabels(root, page, grammar) else emptyList()
        return CartridgeManifest(
            schemaVersion = schema,
            interfaceType = page,
            labels = labels,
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

    private fun readLabels(root: JsonObject, page: String?, grammar: String?): List<String> {
        if ("interface" in root && page !in setOf("chat", "math", "classification")) {
            throw CartridgeFormatException(localized("不支持的卡带界面", "Unsupported cartridge interface"))
        }
        if (page != "classification") {
            if ("labels" in root) throw CartridgeFormatException(localized("仅分类界面可配置标签", "Only classification accepts labels"))
            return emptyList()
        }
        if (grammar == null || (root["grammar_file"] as? JsonPrimitive)?.isString != true) {
            throw CartridgeFormatException(localized("分类卡带需要语法文件", "Classification requires a grammar file"))
        }
        fun invalid(): Nothing = throw CartridgeFormatException(
            localized("请提供 2 至 12 个不同的短标签", "Provide 2 to 12 unique short labels"),
        )
        val array = root["labels"] as? JsonArray ?: invalid()
        if (array.size !in 2..12) invalid()
        val labels = array.map {
            val label = (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content ?: invalid()
            if (label.isBlank() || label != label.trim() || label.codePointCount(0, label.length) > 32 ||
                !Charsets.UTF_8.newEncoder().canEncode(label) ||
                label.any { c -> c.isISOControl() || c == '\u2028' || c == '\u2029' }
            ) invalid()
            label
        }
        if (labels.distinct().size != labels.size) invalid()
        return labels
    }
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
    return primitive.content.toFloatOrNull()?.takeIf { it.isFinite() }
        ?: throw CartridgeFormatException(localized("$name 不是数字", "Expected a number for $name"))
}
