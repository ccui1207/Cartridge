package dev.cartridge.data.modality

import dev.cartridge.localized
import dev.cartridge.data.formatBytes
import dev.cartridge.data.splitGroupPrefix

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
    val shards: Int = 1,
) {
    val canImport: Boolean get() = blocker == null
}

internal fun buildImportReport(
    fileName: String,
    sizeBytes: Long,
    header: GgufHeader?,
    shards: Int? = null,
): ModelImportReport {
    val splitName = splitGroupPrefix(fileName) != null
    val splitHeader = header?.splitCount?.let { it > 1 } == true
    val completeGroup = shards != null && shards > 1
    val valid = header?.valid == true
    val warnings = buildList {
        if (valid && !header.hasChatTemplate) {
            add(localized("未内置对话模板，将按架构自动选择（可在设置里改）", "No chat template found. Auto selects one based on the model architecture."))
        }
        if (valid && header.contextLength == null) {
            add(localized("未声明上下文长度，将按默认值处理", "Missing context length. Using the default."))
        }
        if (sizeBytes >= LARGE_MODEL_BYTES) {
            add(localized("模型较大（${formatBytes(sizeBytes)}），加载和推理会明显变慢", "Large model (${formatBytes(sizeBytes)}). Loading and generation may be slow."))
        }
        if (valid && header.version == 2) {
            add(localized("GGUF v2 是旧格式，可以尝试导入；加载失败时请转换为 v3", "Older GGUF v2 format. Convert to v3 if loading fails."))
        }
        if (completeGroup) {
            add(localized("分片模型：共 $shards 个文件，将一起复制和校验", "Split GGUF. All $shards files will be copied and verified together."))
        }
        if (valid && (header.hasVisionEncoder == true || header.hasAudioEncoder == true)) {
            add(localized("这是多模态模型，还需要配套的 mmproj 才能使用视觉/音频", "This multimodal model needs a matching projector for vision or audio."))
        }
    }
    val blocker = when {
        header == null || (!valid && header.version == 0) -> localized("不是有效的 GGUF 文件", "Invalid GGUF file")
        header.version == 1 -> localized("GGUF v1 已不被 llama.cpp 支持，请转换为 v3", "GGUF v1 is no longer supported. Convert to v3.")
        header.version > 3 -> localized("GGUF v${header.version} 比当前引擎新，请转换为 v3", "GGUF v${header.version} is newer than this engine. Convert to v3.")
        (splitName || splitHeader) && !completeGroup ->
            localized(
                "这是分片 GGUF，请一次选中全部 ${shards ?: header?.splitCount ?: "多"} 个分片文件",
                "Select all shards of this GGUF together.",
            )
        header.architecture.isNullOrBlank() -> localized("无法读取模型架构", "Could not read the model architecture")
        else -> null
    }
    return ModelImportReport(
        fileName = fileName,
        sizeBytes = sizeBytes,
        architecture = header?.architecture,
        headerVersion = header?.version ?: 0,
        contextLength = header?.contextLength,
        hasChatTemplate = header?.hasChatTemplate == true,
        split = splitName || splitHeader || completeGroup,
        warnings = warnings,
        blocker = blocker,
        shards = shards ?: header?.splitCount ?: 1,
    )
}

private const val LARGE_MODEL_BYTES = 6L * 1024 * 1024 * 1024

