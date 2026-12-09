package dev.cartridge.data.modality

enum class ModelModality {
    TEXT,
    MULTIMODAL_VISION,
    REALTIME_VOICE,
}

data class DetectedModelProfile(
    val modality: ModelModality,
    val architecture: String?,
    val requiresCompanionMmproj: Boolean,
    val hasCompanionMmproj: Boolean,
    val detectionSource: String,
    val mathSpecialist: Boolean = false,
)

const val SOURCE_GGUF = "GGUF_METADATA"
const val SOURCE_CATALOG = "CATALOG_DECLARED"
const val SOURCE_COMPANION = "COMPANION_BINDING"

internal fun detectModelModality(
    header: GgufHeader?,
    catalogModality: ModelModality?,
    hasCompanionMmproj: Boolean,
): DetectedModelProfile {
    val architecture = header?.architecture
    val name = header?.name.orEmpty()
    val audioFromHeader = header?.hasAudioEncoder == true || matchesRealtime(architecture, name)
    val visionFromHeader = header?.hasVisionEncoder == true || matchesVision(architecture, name)
    val modality = when {
        audioFromHeader || catalogModality == ModelModality.REALTIME_VOICE -> ModelModality.REALTIME_VOICE
        visionFromHeader || hasCompanionMmproj || catalogModality == ModelModality.MULTIMODAL_VISION ->
            ModelModality.MULTIMODAL_VISION
        else -> ModelModality.TEXT
    }
    val source = when {
        audioFromHeader || visionFromHeader -> SOURCE_GGUF
        modality == ModelModality.MULTIMODAL_VISION && hasCompanionMmproj && !visionFromHeader &&
            catalogModality != ModelModality.MULTIMODAL_VISION -> SOURCE_COMPANION
        catalogModality != null && modality == catalogModality && !audioFromHeader && !visionFromHeader ->
            SOURCE_CATALOG
        header?.valid == true -> SOURCE_GGUF
        hasCompanionMmproj -> SOURCE_COMPANION
        catalogModality != null -> SOURCE_CATALOG
        else -> SOURCE_GGUF
    }
    return DetectedModelProfile(
        modality = modality,
        architecture = architecture,
        requiresCompanionMmproj = modality == ModelModality.MULTIMODAL_VISION && !hasCompanionMmproj,
        hasCompanionMmproj = hasCompanionMmproj,
        detectionSource = source,
        mathSpecialist = modality == ModelModality.TEXT && mathName.containsMatchIn(name),
    )
}

private fun matchesVision(architecture: String?, name: String): Boolean {
    val arch = normalize(architecture)
    val label = normalize(name)
    if (VISION_TOKENS.any { arch.contains(it) || label.contains(it) }) return true
    val gemmaVision = (arch.contains("gemma3") || label.contains("gemma3")) &&
        (label.contains("vision") || arch.contains("vision"))
    return gemmaVision
}

private fun matchesRealtime(architecture: String?, name: String): Boolean {
    val arch = normalize(architecture)
    val label = normalize(name)
    return REALTIME_TOKENS.any { arch.contains(it) || label.contains(it) }
}

private fun normalize(value: String?): String = value.orEmpty().lowercase().filter { it.isLetterOrDigit() }

private val VISION_TOKENS = listOf(
    "qwen2vl",
    "qwen25vl",
    "llava",
    "mllama",
    "minicpmv",
    "idefics",
    "moondream",
)

private val REALTIME_TOKENS = listOf(
    "omni",
    "qwen2omni",
    "qwen25omni",
    "minicpmo",
    "ultravox",
    "audio",
)

private val mathName = Regex("""(?i)(?:^|[^a-z])math(?:ematics|stral)?(?:$|[^a-z])|deepseekmath""")
