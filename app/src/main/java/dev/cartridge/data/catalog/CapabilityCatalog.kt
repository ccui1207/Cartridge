package dev.cartridge.data.catalog

import dev.cartridge.localized
import dev.cartridge.data.CatalogEntry
import dev.cartridge.data.CatalogKind
import dev.cartridge.data.CatalogRepository
import dev.cartridge.data.modality.ModelModality

internal object CapabilityCatalog {
    val artifacts: List<Artifact> = CatalogRepository.catalog.entries.map(::toArtifact)
    val capabilities: List<Capability> = listOf(
        Capability(
            id = "daily-chat",
            title = "Qwen2.5-3B Instruct",
            subtitle = localized("Q4_K_M · 纯文本", "Q4_K_M · Text"),
            category = localized("文本", "Text"),
            baseArtifactId = "qwen25-3b-q4km",
            modality = ModelModality.TEXT,
            defaultSystemPrompt = localized("用用户的语言简洁回答。", "Reply concisely in the language of the user."),
            estimatedRamMb = 2865,
        ),
        Capability(
            id = "daily-chat-q4_0",
            title = "Qwen2.5-3B Instruct",
            subtitle = localized("Q4_0 · 纯文本", "Q4_0 · Text"),
            category = localized("文本", "Text"),
            baseArtifactId = "qwen25-3b-q4_0",
            modality = ModelModality.TEXT,
            defaultSystemPrompt = localized("用用户的语言简洁回答。", "Reply concisely in the language of the user."),
            estimatedRamMb = 2700,
        ),
        Capability(
            id = "vision",
            title = "Qwen2.5-VL-3B Instruct",
            subtitle = localized("Q4_K_M · 视觉，含配套投影", "Q4_K_M · Vision with projector"),
            category = localized("视觉", "Vision"),
            baseArtifactId = "qwen25-vl-3b-q4km",
            optionalMmprojArtifactId = "qwen25-vl-3b-mmproj",
            modality = ModelModality.MULTIMODAL_VISION,
            defaultSystemPrompt = localized("结合图片，用用户的语言简洁回答。", "Use the image and reply concisely in the language of the user."),
            estimatedRamMb = 2600,
        ),
    )

    fun artifact(id: String): Artifact? = artifacts.firstOrNull { it.id == id }

    fun capability(id: String): Capability? = capabilities.firstOrNull { it.id == id }

    fun modalityForSha(sha256: String): ModelModality? {
        if (sha256.isBlank()) return null
        val artifact = artifacts.firstOrNull {
            it.type == ArtifactType.BASE_MODEL && it.sha256.equals(sha256, ignoreCase = true)
        } ?: return null
        return capabilities.firstOrNull { it.baseArtifactId == artifact.id }?.modality
    }
}

internal fun toArtifact(entry: CatalogEntry): Artifact {
    val unpublished = entry.kind == CatalogKind.CARTRIDGE &&
        (entry.bytes <= 0L || entry.sha256.startsWith("00000000"))
    return Artifact(
        id = entry.id,
        type = when (entry.kind) {
            CatalogKind.BASE -> ArtifactType.BASE_MODEL
            CatalogKind.MMPROJ -> ArtifactType.MMPROJ
            CatalogKind.CARTRIDGE -> ArtifactType.CARTRIDGE
        },
        displayName = entry.name,
        fileName = entry.fileName,
        sizeBytes = entry.bytes,
        sha256 = entry.sha256.lowercase(),
        quantization = entry.quant.ifBlank { null },
        mirrors = mirrorsFor(entry),
        availability = if (unpublished) ArtifactAvailability.COMING_SOON else ArtifactAvailability.READY,
    )
}

internal fun mirrorsFor(entry: CatalogEntry): List<DownloadMirror> {
    val primary = when {
        entry.url.contains("huggingface.co") || entry.url.contains("://hf.co/") ->
            DownloadMirror(MirrorSource.HUGGINGFACE, entry.url)
        entry.url.contains("modelscope.cn") -> DownloadMirror(MirrorSource.MODELSCOPE, entry.url)
        else -> null
    }
    val modelscope = modelscopeMirror(entry)
    return listOfNotNull(modelscope, primary).distinctBy { it.url }
}

private fun modelscopeMirror(entry: CatalogEntry): DownloadMirror? {
    val file = when (entry.id) {
        "qwen25-3b-q4km" -> "qwen2.5-3b-instruct-q4_k_m.gguf"
        "qwen25-3b-q4_0" -> "qwen2.5-3b-instruct-q4_0.gguf"
        else -> return null
    }
    return DownloadMirror(
        MirrorSource.MODELSCOPE,
        "https://modelscope.cn/models/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/master/$file",
    )
}
