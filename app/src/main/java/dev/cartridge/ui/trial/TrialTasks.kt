package dev.cartridge.ui.trial

import androidx.annotation.StringRes
import dev.cartridge.R
import dev.cartridge.data.catalog.CapabilityCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class TrialField(val key: String, @StringRes val label: Int)

internal data class TrialTask(
    val id: String,
    @StringRes val title: Int,
    val fields: List<TrialField>,
)

internal object TrialTasks {
    const val BASE_CAPABILITY = "daily-chat"

    val tasks: List<TrialTask> = listOf(
        TrialTask(
            id = "inspection",
            title = R.string.ui_inspection,
            fields = listOf(
                TrialField("site", R.string.ui_site),
                TrialField("item", R.string.ui_item),
                TrialField("result", R.string.ui_result),
                TrialField("note", R.string.ui_note),
            ),
        ),
        TrialTask(
            id = "handover",
            title = R.string.ui_handover,
            fields = listOf(
                TrialField("shift", R.string.ui_shift),
                TrialField("pending", R.string.ui_pending),
                TrialField("owner", R.string.ui_owner),
                TrialField("risk", R.string.ui_risk),
            ),
        ),
    )

    fun task(id: String): TrialTask? = tasks.firstOrNull { it.id == id }

    fun baseSha256(): String = CapabilityCatalog.artifact("qwen25-3b-q4km")?.sha256.orEmpty()

    fun baseBytes(): Long = CapabilityCatalog.artifact("qwen25-3b-q4km")?.sizeBytes ?: 0L
}

internal fun showsTrialTasks(modelReady: Boolean, modelSha256: String): Boolean {
    val expected = TrialTasks.baseSha256()
    return modelReady && expected.isNotBlank() && modelSha256.equals(expected, ignoreCase = true)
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
    val raw = text.trim().removePrefix("```json").removeSuffix("```").trim()
    val obj = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
    return TrialTasks.tasks.firstOrNull { task ->
        obj.size == task.fields.size && task.fields.all { it.key in obj }
    }
}

internal fun readableTrialFields(task: TrialTask, text: String): List<Pair<Int, String>>? {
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
