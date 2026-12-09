package dev.cartridge.data.modality

enum class ModelModality {
    TEXT,
    MULTIMODAL_VISION,
    REALTIME_VOICE,
}

/** What a bound mmproj actually encodes, read from the projector's own GGUF metadata. */
enum class ProjectorKind {
    UNKNOWN,
    VISION,
    AUDIO,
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

/**
 * Evidence order: encoder flags in the base GGUF, then the bound projector's own metadata,
 * then catalog declarations, and only then the model name. Names alone no longer decide:
 * a file called "audio-notes" stays text unless a projector or metadata proves otherwise.
 */
internal fun detectModelModality(
    header: GgufHeader?,
    catalogModality: ModelModality?,
    hasCompanionMmproj: Boolean,
    companionProjector: ProjectorKind = ProjectorKind.UNKNOWN,
): DetectedModelProfile {
    val architecture = header?.architecture
    val name = header?.name.orEmpty()
    val audioFromHeader = header?.hasAudioEncoder == true ||
        companionProjector == ProjectorKind.AUDIO ||
        matchesRealtime(architecture, name)
    val visionFromHeader = header?.hasVisionEncoder == true ||
        companionProjector == ProjectorKind.VISION ||
        matchesVision(architecture, name)
    val visionFromCompanion = hasCompanionMmproj && companionProjector == ProjectorKind.UNKNOWN
    val modality = when {
        audioFromHeader || catalogModality == ModelModality.REALTIME_VOICE -> ModelModality.REALTIME_VOICE
        visionFromHeader || visionFromCompanion || catalogModality == ModelModality.MULTIMODAL_VISION ->
            ModelModality.MULTIMODAL_VISION
        else -> ModelModality.TEXT
    }
    val source = when {
        header?.hasAudioEncoder == true || header?.hasVisionEncoder == true -> SOURCE_GGUF
        companionProjector != ProjectorKind.UNKNOWN -> SOURCE_COMPANION
        audioFromHeader || visionFromHeader -> SOURCE_GGUF
        modality == ModelModality.MULTIMODAL_VISION && hasCompanionMmproj &&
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

/** Reads an mmproj's own GGUF metadata: encoder flags first, then the projector type name. */
internal fun classifyProjector(header: GgufHeader?): ProjectorKind {
    if (header == null) return ProjectorKind.UNKNOWN
    if (header.hasAudioEncoder == true) return ProjectorKind.AUDIO
    if (header.hasVisionEncoder == true) return ProjectorKind.VISION
    val type = header.projectorType.orEmpty().lowercase().filter { it.isLetterOrDigit() }
    if (type.isEmpty()) return ProjectorKind.UNKNOWN
    return if (AUDIO_PROJECTOR_TOKENS.any { type.contains(it) }) ProjectorKind.AUDIO else ProjectorKind.VISION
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
    "qwen3vl",
    "llava",
    "mllama",
    "minicpmv",
    "idefics",
    "moondream",
)

private val REALTIME_TOKENS = listOf(
    "omni",
    "minicpmo",
    "ultravox",
    "voxtral",
    "qwen2audio",
    "qwen3audio",
    "lfm2audio",
    "lfm25audio",
    "vibevoice",
    "higgsaudio",
)

/** Projector type names that carry an audio encoder rather than a vision tower. */
private val AUDIO_PROJECTOR_TOKENS = listOf(
    "audio",
    "ultravox",
    "voxtral",
    "lfm2a",
    "lfm25a",
    "vibevoice",
    "higgs",
    "musicflamingo",
    "meralion",
    "qwen2a",
    "qwen3a",
)

private val mathName = Regex("""(?i)(?:^|[^a-z])math(?:ematics|stral)?(?:$|[^a-z])|deepseekmath""")
