package dev.cartridge.ui.trial

import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.formatBytes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class TrialField(val key: String, val label: String)

internal data class TrialTask(
    val id: String,
    val title: String,
    val prompt: String,
    val example: String,
    val fields: List<TrialField>,
)

internal object TrialTasks {
    const val BASE_CAPABILITY = "daily-chat"

    val tasks: List<TrialTask> = listOf(
        TrialTask(
            id = "inspection",
            title = "巡检记录",
            prompt = "你是巡检记录助手。只输出一个 JSON 对象，不要输出其它文字。字段为 site, item, result, note。",
            example = "站点 A 的消防栓压力偏低，需要复检。",
            fields = listOf(
                TrialField("site", "站点"),
                TrialField("item", "项目"),
                TrialField("result", "结果"),
                TrialField("note", "备注"),
            ),
        ),
        TrialTask(
            id = "handover",
            title = "交接清单",
            prompt = "你是交接清单助手。只输出一个 JSON 对象，不要输出其它文字。字段为 shift, pending, owner, risk。",
            example = "夜班还有两张未关闭的告警，负责人是李工，风险是明早高峰前未处理。",
            fields = listOf(
                TrialField("shift", "班次"),
                TrialField("pending", "未完成"),
                TrialField("owner", "负责人"),
                TrialField("risk", "风险"),
            ),
        ),
    )

    fun task(id: String): TrialTask? = tasks.firstOrNull { it.id == id }

    fun baseSha256(): String = CapabilityCatalog.artifact("qwen25-3b-q4km")?.sha256.orEmpty()

    fun baseBytes(): Long = CapabilityCatalog.artifact("qwen25-3b-q4km")?.sizeBytes ?: 0L

    fun downloadLabel(alreadyInstalled: Boolean): String =
        if (alreadyInstalled) "开始试用" else "下载并试用 · ${formatBytes(baseBytes())}"
}

internal fun showsTrialTasks(modelReady: Boolean, modelSha256: String): Boolean {
    val expected = TrialTasks.baseSha256()
    return modelReady && expected.isNotBlank() && modelSha256.equals(expected, ignoreCase = true)
}

/** Prompt mode is the honest label until a matching cartridge is actually mounted. */
internal fun trialModeLabel(mountedName: String?): String =
    if (mountedName.isNullOrBlank()) "基座提示词试用，未挂载卡带" else "卡带 · $mountedName"

internal fun trialFailureHint(raw: String): String {
    val guide = "可以点示例填入后再试一次。"
    val message = raw.trim().ifBlank { "没有生成结果" }
    return if (message.contains("再试")) message else "$message。$guide"
}

internal fun trialJsonObject(text: String): JsonObject? {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val parsed = runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) }.getOrNull() ?: return null
    return parsed as? JsonObject
}

internal fun trialTaskFor(text: String, taskId: String?): TrialTask? {
    if (taskId != null) return TrialTasks.task(taskId)
    val obj = trialJsonObject(text)
    return obj?.let { json ->
        TrialTasks.tasks
            .maxByOrNull { task -> task.fields.count { field -> json.containsKey(field.key) } }
            ?.takeIf { task -> task.fields.any { field -> obj.containsKey(field.key) } }
    }
}

internal fun readableTrialFields(task: TrialTask, text: String): List<Pair<String, String>>? {
    val obj = trialJsonObject(text) ?: return null
    return task.fields.map { field ->
        field.label to jsonFieldText(obj[field.key]).ifBlank { "—" }
    }
}

internal fun jsonFieldText(element: JsonElement?): String = when (element) {
    null -> ""
    is JsonArray -> element.joinToString("、") { jsonFieldText(it) }.trim()
    is JsonPrimitive -> element.contentOrNull?.trim().orEmpty()
    else -> element.toString()
}

internal fun trialJsonText(text: String): String? {
    val obj = trialJsonObject(text) ?: return null
    return obj.toString()
}
