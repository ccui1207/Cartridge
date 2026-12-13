package dev.cartridge.data.download

import dev.cartridge.localized
import dev.cartridge.cartridge.sha256
import dev.cartridge.data.catalog.Artifact
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.LocalArtifactRegistry
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.catalog.artifactFile
import dev.cartridge.data.catalog.importedArtifactFolder
import dev.cartridge.data.catalog.mirrorLabel
import dev.cartridge.data.modality.GgufHeaderInspector
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class CapabilityInstallProgress(
    val capabilityId: String,
    val index: Int,
    val total: Int,
    val percent: Int,
    val mirrorLabel: String,
    val bytesPerSecond: Long,
    val done: Boolean = false,
    val error: String? = null,
    val adoptedPath: String? = null,
    val adoptedSha256: String? = null,
    val adoptedMmprojPath: String? = null,
    val projectorBaseSha256: String? = null,
    val filePercent: Int? = null,
    val requestId: Long = 0L,
)

internal class CapabilityInstaller(
    private val transport: DownloadTransport,
    private val registry: LocalArtifactRegistry,
) {
    suspend fun install(
        capabilityId: String,
        artifacts: List<Artifact>,
        root: File,
        preference: MirrorPreference,
        report: (CapabilityInstallProgress) -> Unit,
    ): CapabilityInstallProgress {
        val remote = capabilityId == REMOTE_ID
        val installed = linkedMapOf<Artifact, Pair<String, File>>()
        val missing = artifacts.filter { artifact ->
            currentCoroutineContext().ensureActive()
            val existing = registry.findVerified(artifact.sha256, root)
            if (existing != null) installed[artifact] = artifact.sha256.lowercase() to existing
            existing == null
        }

        var last = CapabilityInstallProgress(capabilityId, 0, missing.size, 0, "", 0L)
        for ((index, artifact) in missing.withIndex()) {
            last = CapabilityInstallProgress(capabilityId, index + 1, missing.size, index * 100 / missing.size, "", 0L)
            val expectedSha = artifact.sha256.lowercase()
            val stableName = if (remote) remoteStageFile(root, artifact) else artifactFile(root, artifact)
            val temp = downloadTempFile(stableName)
            try {
                if (expectedSha.isEmpty()) Files.deleteIfExists(temp.toPath())
                val result = runMirroredDownload(
                    transport = transport,
                    destination = stableName,
                    mirrors = artifact.mirrors,
                    preference = preference,
                    expectedSha256 = expectedSha,
                    fallbackTotal = artifact.sizeBytes,
                    report = { status ->
                        val downloading = status as? DownloadStatus.Downloading
                        val filePercent = when (status) {
                            is DownloadStatus.Downloading -> percentDownloaded(status.downloaded, status.total)
                            DownloadStatus.Verifying, DownloadStatus.Completed -> 100
                            else -> last.filePercent
                        }
                        last = last.copy(
                            percent = (index * 100 + (filePercent ?: 0)) / missing.size,
                            bytesPerSecond = downloading?.bytesPerSecond ?: 0L,
                            filePercent = filePercent,
                        )
                        report(last)
                    },
                    onMirror = {
                        last = last.copy(mirrorLabel = mirrorLabel(it.source), filePercent = null, bytesPerSecond = 0L)
                        report(last)
                    },
                    verifySha = expectedSha.isNotEmpty(),
                )
                if (result !is DownloadStatus.Completed) {
                    return last.copy(error = (result as? DownloadStatus.Error)?.message ?: localized("下载失败", "Download failed"))
                }
                currentCoroutineContext().ensureActive()
                if (remote && !GgufHeaderInspector.inspect(stableName).valid) {
                    return last.copy(error = localized("不是有效的 GGUF", "Invalid GGUF"))
                }
                val sha = expectedSha.ifEmpty { sha256(stableName) }
                currentCoroutineContext().ensureActive()
                val file = if (remote) publishImport(root, sha, stableName) else stableName
                registry.registerVerified(sha, file)
                installed[artifact] = sha to file
            } finally {
                Files.deleteIfExists(temp.toPath())
                if (remote) {
                    Files.deleteIfExists(stableName.toPath())
                    stableName.parentFile?.delete()
                }
            }
        }
        val base = installed.entries.firstOrNull { it.key.type == ArtifactType.BASE_MODEL }?.value
        val mmproj = installed.entries.firstOrNull { it.key.type == ArtifactType.MMPROJ }?.value
        return last.copy(
            percent = 100,
            filePercent = 100,
            bytesPerSecond = 0L,
            done = true,
            adoptedPath = base?.second?.absolutePath?.takeIf { remote },
            adoptedSha256 = base?.first?.takeIf { remote },
            adoptedMmprojPath = mmproj?.second?.absolutePath?.takeIf { remote },
        )
    }

    private fun remoteStageFile(root: File, artifact: Artifact): File {
        require(artifact.fileName.isNotBlank() && artifact.fileName == File(artifact.fileName).name &&
            '/' !in artifact.fileName && '\\' !in artifact.fileName && artifact.fileName.endsWith(".gguf", true)) {
            localized("无效的 GGUF 文件名", "Invalid GGUF file name")
        }
        val key = MessageDigest.getInstance("SHA-256").digest(artifact.mirrors.joinToString("\n") { it.url }.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(File(root, "models/imports/.pending"), key), artifact.fileName)
    }

    private fun publishImport(root: File, sha: String, staged: File): File {
        val verified = registry.findVerified(sha, root)
        if (verified != null) return verified
        val directory = importedArtifactFolder(root, sha)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException(localized("无法创建模型导入目录", "Could not create model import folder"))
        val destination = File(directory, staged.name)
        Files.move(staged.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return destination
    }

    companion object {
        const val REMOTE_ID = "remote-link"
    }
}

internal fun percentDownloaded(downloaded: Long, total: Long): Int? =
    if (total <= 0L) null else (downloaded.toDouble() / total * 100).toInt().coerceIn(0, 100)
