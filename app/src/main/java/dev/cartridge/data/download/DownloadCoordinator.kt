package dev.cartridge.data.download

import dev.cartridge.localized
import android.content.Context
import dev.cartridge.data.catalog.Artifact
import dev.cartridge.data.catalog.DependencyPlan
import dev.cartridge.data.catalog.LocalArtifactRegistry
import dev.cartridge.data.catalog.MirrorPreference
import java.io.File
import java.net.URI
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class DownloadNotificationState(
    val requestId: Long,
    val index: Int,
    val total: Int,
    val filePercent: Int?,
    val mirrorLabel: String,
    val bytesPerSecond: Long,
)

internal class DownloadCoordinator(
    private val scope: CoroutineScope,
    private val transport: DownloadTransport,
    val registry: LocalArtifactRegistry,
    private val startService: () -> Unit,
) {
    private val installer = CapabilityInstaller(transport, registry)
    private val lock = Any()
    private val queue = ArrayDeque<Request>()
    private var nextId = System.nanoTime()
    private var active: Request? = null
    private var worker: Job? = null
    private var foreground = false
    private val _notification = MutableStateFlow<DownloadNotificationState?>(null)
    val notification = _notification.asStateFlow()
    private val _progress = MutableStateFlow<CapabilityInstallProgress?>(null)
    val progress = _progress.asStateFlow()
    private val _pendingAdoption = MutableStateFlow<CapabilityInstallProgress?>(null)
    val pendingAdoption = _pendingAdoption.asStateFlow()
    private val _states = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    val states = _states.asStateFlow()

    fun install(capabilityId: String, plan: DependencyPlan, root: File, preference: MirrorPreference) {
        enqueueInstall(capabilityId, capabilityId, plan.requiredArtifacts, root, preference)
    }

    fun installRemote(
        base: Artifact,
        mmproj: Artifact?,
        root: File,
        preference: MirrorPreference,
        projectorBaseSha256: String? = null,
    ) {
        val key = listOfNotNull(base.id, mmproj?.id, projectorBaseSha256).joinToString("/")
        enqueueInstall(key, CapabilityInstaller.REMOTE_ID, listOfNotNull(base, mmproj), root, preference, projectorBaseSha256)
    }

    private fun enqueueInstall(
        key: String,
        capabilityId: String,
        artifacts: List<Artifact>,
        root: File,
        preference: MirrorPreference,
        projectorBaseSha256: String? = null,
    ) = enqueue(key, capabilityId, artifacts.size) { request ->
        val done = installer.install(capabilityId, artifacts, root, preference) { update ->
            synchronized(lock) {
                publish(request, update)
            }
        }
        synchronized(lock) { publish(request, done.copy(projectorBaseSha256 = projectorBaseSha256)) }
    }

    fun claimAdoption(progress: CapabilityInstallProgress): Boolean = synchronized(lock) {
        if (_pendingAdoption.value?.requestId != progress.requestId) return@synchronized false
        _pendingAdoption.value = null
        true
    }

    fun download(id: String, destination: File, url: String, sha256: String, bytes: Long) =
        enqueue(id, null, 1) { request ->
            val mirror = when (runCatching { URI(url).host?.lowercase() }.getOrNull()) {
                "modelscope.cn", "www.modelscope.cn" -> localized("魔搭", "ModelScope")
                "huggingface.co", "hf.co" -> "Hugging Face"
                else -> ""
            }
            try {
                runDownload(transport, destination, url, sha256, bytes, report = { update ->
                    synchronized(lock) {
                        if (request.cancelled) return@synchronized
                        val sample = update as? DownloadStatus.Downloading
                        val percent = when (update) {
                            is DownloadStatus.Downloading -> percentDownloaded(update.downloaded, update.total)
                            DownloadStatus.Verifying, DownloadStatus.Completed -> 100
                            else -> null
                        }
                        if (update is DownloadStatus.Completed) registry.registerVerified(sha256, destination)
                        _notification.value = DownloadNotificationState(
                            request.id, 1, 1, percent, mirror, sample?.bytesPerSecond ?: 0L,
                        )
                        _states.value += (id to update)
                    }
                })
            } finally {
                Files.deleteIfExists(downloadTempFile(destination).toPath())
            }
        }

    fun cancel() = cancelMatching { it.capabilityId != null }

    fun cancel(id: String) = cancelMatching { it.capabilityId == null && it.key == id }

    fun cancelFromNotification(requestId: Long) = cancelMatching { it.id == requestId }

    private fun cancelMatching(matches: (Request) -> Boolean) = synchronized(lock) {
        queue.removeAll { request ->
            if (!matches(request)) return@removeAll false
            clear(request)
            true
        }
        active?.takeIf(matches)?.let { request ->
            request.cancelled = true
            clear(request)
            val job = worker
            if (job == null) finish(request) else job.cancel()
        }
    }

    fun serviceStarted() = synchronized(lock) {
        if (active != null) {
            foreground = true
            startWorker()
        }
    }

    fun serviceStopped(reason: String) = synchronized(lock) {
        foreground = false
        queue.forEach { fail(it, reason) }
        queue.clear()
        active?.let { request ->
            request.cancelled = true
            fail(request, reason)
            val job = worker
            if (job == null) finish(request) else job.cancel()
        }
    }

    private fun enqueue(
        key: String,
        capabilityId: String?,
        total: Int,
        run: suspend (Request) -> Unit,
    ) {
        val needsService = synchronized(lock) {
            val same: (Request) -> Boolean = { it.key == key && it.capabilityId == capabilityId && !it.cancelled }
            if (active?.let(same) == true || queue.any(same)) return
            val wasIdle = active == null
            queue.addLast(Request(++nextId, key, capabilityId, total, run))
            if (wasIdle) next()
            wasIdle
        }
        if (needsService) {
            try {
                startService()
            } catch (exception: RuntimeException) {
                serviceStopped(exception.localizedMessage ?: localized("无法启动后台下载", "Could not start background download"))
            }
        }
    }

    private fun next() {
        val request = queue.removeFirstOrNull()
        active = request
        if (request == null) {
            foreground = false
            _notification.value = null
            return
        }
        _notification.value = DownloadNotificationState(request.id, 1, request.total.coerceAtLeast(1), null, "", 0L)
        val capabilityId = request.capabilityId
        if (capabilityId != null) {
            publish(request, CapabilityInstallProgress(capabilityId, 0, request.total, 0, "", 0L))
        }
        startWorker()
    }

    private fun startWorker() {
        val request = active ?: return
        if (!foreground || worker != null) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                request.run(request)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                synchronized(lock) {
                    if (!request.cancelled) fail(request, exception.localizedMessage ?: localized("下载失败", "Download failed"))
                }
            }
        }
        worker = job
        job.invokeOnCompletion {
            synchronized(lock) { finish(request) }
        }
        job.start()
    }

    private fun finish(request: Request) {
        if (active !== request) return
        worker = null
        next()
    }

    private fun publish(request: Request, progress: CapabilityInstallProgress) {
        if (request.cancelled) return
        val update = progress.copy(requestId = request.id)
        _progress.value = update
        if (update.done && (update.adoptedPath != null || update.adoptedMmprojPath != null)) {
            _pendingAdoption.value = update
        }
        _notification.value = DownloadNotificationState(
            request.id,
            progress.index.coerceAtLeast(1),
            progress.total.coerceAtLeast(1),
            progress.filePercent,
            progress.mirrorLabel,
            progress.bytesPerSecond,
        )
    }

    private fun clear(request: Request) {
        if (request.capabilityId == null) {
            _states.value += (request.key to DownloadStatus.Idle)
        } else if (_progress.value?.requestId == request.id) {
            _progress.value = null
        }
    }

    private fun fail(request: Request, message: String) {
        val capabilityId = request.capabilityId
        if (capabilityId == null) {
            _states.value += (request.key to DownloadStatus.Error(message))
        } else {
            _progress.value = CapabilityInstallProgress(
                capabilityId, 0, request.total, 0, "", 0L, error = message, requestId = request.id,
            )
        }
    }

    private class Request(
        val id: Long,
        val key: String,
        val capabilityId: String?,
        val total: Int,
        val run: suspend (Request) -> Unit,
        var cancelled: Boolean = false,
    )

    companion object {
        @Volatile private var instance: DownloadCoordinator? = null

        fun get(context: Context): DownloadCoordinator = instance ?: synchronized(this) {
            val app = context.applicationContext
            instance ?: DownloadCoordinator(
                CoroutineScope(SupervisorJob() + Dispatchers.IO),
                HttpDownloadTransport(),
                LocalArtifactRegistry(),
            ) { ModelDownloadService.start(app) }.also { instance = it }
        }
    }
}
