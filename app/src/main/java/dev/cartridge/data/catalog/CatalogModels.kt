package dev.cartridge.data.catalog

import dev.cartridge.localized
import dev.cartridge.data.modality.ModelModality

enum class MirrorSource {
    MODELSCOPE,
    HUGGINGFACE,
}

enum class ArtifactType {
    BASE_MODEL,
    CARTRIDGE,
    MMPROJ,
}

enum class ArtifactAvailability {
    READY,
    COMING_SOON,
}

enum class MirrorPreference {
    AUTO,
    MODELSCOPE_FIRST,
    HUGGINGFACE_FIRST,
}

enum class CapabilityInstallStatus {
    INSTALLED,
    PARTIAL_REUSE,
    NOT_INSTALLED,
}

enum class SwitchMode {
    HOT_SWAP,
    BASE_RELOAD,
}

data class DownloadMirror(
    val source: MirrorSource,
    val url: String,
)

data class Artifact(
    val id: String,
    val type: ArtifactType,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val quantization: String?,
    val mirrors: List<DownloadMirror>,
    val availability: ArtifactAvailability = ArtifactAvailability.READY,
)

data class Capability(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val baseArtifactId: String,
    val cartridgeArtifactId: String? = null,
    val optionalMmprojArtifactId: String? = null,
    val modality: ModelModality = ModelModality.TEXT,
    val defaultSystemPrompt: String? = null,
    val estimatedRamMb: Int = 0,
    val availability: ArtifactAvailability = ArtifactAvailability.READY,
)

data class DependencyPlan(
    val requiredArtifacts: List<Artifact>,
    val reusedArtifacts: List<Artifact>,
    val missingArtifacts: List<Artifact>,
    val totalDownloadBytes: Long,
    val status: CapabilityInstallStatus,
)

internal fun mirrorLabel(source: MirrorSource): String = when (source) {
    MirrorSource.MODELSCOPE -> localized("魔搭", "ModelScope")
    MirrorSource.HUGGINGFACE -> "Hugging Face"
}

internal fun orderMirrors(mirrors: List<DownloadMirror>, preference: MirrorPreference): List<DownloadMirror> {
    val rank = when (preference) {
        MirrorPreference.HUGGINGFACE_FIRST -> listOf(
            MirrorSource.HUGGINGFACE,
            MirrorSource.MODELSCOPE,
        )
        MirrorPreference.AUTO, MirrorPreference.MODELSCOPE_FIRST -> listOf(
            MirrorSource.MODELSCOPE,
            MirrorSource.HUGGINGFACE,
        )
    }
    return mirrors.sortedBy { mirror ->
        val index = rank.indexOf(mirror.source)
        if (index < 0) rank.size else index
    }
}
