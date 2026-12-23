package dev.cartridge.ui

import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.context.PromptTemplate
import dev.cartridge.data.catalog.DependencyPlan
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.catalog.RemoteRepoResult
import dev.cartridge.data.download.CapabilityInstallProgress
import dev.cartridge.data.download.DownloadStatus
import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.ModelImportReport
import dev.cartridge.data.modality.ModelModality
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.localized
import dev.cartridge.search.SourceLink
import dev.cartridge.ui.adaptive.ChatShell
import dev.cartridge.ui.adaptive.chatShell
import dev.cartridge.ui.adaptive.showsImageCapture

internal val StatusSearching = localized("正在联网搜索…", "Searching the web…")
internal val StatusEncoding = localized("正在编码图片…", "Encoding image…")
internal val StatusThinking = localized("思考中…", "Thinking…")

internal val LiveStatus = setOf(StatusSearching, StatusEncoding, StatusThinking)

data class ChatMessage(
    val role: String,
    val text: String,
    val imagePath: String? = null,
    val sources: List<SourceLink> = emptyList(),
    val trialTaskId: String? = null,
)

data class Telemetry(
    val cartridgeName: String = "Base",
    val switchMs: Long = -1,
    val ttftMs: Long = -1,
    val tokensPerSecond: Float = 0f,
    val memoryMb: Float = -1f,
    val backendLabel: String = InferenceBackend.CPU.shortLabel,
    val anonMb: Float = -1f,
    val modelBytes: Long = 0L,
    val cacheBudgetMb: Float = 0f,
    val cacheUsedMb: Float = 0f,
    val cacheHitRate: Float = -1f,
    val flashMbPerTok: Float = -1f,
    val expertCacheActive: Boolean = false,
    val loadMode: String = "",
)

data class ConversationListItem(
    val id: Long,
    val title: String,
    val cartridgeId: String?,
    val updatedAt: Long,
)

/** One base model that was loaded before and can be mapped again from the model hub. */
data class LibraryModel(
    val sha256: String,
    val label: String,
    val path: String,
    val bytes: Long,
    val available: Boolean,
)

data class RemoteImportState(
    val loading: Boolean = false,
    val result: RemoteRepoResult? = null,
    val reusedHashes: Set<String> = emptySet(),
    val error: String? = null,
)

data class ChatUiState(
    val modelLabel: String = "",
    val modelSha256: String = "",
    val modelBytes: Long = 0,
    val modelReady: Boolean = false,
    /** Non-null while the import confirmation dialog is open. */
    val pendingImport: ModelImportReport? = null,
    /** True while the app is mapping the restored base at launch, before the gate decision. */
    val restoringBase: Boolean = false,
    val status: String = "",
    val error: String = "",
    val cartridges: List<InstalledCartridge> = emptyList(),
    val mountedId: String? = null,
    val library: List<LibraryModel> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val draft: String = "",
    val generating: Boolean = false,
    val busy: Boolean = false,
    val names: Map<String, String> = emptyMap(),
    val mmprojReady: Boolean = false,
    val mmprojLabel: String = "",
    val pendingImage: String? = null,
    val webSearch: Boolean = false,
    val searchProvider: String = "tavily",
    val tavilyKey: String = "",
    val searxngUrl: String = "",
    val sessionId: Long? = null,
    val conversations: List<ConversationListItem> = emptyList(),
    val hint: String = "",
    val nThreads: Int = 4,
    val backend: InferenceBackend = InferenceBackend.CPU,
    val vulkanBuilt: Boolean = false,
    val vulkanAvailable: Boolean = false,
    val vulkanDeviceName: String = "",
    val downloads: Map<String, DownloadStatus> = emptyMap(),
    val capabilityId: String? = null,
    val capabilityPrompt: String = "",
    /** Manual prompt format for the active model; AUTO uses the model template then a guess. */
    val promptTemplate: PromptTemplate = PromptTemplate.AUTO,
    /** Effective llama_context window for the active model. */
    val contextTokens: Int = 2048,
    val contextAuto: Boolean = true,
    val temperature: Float = 0.8f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val maxTokens: Int = 512,
    val mirrorPreference: MirrorPreference = MirrorPreference.AUTO,
    val capabilityPlans: Map<String, DependencyPlan> = emptyMap(),
    val capabilityInstall: CapabilityInstallProgress? = null,
    val remoteImport: RemoteImportState = RemoteImportState(),
    val modelProfile: DetectedModelProfile = DetectedModelProfile(
        modality = ModelModality.TEXT,
        architecture = null,
        requiresCompanionMmproj = false,
        hasCompanionMmproj = false,
        detectionSource = "",
    ),
    val telemetry: Telemetry = Telemetry(),
)

internal val ChatUiState.mountedCard: InstalledCartridge?
    get() = mountedId?.let { id -> cartridges.firstOrNull { it.manifest.id == id } }

internal val ChatUiState.shell: ChatShell
    get() = chatShell(modelProfile, mountedCard?.manifest)

internal val ChatUiState.canAttachImage: Boolean
    get() = modelReady && mmprojReady && showsImageCapture(modelProfile)
