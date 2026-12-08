package dev.cartridge.data.catalog

import dev.cartridge.cartridge.sha256
import dev.cartridge.data.DownloadStatus
import dev.cartridge.data.DownloadTransport
import dev.cartridge.data.modality.GgufHeaderInspector
import dev.cartridge.data.runMirroredDownload
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
)

internal class CapabilityInstaller(
    private val transport: DownloadTransport,
    private val scope: CoroutineScope,
    private val registry: LocalArtifactRegistry,
) {
    private val _progress = MutableStateFlow<CapabilityInstallProgress?>(null)
    val progress: StateFlow<CapabilityInstallProgress?> = _progress.asStateFlow()
    private var job: Job? = null

    fun install(
        capabilityId: String,
        plan: DependencyPlan,
        root: File,
        preference: MirrorPreference,
    ) {
        job?.cancel()
        val missing = plan.missingArtifacts
        if (missing.isEmpty()) {
            _progress.value = CapabilityInstallProgress(capabilityId, 0, 0, 100, "", 0L, done = true)
            return
        }
        job = scope.launch(Dispatchers.IO) {
            try {
                missing.forEachIndexed { index, artifact ->
                    var mirrorName = ""
                    val destination = artifactFile(root, artifact)
                    val status = runMirroredDownload(
                        transport = transport,
                        destination = destination,
                        mirrors = artifact.mirrors,
                        preference = preference,
                        expectedSha256 = artifact.sha256,
                        fallbackTotal = artifact.sizeBytes,
                        report = { update ->
                            val fraction = when (update) {
                                is DownloadStatus.Downloading -> {
                                    if (update.total <= 0L) 0f else update.downloaded.toFloat() / update.total.toFloat()
                                }
                                DownloadStatus.Verifying, DownloadStatus.Completed -> 1f
                                else -> 0f
                            }
                            val speed = (update as? DownloadStatus.Downloading)?.bytesPerSecond ?: 0L
                            val percent = (((index + fraction) / missing.size) * 100).toInt().coerceIn(0, 100)
                            _progress.value = CapabilityInstallProgress(
                                capabilityId = capabilityId,
                                index = index + 1,
                                total = missing.size,
                                percent = percent,
                                mirrorLabel = mirrorName,
                                bytesPerSecond = speed,
                            )
                        },
                        onMirror = { mirrorName = mirrorLabel(it.source) },
                    )
                    if (status !is DownloadStatus.Completed) {
                        val message = (status as? DownloadStatus.Error)?.message ?: "下载失败"
                        _progress.value = CapabilityInstallProgress(
                            capabilityId, index + 1, missing.size, 0, mirrorName, 0L, error = message,
                        )
                        return@launch
                    }
                    registry.register(artifact.sha256, destination)
                }
                _progress.value = CapabilityInstallProgress(
                    capabilityId, missing.size, missing.size, 100, "", 0L, done = true,
                )
            } catch (_: CancellationException) {
                _progress.value = null
            }
        }
    }

    fun installRemote(link: ParsedModelLink, root: File, preference: MirrorPreference) {
        job?.cancel()
        val destination = File(File(root, "models"), link.fileName)
        val mirror = DownloadMirror(link.source, link.url)
        job = scope.launch(Dispatchers.IO) {
            try {
                val status = runMirroredDownload(
                    transport = transport,
                    destination = destination,
                    mirrors = listOf(mirror),
                    preference = preference,
                    expectedSha256 = "",
                    fallbackTotal = 0L,
                    report = { update ->
                        val fraction = when (update) {
                            is DownloadStatus.Downloading -> {
                                if (update.total <= 0L) 0f else update.downloaded.toFloat() / update.total.toFloat()
                            }
                            DownloadStatus.Verifying, DownloadStatus.Completed -> 1f
                            else -> 0f
                        }
                        val speed = (update as? DownloadStatus.Downloading)?.bytesPerSecond ?: 0L
                        _progress.value = CapabilityInstallProgress(
                            capabilityId = REMOTE_ID,
                            index = 1,
                            total = 1,
                            percent = (fraction * 100).toInt().coerceIn(0, 100),
                            mirrorLabel = mirrorLabel(link.source),
                            bytesPerSecond = speed,
                        )
                    },
                    verifySha = false,
                )
                if (status !is DownloadStatus.Completed) {
                    val message = (status as? DownloadStatus.Error)?.message ?: "下载失败"
                    _progress.value = CapabilityInstallProgress(
                        REMOTE_ID, 1, 1, 0, mirrorLabel(link.source), 0L, error = message,
                    )
                    return@launch
                }
                val header = GgufHeaderInspector.inspect(destination)
                if (!header.valid) {
                    destination.delete()
                    _progress.value = CapabilityInstallProgress(
                        REMOTE_ID, 1, 1, 0, mirrorLabel(link.source), 0L, error = "不是有效的 GGUF",
                    )
                    return@launch
                }
                val sha = sha256(destination)
                registry.register(sha, destination)
                _progress.value = CapabilityInstallProgress(
                    capabilityId = REMOTE_ID,
                    index = 1,
                    total = 1,
                    percent = 100,
                    mirrorLabel = mirrorLabel(link.source),
                    bytesPerSecond = 0L,
                    done = true,
                    adoptedPath = destination.absolutePath,
                    adoptedSha256 = sha,
                )
            } catch (_: CancellationException) {
                _progress.value = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _progress.value = null
    }

    companion object {
        const val REMOTE_ID = "remote-link"
    }
}
