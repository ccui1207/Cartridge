package dev.cartridge.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dev.cartridge.R
import dev.cartridge.cartridge.BundledCartridges
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.decodeCartridgeNames
import dev.cartridge.cartridge.displayName
import dev.cartridge.cartridge.encodeCartridgeNames
import dev.cartridge.cartridge.normalizeCustomName
import dev.cartridge.context.PromptTemplate
import dev.cartridge.data.ChatImageStore
import dev.cartridge.data.ConversationStore
import dev.cartridge.data.ModelFiles
import dev.cartridge.data.ModelImport
import dev.cartridge.data.RestoredSession
import dev.cartridge.data.SessionEntity
import dev.cartridge.data.SessionPreferences
import dev.cartridge.data.cartridgeDatabase
import dev.cartridge.data.catalog.ArtifactAvailability
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.catalog.RemoteRepoResolver
import dev.cartridge.data.catalog.SwitchMode
import dev.cartridge.data.catalog.artifactFile
import dev.cartridge.data.catalog.determineSwitchMode
import dev.cartridge.data.catalog.resolve
import dev.cartridge.data.download.DownloadCoordinator
import dev.cartridge.data.importFileName
import dev.cartridge.data.prepareModelImport
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.engine.NativeEngine
import dev.cartridge.engine.bootInferenceBackend
import dev.cartridge.engine.defaultThreadCount
import dev.cartridge.engine.snapThreadCount
import dev.cartridge.engine.vulkanOptionEnabled
import dev.cartridge.runtime.LoadedModel
import dev.cartridge.runtime.ModelRuntime
import dev.cartridge.runtime.NativeModelEngine
import dev.cartridge.runtime.RuntimeModel
import dev.cartridge.runtime.detectProfile
import dev.cartridge.search.SearchConfig
import dev.cartridge.search.SearchProvider
import dev.cartridge.search.decodeSources
import dev.cartridge.ui.catalog.readDeviceMemory
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private fun message(@androidx.annotation.StringRes id: Int, vararg args: Any): String =
        getApplication<Application>().getString(id, *args)

    private val models = ModelFiles(application.filesDir, application.contentResolver)
    private val images = ChatImageStore(application.filesDir, application.contentResolver)
    private val sessions = SessionPreferences(application)
    private val gate = Mutex()
    private val conversations = ConversationStore(cartridgeDatabase(application).conversations(), application.filesDir)
    private var names: Map<String, String> = decodeCartridgeNames(sessions.readNames())
    private var pendingImport: ModelImport? = null
    private var importPreview: Job? = null
    private val downloads = DownloadCoordinator.get(application)
    private val artifactRegistry = downloads.registry
    private val repoResolver = RemoteRepoResolver()
    private var repoResolution: Job? = null
    private var catalogVerification: Job? = null
    private val bootBackend = bootInferenceBackend(sessions.readBackend(), sessions.vulkanInitPending()).also { boot ->
        if (boot.notice != null) {
            sessions.saveBackend(InferenceBackend.CPU)
            sessions.clearVulkanPending()
        }
    }
    private val vulkanProbeSkipped = bootBackend.notice != null
    private var vulkanProbed = false
    private val uiState = MutableStateFlow(
        ChatUiState(
            busy = true,
            status = message(R.string.status_load_base),
            restoringBase = true,
            names = names,
            searchProvider = sessions.readSearchProvider(),
            tavilyKey = sessions.readTavilyKey(),
            searxngUrl = sessions.readSearxngUrl(),
            nThreads = sessions.readThreads()?.let(::snapThreadCount)
                ?: defaultThreadCount(Runtime.getRuntime().availableProcessors()),
            backend = bootBackend.backend,
            hint = bootBackend.notice.orEmpty(),
            capabilityId = sessions.readCapability(),
            mirrorPreference = sessions.readMirror(),
            telemetry = Telemetry(backendLabel = bootBackend.backend.shortLabel),
        ),
    )
    private val engine = NativeModelEngine(sessions, readDeviceMemory(application).totalMemBytes)
    private val pressureMonitor = dev.cartridge.runtime.SystemPressureMonitor(application)
    private val runtime = ModelRuntime(engine)
    private val activeBase: File? get() = runtime.active?.base
    private val tuning = ModelTuningController(application, uiState, viewModelScope, gate, runtime)
    private val library = ModelLibraryController(application, models, sessions, gate, uiState)
    @Volatile
    private var awaitingExternal = false

    val ui: StateFlow<ChatUiState> = uiState.asStateFlow()

    private val turns = ChatGeneration(
        application, uiState, viewModelScope, gate, conversations, images, ::publishConversations,
    )
    val voice = turns.voice

    private val background = object : DefaultLifecycleObserver {
        private var resumeAdapter = false

        override fun onStart(owner: LifecycleOwner) {
            if (!resumeAdapter) return
            resumeAdapter = false
            viewModelScope.launch {
                gate.withLock {
                    val card = uiState.value.mountedCard ?: return@withLock
                    uiState.update { it.copy(busy = true) }
                    try {
                        val elapsed = withContext(Dispatchers.IO) { runtime.switchCartridge(card) }
                        uiState.update { it.copy(busy = false, telemetry = it.telemetry.copy(switchMs = elapsed)) }
                    } catch (ex: Exception) {
                        if (ex is CancellationException) throw ex
                        if (runtime.active == null) {
                            reportSwitchFailure(ex, R.string.status_restore_failed)
                        } else {
                            showSwitch(null, -1)
                            uiState.update { it.copy(error = message(R.string.status_lost)) }
                        }
                    }
                }
            }
        }

        override fun onStop(owner: LifecycleOwner) {
            voice.stop()
            if (awaitingExternal) return
            turns.cancel()
            resumeAdapter = true
            viewModelScope.launch {
                gate.withLock {
                    try {
                        withContext(Dispatchers.IO) { runtime.suspendAdapters() }
                    } catch (ex: Exception) {
                        reportSwitchFailure(ex, R.string.status_switch_error)
                    }
                }
            }
        }
    }

    init {
        pressureMonitor.start()
        ProcessLifecycleOwner.get().lifecycle.addObserver(background)
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock { restoreSession() }
            try {
                library.adoptExistingModels()
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                // A failed migration must not block the restore path; it retries on next launch.
            }
        }
        viewModelScope.launch {
            downloads.states.collect { files ->
                uiState.update { it.copy(downloads = files) }
            }
        }
        viewModelScope.launch {
            downloads.progress.collect { progress ->
                uiState.update { state ->
                    state.copy(
                        capabilityInstall = progress,
                        error = progress?.error ?: state.error,
                    )
                }
                if (progress?.done == true && progress.error == null) {
                    updateCapabilityPlans()
                    val trialBase = progress.capabilityId == dev.cartridge.ui.trial.TrialTasks.BASE_CAPABILITY
                    val loaded = uiState.value.modelSha256.equals(
                        dev.cartridge.ui.trial.TrialTasks.baseSha256(),
                        ignoreCase = true,
                    )
                    if (trialBase && !loaded) activateCapability(progress.capabilityId)
                }
            }
        }
        viewModelScope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch(Dispatchers.IO) {
                    var tick = 0
                    while (isActive) {
                        if (tick % 5 == 0) {
                            pressureMonitor.pushThermalSample()
                        }
                        ++tick
                        val snap = runCatching { NativeEngine.runtimeTelemetry() }.getOrNull()
                        if (snap != null) {
                            uiState.update {
                                it.copy(
                                    telemetry = it.telemetry.copy(
                                        memoryMb = snap.rssMb,
                                        anonMb = snap.anonMb,
                                        modelBytes = snap.modelBytes,
                                        cacheBudgetMb = snap.cacheBudgetMb,
                                        cacheUsedMb = snap.cacheUsedMb,
                                        cacheHitRate = snap.cacheHitRate,
                                        flashMbPerTok = snap.flashMbPerTok,
                                        expertCacheActive = snap.expertCacheActive,
                                        loadMode = snap.loadMode,
                                        tokensPerSecond = snap.tokensPerSecond,
                                    ),
                                )
                            }
                        } else {
                            val memory = runCatching { NativeEngine.nativeMemoryMb() }.getOrDefault(-1f)
                            val speed = runCatching { NativeEngine.tokensPerSecond() }.getOrDefault(0f)
                            uiState.update {
                                it.copy(telemetry = it.telemetry.copy(memoryMb = memory, tokensPerSecond = speed))
                            }
                        }
                        delay(400)
                    }
                }
                downloads.pendingAdoption.collect { progress ->
                    if (progress?.done == true) {
                        withContext(Dispatchers.IO) {
                            gate.withLock {
                                if (downloads.claimAdoption(progress)) {
                                    adoptDownloaded(
                                        progress.adoptedPath?.let(::File),
                                        progress.adoptedSha256,
                                        progress.adoptedMmprojPath?.let(::File),
                                        progress.projectorBaseSha256,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun onPickerOpened() {
        awaitingExternal = true
    }

    fun onPickerFinished() {
        awaitingExternal = false
    }

    fun updateDraft(value: String) {
        uiState.update { it.copy(draft = value) }
    }

    fun loadModel(uris: List<Uri>) {
        if (uiState.value.busy || uris.isEmpty()) return
        cancelImport()
        importPreview = viewModelScope.launch {
            try {
                val prepared = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.prepareModelImport(uris, message(R.string.status_shards))
                }
                pendingImport = prepared
                uiState.update { it.copy(pendingImport = prepared.report, error = "") }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                uiState.update { it.copy(error = ex.message ?: message(R.string.status_read_failed)) }
            }
        }
    }

    fun cancelImport() {
        importPreview?.cancel()
        pendingImport = null
        uiState.update { it.copy(pendingImport = null) }
    }

    fun confirmImport() {
        val prepared = pendingImport ?: return
        if (!prepared.report.canImport || uiState.value.busy) return
        cancelImport()
        uiState.update { it.copy(busy = true, error = "", status = message(R.string.status_copy)) }
        turns.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                var candidate: File? = null
                var keepCandidate = false
                try {
                    val directory = models.newImportDirectory()
                    var copiedTotal = 0L
                    for ((uri, name) in prepared.files) {
                        val file = File(directory, importFileName(name))
                        if (candidate == null) candidate = file
                        models.copy(uri, file) { copied ->
                            ensureActive()
                            uiState.update {
                                it.copy(status = message(R.string.status_copy_mb, (copiedTotal + copied) / (1024 * 1024)))
                            }
                        }
                        copiedTotal += file.length()
                    }
                    val dest = candidate ?: throw IllegalStateException(message(R.string.status_read_failed))
                    uiState.update { it.copy(status = message(R.string.status_hash)) }
                    val hash = models.checksum(dest)
                    ensureActive()
                    if (prepared.files.size == 1 && activeBase?.isFile == true &&
                        uiState.value.modelReady && uiState.value.modelSha256.equals(hash, ignoreCase = true)
                    ) {
                        // Re-selecting the mapped model must not discard its KV cache, adapter or draft.
                        uiState.update { it.copy(busy = false, status = "") }
                        return@withLock
                    }
                    uiState.update { it.copy(status = message(R.string.status_mapping)) }
                    keepCandidate = openLocalBase(dest, hash)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_load_error)) }
                } finally {
                    if (!keepCandidate) {
                        models.discardBase(candidate)
                    }
                }
            }
        }
    }

    private suspend fun restoreSession() {
        try {
            restoreSavedSession()
        } finally {
            // The first-run gate is only for a library that cannot provide any base.
            uiState.update { it.copy(restoringBase = false) }
        }
    }

    private suspend fun restoreSavedSession() {
        if (uiState.value.backend == InferenceBackend.VULKAN) {
            probeVulkanLocked()
        }
        val saved = sessions.read()
        try {
            val restored = models.restore(saved)
            if (restored == null) {
                sessions.clear()
                if (restoreFromLibrary()) return
                val error = if (saved.basePath.isNullOrBlank()) "" else message(R.string.status_gone)
                publishConversations()
                uiState.update { it.copy(busy = false, status = "", error = error) }
                refreshCapabilities()
                return
            }
            activateBase(restored, sessions.readMmproj(), saved.lastCartridgeId)
            publishConversations()
            refreshCapabilities()
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            runCatching { runtime.release() }
            sessions.clear()
            if (restoreFromLibrary()) return
            uiState.update { it.copy(busy = false, status = "", error = message(R.string.status_restore_failed)) }
            refreshCapabilities()
        }
    }

    /**
     * Reopens the most recently used model from the library when the saved base is gone,
     * so a returning user lands in the chat instead of the first-run gate.
     */
    private suspend fun restoreFromLibrary(): Boolean {
        for (entry in library.available()) {
            uiState.update { it.copy(busy = true, status = message(R.string.status_load_base), error = "") }
            if (!openLocalBase(File(entry.path), entry.sha256)) continue
            publishConversations()
            refreshCapabilities()
            return true
        }
        return false
    }

    private suspend fun activateBase(
        restored: RestoredSession,
        projectorPath: String?,
        lastId: String?,
        keepBusy: Boolean = false,
        requiredProjector: File? = null,
        archive: File? = null,
    ) {
        val state = uiState.value
        val target = RuntimeModel(
            base = restored.base,
            sha256 = restored.sha256,
            backend = state.backend,
            threads = state.nThreads,
            contextTokens = tuning.contextTokensFor(restored.sha256, restored.base.absolutePath),
            projector = requiredProjector ?: models.projectionAt(projectorPath),
            cartridge = restored.cartridges.firstOrNull { archive == null && it.manifest.id == lastId },
        )
        runtime.switchTo(target, strict = requiredProjector != null) { loaded ->
            if (archive == null) {
                showReady(restored, loaded, lastId, keepBusy)
            } else {
                val elapsed = installArchive(archive)
                val updated = restored.copy(cartridges = models.installedCartridges(restored.sha256))
                showReady(updated, loaded.copy(model = checkNotNull(runtime.active), switchMs = elapsed), null, keepBusy)
            }
        }
    }

    private fun RuntimeModel.persist(capabilityId: String?): Boolean = sessions.saveModel(
        base, sha256, backend, cartridge?.manifest?.id, projector?.absolutePath, capabilityId,
    )

    private suspend fun showReady(
        restored: RestoredSession,
        loaded: LoadedModel,
        lastId: String?,
        keepBusy: Boolean,
    ) {
        val model = loaded.model
        val mmproj = model.projector
        val mounted = model.cartridge
        val previous = uiState.value
        val sameModel = previous.modelReady && previous.modelSha256.equals(restored.sha256, ignoreCase = true)
        val savedCapability = sessions.readCapability()
        val capability = savedCapability?.let(CapabilityCatalog::capability)?.takeIf {
            CapabilityCatalog.artifact(it.baseArtifactId)?.sha256.equals(restored.sha256, ignoreCase = true)
        }
        val profile = model.detectProfile(tuning.modelHeader(model.sha256, model.base))
        val cardError = if (lastId != null && mounted == null) message(R.string.status_lost) else ""
        val sameContext = sameModel && previous.mountedId == mounted?.manifest?.id
        val recent = if (sameContext) null else conversations.latestForModel(restored.sha256, mounted?.manifest?.id)
        val messages = if (sameContext) previous.messages else recent?.let { readMessages(it.id) }.orEmpty()
        if (!model.persist(capability?.id)) error(message(R.string.status_save_failed))
        artifactRegistry.register(restored.sha256, restored.base)
        uiState.update {
            it.copy(
                modelReady = true,
                modelLabel = restored.base.name,
                modelSha256 = restored.sha256,
                modelProfile = profile,
                capabilityId = capability?.id,
                capabilityPrompt = capability?.defaultSystemPrompt.orEmpty(),
                modelBytes = restored.base.length(),
                cartridges = restored.cartridges,
                mountedId = mounted?.manifest?.id,
                sessionId = if (sameContext) previous.sessionId else recent?.id,
                messages = messages,
                draft = if (sameContext) previous.draft else "",
                generating = false,
                pendingImage = null,
                busy = keepBusy,
                status = "",
                backend = model.backend,
                hint = if (loaded.fellBack) message(R.string.status_cpu_fallback) else it.hint,
                error = listOf(cardError, if (loaded.projectorFailed) message(R.string.status_text_only) else "")
                    .filter { it.isNotEmpty() }.joinToString("\n"),
                names = names,
                mmprojReady = mmproj != null,
                mmprojLabel = mmproj?.name.orEmpty(),
                telemetry = it.telemetry.copy(
                    cartridgeName = labelOf(mounted),
                    backendLabel = model.backend.shortLabel,
                    switchMs = loaded.switchMs ?: -1,
                    ttftMs = -1,
                    tokensPerSecond = 0f,
                ),
            )
        }
        library.rememberLoadedModel(restored, mounted?.manifest?.id)
        if (mounted == null) library.rememberCartridge(null)
        tuning.publishTuning(restored.sha256)
    }

    fun setPromptTemplate(template: PromptTemplate) = tuning.setPromptTemplate(template)
    fun setContextTokens(tokens: Int?) = tuning.setContextTokens(tokens)
    fun setTemperature(value: Float) = tuning.setTemperature(value)
    fun setTopP(value: Float) = tuning.setTopP(value)
    fun setTopK(value: Int) = tuning.setTopK(value)
    fun setMaxTokens(value: Int) = tuning.setMaxTokens(value)
    fun resetTuning() = tuning.resetTuning()

    fun importCartridge(uri: Uri) = importArchive { archive ->
        models.copyCartridgeImport(uri, archive)
    }

    private fun importArchive(copyArchive: (File) -> Unit) {
        val state = uiState.value
        if (state.busy || state.generating) return
        val hash = state.modelSha256
        if (!state.modelReady || hash.isEmpty()) {
            uiState.update { it.copy(error = message(R.string.status_base_first)) }
            return
        }
        uiState.update { it.copy(busy = true, error = "", status = message(R.string.status_importing)) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                models.withCartridgeImport { archive ->
                    try {
                        copyArchive(archive)
                        installAndMountCartridge(archive)
                    } catch (ex: Exception) {
                        reportSwitchFailure(ex, R.string.status_import_failed)
                    }
                }
            }
        }
    }

    fun refreshCapabilities() {
        val root = getApplication<Application>().filesDir
        updateCapabilityPlans()
        catalogVerification?.cancel()
        catalogVerification = viewModelScope.launch(Dispatchers.IO) {
            CapabilityCatalog.artifacts.filter { it.availability == ArtifactAvailability.READY }.forEach {
                ensureActive()
                artifactRegistry.findVerified(it.sha256, root)
            }
            ensureActive()
            updateCapabilityPlans()
        }
    }

    private fun updateCapabilityPlans() {
        val plans = CapabilityCatalog.capabilities.associate { capability ->
            capability.id to resolve(capability, CapabilityCatalog.artifacts, artifactRegistry, requireVerified = true)
        }
        val active = sessions.readCapability()?.let(CapabilityCatalog::capability)
        uiState.update {
            it.copy(
                capabilityPlans = plans,
                mirrorPreference = sessions.readMirror(),
                capabilityPrompt = active?.defaultSystemPrompt.orEmpty(),
            )
        }
    }

    /** Publish the new controls and projector together, while still holding the engine gate. */
    private fun publishProjector(keepBusy: Boolean = false) {
        val model = checkNotNull(runtime.active)
        val profile = model.detectProfile(tuning.modelHeader(model.sha256, model.base))
        val file = model.projector
        library.rememberProjection(file?.absolutePath)
        val pending = uiState.value.pendingImage
        uiState.update {
            it.copy(
                busy = keepBusy,
                status = if (keepBusy) it.status else "",
                mmprojReady = file != null,
                mmprojLabel = file?.name.orEmpty(),
                modelProfile = profile,
                pendingImage = null,
            )
        }
        pending?.let(images::removePending)
    }

    fun resolveModelLink(raw: String) {
        repoResolution?.cancel()
        uiState.update { it.copy(remoteImport = RemoteImportState(loading = true)) }
        repoResolution = viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = repoResolver.resolve(raw)
                val root = getApplication<Application>().filesDir
                val hashes = result.models.filterNot { it.isSplitShard }.flatMap { listOfNotNull(it.model, it.mmproj) }
                    .map { it.sha256 }.filter(String::isNotBlank).distinct()
                val reused = hashes.filterTo(mutableSetOf()) {
                    ensureActive()
                    artifactRegistry.findVerified(it, root) != null
                }
                ensureActive()
                uiState.update { it.copy(remoteImport = RemoteImportState(result = result, reusedHashes = reused)) }
            } catch (ex: Exception) {
                if (ex is CancellationException) throw ex
                ensureActive()
                uiState.update { it.copy(remoteImport = RemoteImportState(error = ex.message ?: message(R.string.status_link_failed))) }
            }
        }
    }

    fun downloadResolvedModel(id: String, includeMmproj: Boolean) {
        val state = uiState.value
        val model = state.remoteImport.result?.models?.firstOrNull { it.model.id == id } ?: return
        if (state.busy || model.isSplitShard) return
        val projectorOnly = model.model.type == ArtifactType.MMPROJ
        if (projectorOnly && !state.modelReady) return
        downloads.installRemote(
            model.model,
            model.mmproj.takeIf { includeMmproj },
            getApplication<Application>().filesDir,
            state.mirrorPreference,
            projectorBaseSha256 = state.modelSha256.takeIf { projectorOnly },
        )
    }

    private suspend fun adoptDownloaded(file: File?, sha: String?, mmproj: File?, projectorBaseSha256: String?) {
        try {
            if (file != null && sha != null &&
                (activeBase != file || !uiState.value.modelSha256.equals(sha, ignoreCase = true))
            ) {
                uiState.update { it.copy(busy = true, status = message(R.string.status_mapping), error = "") }
                if (!openLocalBase(file, sha, keepBusy = mmproj != null, requiredProjector = mmproj)) {
                    uiState.update { it.copy(remoteImport = it.remoteImport.copy(error = it.error)) }
                    return
                }
            }
            if (projectorBaseSha256 != null && !uiState.value.modelSha256.equals(projectorBaseSha256, ignoreCase = true)) {
                throw IllegalStateException(message(R.string.status_changed))
            }
            if (mmproj != null && sessions.readMmproj() != mmproj.absolutePath) {
                val previous = sessions.readMmproj()
                uiState.update { it.copy(busy = true, status = message(R.string.status_attaching)) }
                runtime.switchProjector(mmproj)
                publishProjector()
                models.removeProjection(uiState.value.modelSha256, previous)
            }
            uiState.update { state ->
                val modelHashes = state.remoteImport.result?.models.orEmpty()
                    .flatMap { listOfNotNull(it.model.sha256, it.mmproj?.sha256) }
                val reused = modelHashes.filter { artifactRegistry.findCachedVerified(it) != null }
                state.copy(busy = false, status = "", remoteImport = state.remoteImport.copy(reusedHashes = reused.toSet(), error = null))
            }
            refreshCapabilities()
        } catch (ex: Exception) {
            reportSwitchFailure(ex, R.string.status_download_failed)
            uiState.update { it.copy(remoteImport = it.remoteImport.copy(error = it.error)) }
        }
    }

    internal fun setMirrorPreference(preference: MirrorPreference) {
        sessions.saveMirror(preference)
        uiState.update { it.copy(mirrorPreference = preference) }
    }

    fun installCapability(id: String) {
        val capability = CapabilityCatalog.capability(id) ?: return
        if (capability.availability != ArtifactAvailability.READY || uiState.value.busy) return
        refreshCapabilities()
        val plan = uiState.value.capabilityPlans[id] ?: return
        downloads.install(id, plan, getApplication<Application>().filesDir, uiState.value.mirrorPreference)
    }

    fun cancelCapabilityInstall() {
        downloads.cancel()
    }

    fun activateCapability(id: String) {
        val capability = CapabilityCatalog.capability(id) ?: return
        val state = uiState.value
        if (capability.availability != ArtifactAvailability.READY || state.busy || state.generating) return
        refreshCapabilities()
        val plan = uiState.value.capabilityPlans[id] ?: return
        // The cached plan only holds artifacts verified earlier in this process. Verification
        // runs below on IO, so a cold cache must not reject the switch before it is attempted.
        val mode = determineSwitchMode(capability, CapabilityCatalog.artifacts, state.modelSha256)
        if (mode == SwitchMode.BASE_RELOAD) voice.stop()
        uiState.update {
            it.copy(
                busy = true,
                error = "",
                status = if (mode == SwitchMode.BASE_RELOAD) message(R.string.status_switch_model) else "",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    val root = getApplication<Application>().filesDir
                    val verified = plan.requiredArtifacts.associate { artifact ->
                        val file = artifactRegistry.findVerified(artifact.sha256, root)
                            ?: throw IllegalStateException(message(R.string.status_download_asset, artifact.displayName))
                        artifact.id to file
                    }
                    val archive = capability.cartridgeArtifactId?.let(verified::getValue)
                    val companion = capability.optionalMmprojArtifactId?.let(verified::get)
                    if (mode == SwitchMode.BASE_RELOAD) {
                        val base = CapabilityCatalog.artifact(capability.baseArtifactId) ?: error(message(R.string.status_missing_base))
                        val opened = openLocalBase(
                            verified.getValue(base.id), base.sha256, keepBusy = true,
                            requiredProjector = companion, archive = archive,
                        )
                        if (!opened) return@withLock
                    } else {
                        if (companion != null && !uiState.value.mmprojReady) {
                            runtime.switchProjector(companion)
                            publishProjector(keepBusy = true)
                        }
                        if (archive != null) {
                            installAndMountCartridge(archive)
                        } else if (uiState.value.mountedId != null) {
                            showSwitch(null, runtime.switchCartridge(null))
                        }
                    }
                    sessions.saveCapability(capability.id)
                    uiState.update {
                        it.copy(
                            busy = false,
                            status = "",
                            capabilityId = capability.id,
                            capabilityPrompt = capability.defaultSystemPrompt.orEmpty(),
                            telemetry = it.telemetry.copy(cartridgeName = if (it.mountedId == null) capability.title else it.telemetry.cartridgeName),
                        )
                    }
                } catch (ex: Exception) {
                    reportSwitchFailure(ex, R.string.status_switch_failed)
                }
            }
        }
    }

    private suspend fun openLocalBase(
        file: File,
        hash: String,
        keepBusy: Boolean = false,
        requiredProjector: File? = null,
        archive: File? = null,
    ): Boolean {
        val previous = uiState.value
        val oldModel = runtime.active
        if (oldModel != null && oldModel.sha256.equals(hash, true) && oldModel.base.canonicalFile == file.canonicalFile &&
            archive == null && requiredProjector == null
        ) {
            uiState.update { it.copy(busy = keepBusy, status = "") }
            return true
        }
        return try {
            val saved = library.find(hash)
            val restored = RestoredSession(file, hash, models.installedCartridges(hash), null)
            activateBase(restored, saved?.projectionPath, saved?.lastCartridgeId, keepBusy, requiredProjector, archive)
            true
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            if (oldModel != null) oldModel.persist(previous.capabilityId) else sessions.clear()
            reportSwitchFailure(ex, R.string.status_load_error)
            false
        }
    }

    private fun reportSwitchFailure(ex: Exception, @androidx.annotation.StringRes fallback: Int) {
        if (ex is CancellationException) throw ex
        uiState.update { state ->
            val failed = state.copy(busy = false, status = "", error = ex.message ?: message(fallback))
            if (runtime.active != null || !state.modelReady) return@update failed
            // Neither the requested mapping nor its rollback is usable. Never show a phantom adapter.
            failed.copy(
                modelReady = false, modelLabel = "", modelSha256 = "", modelBytes = 0L,
                cartridges = emptyList(), mountedId = null, sessionId = null, messages = emptyList(),
                mmprojReady = false, mmprojLabel = "", pendingImage = null, generating = false,
                capabilityId = null, capabilityPrompt = "", modelProfile = ChatUiState().modelProfile,
                telemetry = Telemetry(backendLabel = state.backend.shortLabel),
                hint = message(R.string.status_restore_failed),
            )
        }
    }

    /**
     * Maps a base model that was loaded before. The file stays in the library, so this only
     * reloads the native mapping and remounts the cartridge last used with that base. A base
     * that belongs to a catalog capability goes through [activateCapability] so its system
     * prompt and companion projector come back with it.
     */
    fun switchModel(sha256: String) {
        val state = uiState.value
        if (state.busy || state.generating) return
        val target = state.library.firstOrNull { it.sha256.equals(sha256, ignoreCase = true) } ?: return
        if (state.modelReady && state.modelSha256.equals(target.sha256, ignoreCase = true)) {
            uiState.update { it.copy(hint = message(R.string.status_already), error = "") }
            return
        }
        if (!target.available) {
            uiState.update { it.copy(error = message(R.string.status_file_missing), hint = "") }
            library.publishLibrary()
            return
        }
        val capabilityId = CapabilityCatalog.capabilities
            .firstOrNull {
                CapabilityCatalog.artifact(it.baseArtifactId)?.sha256.equals(target.sha256, ignoreCase = true)
            }
            ?.id
        if (capabilityId != null && catalogCapabilityComplete(capabilityId)) {
            activateCapability(capabilityId)
            return
        }
        voice.stop()
        turns.cancel()
        uiState.update { it.copy(busy = true, status = message(R.string.status_switch_model), error = "", hint = "") }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                openLocalBase(File(target.path), target.sha256)
            }
        }
    }

    /**
     * A capability is worth re-activating only when every file it needs is on disk. A base
     * mapped without its projector or cartridge still switches, just as a plain base.
     */
    private fun catalogCapabilityComplete(capabilityId: String): Boolean {
        val capability = CapabilityCatalog.capability(capabilityId) ?: return false
        val root = getApplication<Application>().filesDir
        val ids = listOfNotNull(
            capability.baseArtifactId,
            capability.cartridgeArtifactId,
            capability.optionalMmprojArtifactId,
        )
        return ids.all { id ->
            val artifact = CapabilityCatalog.artifact(id) ?: return@all false
            artifactFile(root, artifact).isFile
        }
    }

    /** Deletes a saved model and its file. The active model is kept so the app stays usable. */
    fun removeModel(sha256: String) {
        val state = uiState.value
        if (state.busy || state.generating) return
        if (state.modelReady && state.modelSha256.equals(sha256, ignoreCase = true)) {
            uiState.update { it.copy(hint = message(R.string.status_in_use)) }
            return
        }
        val entry = library.find(sha256) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                if (uiState.value.modelSha256.equals(entry.sha256, ignoreCase = true)) return@withLock
                models.deleteModelFile(entry.path)
                models.removeProjection(entry.sha256, entry.projectionPath)
                library.forget(entry.sha256)
                uiState.update {
                    it.copy(
                        hint = message(R.string.status_removed, entry.label),
                    )
                }
                refreshCapabilities()
            }
        }
    }

    fun mount(id: String) {
        val state = uiState.value
        if (id !in BundledCartridges.available(state.modelSha256, state.cartridges.map { it.manifest.id })) {
            return selectCartridge(id)
        }
        importArchive { archive ->
            val app = getApplication<Application>()
            // A user import for a different base may share this ID but is hidden in this picker.
            check(!File(app.filesDir, "cartridges/$id").exists()) {
                app.getString(R.string.bundled_conflict)
            }
            archive.parentFile?.mkdirs()
            app.assets.open("cartridges/$id.cartridge").use { source ->
                archive.outputStream().use { source.copyTo(it) }
            }
        }
    }

    fun eject() = selectCartridge(null)

    fun beginTrial() {
        val id = dev.cartridge.ui.trial.TrialTasks.BASE_CAPABILITY
        uiState.update { it.copy(error = "") }
        refreshCapabilities()
        val plan = uiState.value.capabilityPlans[id]
        if (plan != null && plan.missingArtifacts.isEmpty()) activateCapability(id) else installCapability(id)
    }

    fun deleteCartridge(id: String) {
        if (!id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) return
        val state = uiState.value
        if (!state.modelReady || state.busy || state.generating) return
        if (state.cartridges.none { it.manifest.id == id }) return
        uiState.update { it.copy(busy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    if (uiState.value.mountedId == id) {
                        val elapsed = runtime.switchCartridge(null)
                        showSwitch(null, elapsed)
                    }
                    models.removeCartridge(id)
                    val next = models.installedCartridges(uiState.value.modelSha256)
                    uiState.update { it.copy(busy = false, cartridges = next) }
                } catch (ex: Exception) {
                    reportSwitchFailure(ex, R.string.status_delete_failed)
                }
            }
        }
    }

    private fun selectCartridge(id: String?) {
        val state = uiState.value
        if (!state.modelReady || state.busy) return
        if (state.mountedId == id && (id != null || !state.generating)) {
            if (id == null) sessions.saveCartridge(null)
            return
        }
        val cartridge = state.cartridges.firstOrNull { it.manifest.id == id }
        if (id != null && cartridge == null) return
        uiState.update { it.copy(busy = true, error = "", hint = "", status = message(R.string.status_switch_card)) }
        turns.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                uiState.update { it.copy(generating = false) }
                try {
                    val elapsed = runtime.switchCartridge(cartridge)
                    showSwitch(cartridge, elapsed)
                } catch (ex: Exception) {
                    reportSwitchFailure(ex, R.string.status_switch_error)
                }
            }
        }
    }

    fun renameCartridge(id: String, raw: String) {
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                if (uiState.value.cartridges.none { it.manifest.id == id }) return@withLock
                val next = names.toMutableMap()
                val custom = normalizeCustomName(raw)
                if (custom == null) next.remove(id) else next[id] = custom
                names = next
                sessions.saveNames(encodeCartridgeNames(next))
                uiState.update { state ->
                    val mounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
                    state.copy(names = next, telemetry = state.telemetry.copy(cartridgeName = labelOf(mounted)))
                }
            }
        }
    }

    fun loadMmproj(uri: Uri) {
        val state = uiState.value
        if (!state.modelReady || state.busy) return
        uiState.update { it.copy(busy = true, error = "", status = message(R.string.status_copy_projector)) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                val previous = sessions.readMmproj()
                val pending = models.projectionImport(state.modelSha256)
                try {
                    models.copy(uri, pending.partial)
                    runtime.switchProjector(pending.partial, pending::replace)
                    val dest = pending.destination
                    publishProjector()
                    if (models.projectionAt(previous) != dest.canonicalFile) {
                        models.removeProjection(state.modelSha256, previous)
                    }
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    pending.discard()
                    reportSwitchFailure(ex, R.string.status_projector_failed)
                }
            }
        }
    }

    fun unloadMmproj() {
        val state = uiState.value
        if (!state.mmprojReady || state.busy) return
        uiState.update { it.copy(busy = true, error = "", status = message(R.string.status_detach)) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    runtime.switchProjector(null)
                    publishProjector()
                } catch (ex: Exception) {
                    reportSwitchFailure(ex, R.string.status_detach_failed)
                }
            }
        }
    }

    fun newConversation() {
        if (uiState.value.busy) return
        uiState.update { it.copy(busy = true) }
        turns.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                uiState.update {
                    it.copy(
                        busy = false,
                        messages = emptyList(),
                        sessionId = null,
                        draft = "",
                        hint = "",
                        pendingImage = null,
                        generating = false,
                        status = "",
                        telemetry = it.telemetry.copy(switchMs = -1, tokensPerSecond = 0f),
                    )
                }
            }
        }
    }

    fun openConversation(id: Long) {
        val state = uiState.value
        if (!state.modelReady || state.busy) return
        if (id == state.sessionId && !state.generating) return
        voice.stop()
        turns.cancel()
        uiState.update { it.copy(busy = true, error = "", hint = "", status = message(R.string.status_open_chat)) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                uiState.update { it.copy(generating = false) }
                try {
                    val session = conversations.session(id)
                    if (session == null) {
                        uiState.update { it.copy(busy = false, status = "", error = message(R.string.status_missing_chat)) }
                        return@withLock
                    }
                    applySession(session)
                } catch (ex: Exception) {
                    reportSwitchFailure(ex, R.string.status_open_failed)
                }
            }
        }
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                conversations.deleteSession(id)
                if (uiState.value.sessionId == id) {
                    uiState.update {
                        it.copy(messages = emptyList(), sessionId = null, hint = "", pendingImage = null)
                    }
                }
                publishConversations()
            }
        }
    }

    fun attachImage(uri: Uri) {
        val state = uiState.value
        if (!state.canAttachImage || state.busy || state.generating) return
        val model = runtime.active ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val path = images.prepare(uri)
                val updated = uiState.updateAndGet {
                    if (runtime.active !== model || !it.canAttachImage || it.busy || it.generating) it
                    else it.copy(pendingImage = path, error = "")
                }
                if (updated.pendingImage != path) images.removePending(path)
            } catch (ex: Exception) {
                if (ex is CancellationException) throw ex
                uiState.update { it.copy(error = ex.message ?: message(R.string.status_image_failed)) }
            }
        }
    }

    fun clearPendingImage() {
        val path = uiState.value.pendingImage ?: return
        uiState.update { it.copy(pendingImage = null) }
        viewModelScope.launch(Dispatchers.IO) { images.removePending(path) }
    }

    fun send() = turns.send()
    fun stop() = turns.cancel()

    fun toggleWebSearch(): Boolean {
        val config = uiState.value.searchConfig()
        if (!config.ready) {
            uiState.update { it.copy(hint = message(R.string.status_search_setup)) }
            return false
        }
        uiState.update { it.copy(webSearch = !it.webSearch, hint = "") }
        return true
    }

    fun probeVulkanDevice() {
        if (vulkanProbeSkipped || vulkanProbed) return
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock { probeVulkanLocked() }
        }
    }

    private fun probeVulkanLocked() {
        if (vulkanProbeSkipped || vulkanProbed) return
        vulkanProbed = true
        val device = engine.probeVulkan()
        val enabled = vulkanOptionEnabled(device != null, device?.available == true)
        if (!enabled) sessions.saveBackend(InferenceBackend.CPU)
        uiState.update { state ->
            val backend = if (enabled) state.backend else InferenceBackend.CPU
            state.copy(
                vulkanBuilt = device != null,
                vulkanAvailable = device?.available == true,
                vulkanDeviceName = device?.name.orEmpty(),
                backend = backend,
                telemetry = state.telemetry.copy(backendLabel = backend.shortLabel),
            )
        }
    }

    fun setBackend(choice: InferenceBackend) {
        val state = uiState.value
        if (choice == state.backend || state.busy || state.generating) return
        if (choice == InferenceBackend.VULKAN && !vulkanOptionEnabled(state.vulkanBuilt, state.vulkanAvailable)) return
        if (!state.modelReady) {
            sessions.saveBackend(choice)
            uiState.update { it.copy(backend = choice, telemetry = it.telemetry.copy(backendLabel = choice.shortLabel)) }
            return
        }
        uiState.update { it.copy(busy = true, status = message(R.string.status_switch_backend), error = "") }
        voice.stop()
        turns.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    val model = checkNotNull(runtime.active)
                    val result = runtime.switchTo(model.copy(backend = choice), strict = true)
                    val backend = result.model.backend
                    sessions.saveBackend(backend)
                    uiState.update {
                        it.copy(
                            busy = false, status = "", backend = backend,
                            hint = if (result.fellBack) message(R.string.status_cpu_fallback) else "",
                            telemetry = it.telemetry.copy(
                                backendLabel = backend.shortLabel, switchMs = result.switchMs ?: -1,
                                ttftMs = -1, tokensPerSecond = 0f,
                            ),
                        )
                    }
                } catch (ex: Exception) {
                    reportSwitchFailure(ex, R.string.status_backend_failed)
                }
            }
        }
    }

    fun setThreads(count: Int) {
        val choice = snapThreadCount(count)
        sessions.saveThreads(choice)
        uiState.update { it.copy(nThreads = choice) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                runCatching { runtime.setThreads(choice) }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        uiState.update { it.copy(error = error.message ?: message(R.string.status_threads_failed)) }
                    }
            }
        }
    }

    fun saveSearch(provider: String, tavilyKey: String, searxngUrl: String) {
        val selected = if (provider == "searxng") "searxng" else "tavily"
        val key = tavilyKey.trim()
        val url = searxngUrl.trim()
        sessions.saveSearch(selected, key, url)
        val ready = SearchConfig(
            if (selected == "searxng") SearchProvider.SEARXNG else SearchProvider.TAVILY,
            key,
            url,
        ).ready
        uiState.update {
            it.copy(
                searchProvider = selected,
                tavilyKey = key,
                searxngUrl = url,
                webSearch = it.webSearch && ready,
                hint = "",
            )
        }
    }

    override fun onCleared() {
        pressureMonitor.stop()
        ProcessLifecycleOwner.get().lifecycle.removeObserver(background)
        voice.shutdown()
        turns.cancel()
        Thread({ runCatching { runtime.release() } }, "cartridge-release").start()
        super.onCleared()
    }

    private fun labelOf(cartridge: InstalledCartridge?): String =
        cartridge?.let { displayName(names[it.manifest.id], it.manifest.name) } ?: "Base"

    private suspend fun readMessages(sessionId: Long): List<ChatMessage> =
        conversations.messages(sessionId).map { entity ->
            ChatMessage(
                role = entity.role,
                text = entity.content,
                imagePath = images.resolve(entity.imagePath),
                sources = decodeSources(entity.sourcesJson),
                trialTaskId = entity.trialTaskId,
            )
        }

    private suspend fun applySession(session: SessionEntity) {
        val hash = session.modelSha256
        if (hash != null && !hash.equals(uiState.value.modelSha256, ignoreCase = true)) {
            val model = library.find(hash)
            if (model == null || !File(model.path).isFile) {
                throw IllegalStateException(message(R.string.status_reimport))
            }
            if (!openLocalBase(File(model.path), hash, keepBusy = true)) return
        }
        val messages = readMessages(session.id)
        val installed = session.cartridgeId?.let { id ->
            uiState.value.cartridges.firstOrNull { it.manifest.id == id }
        }
        val missing = session.cartridgeId != null && installed == null
        val target = if (missing) null else installed
        val elapsed = if (uiState.value.mountedId != target?.manifest?.id) runtime.switchCartridge(target) else null
        if (elapsed != null) sessions.saveCartridge(target?.manifest?.id)
        library.rememberCartridge(target?.manifest?.id)
        uiState.update {
            it.copy(
                busy = false,
                status = "",
                hint = if (missing) message(R.string.status_removed_card) else "",
                messages = messages,
                sessionId = session.id.takeUnless { missing },
                draft = "",
                pendingImage = null,
                generating = false,
                mountedId = target?.manifest?.id,
                telemetry = it.telemetry.copy(
                    cartridgeName = labelOf(target),
                    switchMs = elapsed ?: -1,
                    ttftMs = -1,
                    tokensPerSecond = 0f,
                ),
            )
        }
        tuning.publishTuning(uiState.value.modelSha256)
        if (!missing) {
            conversations.touch(session.id, System.currentTimeMillis())
            publishConversations()
        }
    }

    private suspend fun publishConversations() {
        val items = conversations.listSessions().map {
            ConversationListItem(it.id, it.title, it.cartridgeId, it.updatedAt)
        }
        uiState.update { it.copy(conversations = items) }
    }

    private fun installArchive(archive: File): Long {
        val model = checkNotNull(runtime.active)
        return runtime.installCartridge { mount ->
            models.replaceCartridge(archive, model.sha256, model.cartridge, mount)
        }
    }

    private suspend fun installAndMountCartridge(archive: File) {
        val elapsed = installArchive(archive)
        val model = checkNotNull(runtime.active)
        showSwitch(model.cartridge, elapsed, models.installedCartridges(model.sha256))
    }

    private suspend fun showSwitch(
        cartridge: InstalledCartridge?,
        elapsed: Long,
        cartridges: List<InstalledCartridge>? = null,
    ) {
        val previous = uiState.value
        val id = cartridge?.manifest?.id
        val same = previous.mountedId == id
        sessions.saveCartridge(id)
        library.rememberCartridge(id)
        // The native swap has committed. A history read failure must not
        // leave the previous adapter's session attached to the new one.
        val recent = if (same) null else try {
            conversations.latestForModel(previous.modelSha256, id)?.let { it.id to readMessages(it.id) }
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            uiState.update { it.copy(error = ex.message ?: message(R.string.status_open_failed)) }
            null
        }
        uiState.update { state ->
            state.copy(
                busy = false,
                status = "",
                cartridges = cartridges ?: state.cartridges,
                mountedId = id,
                generating = false,
                messages = if (same) previous.messages else recent?.second.orEmpty(),
                pendingImage = null,
                sessionId = if (same) previous.sessionId else recent?.first,
                hint = "",
                telemetry = state.telemetry.copy(
                    cartridgeName = labelOf(cartridge),
                    switchMs = elapsed,
                    ttftMs = -1,
                    tokensPerSecond = 0f,
                ),
            )
        }
        val sha = uiState.value.modelSha256
        if (sha.isNotBlank()) tuning.publishTuning(sha)
    }
}
