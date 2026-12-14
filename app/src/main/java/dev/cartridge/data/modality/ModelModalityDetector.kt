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
 * Prefer encoder flags, a bound projector's type, then architecture, catalog and general.name.
 * TEXT is the catalog default. An untyped mmproj is a last-resort vision hint.
 */
internal fun detectModelModality(
    header: GgufHeader?,
    catalogModality: ModelModality?,
    hasCompanionMmproj: Boolean,
    companionProjector: ProjectorKind = ProjectorKind.UNKNOWN,
): DetectedModelProfile {
    val metadata = header?.takeIf { it.valid }
    val arch = metadata?.architecture.orEmpty()
    val name = metadata?.name.orEmpty()
    val (modality, source) = when {
        metadata?.hasAudioEncoder == true -> ModelModality.REALTIME_VOICE to SOURCE_GGUF
        metadata?.hasVisionEncoder == true -> ModelModality.MULTIMODAL_VISION to SOURCE_GGUF
        hasCompanionMmproj && companionProjector == ProjectorKind.AUDIO ->
            ModelModality.REALTIME_VOICE to SOURCE_COMPANION
        hasCompanionMmproj && companionProjector == ProjectorKind.VISION ->
            ModelModality.MULTIMODAL_VISION to SOURCE_COMPANION
        voiceFamily.containsMatchIn(arch) -> ModelModality.REALTIME_VOICE to SOURCE_GGUF
        visionFamily.containsMatchIn(arch) -> ModelModality.MULTIMODAL_VISION to SOURCE_GGUF
        catalogModality != null && catalogModality != ModelModality.TEXT -> catalogModality to SOURCE_CATALOG
        voiceFamily.containsMatchIn(name) -> ModelModality.REALTIME_VOICE to SOURCE_GGUF
        visionFamily.containsMatchIn(name) ||
            (arch.equals("gemma3", ignoreCase = true) && visionLabel.containsMatchIn(name)) ->
            ModelModality.MULTIMODAL_VISION to SOURCE_GGUF
        hasCompanionMmproj -> ModelModality.MULTIMODAL_VISION to SOURCE_COMPANION
        catalogModality != null -> ModelModality.TEXT to SOURCE_CATALOG
        else -> ModelModality.TEXT to SOURCE_GGUF
    }
    return DetectedModelProfile(
        modality = modality,
        architecture = metadata?.architecture,
        requiresCompanionMmproj = modality == ModelModality.MULTIMODAL_VISION && !hasCompanionMmproj,
        hasCompanionMmproj = hasCompanionMmproj,
        detectionSource = source,
        mathSpecialist = modality == ModelModality.TEXT && mathName.containsMatchIn(name),
    )
}

/** Reads an mmproj's own GGUF metadata: encoder flags first, then the projector type name. */
internal fun classifyProjector(header: GgufHeader?): ProjectorKind {
    if (header?.valid != true) return ProjectorKind.UNKNOWN
    if (header.hasAudioEncoder == true) return ProjectorKind.AUDIO
    if (header.hasVisionEncoder == true) return ProjectorKind.VISION
    val type = header.projectorType.orEmpty().lowercase().filter { it.isLetterOrDigit() }
    return when (type) {
        in AUDIO_PROJECTORS -> ProjectorKind.AUDIO
        in VISION_PROJECTORS -> ProjectorKind.VISION
        else -> ProjectorKind.UNKNOWN
    }
}

// Match model families, not incidental substrings such as "omnibus" or "MiniCPM-Official".
private val voiceFamily = Regex(
    """(?i)(?:^|[^a-z0-9])(?:qwen[ ._-]*(?:2[._-]?5?|3)[ ._-]*(?:omni|audio)|clef[._-]?omni|""" +
        """minicpm[ ._-]*o|ultravox|voxtral|lfm2[._-]?5?[ ._-]*audio|vibevoice|higgs[ ._-]*audio)(?![a-z])""",
)

private val visionFamily = Regex(
    """(?i)(?:^|[^a-z0-9])(?:qwen[ ._-]*(?:2[._-]?5?|3)[ ._-]*vl(?:moe)?|llava|mllama|""" +
        """minicpm[ ._-]*v|idefics|moondream|gemma[ ._-]*3[ ._-]*vision)(?![a-z])""",
)

private val visionLabel = Regex("""(?i)(?:^|[^a-z])vision(?![a-z])""")

private val AUDIO_PROJECTORS = setOf(
    "audio", "ultravox", "voxtral", "voxtralrt", "lfm2a", "lfm25a", "lfm3a", "lfm2audio", "lfm25audio",
    "vibevoice", "vibevoiceasr", "higgs", "higgsaudio", "musicflamingo", "meralion",
    "qwen2a", "qwen3a", "qwen2audio", "qwen3audio", "gemma3na", "gemma4a", "gemma4ua", "glma",
)

private val VISION_PROJECTORS = setOf(
    "vision", "mlp", "ldp", "ldpv2", "resampler", "adapter", "minicpmv", "internvl", "llava",
    "qwen2vl", "qwen25vl", "qwen3vl", "qwen2vlmerger", "qwen25vlmerger", "qwen3vlmerger",
    "gemma3", "gemma3nv", "gemma4v", "gemma4uv", "idefics3", "pixtral", "lfm2",
)

private val mathName = Regex("""(?i)(?:^|[^a-z])math(?:ematics|stral)?(?:$|[^a-z])|deepseekmath""")
