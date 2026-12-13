package dev.cartridge.data.catalog

import dev.cartridge.localized
import dev.cartridge.cartridge.sha256
import java.io.File

internal class LocalArtifactRegistry {
    private val paths = linkedMapOf<String, File>()
    private val verified = linkedMapOf<File, VerifiedArtifact>()

    @Synchronized
    fun register(sha256: String, file: File) {
        if (sha256.matches(SHA)) paths[sha256.lowercase()] = file
    }

    @Synchronized
    fun find(sha256: String): File? = paths[sha256.lowercase()]?.takeIf { it.isFile }

    @Synchronized
    fun registerVerified(sha256: String, file: File) {
        if (!sha256.matches(SHA) || !file.isFile) return
        register(sha256, file)
        verified[file] = VerifiedArtifact(sha256.lowercase(), file.length(), file.lastModified())
    }

    @Synchronized
    fun findCachedVerified(expectedSha256: String): File? {
        if (!expectedSha256.matches(SHA)) return null
        val sha = expectedSha256.lowercase()
        return verified.entries.firstOrNull { (file, record) ->
            record.sha == sha && file.isFile && file.length() == record.size && file.lastModified() == record.modified
        }?.key
    }

    // File names and import directory names only identify candidates. Hash before first reuse.
    fun findVerified(expectedSha256: String, root: File? = null): File? {
        if (!expectedSha256.matches(SHA)) return null
        val sha = expectedSha256.lowercase()
        findCachedVerified(sha)?.let { return it }
        val imports = root?.let { importedArtifactFolder(it, sha).listFiles() }.orEmpty()
        val catalog = root?.let { folder ->
            CapabilityCatalog.artifacts.filter { it.sha256.equals(sha, ignoreCase = true) }
                .map { artifactFile(folder, it) }
        }.orEmpty()
        return (listOfNotNull(find(sha)) + catalog + imports).distinct().firstOrNull { file ->
            if (!file.isFile || file.name.endsWith(".tmp")) return@firstOrNull false
            val identity = VerifiedArtifact(sha, file.length(), file.lastModified())
            if (synchronized(this) { verified[file] == identity }) return@firstOrNull true
            val actual = runCatching { sha256(file) }.getOrNull()
            if (actual != sha || file.length() != identity.size || file.lastModified() != identity.modified) {
                return@firstOrNull false
            }
            registerVerified(sha, file)
            true
        }
    }

    fun scan(root: File, artifacts: List<Artifact>, extra: List<Pair<String, File>> = emptyList()) {
        for (artifact in artifacts) {
            val file = artifactFile(root, artifact)
            if (file.isFile) register(artifact.sha256, file)
        }
        for ((sha, file) in extra) {
            if (sha.matches(SHA) && file.isFile) register(sha, file)
        }
    }

    private data class VerifiedArtifact(val sha: String, val size: Long, val modified: Long)
}

internal fun importedArtifactFolder(root: File, sha256: String): File =
    File(File(root, "models/imports"), sha256)

internal fun artifactFile(root: File, artifact: Artifact): File {
    val folder = if (artifact.type == ArtifactType.CARTRIDGE) "downloads" else "models"
    return File(File(root, folder), artifact.fileName)
}

internal fun resolve(
    capability: Capability,
    artifacts: List<Artifact>,
    registry: LocalArtifactRegistry,
    includeOptionalVision: Boolean = true,
    requireVerified: Boolean = false,
): DependencyPlan {
    val required = requiredArtifacts(capability, artifacts, includeOptionalVision)
    val (reused, missing) = required.partition { artifact ->
        val file = if (requireVerified) registry.findCachedVerified(artifact.sha256) else registry.find(artifact.sha256)
        file != null
    }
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
    if (capability.availability == ArtifactAvailability.COMING_SOON) return localized("即将推出", "Coming soon")
    if (active) return localized("使用中", "Active")
    return when (plan?.status) {
        CapabilityInstallStatus.INSTALLED -> localized("已就绪", "Ready")
        CapabilityInstallStatus.PARTIAL_REUSE -> localized("复用已有基座，仅下 ${dev.cartridge.data.formatBytes(plan.totalDownloadBytes)}", "Reuse base · ${dev.cartridge.data.formatBytes(plan.totalDownloadBytes)} download")
        CapabilityInstallStatus.NOT_INSTALLED, null -> localized("需下载 ${dev.cartridge.data.formatBytes(plan?.totalDownloadBytes ?: 0L)}", "Download ${dev.cartridge.data.formatBytes(plan?.totalDownloadBytes ?: 0L)}")
    }
}

private val SHA = Regex("[a-fA-F0-9]{64}")
