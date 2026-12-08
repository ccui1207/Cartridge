package dev.cartridge.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.viewModelScope
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.decodeCartridgeNames
import dev.cartridge.cartridge.displayName
import dev.cartridge.cartridge.encodeCartridgeNames
import dev.cartridge.cartridge.normalizeCustomName
import dev.cartridge.cartridge.sha256
import dev.cartridge.context.ContextMessage
import dev.cartridge.context.planPrompt
import dev.cartridge.data.CatalogKind
import dev.cartridge.data.CatalogRepository
import dev.cartridge.data.ChatImageStore
import dev.cartridge.data.ConversationStore
import dev.cartridge.data.HttpDownloadTransport
import dev.cartridge.data.ModelDownloader
import dev.cartridge.data.catalog.ArtifactAvailability
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.catalog.CapabilityInstaller
import dev.cartridge.data.catalog.LocalArtifactRegistry
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.catalog.SwitchMode
import dev.cartridge.data.catalog.determineSwitchMode
import dev.cartridge.data.catalog.parseModelLink
import dev.cartridge.data.catalog.resolve
import dev.cartridge.data.modality.GgufHeaderInspector
import dev.cartridge.data.modality.detectModelModality
import dev.cartridge.data.catalogDestination
import dev.cartridge.data.installedCatalogIds
import dev.cartridge.data.MessageEntity
import dev.cartridge.data.ModelFiles
import dev.cartridge.data.RestoredSession
import dev.cartridge.data.SessionEntity
import dev.cartridge.data.SessionPreferences
import dev.cartridge.data.cartridgeDatabase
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

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val models = ModelFiles(application.filesDir, application.contentResolver)
    private val images = ChatImageStore(application.filesDir, application.contentResolver)
    private val sessions = SessionPreferences(application)
    private val gate = Mutex()
    private val conversations = ConversationStore(cartridgeDatabase(application).conversations(), application.filesDir)
    private var names: Map<String, String> = decodeCartridgeNames(sessions.readNames())
    private var activeSessionId: Long? = null
    private var runId = 0L
    private val webSearch = WebSearchRepository()
    private val artifactRegistry = LocalArtifactRegistry()
    private val downloader = ModelDownloader(HttpDownloadTransport(), viewModelScope)
    private val capabilityInstaller = CapabilityInstaller(HttpDownloadTransport(), viewModelScope, artifactRegistry)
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
            status = "正在恢复基座模型",
            names = names,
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
    private var activeBase: File? = null
    private var profileKey = "\u0000"
    private var profileTicket = 0

    @Volatile
    private var awaitingExternal = false

    val ui: StateFlow<ChatUiState> = uiState.asStateFlow()

    private val background = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            if (awaitingExternal) return
            webSearch.cancel()
            NativeEngine.cancel()
            viewModelScope.launch {
                gate.withLock {
                    runCatching { NativeEngine.releaseAll() }
                    uiState.update {
                        it.copy(
                            mountedId = null,
                            generating = false,
                            telemetry = it.telemetry.copy(cartridgeName = "Base", switchMs = -1),
                        )
                    }
                }
            }
        }
    }

    init {
        ProcessLifecycleOwner.get().lifecycle.addObserver(background)
        viewModelScope.launch(Dispatchers.IO) { gate.withLock { restoreSession() } }
        viewModelScope.launch {
            downloader.states.collect { downloads ->
                uiState.update {
                    it.copy(
                        downloads = downloads,
                        catalogReady = installedCatalogIds(getApplication<Application>().filesDir),
                    )
                }
                refreshCapabilities()
            }
        }
        viewModelScope.launch {
            capabilityInstaller.progress.collect { progress ->
                uiState.update { it.copy(capabilityInstall = progress) }
                if (progress?.done == true) {
                    refreshCapabilities()
                    val path = progress.adoptedPath
                    val sha = progress.adoptedSha256
                    if (path != null && sha != null) {
                        viewModelScope.launch(Dispatchers.IO) {
                            gate.withLock { adoptDownloaded(java.io.File(path), sha) }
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

    fun loadModel(uri: Uri) {
        if (uiState.value.busy) return
        uiState.update { it.copy(busy = true, error = "", status = "正在复制基座模型") }
        NativeEngine.cancel()
        generation?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                val previous = uiState.value
                val previousBase = activeBase
                val previousSelection = sessions.read().lastCartridgeId
                val previousMmproj = sessions.readMmproj()
                var candidate: File? = null
                var openingCandidate = false
                var keepCandidate = false
                try {
                    val dest = models.newBase(uri)
                    candidate = dest
                    models.copy(uri, dest) { copied ->
                        ensureActive()
                        uiState.update { it.copy(status = "正在复制基座模型  ${copied / (1024 * 1024)} MB") }
                    }
                    uiState.update { it.copy(status = "正在计算 SHA-256") }
                    val hash = models.checksum(dest)
                    ensureActive()
                    val cartridges = models.installedCartridges(hash)
                    uiState.update { it.copy(status = "正在映射基座模型") }
                    openingCandidate = true
                    prepareThreads()
                    loadNativeBase(dest.absolutePath)
                    ensureActive()
                    if (!sessions.saveBase(dest, hash)) {
                        if (previousBase != null) {
                            sessions.saveBase(previousBase, previous.modelSha256)
                            sessions.saveCartridge(previousSelection)
                        } else {
                            sessions.clear()
                        }
                        throw IllegalStateException("无法保存基座设置")
                    }
                    keepCandidate = true
                    sessions.saveMmproj(null)
                    models.removeProjection(previousMmproj)
                    showReady(RestoredSession(dest, hash, cartridges, null))
                    models.removeBase(previousBase)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    val recovered = !openingCandidate || (previousBase != null && runCatching {
                        prepareThreads()
                        loadNativeBase(previousBase.absolutePath)
                        models.projectionAt(previousMmproj)?.let { NativeEngine.loadMmproj(it.absolutePath) }
                        previous.cartridges.firstOrNull { it.manifest.id == previous.mountedId }
                            ?.let(::mountNative)
                    }.isSuccess)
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
                                telemetry = it.telemetry,
                            )
                        }
                        state.copy(busy = false, status = "", error = ex.message ?: "模型加载失败", names = names)
                    }
                } finally {
                    if (!keepCandidate) {
                        models.discardBase(candidate)
                    }
                }
            }
        }
    }

    private suspend fun restoreSession() {
        if (uiState.value.backend == InferenceBackend.VULKAN) {
            probeVulkanLocked()
        }
        val saved = sessions.read()
        try {
            val restored = models.restore(saved)
            if (restored == null) {
                sessions.clear()
                val error = if (saved.basePath.isNullOrBlank()) "" else "已保存的基座不可用，请在设置中重新选择"
                publishConversations()
                uiState.update { it.copy(busy = false, status = "", error = error) }
                refreshCapabilities()
                return
            }
            prepareThreads()
            loadNativeBase(restored.base.absolutePath)
            if (saved.basePath == null) sessions.saveBase(restored.base, restored.sha256)
            val mmproj = loadSavedMmproj()

            val cartridge = restored.lastCartridge
            val result = cartridge?.let { runCatching { mountNative(it) } }
            val elapsed = result?.getOrNull()
            if (saved.lastCartridgeId != null && elapsed == null) {
                if (result?.isFailure == true) NativeEngine.releaseAll()
                sessions.saveCartridge(null)
            }
            val cardError = if (saved.lastCartridgeId != null && elapsed == null) "上次的卡带不可用，已恢复纯基座" else ""
            val error = listOf(cardError, mmproj.second).filter { it.isNotEmpty() }.joinToString("\n")
            showReady(restored, elapsed, error, mmproj.first)
            openLatestLocked()
            refreshCapabilities()
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            runCatching { NativeEngine.release() }
            sessions.clear()
            uiState.update { it.copy(busy = false, status = "", error = "无法恢复基座，请在设置中重新选择") }
            refreshCapabilities()
        }
    }

    private fun showReady(
        restored: RestoredSession,
        elapsed: Long? = null,
        error: String = "",
        mmproj: File? = null,
    ) {
        activeBase = restored.base
        val mounted = restored.lastCartridge?.takeIf { elapsed != null }
        uiState.update {
            it.copy(
                modelReady = true,
                modelLabel = restored.base.name,
                modelSha256 = restored.sha256,
                cartridges = restored.cartridges,
                mountedId = mounted?.manifest?.id,
                messages = emptyList(),
                pendingImage = null,
                busy = false,
                status = "",
                error = error,
                names = names,
                mmprojReady = mmproj != null,
                mmprojLabel = mmproj?.name.orEmpty(),
                telemetry = it.telemetry.copy(
                    cartridgeName = labelOf(mounted),
                    switchMs = elapsed ?: -1,
                    tokensPerSecond = 0f,
                ),
            )
        }
    }

    fun importCartridge(uri: Uri) {
        val state = uiState.value
        if (state.busy) return
        val hash = state.modelSha256
        if (!state.modelReady || hash.isEmpty()) {
            uiState.update { it.copy(error = "先加载基座模型") }
            return
        }
        uiState.update { it.copy(busy = true, error = "", status = "正在读取卡带") }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                models.withCartridgeImport { archive ->
                    var unloadedActive = false
                    try {
                        val id = models.prepareCartridgeImport(uri, archive, hash)
                        uiState.value.cartridges.firstOrNull { it.manifest.id == id }?.let { previous ->
                            NativeEngine.unloadLora(previous.adapterPath)
                            unloadedActive = uiState.value.mountedId == previous.manifest.id
                        }
                        val installed = models.installCartridge(archive)
                        val elapsed = mountNative(installed)
                        val cartridges = uiState.value.cartridges.filterNot { it.manifest.id == installed.manifest.id } + installed
                        showSwitch(installed, elapsed, cartridges)
                    } catch (ex: Exception) {
                        if (ex is CancellationException) throw ex
                        if (unloadedActive) {
                            NativeEngine.releaseAll()
                            showSwitch(null, -1, models.installedCartridges(hash))
                        }
                        uiState.update { it.copy(busy = false, status = "", error = ex.message ?: "卡带导入失败") }
                    }
                }
            }
        }
    }

    fun refreshCapabilities() {
        val root = getApplication<Application>().filesDir
        val saved = sessions.read()
        val extra = if (saved.basePath != null && saved.baseSha256 != null) {
            listOf(saved.baseSha256 to java.io.File(saved.basePath))
        } else {
            emptyList()
        }
        artifactRegistry.scan(root, CapabilityCatalog.artifacts, extra)
        val plans = CapabilityCatalog.capabilities.associate { capability ->
            capability.id to resolve(capability, CapabilityCatalog.artifacts, artifactRegistry)
        }
        val active = sessions.readCapability()?.let(CapabilityCatalog::capability)
        uiState.update {
            it.copy(
                capabilityPlans = plans,
                mirrorPreference = sessions.readMirror(),
                capabilityPrompt = active?.defaultSystemPrompt.orEmpty(),
            )
        }
        scheduleModelProfile()
    }

    private fun scheduleModelProfile() {
        val key = listOf(activeBase?.absolutePath, uiState.value.modelSha256, uiState.value.mmprojReady).joinToString("|")
        if (key == profileKey) return
        profileKey = key
        val ticket = ++profileTicket
        val base = activeBase
        viewModelScope.launch(Dispatchers.IO) {
            val header = base?.takeIf { it.isFile }?.let { runCatching { GgufHeaderInspector.inspect(it) }.getOrNull() }
            if (ticket != profileTicket) return@launch
            uiState.update { state ->
                if (ticket != profileTicket) {
                    state
                } else {
                    state.copy(
                        modelProfile = detectModelModality(
                            header,
                            CapabilityCatalog.modalityForSha(state.modelSha256),
                            state.mmprojReady,
                        ),
                    )
                }
            }
        }
    }

    fun downloadPastedLink(raw: String) {
        val link = parseModelLink(raw)
        if (link == null) {
            uiState.update { it.copy(error = "请粘贴 ModelScope 或 Hugging Face 的 .gguf 文件链接") }
            return
        }
        val known = CapabilityCatalog.capabilityForLink(link.url)
        if (known != null) {
            installCapability(known.id)
            return
        }
        if (uiState.value.busy) return
        capabilityInstaller.installRemote(
            link,
            getApplication<Application>().filesDir,
            uiState.value.mirrorPreference,
        )
    }

    private fun adoptDownloaded(file: java.io.File, sha: String) {
        try {
            if (file.name.contains("mmproj", ignoreCase = true)) {
                if (!uiState.value.modelReady) {
                    uiState.update { it.copy(error = "先加载基座模型，再绑定视觉投影") }
                    return
                }
                NativeEngine.loadMmproj(file.absolutePath)
                sessions.saveMmproj(file.absolutePath)
                uiState.update { it.copy(mmprojReady = true, mmprojLabel = file.name, error = "") }
                scheduleModelProfile()
            } else {
                openLocalBase(file, sha)
            }
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            uiState.update { it.copy(error = ex.message ?: "导入下载模型失败") }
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
        capabilityInstaller.install(id, plan, getApplication<Application>().filesDir, uiState.value.mirrorPreference)
    }

    fun cancelCapabilityInstall() {
        capabilityInstaller.cancel()
    }

    fun activateCapability(id: String) {
        val capability = CapabilityCatalog.capability(id) ?: return
        val state = uiState.value
        if (capability.availability != ArtifactAvailability.READY || state.busy || state.generating) return
        refreshCapabilities()
        val plan = uiState.value.capabilityPlans[id] ?: return
        if (plan.missingArtifacts.isNotEmpty()) {
            uiState.update { it.copy(error = "请先获取这个能力") }
            return
        }
        val mode = determineSwitchMode(capability, CapabilityCatalog.artifacts, state.modelSha256)
        uiState.update {
            it.copy(
                busy = true,
                error = "",
                status = if (mode == SwitchMode.BASE_RELOAD) "正在切换模型…" else "",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    if (mode == SwitchMode.BASE_RELOAD) {
                        val base = CapabilityCatalog.artifact(capability.baseArtifactId)
                            ?: throw IllegalStateException("缺少基座")
                        val file = artifactRegistry.find(base.sha256)
                            ?: throw IllegalStateException("基座文件不在本地")
                        openLocalBase(file, base.sha256, keepCapability = true)
                    }
                    val cartridgeArtifact = capability.cartridgeArtifactId?.let(CapabilityCatalog::artifact)
                    if (cartridgeArtifact != null) {
                        val file = artifactRegistry.find(cartridgeArtifact.sha256)
                            ?: throw IllegalStateException("卡带文件不在本地")
                        val installed = models.installLocalCartridge(file, uiState.value.modelSha256)
                        val elapsed = mountNative(installed)
                        val cartridges = uiState.value.cartridges
                            .filterNot { it.manifest.id == installed.manifest.id } + installed
                        showSwitch(installed, elapsed, cartridges)
                    } else if (uiState.value.mountedId != null) {
                        val elapsed = mountNative(null)
                        showSwitch(null, elapsed)
                    }
                    val companion = capability.optionalMmprojArtifactId?.let(CapabilityCatalog::artifact)
                    val companionFile = companion?.let { artifactRegistry.find(it.sha256) }
                    if (companionFile != null) {
                        NativeEngine.loadMmproj(companionFile.absolutePath)
                        sessions.saveMmproj(companionFile.absolutePath)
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
                            telemetry = it.telemetry.copy(cartridgeName = capability.title),
                        )
                    }
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: "切换能力失败") }
                }
            }
        }
    }

    fun downloadCatalog(id: String) {
        val entry = CatalogRepository.catalog.find(id) ?: return
        val destination = catalogDestination(getApplication<Application>().filesDir, entry)
        downloader.download(entry.id, destination, entry.url, entry.sha256, entry.bytes)
    }

    fun cancelCatalog(id: String) {
        downloader.cancel(id)
    }

    fun mountCatalog(id: String) {
        val state = uiState.value
        if (state.busy || state.generating) return
        val entry = CatalogRepository.catalog.find(id) ?: return
        val file = catalogDestination(getApplication<Application>().filesDir, entry)
        if (!file.isFile) {
            uiState.update { it.copy(error = "请先下载") }
            return
        }
        if (entry.kind != CatalogKind.BASE && !state.modelReady) {
            uiState.update { it.copy(error = "先加载基座模型") }
            return
        }
        uiState.update { it.copy(busy = true, error = "", status = "正在校验 SHA-256") }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    if (!matchesCatalogHash(file, entry.sha256)) return@withLock
                    when (entry.kind) {
                        CatalogKind.BASE -> openLocalBase(file, entry.sha256)
                        CatalogKind.MMPROJ -> {
                            NativeEngine.loadMmproj(file.absolutePath)
                            sessions.saveMmproj(file.absolutePath)
                            uiState.update {
                                it.copy(busy = false, status = "", mmprojReady = true, mmprojLabel = file.name)
                            }
                        }
                        CatalogKind.CARTRIDGE -> {
                            val installed = models.installLocalCartridge(file, uiState.value.modelSha256)
                            val elapsed = mountNative(installed)
                            val cartridges = uiState.value.cartridges
                                .filterNot { it.manifest.id == installed.manifest.id } + installed
                            showSwitch(installed, elapsed, cartridges)
                        }
                    }
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: "挂载失败") }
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
                error = "SHA-256 不匹配，已删除损坏文件",
                catalogReady = installedCatalogIds(getApplication<Application>().filesDir),
            )
        }
        return false
    }

    private fun openLocalBase(file: File, hash: String, keepCapability: Boolean = false) {
        val previous = uiState.value
        val previousBase = activeBase
        val previousMmproj = sessions.readMmproj()
        try {
            prepareThreads()
            loadNativeBase(file.absolutePath)
            if (!sessions.saveBase(file, hash)) {
                throw IllegalStateException("无法保存基座设置")
            }
            sessions.saveMmproj(null)
            models.removeProjection(previousMmproj)
            showReady(RestoredSession(file, hash, models.installedCartridges(hash), null))
            if (!keepCapability) {
                sessions.saveCapability(null)
                uiState.update { it.copy(capabilityId = null, capabilityPrompt = "") }
            }
            if (previousBase != null && previousBase.absolutePath != file.absolutePath) {
                models.removeBase(previousBase)
            }
            uiState.update { it.copy(mmprojReady = false, mmprojLabel = "") }
            scheduleModelProfile()
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            val recovered = previousBase != null && previousBase.absolutePath != file.absolutePath && runCatching {
                prepareThreads()
                loadNativeBase(previousBase.absolutePath)
                models.projectionAt(previousMmproj)?.let { NativeEngine.loadMmproj(it.absolutePath) }
                previous.cartridges.firstOrNull { it.manifest.id == previous.mountedId }?.let(::mountNative)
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
                        telemetry = it.telemetry,
                    )
                }
                state.copy(busy = false, status = "", error = ex.message ?: "模型加载失败", names = names)
            }
        }
    }

    fun mount(id: String) = selectCartridge(id)

    fun eject() = selectCartridge(null)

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
        uiState.update { it.copy(busy = true, error = "", hint = "", status = "正在切换卡带") }
        NativeEngine.cancel()
        generation?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    val elapsed = mountNative(cartridge)
                    showSwitch(cartridge, elapsed)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: "切换失败") }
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
        uiState.update { it.copy(busy = true, error = "", status = "正在复制视觉投影") }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                val pending = models.projectionImport()
                try {
                    models.copy(uri, pending.partial)
                    NativeEngine.unloadMmproj()
                    val dest = pending.replace()
                    NativeEngine.loadMmproj(dest.absolutePath)
                    sessions.saveMmproj(dest.absolutePath)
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
                    sessions.saveMmproj(null)
                    uiState.update {
                        it.copy(
                            busy = false,
                            status = "",
                            mmprojReady = false,
                            mmprojLabel = "",
                            error = ex.message ?: "视觉投影加载失败",
                        )
                    }
                }
            }
        }
    }

    fun unloadMmproj() {
        val state = uiState.value
        if (!state.mmprojReady || state.busy) return
        uiState.update { it.copy(busy = true, error = "", status = "正在卸载视觉投影") }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    NativeEngine.unloadMmproj()
                    sessions.saveMmproj(null)
                    val path = uiState.value.pendingImage
                    uiState.update {
                        it.copy(busy = false, status = "", mmprojReady = false, mmprojLabel = "", pendingImage = null)
                    }
                    scheduleModelProfile()
                    path?.let(images::removePending)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: "卸载视觉投影失败") }
                }
            }
        }
    }

    fun newConversation() {
        if (uiState.value.busy) return
        runId++
        NativeEngine.cancel()
        generation?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                activeSessionId = null
                uiState.update {
                    it.copy(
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
        if (id == activeSessionId && !state.generating) return
        runId++
        NativeEngine.cancel()
        generation?.cancel()
        uiState.update { it.copy(busy = true, error = "", hint = "", status = "正在打开会话") }
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    val session = conversations.session(id)
                    if (session == null) {
                        uiState.update { it.copy(busy = false, status = "", error = "会话不存在") }
                        return@withLock
                    }
                    applySession(session)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: "无法打开会话") }
                }
            }
        }
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                conversations.deleteSession(id)
                if (activeSessionId == id) {
                    activeSessionId = null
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
                uiState.update { it.copy(error = ex.message ?: "图片处理失败") }
            }
        }
    }

    fun clearPendingImage() {
        val path = uiState.value.pendingImage ?: return
        uiState.update { it.copy(pendingImage = null) }
        viewModelScope.launch(Dispatchers.IO) { images.removePending(path) }
    }

    fun send() {
        val snapshot = uiState.value
        val text = snapshot.draft.trim()
        val image = snapshot.pendingImage
        if ((text.isEmpty() && image == null) || !snapshot.modelReady || snapshot.generating || snapshot.busy) return
        if (image != null && !snapshot.mmprojReady) {
            uiState.update { it.copy(error = "请先加载视觉投影") }
            return
        }
        val cartridge = snapshot.cartridges.firstOrNull { it.manifest.id == snapshot.mountedId }
        val storedImage = image?.let(images::keep)
        val history = snapshot.messages + ChatMessage("user", text, storedImage)
        val generationId = ++runId
        val opening = if (snapshot.webSearch && text.isNotBlank()) StatusSearching else StatusThinking
        uiState.update {
            it.copy(
                draft = "",
                pendingImage = null,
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
            gate.withLock {
                if (runId != generationId) return@withLock
                var assistantId = 0L
                var boundSession = activeSessionId
                var sourcesJson: String? = null
                try {
                    val now = System.currentTimeMillis()
                    val sessionId = ensureSession(snapshot.mountedId, text.ifBlank { "图片" }, now)
                    boundSession = sessionId
                    val relativeImage = storedImage?.let(images::relativePath)
                    conversations.insertMessage(
                        MessageEntity(
                            sessionId = sessionId,
                            role = "user",
                            content = text,
                            imagePath = relativeImage,
                            createdAt = now,
                        ),
                    )
                    assistantId = conversations.insertMessage(
                        MessageEntity(
                            sessionId = sessionId,
                            role = "assistant",
                            content = "",
                            imagePath = null,
                            createdAt = now + 1,
                        ),
                    )
                    conversations.touch(sessionId, now)
                    publishConversations()
                    val plan = planPrompt(
                        history.map { ContextMessage(it.role, it.text, it.imagePath) },
                        cartridge?.manifest?.systemPrompt?.takeIf { it.isNotBlank() }
                            ?: snapshot.capabilityPrompt,
                        maxChars = 1800,
                        maxRounds = 3,
                    )
                    val digest = if (snapshot.webSearch && text.isNotBlank()) {
                        lookupSearch(text, generationId) { scope.isActive }
                    } else {
                        null
                    }
                    if (runId != generationId || !scope.isActive) throw CancellationException()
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
                                    content.ifBlank { "请描述这张图片。" },
                                    digest,
                                    java.time.LocalDate.now().toString(),
                                )
                            } else if (!turn.imagePath.isNullOrBlank()) {
                                content = content.ifBlank { "请描述这张图片。" }
                            }
                            if (!turn.imagePath.isNullOrBlank()) {
                                content = "${NativeEngine.mediaMarker()}\n$content"
                            }
                        }
                        ChatMessage(turn.role, content)
                    }
                    val prompt = renderPrompt(promptTurns, plan.system)
                    val temperature = cartridge?.manifest?.sampling?.temperature ?: 0.8f
                    val topP = cartridge?.manifest?.sampling?.topP ?: 0.9f
                    if (plan.imagePath != null) {
                        NativeEngine.generateStreamWithImage(
                            prompt,
                            temperature,
                            topP,
                            512,
                            sessionId,
                            plan.system,
                            plan.imagePath,
                            object : NativeEngine.MediaCallback {
                                override fun onEncodingImage() {
                                    showPhase(generationId, StatusEncoding) { scope.isActive }
                                }

                                override fun onToken(piece: String): Boolean = appendToken(piece, scope.isActive && runId == generationId)
                            },
                        )
                    } else {
                        NativeEngine.generateStream(prompt, temperature, topP, 512, sessionId, plan.system) { piece ->
                            appendToken(piece, scope.isActive && runId == generationId)
                        }
                    }
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    if (runId == generationId) uiState.update { it.copy(error = ex.message ?: "生成失败") }
                } finally {
                    if (assistantId != 0L) {
                        val partial = uiState.value.messages.lastOrNull()?.takeIf { it.role == "assistant" }?.text.orEmpty()
                        runCatching { conversations.updateContent(assistantId, partial, sourcesJson) }
                        boundSession?.let { runCatching { conversations.touch(it, System.currentTimeMillis()) } }
                        runCatching { publishConversations() }
                    }
                    if (runId == generationId) uiState.update { it.copy(generating = false, status = "") }
                }
            }
        }
    }

    fun toggleWebSearch(): Boolean {
        val config = currentSearch()
        if (!config.ready) {
            uiState.update { it.copy(hint = "请先在设置中配置联网搜索") }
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
        uiState.update { it.copy(busy = true, status = "正在切换推理后端", error = "") }
        NativeEngine.cancel()
        generation?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            gate.withLock {
                try {
                    prepareThreads()
                    loadNativeBase(base.absolutePath)
                    val mmproj = loadSavedMmproj()
                    val mounted = cartridges.firstOrNull { it.manifest.id == mountedId }
                    val elapsed = mounted?.let { runCatching { mountNative(it) }.getOrNull() }
                    uiState.update {
                        it.copy(
                            busy = false,
                            status = "",
                            error = mmproj.second,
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
                    uiState.update { it.copy(busy = false, status = "", error = ex.message ?: "切换后端失败") }
                }
            }
        }
    }

    private fun loadNativeBase(path: String) {
        val backend = uiState.value.backend
        NativeEngine.setInferenceBackend(backend.nativeId)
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
                    hint = "Vulkan 加载失败，已回退至 CPU 模式",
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
                        uiState.update { it.copy(error = error.message ?: "线程设置失败") }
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
        webSearch.cancel()
        NativeEngine.cancel()
        Thread({ runCatching { NativeEngine.release() } }, "cartridge-release").start()
        super.onCleared()
    }

    private fun loadSavedMmproj(): Pair<File?, String> {
        val file = models.projectionAt(sessions.readMmproj())
        if (file == null) {
            if (sessions.readMmproj() != null) sessions.saveMmproj(null)
            return null to ""
        }
        return try {
            NativeEngine.loadMmproj(file.absolutePath)
            file to ""
        } catch (ex: Exception) {
            if (ex is CancellationException) throw ex
            runCatching { NativeEngine.unloadMmproj() }
            sessions.saveMmproj(null)
            null to "视觉投影无法加载，已保持纯文本"
        }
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
            uiState.update { if (runId == generationId) it.copy(hint = "联网搜索失败，已改为离线回答") else it }
            return null
        }
        return outcome.digest
    }

    private fun labelOf(cartridge: InstalledCartridge?): String =
        cartridge?.let { displayName(names[it.manifest.id], it.manifest.name) } ?: "Base"

    private suspend fun ensureSession(cartridgeId: String?, titleSource: String, now: Long): Long {
        activeSessionId?.let { existing ->
            uiState.update { it.copy(sessionId = existing) }
            return existing
        }
        val title = titleSource.trim().take(20).ifEmpty { "图片" }
        val id = conversations.insertSession(
            SessionEntity(title = title, cartridgeId = cartridgeId, updatedAt = now),
        )
        activeSessionId = id
        uiState.update { it.copy(sessionId = id) }
        return id
    }

    private suspend fun openLatestLocked() {
        val latest = conversations.latestSession()
        publishConversations()
        if (latest == null) return
        applySession(latest)
    }

    private suspend fun applySession(session: SessionEntity) {
        val messages = conversations.messages(session.id).map { entity ->
            ChatMessage(
                role = entity.role,
                text = entity.content,
                imagePath = images.resolve(entity.imagePath),
                sources = decodeSources(entity.sourcesJson),
            )
        }
        val installed = session.cartridgeId?.let { id ->
            uiState.value.cartridges.firstOrNull { it.manifest.id == id }
        }
        val missing = session.cartridgeId != null && installed == null
        val target = if (missing) null else installed
        val elapsed = if (uiState.value.mountedId != target?.manifest?.id) mountNative(target) else null
        if (elapsed != null) sessions.saveCartridge(target?.manifest?.id)
        activeSessionId = session.id
        uiState.update {
            it.copy(
                busy = false,
                status = "",
                hint = if (missing) "卡带已移除，已回到基座" else "",
                messages = messages,
                sessionId = session.id,
                pendingImage = null,
                generating = false,
                mountedId = target?.manifest?.id,
                telemetry = it.telemetry.copy(
                    cartridgeName = labelOf(target),
                    switchMs = elapsed ?: -1,
                    tokensPerSecond = 0f,
                ),
            )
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

    private fun appendToken(piece: String, alive: Boolean): Boolean {
        if (!alive) return false
        uiState.update { state ->
            val messages = state.messages.toMutableList()
            val last = messages.lastOrNull()
            if (last == null || last.role != "assistant") return@update state.copy(status = "")
            val firstToken = last.text.isEmpty()
            messages[messages.lastIndex] = last.copy(text = last.text + piece)
            val ttft = if (firstToken) {
                runCatching { NativeEngine.lastTtftMillis() }.getOrDefault(-1L)
            } else {
                state.telemetry.ttftMs
            }
            state.copy(messages = messages, status = "", telemetry = state.telemetry.copy(ttftMs = ttft))
        }
        return true
    }

    private fun mountNative(cartridge: InstalledCartridge?): Long = NativeEngine.switchCartridge(
        cartridge?.adapterPath.orEmpty(),
        cartridge?.manifest?.scale ?: 1f,
        cartridge?.grammarPath.orEmpty(),
    )

    private fun showSwitch(cartridge: InstalledCartridge?, elapsed: Long, cartridges: List<InstalledCartridge>? = null) {
        activeSessionId = null
        sessions.saveCartridge(cartridge?.manifest?.id)
        uiState.update { state ->
            state.copy(
                busy = false,
                status = "",
                cartridges = cartridges ?: state.cartridges,
                mountedId = cartridge?.manifest?.id,
                messages = emptyList(),
                pendingImage = null,
                sessionId = null,
                hint = "",
                telemetry = state.telemetry.copy(
                    cartridgeName = labelOf(cartridge),
                    switchMs = elapsed,
                    tokensPerSecond = 0f,
                ),
            )
        }
    }

    private fun renderPrompt(turns: List<ChatMessage>, system: String): String {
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
        return try {
            NativeEngine.applyChatTemplate(roles.toTypedArray(), contents.toTypedArray())
        } catch (_: RuntimeException) {
            buildString {
                for (index in roles.indices) {
                    append("<|im_start|>").append(roles[index]).append('\n')
                    append(contents[index].trim()).append("<|im_end|>\n")
                }
                append("<|im_start|>assistant\n")
            }
        }
    }
}
