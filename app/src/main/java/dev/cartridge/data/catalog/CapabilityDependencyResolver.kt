package dev.cartridge.data.catalog

import java.io.File

internal class LocalArtifactRegistry {
    private val paths = linkedMapOf<String, File>()

    fun register(sha256: String, file: File) {
        paths[sha256.lowercase()] = file
    }

    fun find(sha256: String): File? = paths[sha256.lowercase()]?.takeIf { it.isFile }

    fun scan(root: File, artifacts: List<Artifact>, extra: List<Pair<String, File>> = emptyList()) {
        for (artifact in artifacts) {
            val file = artifactFile(root, artifact)
            if (file.isFile) register(artifact.sha256, file)
        }
        for ((sha, file) in extra) {
            if (sha.matches(SHA) && file.isFile) register(sha, file)
        }
    }
}

internal fun artifactFile(root: File, artifact: Artifact): File {
    val folder = if (artifact.type == ArtifactType.CARTRIDGE) "downloads" else "models"
    return File(File(root, folder), artifact.fileName)
}

internal fun resolve(
    capability: Capability,
    artifacts: List<Artifact>,
    registry: LocalArtifactRegistry,
    includeOptionalVision: Boolean = true,
): DependencyPlan {
    val required = requiredArtifacts(capability, artifacts, includeOptionalVision)
    val reused = required.filter { registry.find(it.sha256) != null }
    val missing = required.filter { registry.find(it.sha256) == null }
    val status = when {
        required.isEmpty() || missing.isEmpty() -> CapabilityInstallStatus.INSTALLED
        reused.isEmpty() -> CapabilityInstallStatus.NOT_INSTALLED
        else -> CapabilityInstallStatus.PARTIAL_REUSE
    }
    return DependencyPlan(
        requiredArtifacts = required,
        reusedArtifacts = reused,
        missingArtifacts = missing,
        totalDownloadBytes = missing.sumOf { it.sizeBytes.coerceAtLeast(0L) },
        status = status,
    )
}

internal fun determineSwitchMode(
    capability: Capability,
    artifacts: List<Artifact>,
    currentBaseSha256: String?,
): SwitchMode {
    val base = artifacts.firstOrNull { it.id == capability.baseArtifactId }
        ?: return SwitchMode.BASE_RELOAD
    val current = currentBaseSha256?.lowercase().orEmpty()
    return if (current.isNotEmpty() && current == base.sha256.lowercase()) {
        SwitchMode.HOT_SWAP
    } else {
        SwitchMode.BASE_RELOAD
    }
}

internal fun findDependentCapabilities(capabilities: List<Capability>, artifacts: List<Artifact>, baseSha256: String): List<Capability> {
    val needle = baseSha256.lowercase()
    return capabilities.filter { capability ->
        val base = artifacts.firstOrNull { it.id == capability.baseArtifactId } ?: return@filter false
        base.sha256.equals(needle, ignoreCase = true)
    }
}

private fun requiredArtifacts(
    capability: Capability,
    artifacts: List<Artifact>,
    includeOptionalVision: Boolean,
): List<Artifact> {
    val ids = buildList {
        add(capability.baseArtifactId)
        capability.cartridgeArtifactId?.let(::add)
        if (includeOptionalVision) capability.optionalMmprojArtifactId?.let(::add)
    }
    return ids.mapNotNull { id -> artifacts.firstOrNull { it.id == id && it.availability == ArtifactAvailability.READY } }
}

internal fun capabilityStatusText(
    capability: Capability,
    plan: DependencyPlan?,
    active: Boolean,
): String {
    if (capability.availability == ArtifactAvailability.COMING_SOON) return "即将推出"
    if (active) return "使用中"
    return when (plan?.status) {
        CapabilityInstallStatus.INSTALLED -> "已就绪"
        CapabilityInstallStatus.PARTIAL_REUSE -> "复用已有基座，仅下 ${dev.cartridge.data.formatBytes(plan.totalDownloadBytes)}"
        CapabilityInstallStatus.NOT_INSTALLED, null -> "需下载 ${dev.cartridge.data.formatBytes(plan?.totalDownloadBytes ?: 0L)}"
    }
}

private val SHA = Regex("[a-fA-F0-9]{64}")
