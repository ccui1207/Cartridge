package dev.cartridge.data.modality

import dev.cartridge.data.formatBytes

/** What the app can tell about a GGUF before copying multi-gigabyte weights. */
data class ModelImportReport(
    val fileName: String,
    val sizeBytes: Long,
    val architecture: String?,
    val headerVersion: Int,
    val contextLength: Int?,
    val hasChatTemplate: Boolean,
    val split: Boolean,
    val warnings: List<String>,
    val blocker: String?,
) {
    val canImport: Boolean get() = blocker == null
}

internal fun buildImportReport(
    fileName: String,
    sizeBytes: Long,
    header: GgufHeader?,
): ModelImportReport {
    val splitName = SPLIT_NAME.containsMatchIn(fileName)
    val splitHeader = header?.splitCount?.let { it > 1 } == true
    val valid = header?.valid == true
    val warnings = buildList {
        if (valid && !header.hasChatTemplate) {
            add("未内置对话模板，将按架构自动选择（可在设置里改）")
        }
        if (valid && header.contextLength == null) {
            add("未声明上下文长度，将按默认值处理")
        }
        if (sizeBytes >= LARGE_MODEL_BYTES) {
            add("模型较大（${formatBytes(sizeBytes)}），加载和推理会明显变慢")
        }
        if (valid && header.version == 2) {
            add("GGUF v2 是旧格式，可以尝试导入；加载失败时请转换为 v3")
        }
        if (valid && (header.hasVisionEncoder == true || header.hasAudioEncoder == true)) {
            add("这是多模态模型，还需要配套的 mmproj 才能使用视觉/音频")
        }
    }
    val blocker = when {
        header == null || (!valid && header.version == 0) -> "不是有效的 GGUF 文件"
        header.version == 1 -> "GGUF v1 已不被 llama.cpp 支持，请转换为 v3"
        header.version > 3 -> "GGUF v${header.version} 比当前引擎新，请转换为 v3"
        splitName || splitHeader -> "分片 GGUF 暂不支持"
        header.architecture.isNullOrBlank() -> "无法读取模型架构"
        else -> null
    }
    return ModelImportReport(
        fileName = fileName,
        sizeBytes = sizeBytes,
        architecture = header?.architecture,
        headerVersion = header?.version ?: 0,
        contextLength = header?.contextLength,
        hasChatTemplate = header?.hasChatTemplate == true,
        split = splitName || splitHeader,
        warnings = warnings,
        blocker = blocker,
    )
}

/** Family of `model-00001-of-00004.gguf` file names. */
internal val SPLIT_GGUF_NAME = Regex("-\\d{5}-of-\\d{5}\\.gguf$", RegexOption.IGNORE_CASE)

private val SPLIT_NAME = SPLIT_GGUF_NAME
private const val LARGE_MODEL_BYTES = 6L * 1024 * 1024 * 1024
