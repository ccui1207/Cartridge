package dev.cartridge.ui

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dev.cartridge.R
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.BundledCartridges
import dev.cartridge.cartridge.decodeCartridgeNames
import dev.cartridge.cartridge.displayName
import dev.cartridge.cartridge.encodeCartridgeNames
import dev.cartridge.cartridge.normalizeCustomName
import dev.cartridge.cartridge.sha256
import dev.cartridge.context.ContextMessage
import dev.cartridge.context.PromptTemplate
import dev.cartridge.context.PromptTurn
import dev.cartridge.context.StreamStopFilter
import dev.cartridge.context.guessPromptTemplate
import dev.cartridge.context.planPrompt
import dev.cartridge.context.promptStopStrings
import dev.cartridge.context.renderPromptTemplate
import dev.cartridge.data.CatalogKind
import dev.cartridge.data.CatalogRepository
import dev.cartridge.data.ChatImageStore
import dev.cartridge.data.ConversationStore
import dev.cartridge.data.MessageEntity
import dev.cartridge.data.ModelFiles
import dev.cartridge.data.ModelLibraryStore
import dev.cartridge.data.ModelTuning
import dev.cartridge.data.ModelTuningStore
import dev.cartridge.data.RestoredSession
import dev.cartridge.data.autoContextTokens
import dev.cartridge.data.promptBudgetChars
import dev.cartridge.data.samplingDefaults
import dev.cartridge.data.SessionEntity
import dev.cartridge.data.SessionPreferences
import dev.cartridge.data.StoredModel
import dev.cartridge.data.availableModels
import dev.cartridge.data.cartridgeDatabase
import dev.cartridge.data.completeSplitGroupNames
import dev.cartridge.data.parseSplitGgufName
import dev.cartridge.data.splitSiblings
import dev.cartridge.data.updateTuning
import dev.cartridge.data.catalog.ArtifactAvailability
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.catalog.RemoteRepoResolver
import dev.cartridge.data.catalog.SwitchMode
import dev.cartridge.data.catalog.artifactFile
import dev.cartridge.data.catalog.determineSwitchMode
import dev.cartridge.data.catalog.resolve
import dev.cartridge.data.catalogDestination
import dev.cartridge.data.download.DownloadCoordinator
import dev.cartridge.data.dropModel
import dev.cartridge.data.installedCatalogIds
import dev.cartridge.data.modality.GgufHeader
import dev.cartridge.data.modality.GgufHeaderInspector
import dev.cartridge.data.modality.ProjectorKind
import dev.cartridge.data.modality.buildImportReport
import dev.cartridge.data.modality.classifyProjector
import dev.cartridge.data.modality.detectModelModality
import dev.cartridge.data.upsertModel
import dev.cartridge.data.voice.AndroidRealtimeVoiceController
import dev.cartridge.data.voice.AndroidSpeechInputEngine
import dev.cartridge.data.voice.AndroidTtsOutputEngine
import dev.cartridge.data.voice.VoiceLanguageModel
import dev.cartridge.data.withCartridge
import dev.cartridge.data.withProjection
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.engine.NativeEngine
import dev.cartridge.engine.VulkanDeviceInfo
import dev.cartridge.engine.bootInferenceBackend
import dev.cartridge.engine.defaultThreadCount
import dev.cartridge.engine.snapThreadCount
import dev.cartridge.engine.vulkanOptionEnabled
import dev.cartridge.search.SearchConfig
import dev.cartridge.search.SearchProvider
import dev.cartridge.search.WebSearchRepository
import dev.cartridge.search.assembleSearchTurn
import dev.cartridge.search.decodeSources
import dev.cartridge.search.encodeSources
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    private val modelLibrary = ModelLibraryStore(application)
    @Volatile private var storedModels: List<StoredModel> = modelLibrary.read()
    private val tuningStore = ModelTuningStore(application)
    @Volatile private var tunings: Map<String, ModelTuning> = tuningStore.read()
    private var pendingImportUris: List<Uri> = emptyList()
    @Volatile private var runId = 0L
    private val webSearch = WebSearchRepository()
    private val downloads = DownloadCoordinator.get(application)
    private val artifactRegistry = downloads.registry
    private val repoResolver = RemoteRepoResolver()
    private var repoResolution: Job? = null
    private var catalogVerification: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())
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
            library = storedModels.map(::libraryModel),
            searchProvider = sessions.readSearchProvider(),
            tavilyKey = sessions.readTavilyKey(),
            searxngUrl = sessions.readSearxngUrl(),
            nThreads = sessions.readThreads()?.let(::snapThreadCount)
                ?: defaultThreadCount(Runtime.getRuntime().availableProcessors()),
            backend = bootBackend.backend,
            hint = bootBackend.notice.orEmpty(),
            catalogReady = installedCatalogIds(application.filesDir),
            capabilityId = sessions.readCapability(),
            mirrorPreference = sessions.readMirror(),
            telemetry = Telemetry(backendLabel = bootBackend.backend.shortLabel),
        ),
    )
    private var generation: Job? = null
    private var voiceRequest: Job? = null
    private var voiceGeneration: Job? = null
    @Volatile private var voiceTurn = 0L
    private var activeBase: File? = null
    @Volatile private var cachedHeader: Pair<String, GgufHeader>? = null
    private var profileKey = "\u0000"
    private var profileTicket = 0

    @Volatile
    private var awaitingExternal = false

    val ui: StateFlow<ChatUiState> = uiState.asStateFlow()

    val voice = AndroidRealtimeVoiceController(
        AndroidSpeechInputEngine(application),
        AndroidTtsOutputEngine(application),
        { application.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED },
        object : VoiceLanguageModel {
            override fun generate(text: String, listener: VoiceLanguageModel.Listener) {
                val request = ++voiceTurn
                voiceRequest?.cancel()
                voiceRequest = viewModelScope.launch {
                    // A barge-in may collect the next utterance while Room saves the interrupted turn.
                    generation?.join()
                    if (request != voiceTurn) return@launch
                    voiceGeneration = sendTurn(text, listener, request)
                    if (voiceGeneration == null) listener.onError(message(R.string.status_busy))
                }
            }

            override fun cancel() {
                voiceTurn++
                voiceRequest?.cancel()
                if (voiceGeneration?.isActive == true) NativeEngine.cancel()
                voiceGeneration = null
            }
        },
    )

    private val background = object : DefaultLifecycleObserver {
        private var resumeAdapter = false

        override fun onStart(owner: LifecycleOwner) {
            if (!resumeAdapter) return
            resumeAdapter = false
            viewModelScope.launch {
                gate.withLock {
                    val card = mountedCartridge() ?: return@withLock
                    uiState.update { it.copy(busy = true) }
                    try {
                        val elapsed = withContext(Dispatchers.IO) { mountNative(card) }
                        uiState.update { it.copy(busy = false, telemetry = it.telemetry.copy(switchMs = elapsed)) }
                    } catch (ex: Exception) {
                        if (ex is CancellationException) throw ex
                        showSwitch(null, -1)
                        uiState.update { it.copy(error = message(R.string.status_lost)) }
                    }
                }
            }
        }

        override fun onStop(owner: LifecycleOwner) {
            voice.stop()
            if (awaitingExternal) return
            webSearch.cancel()
            NativeEngine.cancel()
            resumeAdapter = true
            viewModelScope.launch {
                gate.withLock {
                    withContext(Dispatchers.IO) { NativeEngine.releaseAll() }
                    uiState.update { it.copy(generating = false) }
                }
            }
        }
    }

    init {
        ProcessLifecycleOwner.get().lifecycle.addObserver(background)
        viewModelScope.launch(Dispatchers.IO) { gate.withLock { restoreSession() } }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                adoptExistingModels()
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                // A failed migration must not block the restore path; it retries on next launch.
            }
        }
        viewModelScope.launch {
            downloads.states.collect { downloads ->
                uiState.update {
                    it.copy(
                        downloads = downloads,
                        catalogReady = installedCatalogIds(getApplication<Application>().filesDir),
                    )
                }
                updateCapabilityPlans()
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
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val memory = runCatching { NativeEngine.nativeMemoryMb() }.getOrDefault(-1f)
                val speed = runCatching { NativeEngine.tokensPerSecond() }.getOrDefault(0f)
                uiState.update { it.copy(telemetry = it.telemetry.copy(memoryMb = memory, tokensPerSecond = speed)) }
                delay(400)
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
        val state = uiState.value
        if (state.busy || uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            val entries = uris.map { uri -> uri to modelDisplayName(resolver, uri) }
            val completion = completeSplitGroupNames(entries.map { it.second })
            val ordered = if (completion != null) {
                entries.sortedBy { entry -> parseSplitGgufName(entry.second)?.index ?: Int.MAX_VALUE }
            } else {
                entries
            }
            val name = ordered.first().second
            val size = ordered.sumOf { entry -> modelSize(resolver, entry.first).coerceAtLeast(0L) }
            val header = runCatching {
                resolver.openInputStream(ordered.first().first)?.use { GgufHeaderInspector.inspect(it) }
            }.getOrNull()
            val report = buildImportReport(name, size, header, completion?.size).let { base ->
                if (uris.size > 1 && completion == null) {
                    base.copy(blocker = message(R.string.status_shards))
                } else {
                    base
                }
            }
            pendingImportUris = ordered.map { it.first }
            uiState.update { it.copy(pendingImport = report, error = "") }
        }
    }

    fun confirmImport() {
        val uris = pendingImportUris
        if (uris.isEmpty()) return
        pendingImportUris = emptyList()
        uiState.update { it.copy(pendingImport = null) }
        importModel(uris)
    }

    fun cancelImport() {
        pendingImportUris = emptyList()
        uiState.update { it.copy(pendingImport = null) }
    }

    private fun modelDisplayName(resolver: ContentResolver, uri: Uri): String {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        }
        return uri.lastPathSegment ?: "model.gguf"
    }

    private fun modelSize(resolver: ContentResolver, uri: Uri): Long {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && !cursor.isNull(index)) return cursor.getLong(index)
            }
        }
        return -1L
    }

    private fun importModel(uris: List<Uri>) {
        if (uiState.value.busy || uris.isEmpty()) return
        uiState.update { it.copy(busy = true, error = "", status = message(R.string.status_copy)) }
        NativeEngine.cancel()
        generation?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                var candidate: File? = null
                var keepCandidate = false
                try {
                    val directory = models.newImportDirectory()
                    val entries = uris.map { uri -> uri to models.displayName(uri) }
                    val ordered = if (completeSplitGroupNames(entries.map { it.second }) != null) {
                        entries.sortedBy { entry -> parseSplitGgufName(entry.second)?.index ?: Int.MAX_VALUE }
                    } else {
                        entries
                    }
                    var copiedTotal = 0L
                    for ((uri, name) in ordered) {
                        val file = File(directory, name)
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
                    candidate = dest
                    uiState.update { it.copy(status = message(R.string.status_hash)) }
                    val hash = models.checksum(dest)
                    ensureActive()
                    if (ordered.size == 1 && activeBase?.isFile == true &&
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
            prepareThreads()
            loadNativeBase(restored.base.absolutePath, restored.sha256)
            if (saved.basePath == null) sessions.saveBase(restored.base, restored.sha256)
            val mmproj = loadSavedMmproj()

            showReady(restored, mmproj, saved.lastCartridgeId)
            publishConversations()
            refreshCapabilities()
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            runCatching { NativeEngine.release() }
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
        for (entry in availableModels(storedModels) { File(it).isFile }) {
            uiState.update { it.copy(busy = true, status = message(R.string.status_load_base), error = "") }
            if (!openLocalBase(File(entry.path), entry.sha256)) continue
            publishConversations()
            refreshCapabilities()
            return true
        }
        return false
    }

    private suspend fun showReady(
        restored: RestoredSession,
        projection: Pair<File?, String>,
        lastId: String?,
        keepBusy: Boolean = false,
    ) {
        val (mmproj, projectionError) = projection
        val previous = uiState.value
        val sameModel = previous.modelReady && previous.modelSha256.equals(restored.sha256, ignoreCase = true)
        activeBase = restored.base
        artifactRegistry.register(restored.sha256, restored.base)
        val savedCapability = sessions.readCapability()
        val capability = savedCapability?.let(CapabilityCatalog::capability)?.takeIf {
            CapabilityCatalog.artifact(it.baseArtifactId)?.sha256.equals(restored.sha256, ignoreCase = true)
        }
        if (savedCapability != capability?.id) sessions.saveCapability(null)
        val projectorKind = mmproj?.let { file ->
            runCatching { classifyProjector(GgufHeaderInspector.inspect(file)) }.getOrDefault(ProjectorKind.UNKNOWN)
        } ?: ProjectorKind.UNKNOWN
        val profile = detectModelModality(
            modelHeader(restored.sha256, restored.base),
            CapabilityCatalog.modalityForSha(restored.sha256),
            mmproj != null,
            projectorKind,
        )
        val requested = restored.cartridges.firstOrNull { it.manifest.id == lastId }
        val switchMs = requested?.let { runCatching { mountNative(it) }.getOrNull() }
        val mounted = requested?.takeIf { switchMs != null }
        val cardError = if (lastId != null && mounted == null) {
            NativeEngine.releaseAll()
            message(R.string.status_lost)
        } else ""
        sessions.saveCartridge(mounted?.manifest?.id)
        sessions.saveMmproj(mmproj?.absolutePath)
        val sameContext = sameModel && previous.mountedId == mounted?.manifest?.id
        val recent = if (sameContext) null else conversations.latestForModel(restored.sha256, mounted?.manifest?.id)
        val messages = if (sameContext) previous.messages else recent?.let { readMessages(it.id) }.orEmpty()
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
                error = listOf(cardError, projectionError).filter { it.isNotEmpty() }.joinToString("\n"),
                names = names,
                mmprojReady = mmproj != null,
                mmprojLabel = mmproj?.name.orEmpty(),
                telemetry = it.telemetry.copy(
                    cartridgeName = labelOf(mounted),
                    switchMs = switchMs ?: -1,
                    ttftMs = -1,
                    tokensPerSecond = 0f,
                ),
            )
        }
        rememberLoadedModel(restored, mounted?.manifest?.id)
        if (mounted == null) rememberCartridge(null)
        publishTuning(restored.sha256)
    }

    // A base is immutable while mapped. Thread, context, sampling and adapter
    // changes should not repeatedly scan its header on the main thread.
    private fun modelHeader(hash: String, file: File): GgufHeader {
        cachedHeader?.takeIf { it.first.equals(hash, ignoreCase = true) }?.let { return it.second }
        val header = GgufHeaderInspector.inspect(file)
        if (header.valid && hash.isNotBlank()) cachedHeader = hash to header
        return header
    }

    private data class EffectiveSampling(
        val temperature: Float,
        val topP: Float,
        val topK: Int,
        val maxTokens: Int,
    )

    private data class EffectiveTuning(
        val contextTokens: Int,
        val contextAuto: Boolean,
        val sampling: EffectiveSampling,
    )

    /** Context and sampler for one model; explicit user values beat cartridge and family defaults. */
    private fun effectiveTuning(sha256: String, path: String?): EffectiveTuning {
        val tuning = tunings[sha256.lowercase()] ?: ModelTuning()
        val file = path?.let(::File)
        val header = file?.let { modelHeader(sha256, it) }
        val bytes = runCatching { file?.length() ?: 0L }.getOrNull() ?: 0L
        val defaults = samplingDefaults(
            header?.architecture ?: uiState.value.modelProfile.architecture,
            header?.name ?: uiState.value.modelLabel,
        )
        val cartridge = mountedCartridge()
        return EffectiveTuning(
            contextTokens = tuning.contextTokens ?: autoContextTokens(header?.contextLength, bytes),
            contextAuto = tuning.contextTokens == null,
            sampling = EffectiveSampling(
                temperature = tuning.temperature
                    ?: cartridge?.manifest?.sampling?.temperature
                    ?: defaults.temperature,
                topP = tuning.topP ?: cartridge?.manifest?.sampling?.topP ?: defaults.topP,
                topK = tuning.topK ?: defaults.topK,
                maxTokens = tuning.maxTokens ?: defaults.maxTokens,
            ),
        )
    }

    private fun contextTokensFor(sha256: String, path: String): Int {
        val tuning = tunings[sha256.lowercase()] ?: ModelTuning()
        tuning.contextTokens?.let { return it }
        val header = modelHeader(sha256, File(path))
        val bytes = runCatching { File(path).length() }.getOrDefault(0L)
        return autoContextTokens(header.contextLength, bytes)
    }

    private fun mountedCartridge(): InstalledCartridge? {
        val state = uiState.value
        return state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
    }

    private fun effectiveSampling(sha256: String, cartridge: InstalledCartridge?): EffectiveSampling {
        val tuning = tunings[sha256.lowercase()] ?: ModelTuning()
        val defaults = samplingDefaults(uiState.value.modelProfile.architecture, uiState.value.modelLabel)
        return EffectiveSampling(
            temperature = tuning.temperature ?: cartridge?.manifest?.sampling?.temperature ?: defaults.temperature,
            topP = tuning.topP ?: cartridge?.manifest?.sampling?.topP ?: defaults.topP,
            topK = tuning.topK ?: defaults.topK,
            maxTokens = tuning.maxTokens ?: defaults.maxTokens,
        )
    }

    /** Publishes the template and the effective context/sampler for the active model. */
    private fun publishTuning(sha256: String) {
        val tuning = tunings[sha256.lowercase()] ?: ModelTuning()
        val effective = effectiveTuning(sha256, activeBase?.absolutePath)
        uiState.update {
            it.copy(
                promptTemplate = PromptTemplate.fromId(tuning.template),
                contextTokens = effective.contextTokens,
                contextAuto = effective.contextAuto,
                temperature = effective.sampling.temperature,
                topP = effective.sampling.topP,
                topK = effective.sampling.topK,
                maxTokens = effective.sampling.maxTokens,
            )
        }
    }

    fun setPromptTemplate(template: PromptTemplate) {
        val sha = uiState.value.modelSha256
        if (sha.isBlank()) return
        tunings = updateTuning(tunings, sha) {
            it.copy(template = template.id.takeUnless { id -> id == PromptTemplate.AUTO.id })
        }
        tuningStore.write(tunings)
        uiState.update { it.copy(promptTemplate = template) }
    }

    fun setContextTokens(tokens: Int?) {
        val state = uiState.value
        val sha = state.modelSha256
        if (sha.isBlank() || state.generating) return
        tunings = updateTuning(tunings, sha) { it.copy(contextTokens = tokens) }
        tuningStore.write(tunings)
        publishTuning(sha)
        val path = activeBase?.absolutePath ?: return
        val effective = contextTokensFor(sha, path)
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                runCatching { NativeEngine.setContextTokens(effective) }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        uiState.update { it.copy(error = error.message ?: message(R.string.status_context_failed)) }
                    }
            }
        }
    }

    private fun updateSampling(transform: (ModelTuning) -> ModelTuning) {
        val sha = uiState.value.modelSha256
        if (sha.isBlank()) return
        tunings = updateTuning(tunings, sha, transform)
        tuningStore.write(tunings)
        publishTuning(sha)
    }

    fun setTemperature(value: Float) = updateSampling { it.copy(temperature = value.coerceIn(0f, 2f)) }

    fun setTopP(value: Float) = updateSampling { it.copy(topP = value.coerceIn(0.05f, 1f)) }

    fun setTopK(value: Int) = updateSampling { it.copy(topK = value.coerceIn(0, 200)) }

    fun setMaxTokens(value: Int) = updateSampling { it.copy(maxTokens = value.coerceIn(64, 2048)) }

    /** Clears context and sampler overrides for the active model, keeping the template. */
    fun resetTuning() {
        val state = uiState.value
        val sha = state.modelSha256
        if (sha.isBlank()) return
        tunings = updateTuning(tunings, sha) { ModelTuning(template = it.template) }
        tuningStore.write(tunings)
        publishTuning(sha)
        if (state.generating) return
        val path = activeBase?.absolutePath ?: return
        val effective = contextTokensFor(sha, path)
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                runCatching { NativeEngine.setContextTokens(effective) }
            }
        }
    }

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
                        if (ex is CancellationException) throw ex
                        uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_import_failed)) }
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
        scheduleModelProfile()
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

    private fun scheduleModelProfile() {
        val projectorPath = sessions.readMmproj()
        val key = listOf(activeBase?.absolutePath, uiState.value.modelSha256, uiState.value.mmprojReady, projectorPath)
            .joinToString("|")
        if (key == profileKey) return
        profileKey = key
        val ticket = ++profileTicket
        val base = activeBase
        val hash = uiState.value.modelSha256
        viewModelScope.launch(Dispatchers.IO) {
            val header = base?.takeIf { it.isFile }?.let { modelHeader(hash, it) }
            val projectorKind = projectorPath?.let { path ->
                runCatching { classifyProjector(GgufHeaderInspector.inspect(File(path))) }
                    .getOrDefault(ProjectorKind.UNKNOWN)
            } ?: ProjectorKind.UNKNOWN
            if (ticket != profileTicket) return@launch
            uiState.update { state ->
                if (ticket != profileTicket || state.modelSha256 != hash) {
                    state
                } else {
                    state.copy(
                        modelProfile = detectModelModality(
                            header,
                            CapabilityCatalog.modalityForSha(state.modelSha256),
                            state.mmprojReady,
                            projectorKind,
                        ),
                    )
                }
            }
        }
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
                if (!openLocalBase(file, sha, keepBusy = mmproj != null)) {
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
                try {
                    NativeEngine.loadMmproj(mmproj.absolutePath)
                } catch (ex: Exception) {
                    val restored = models.projectionAt(previous)?.takeIf {
                        runCatching { NativeEngine.loadMmproj(it.absolutePath) }.isSuccess
                    }
                    rememberProjection(restored?.absolutePath)
                    uiState.update { it.copy(mmprojReady = restored != null, mmprojLabel = restored?.name.orEmpty()) }
                    scheduleModelProfile()
                    throw ex
                }
                rememberProjection(mmproj.absolutePath)
                models.removeProjection(uiState.value.modelSha256, previous)
                uiState.update { it.copy(busy = false, status = "", mmprojReady = true, mmprojLabel = mmproj.name) }
            }
            uiState.update { state ->
                val modelHashes = state.remoteImport.result?.models.orEmpty()
                    .flatMap { listOfNotNull(it.model.sha256, it.mmproj?.sha256) }
                val reused = modelHashes.filter { artifactRegistry.findCachedVerified(it) != null }
                state.copy(busy = false, status = "", remoteImport = state.remoteImport.copy(reusedHashes = reused.toSet(), error = null))
            }
            refreshCapabilities()
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            val error = ex.message ?: message(R.string.status_download_failed)
            uiState.update {
                it.copy(busy = false, status = "", error = error, remoteImport = it.remoteImport.copy(error = error))
            }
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
                    if (mode == SwitchMode.BASE_RELOAD) {
                        val base = CapabilityCatalog.artifact(capability.baseArtifactId) ?: error(message(R.string.status_missing_base))
                        if (!openLocalBase(verified.getValue(base.id), base.sha256, keepBusy = true)) return@withLock
                    }
                    val cartridgeArtifact = capability.cartridgeArtifactId?.let(CapabilityCatalog::artifact)
                    if (cartridgeArtifact != null) {
                        val file = verified.getValue(cartridgeArtifact.id)
                        installAndMountCartridge(file)
                    } else if (mode != SwitchMode.BASE_RELOAD && uiState.value.mountedId != null) {
                        val elapsed = mountNative(null)
                        showSwitch(null, elapsed)
                    }
                    val companion = capability.optionalMmprojArtifactId?.let(CapabilityCatalog::artifact)
                    val companionFile = companion?.let { verified[it.id] }
                    if (companionFile != null && !uiState.value.mmprojReady) {
                        NativeEngine.loadMmproj(companionFile.absolutePath)
                        rememberProjection(companionFile.absolutePath)
                        uiState.update {
                            it.copy(mmprojReady = true, mmprojLabel = companionFile.name)
                        }
                        scheduleModelProfile()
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
                    if (ex is kotlinx.coroutines.CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_switch_failed)) }
                }
            }
        }
    }

    fun downloadCatalog(id: String) {
        val entry = CatalogRepository.catalog.find(id) ?: return
        val destination = catalogDestination(getApplication<Application>().filesDir, entry)
        downloads.download(entry.id, destination, entry.url, entry.sha256, entry.bytes)
    }

    fun cancelCatalog(id: String) {
        downloads.cancel(id)
    }

    fun mountCatalog(id: String) {
        val state = uiState.value
        if (state.busy || state.generating) return
        val entry = CatalogRepository.catalog.find(id) ?: return
        val file = catalogDestination(getApplication<Application>().filesDir, entry)
        if (!file.isFile) {
            uiState.update { it.copy(error = message(R.string.status_download_first)) }
            return
        }
        if (entry.kind != CatalogKind.BASE && !state.modelReady) {
            uiState.update { it.copy(error = message(R.string.status_base_first)) }
            return
        }
        uiState.update { it.copy(busy = true, error = "", status = message(R.string.status_verify)) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    if (!matchesCatalogHash(file, entry.sha256)) return@withLock
                    when (entry.kind) {
                        CatalogKind.BASE -> openLocalBase(file, entry.sha256)
                        CatalogKind.MMPROJ -> {
                            NativeEngine.loadMmproj(file.absolutePath)
                            rememberProjection(file.absolutePath)
                            uiState.update {
                                it.copy(busy = false, status = "", mmprojReady = true, mmprojLabel = file.name)
                            }
                        }
                        CatalogKind.CARTRIDGE -> installAndMountCartridge(file)
                    }
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_mount_failed)) }
                }
            }
        }
    }

    private fun matchesCatalogHash(file: File, expected: String): Boolean {
        val actual = sha256(file)
        if (actual.equals(expected, ignoreCase = true)) return true
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
        uiState.update {
            it.copy(
                busy = false,
                status = "",
                error = message(R.string.status_checksum),
                catalogReady = installedCatalogIds(getApplication<Application>().filesDir),
            )
        }
        return false
    }

    private suspend fun openLocalBase(file: File, hash: String, keepBusy: Boolean = false): Boolean {
        val previous = uiState.value
        val previousBase = activeBase
        val previousMmproj = sessions.readMmproj()
        if (previous.modelReady && previous.modelSha256.equals(hash, ignoreCase = true) &&
            previousBase?.canonicalFile == file.canonicalFile
        ) {
            uiState.update { it.copy(busy = keepBusy, status = "") }
            return true
        }
        val target = storedModels.firstOrNull { it.sha256.equals(hash, ignoreCase = true) }
        try {
            val cartridges = models.installedCartridges(hash)
            prepareThreads()
            loadNativeBase(file.absolutePath, hash)
            if (!sessions.saveBase(file, hash)) {
                throw IllegalStateException(message(R.string.status_save_failed))
            }
            val projection = loadSavedMmproj(target?.projectionPath)
            showReady(RestoredSession(file, hash, cartridges, null), projection, target?.lastCartridgeId, keepBusy)
            return true
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            val recovered = previousBase != null && previousBase.absolutePath != file.absolutePath && runCatching {
                prepareThreads()
                loadNativeBase(previousBase.absolutePath, previous.modelSha256)
                models.projectionAt(previousMmproj)?.let { NativeEngine.loadMmproj(it.absolutePath) }
                previous.cartridges.firstOrNull { it.manifest.id == previous.mountedId }?.let(::mountNative)
                activeBase = previousBase
                sessions.saveBase(previousBase, previous.modelSha256)
                sessions.saveCartridge(previous.mountedId)
                sessions.saveMmproj(previousMmproj)
                sessions.saveCapability(previous.capabilityId)
            }.isSuccess
            if (!recovered) {
                runCatching { NativeEngine.release() }
                activeBase = null
                sessions.clear()
            }
            uiState.update {
                val state = if (recovered) {
                    it
                } else {
                    ChatUiState(
                        names = names,
                        nThreads = it.nThreads,
                        backend = it.backend,
                        vulkanBuilt = it.vulkanBuilt,
                        vulkanAvailable = it.vulkanAvailable,
                        vulkanDeviceName = it.vulkanDeviceName,
                        hint = it.hint,
                        downloads = it.downloads,
                        catalogReady = it.catalogReady,
                        capabilityId = it.capabilityId,
                        capabilityPrompt = it.capabilityPrompt,
                        mirrorPreference = it.mirrorPreference,
                        capabilityPlans = it.capabilityPlans,
                        capabilityInstall = it.capabilityInstall,
                        modelProfile = it.modelProfile,
                        library = it.library,
                        telemetry = it.telemetry,
                    )
                }
                state.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_load_error), names = names)
            }
            return false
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
            publishLibrary()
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
        NativeEngine.cancel()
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
        val entry = storedModels.firstOrNull { it.sha256.equals(sha256, ignoreCase = true) } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                if (uiState.value.modelSha256.equals(entry.sha256, ignoreCase = true)) return@withLock
                models.deleteModelFile(entry.path)
                models.removeProjection(entry.sha256, entry.projectionPath)
                storedModels = dropModel(storedModels, entry.sha256)
                modelLibrary.write(storedModels)
                publishLibrary()
                uiState.update {
                    it.copy(
                        hint = message(R.string.status_removed, entry.label),
                        catalogReady = installedCatalogIds(getApplication<Application>().filesDir),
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
                        val elapsed = mountNative(null)
                        showSwitch(null, elapsed)
                    }
                    models.removeCartridge(id)
                    val next = models.installedCartridges(uiState.value.modelSha256)
                    uiState.update { it.copy(busy = false, cartridges = next) }
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_delete_failed)) }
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
        runId++
        uiState.update { it.copy(busy = true, error = "", hint = "", status = message(R.string.status_switch_card)) }
        NativeEngine.cancel()
        generation?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                uiState.update { it.copy(generating = false) }
                try {
                    val elapsed = mountNative(cartridge)
                    showSwitch(cartridge, elapsed)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_switch_error)) }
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
                    NativeEngine.unloadMmproj()
                    NativeEngine.loadMmproj(pending.partial.absolutePath)
                    val dest = pending.replace()
                    rememberProjection(dest.absolutePath)
                    if (models.projectionAt(previous) != dest.canonicalFile) {
                        models.removeProjection(state.modelSha256, previous)
                    }
                    uiState.update {
                        it.copy(
                            busy = false,
                            status = "",
                            pendingImage = null,
                            mmprojReady = true,
                            mmprojLabel = dest.name,
                        )
                    }
                    scheduleModelProfile()
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    pending.discard()
                    runCatching { NativeEngine.unloadMmproj() }
                    val restored = loadSavedMmproj(previous).first
                    rememberProjection(restored?.absolutePath)
                    uiState.update {
                        it.copy(
                            busy = false,
                            status = "",
                            mmprojReady = restored != null,
                            mmprojLabel = restored?.name.orEmpty(),
                            error = ex.message ?: message(R.string.status_projector_failed),
                        )
                    }
                    scheduleModelProfile()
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
                    NativeEngine.unloadMmproj()
                    rememberProjection(null)
                    val path = uiState.value.pendingImage
                    uiState.update {
                        it.copy(busy = false, status = "", mmprojReady = false, mmprojLabel = "", pendingImage = null)
                    }
                    scheduleModelProfile()
                    path?.let(images::removePending)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_detach_failed)) }
                }
            }
        }
    }

    fun newConversation() {
        if (uiState.value.busy) return
        uiState.update { it.copy(busy = true) }
        runId++
        NativeEngine.cancel()
        generation?.cancel()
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
        runId++
        NativeEngine.cancel()
        generation?.cancel()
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
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: message(R.string.status_open_failed)) }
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
        if (!uiState.value.mmprojReady || uiState.value.busy || uiState.value.generating) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val path = images.prepare(uri)
                uiState.update { it.copy(pendingImage = path, error = "") }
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

    fun send() {
        sendTurn()
    }

    private fun sendTurn(
        voiceText: String? = null,
        voiceListener: VoiceLanguageModel.Listener? = null,
        voiceRequestId: Long = 0L,
    ): Job? {
        val snapshot = uiState.value
        val text = (voiceText ?: snapshot.draft).trim()
        val image = snapshot.pendingImage.takeIf { voiceText == null }
        if ((text.isEmpty() && image == null) || !snapshot.modelReady || snapshot.generating || snapshot.busy) return null
        if (image != null && !snapshot.mmprojReady) {
            uiState.update { it.copy(error = message(R.string.status_need_projector)) }
            return null
        }
        val cartridge = snapshot.cartridges.firstOrNull { it.manifest.id == snapshot.mountedId }
        val systemPrompt = cartridge?.manifest?.systemPrompt?.takeIf { it.isNotBlank() } ?: snapshot.capabilityPrompt
        val sentAt = android.os.SystemClock.elapsedRealtime()
        val storedImage = image?.let(images::keep)
        // A removed cartridge can still be read in history, but must never
        // supply examples to the base or receive replies from it.
        val previous = if (snapshot.sessionId == null) emptyList() else snapshot.messages
        val history = previous + ChatMessage("user", text, storedImage)
        val generationId = ++runId
        val search = voiceText == null && snapshot.webSearch && text.isNotBlank()
        val opening = if (search) StatusSearching else StatusThinking
        uiState.update {
            it.copy(
                draft = if (voiceText == null) "" else it.draft,
                pendingImage = if (voiceText == null) null else it.pendingImage,
                error = "",
                hint = "",
                status = opening,
                generating = true,
                messages = history + ChatMessage("assistant", ""),
                telemetry = it.telemetry.copy(ttftMs = -1),
            )
        }
        generation = viewModelScope.launch(Dispatchers.IO) {
            val scope = this
            fun voiceIsCurrent(): Boolean = voiceListener == null || voiceTurn == voiceRequestId
            fun alive(): Boolean = scope.isActive && runId == generationId && voiceIsCurrent()
            fun emitVoice(event: (VoiceLanguageModel.Listener) -> Unit) {
                val listener = voiceListener ?: return
                mainHandler.post {
                    if (runId == generationId && voiceIsCurrent()) event(listener)
                }
            }
            fun token(piece: String): Boolean {
                if (!appendToken(piece, alive(), sentAt)) return false
                emitVoice { it.onToken(piece) }
                return true
            }
            gate.withLock {
                if (runId != generationId) return@withLock
                val current = uiState.value
                // A completed background download can be adopted while a send
                // is waiting for the native engine. Drop any stale request.
                if (current.sessionId != snapshot.sessionId || current.mountedId != snapshot.mountedId ||
                    !current.modelSha256.equals(snapshot.modelSha256, ignoreCase = true)
                ) {
                    uiState.update { it.copy(generating = false, status = "") }
                    return@withLock
                }
                var assistantId = 0L
                var boundSession = snapshot.sessionId
                var sourcesJson: String? = null
                var failure: String? = null
                try {
                    val now = System.currentTimeMillis()
                    val relativeImage = storedImage?.let(images::relativePath)
                    val turn = conversations.beginTurn(
                        MessageEntity(
                            sessionId = snapshot.sessionId ?: 0L,
                            role = "user",
                            content = text,
                            imagePath = relativeImage,
                            createdAt = now,
                        ),
                        snapshot.modelSha256,
                        snapshot.mountedId,
                    )
                    val sessionId = turn.sessionId
                    boundSession = sessionId
                    assistantId = turn.assistantId
                    if (sessionId != snapshot.sessionId) uiState.update { it.copy(sessionId = sessionId) }
                    // planPrompt retains at most three complete rounds. Skip older turns
                    // before creating ContextMessages, even for a long saved conversation.
                    val maxMessages = 6
                    val plan = planPrompt(
                        history.takeLast(maxMessages).map { ContextMessage(it.role, it.text, it.imagePath) },
                        systemPrompt,
                        maxChars = promptBudgetChars(snapshot.contextTokens, snapshot.maxTokens),
                        maxRounds = 3,
                        maxMessages = maxMessages,
                    )
                    val digest = if (search) {
                        lookupSearch(text, generationId) { scope.isActive }
                    } else {
                        null
                    }
                    if (!alive()) return@withLock
                    showPhase(generationId, StatusThinking) { scope.isActive }
                    sourcesJson = digest?.sources?.takeIf { it.isNotEmpty() }?.let(::encodeSources)
                    if (sourcesJson != null) {
                        uiState.update { state ->
                            val messages = state.messages.toMutableList()
                            val last = messages.lastOrNull()
                            if (last?.role == "assistant") {
                                messages[messages.lastIndex] = last.copy(sources = decodeSources(sourcesJson))
                            }
                            state.copy(messages = messages)
                        }
                    }
                    val lastUser = plan.turns.indexOfLast { it.role == "user" }
                    val promptTurns = plan.turns.mapIndexed { index, turn ->
                        var content = turn.content
                        if (index == lastUser) {
                            if (digest != null) {
                                content = assembleSearchTurn(
                                    content.ifBlank { message(R.string.status_describe) },
                                    digest,
                                    java.time.LocalDate.now().toString(),
                                )
                            } else if (!turn.imagePath.isNullOrBlank()) {
                                content = content.ifBlank { message(R.string.status_describe) }
                            }
                            if (!turn.imagePath.isNullOrBlank()) {
                                content = "${NativeEngine.mediaMarker()}\n$content"
                            }
                        }
                        ChatMessage(turn.role, content)
                    }
                    val rendered = renderPrompt(promptTurns, plan.system)
                    val prompt = rendered.text
                    val stopFilter = StreamStopFilter(promptStopStrings(rendered.template))
                    fun tokenWithStops(piece: String): Boolean {
                        val safe = stopFilter.push(piece)
                        if (safe.isNotEmpty() && !token(safe)) return false
                        return !stopFilter.stopped
                    }
                    val tuned = effectiveSampling(uiState.value.modelSha256, cartridge)
                    if (!alive()) return@withLock
                    if (plan.imagePath != null) {
                        NativeEngine.generateStreamWithImage(
                            prompt,
                            tuned.temperature,
                            tuned.topP,
                            tuned.topK,
                            tuned.maxTokens,
                            sessionId,
                            plan.system,
                            plan.imagePath,
                            object : NativeEngine.MediaCallback {
                                override fun onEncodingImage() {
                                    showPhase(generationId, StatusEncoding) { scope.isActive }
                                }

                                override fun onToken(piece: String): Boolean = tokenWithStops(piece)
                            },
                        )
                    } else {
                        NativeEngine.generateStream(prompt, tuned.temperature, tuned.topP, tuned.topK, tuned.maxTokens, sessionId, plan.system) { piece ->
                            tokenWithStops(piece)
                        }
                    }
                    val tail = stopFilter.flush()
                    if (tail.isNotEmpty()) token(tail)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    val raw = ex.message ?: message(R.string.status_generate_failed)
                    failure = raw
                    if (runId == generationId) uiState.update { it.copy(error = failure.orEmpty()) }
                } finally {
                    // A switch cancels generation before it waits for this lock.
                    // Finish saving the partial reply before another chat is read.
                    if (assistantId != 0L) withContext(NonCancellable) {
                        val partial = uiState.value.messages.lastOrNull()?.takeIf { it.role == "assistant" }?.text.orEmpty()
                        runCatching { conversations.updateContent(assistantId, partial, sourcesJson) }
                        boundSession?.let { runCatching { conversations.touch(it, System.currentTimeMillis()) } }
                        runCatching { publishConversations() }
                    }
                    if (runId == generationId) uiState.update { it.copy(generating = false, status = "") }
                }
                if (alive()) {
                    val error = failure
                    if (error == null) emitVoice { it.onComplete() } else emitVoice { it.onError(error) }
                }
            }
        }
        return generation
    }

    fun toggleWebSearch(): Boolean {
        val config = currentSearch()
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
        val built = runCatching { NativeEngine.hasVulkan() }.getOrDefault(false)
        if (!built) {
            if (uiState.value.backend == InferenceBackend.VULKAN) {
                sessions.saveBackend(InferenceBackend.CPU)
            }
            uiState.update {
                it.copy(
                    vulkanBuilt = false,
                    vulkanAvailable = false,
                    vulkanDeviceName = "",
                    backend = InferenceBackend.CPU,
                    telemetry = it.telemetry.copy(backendLabel = InferenceBackend.CPU.shortLabel),
                )
            }
            return
        }
        sessions.markVulkanPending()
        val info = runCatching { NativeEngine.vulkanDeviceInfo() }.getOrElse {
            VulkanDeviceInfo(false, "", "")
        }
        sessions.clearVulkanPending()
        uiState.update { state ->
            val enabled = vulkanOptionEnabled(true, info.available)
            val backend = if (state.backend == InferenceBackend.VULKAN && !enabled) {
                InferenceBackend.CPU
            } else {
                state.backend
            }
            if (backend != state.backend) sessions.saveBackend(backend)
            state.copy(
                vulkanBuilt = true,
                vulkanAvailable = info.available,
                vulkanDeviceName = info.name,
                backend = backend,
                telemetry = state.telemetry.copy(backendLabel = backend.shortLabel),
            )
        }
    }

    fun setBackend(choice: InferenceBackend) {
        val state = uiState.value
        if (choice == state.backend || state.busy || state.generating) return
        if (choice == InferenceBackend.VULKAN && !vulkanOptionEnabled(state.vulkanBuilt, state.vulkanAvailable)) return
        val base = activeBase
        sessions.saveBackend(choice)
        uiState.update {
            it.copy(backend = choice, telemetry = it.telemetry.copy(backendLabel = choice.shortLabel))
        }
        if (base == null) return
        val mountedId = state.mountedId
        val cartridges = state.cartridges
        uiState.update { it.copy(busy = true, status = message(R.string.status_switch_backend), error = "") }
        NativeEngine.cancel()
        generation?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    prepareThreads()
                    loadNativeBase(base.absolutePath, state.modelSha256)
                    val mmproj = loadSavedMmproj()
                    val mounted = cartridges.firstOrNull { it.manifest.id == mountedId }
                    val elapsed = mounted?.let { runCatching { mountNative(it) }.getOrNull() }
                    if (mmproj.first == null && sessions.readMmproj() != null) rememberProjection(null)
                    val lostAdapter = mountedId != null && elapsed == null
                    if (lostAdapter) {
                        NativeEngine.releaseAll()
                        showSwitch(null, -1)
                    }
                    uiState.update {
                        it.copy(
                            busy = false,
                            status = "",
                            error = if (lostAdapter) message(R.string.status_lost) else mmproj.second,
                            modelReady = true,
                            mountedId = if (elapsed != null) mountedId else null,
                            mmprojReady = mmproj.first != null,
                            mmprojLabel = mmproj.first?.name.orEmpty(),
                            telemetry = it.telemetry.copy(
                                cartridgeName = labelOf(mounted?.takeIf { elapsed != null }),
                                switchMs = elapsed ?: -1,
                                ttftMs = -1,
                                tokensPerSecond = 0f,
                                backendLabel = it.backend.shortLabel,
                            ),
                        )
                    }
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    runCatching { NativeEngine.release() }
                    activeBase = null
                    uiState.update {
                        it.copy(
                            busy = false, status = "", modelReady = false, mountedId = null,
                            mmprojReady = false, sessionId = null, messages = emptyList(),
                            error = ex.message ?: message(R.string.status_backend_failed),
                        )
                    }
                }
            }
        }
    }

    private fun loadNativeBase(path: String, sha256: String) {
        val state = uiState.value
        val backend = state.backend
        val nextContext = contextTokensFor(sha256, path)
        if (state.modelReady && activeBase?.absolutePath != path && nextContext != state.contextTokens) {
            // setContextTokens rebuilds a live context. Do not allocate a new
            // window for the outgoing model just before unloading it.
            NativeEngine.release()
        }
        NativeEngine.setInferenceBackend(backend.nativeId)
        NativeEngine.setContextTokens(nextContext)
        if (backend == InferenceBackend.VULKAN) {
            sessions.markVulkanPending()
        }
        try {
            NativeEngine.loadBaseModel(path)
            if (backend == InferenceBackend.VULKAN) sessions.clearVulkanPending()
        } catch (ex: RuntimeException) {
            if (backend != InferenceBackend.VULKAN) throw ex
            sessions.saveBackend(InferenceBackend.CPU)
            sessions.clearVulkanPending()
            uiState.update {
                it.copy(
                    backend = InferenceBackend.CPU,
                    hint = message(R.string.status_cpu_fallback),
                    telemetry = it.telemetry.copy(backendLabel = InferenceBackend.CPU.shortLabel),
                )
            }
            NativeEngine.setInferenceBackend(InferenceBackend.CPU.nativeId)
            NativeEngine.loadBaseModel(path)
        }
    }

    fun setThreads(count: Int) {
        val choice = snapThreadCount(count)
        sessions.saveThreads(choice)
        uiState.update { it.copy(nThreads = choice) }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                runCatching { NativeEngine.setThreads(choice) }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        uiState.update { it.copy(error = error.message ?: message(R.string.status_threads_failed)) }
                    }
            }
        }
    }

    private fun prepareThreads() {
        NativeEngine.setThreads(uiState.value.nThreads)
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

    fun stop() {
        webSearch.cancel()
        NativeEngine.cancel()
        generation?.cancel()
        uiState.update { it.copy(status = "") }
    }

    override fun onCleared() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(background)
        voice.shutdown()
        webSearch.cancel()
        NativeEngine.cancel()
        Thread({ runCatching { NativeEngine.release() } }, "cartridge-release").start()
        super.onCleared()
    }

    private fun loadSavedMmproj(path: String? = sessions.readMmproj()): Pair<File?, String> {
        val file = models.projectionAt(path) ?: return null to ""
        return try {
            NativeEngine.loadMmproj(file.absolutePath)
            file to ""
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            runCatching { NativeEngine.unloadMmproj() }
            null to message(R.string.status_text_only)
        }
    }

    private fun rememberProjection(path: String?) {
        sessions.saveMmproj(path)
        storedModels = withProjection(storedModels, uiState.value.modelSha256, path)
        modelLibrary.write(storedModels)
    }

    private fun currentSearch(): SearchConfig {
        val state = uiState.value
        return SearchConfig(
            provider = if (state.searchProvider == "searxng") SearchProvider.SEARXNG else SearchProvider.TAVILY,
            tavilyKey = state.tavilyKey,
            searxngUrl = state.searxngUrl,
        )
    }

    private fun lookupSearch(
        query: String,
        generationId: Long,
        alive: () -> Boolean,
    ): dev.cartridge.search.SearchDigest? {
        if (!alive() || runId != generationId) throw CancellationException()
        showPhase(generationId, StatusSearching, alive)
        val outcome = webSearch.lookup(query, ::currentSearch) { alive() && runId == generationId }
        if (outcome.offline) {
            uiState.update { if (runId == generationId) it.copy(hint = message(R.string.status_search_failed)) else it }
            return null
        }
        return outcome.digest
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
            val model = storedModels.firstOrNull { it.sha256.equals(hash, ignoreCase = true) }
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
        val elapsed = if (uiState.value.mountedId != target?.manifest?.id) mountNative(target) else null
        if (elapsed != null) sessions.saveCartridge(target?.manifest?.id)
        rememberCartridge(target?.manifest?.id)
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
        publishTuning(uiState.value.modelSha256)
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

    private fun showPhase(generationId: Long, status: String, alive: () -> Boolean) {
        uiState.update { state ->
            if (runId == generationId && alive()) state.copy(status = status) else state
        }
    }

    private fun appendToken(piece: String, alive: Boolean, sentAt: Long): Boolean {
        if (!alive) return false
        uiState.update { state ->
            val messages = state.messages.toMutableList()
            val last = messages.lastOrNull()
            if (last == null || last.role != "assistant") return@update state.copy(status = "")
            val firstToken = last.text.isEmpty()
            messages[messages.lastIndex] = last.copy(text = last.text + piece)
            val ttft = if (firstToken) {
                android.os.SystemClock.elapsedRealtime() - sentAt
            } else {
                state.telemetry.ttftMs
            }
            state.copy(messages = messages, status = "", telemetry = state.telemetry.copy(ttftMs = ttft))
        }
        return true
    }

    private suspend fun installAndMountCartridge(archive: File) {
        val state = uiState.value
        val previouslyMounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
        var elapsed = -1L
        val installed = models.replaceCartridge(
            archive = archive,
            baseHash = state.modelSha256,
            previouslyMounted = previouslyMounted,
            mount = { elapsed = mountNative(it) },
        )
        showSwitch(installed, elapsed, models.installedCartridges(state.modelSha256))
    }

    private fun mountNative(cartridge: InstalledCartridge?): Long = NativeEngine.switchCartridge(
        cartridge?.adapterPath.orEmpty(),
        cartridge?.manifest?.scale ?: 1f,
        cartridge?.grammarPath.orEmpty(),
    )

    private suspend fun showSwitch(
        cartridge: InstalledCartridge?,
        elapsed: Long,
        cartridges: List<InstalledCartridge>? = null,
    ) {
        val previous = uiState.value
        val id = cartridge?.manifest?.id
        val same = previous.mountedId == id
        sessions.saveCartridge(id)
        rememberCartridge(id)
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
        if (sha.isNotBlank()) publishTuning(sha)
    }

    /**
     * Records a base model in the library so the hub can map it again later. A cartridge
     * recorded before is kept when the new load does not mount one (a plain base reload).
     * Paths are canonicalized because Android exposes one file as both `/data/user/0/...`
     * and `/data/data/...`, and comparing the raw strings can delete the live copy.
     */
    private fun rememberLoadedModel(restored: RestoredSession, cartridgeId: String?) {
        val now = System.currentTimeMillis()
        val loadedPath = canonicalPath(restored.base.absolutePath) ?: restored.base.absolutePath
        val entry = StoredModel(
            sha256 = restored.sha256.lowercase(),
            path = loadedPath,
            label = modelLabel(restored.sha256, restored.base.name),
            bytes = restored.base.length(),
            addedAt = now,
            lastUsedAt = now,
            lastCartridgeId = cartridgeId,
            projectionPath = sessions.readMmproj(),
        )
        val duplicateImport = storedModels.firstOrNull { model ->
            model.sha256.equals(entry.sha256, ignoreCase = true) &&
                models.isImportCopy(model.path) &&
                canonicalPath(model.path) != loadedPath
        }
        if (duplicateImport != null) models.deleteModelFile(duplicateImport.path)
        val kept = storedModels.filterNot { model ->
            canonicalPath(model.path) == loadedPath &&
                !model.sha256.equals(entry.sha256, ignoreCase = true)
        }
        storedModels = upsertModel(kept, entry)
        modelLibrary.write(storedModels)
        publishLibrary()
    }

    private fun canonicalPath(path: String): String? = runCatching { File(path).canonicalPath }.getOrNull()

    private fun rememberCartridge(cartridgeId: String?) {
        val sha = uiState.value.modelSha256
        if (sha.isBlank()) return
        val existing = storedModels.firstOrNull { it.sha256.equals(sha, ignoreCase = true) } ?: return
        if (existing.lastCartridgeId == cartridgeId) return
        storedModels = withCartridge(storedModels, sha, cartridgeId)
        modelLibrary.write(storedModels)
        publishLibrary()
    }

    private fun libraryModel(entry: StoredModel): LibraryModel = LibraryModel(
        sha256 = entry.sha256,
        label = entry.label,
        path = entry.path,
        bytes = entry.bytes,
        available = entry.path.isNotBlank() && File(entry.path).isFile,
    )

    private fun modelLabel(sha256: String, fallback: String): String =
        CapabilityCatalog.artifacts.firstOrNull {
            it.type == ArtifactType.BASE_MODEL && it.sha256.equals(sha256, ignoreCase = true)
        }?.displayName?.takeIf { it.isNotBlank() } ?: fallback

    /**
     * One-time migration for models older builds left on disk: local import copies and
     * catalog bases are hashed once and added to the library, so they stay switchable.
     * Projectors (`clip` architecture) and partial downloads are skipped.
     */
    private suspend fun adoptExistingModels() {
        if (modelLibrary.scanDone) return
        // Lets the restore pass register the active base first, so it is not hashed twice.
        gate.withLock { }
        val modelsDir = File(getApplication<Application>().filesDir, "models")
        val candidates = buildList {
            modelsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                ?.let(::addAll)
            modelsDir.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("import-") }
                ?.forEach { directory ->
                    directory.listFiles()
                        ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                        ?.let(::addAll)
                }
        }
        for (file in candidates) {
            val split = parseSplitGgufName(file.name)
            if (split != null && !split.isFirst) continue
            val size = if (split != null) {
                splitSiblings(file)?.sumOf { it.length() } ?: file.length()
            } else {
                file.length()
            }
            if (size < MIN_ADOPTED_MODEL_BYTES) continue
            if (storedModels.any { it.path == file.absolutePath }) continue
            val header = GgufHeaderInspector.inspect(file)
            if (!header.valid || header.architecture.isNullOrBlank()) continue
            // Projectors store a `clip` architecture; they are companions, not bases.
            if (header.architecture == "clip") continue
            val hash = runCatching { models.checksum(file) }.getOrNull() ?: continue
            if (storedModels.any { it.sha256.equals(hash, ignoreCase = true) }) continue
            val changedAt = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
            gate.withLock {
                if (storedModels.any { it.sha256.equals(hash, ignoreCase = true) }) return@withLock
                storedModels = upsertModel(
                    storedModels,
                    StoredModel(
                        sha256 = hash.lowercase(),
                        path = canonicalPath(file.absolutePath) ?: file.absolutePath,
                        label = modelLabel(hash, file.name),
                        bytes = size,
                        addedAt = changedAt,
                        lastUsedAt = changedAt,
                    ),
                )
                modelLibrary.write(storedModels)
                publishLibrary()
            }
        }
        modelLibrary.scanDone = true
    }

    private fun publishLibrary() {
        uiState.update { it.copy(library = storedModels.map(::libraryModel)) }
    }

    private data class RenderedPrompt(val text: String, val template: PromptTemplate)

    /**
     * Template chain: an explicit user choice wins, then the model's own template, then a
     * family guess, and only then the ChatML fallback inside [renderPromptTemplate].
     */
    private fun renderPrompt(turns: List<ChatMessage>, system: String): RenderedPrompt {
        val override = uiState.value.promptTemplate
        val promptTurns = turns.map { PromptTurn(it.role, it.text) }
        if (override != PromptTemplate.AUTO) {
            return RenderedPrompt(renderPromptTemplate(override, system, promptTurns), override)
        }
        val roles = ArrayList<String>(turns.size + 1)
        val contents = ArrayList<String>(turns.size + 1)
        if (system.isNotBlank()) {
            roles += "system"
            contents += system
        }
        for (turn in turns) {
            roles += turn.role
            contents += turn.text
        }
        val native = runCatching {
            NativeEngine.applyChatTemplate(roles.toTypedArray(), contents.toTypedArray())
        }.getOrNull()
        if (native != null) return RenderedPrompt(native, PromptTemplate.AUTO)
        val guessed = guessPromptTemplate(uiState.value.modelProfile.architecture, uiState.value.modelLabel)
        return RenderedPrompt(renderPromptTemplate(guessed, system, promptTurns), guessed)
    }
}

/** Anything smaller is unlikely to be a base model, so the library migration skips it. */
private const val MIN_ADOPTED_MODEL_BYTES = 64L * 1024L * 1024L
