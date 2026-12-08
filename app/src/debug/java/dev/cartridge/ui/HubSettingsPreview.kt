package dev.cartridge.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.cartridge.cartridge.CartridgeManifest
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.SamplingSpec
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.catalog.CapabilityInstallStatus
import dev.cartridge.data.catalog.DependencyPlan
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.download.CapabilityInstallProgress
import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.ModelModality
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.catalog.CapabilityHub
import dev.cartridge.ui.catalog.DeviceMemorySnapshot
import dev.cartridge.engine.vulkanOptionEnabled
import dev.cartridge.ui.chat.CartridgePickerSheet
import dev.cartridge.ui.chat.TitleBar
import dev.cartridge.ui.chat.VoiceModelSwitchSheet
import dev.cartridge.ui.chat.cartridgeBar
import dev.cartridge.ui.chat.modelCapsuleLabel
import dev.cartridge.ui.settings.AssistantSettings
import dev.cartridge.ui.settings.InferenceEngineSettings
import dev.cartridge.ui.settings.resolveSettingsControlsState
import dev.cartridge.ui.theme.CartridgeTheme
import dev.cartridge.ui.theme.cartridgeColors

private const val GIB = 1024L * 1024L * 1024L

private val PreviewMemory = DeviceMemorySnapshot(totalMemBytes = 12L * GIB, availMemBytes = 5L * GIB)

@Preview(name = "Hub Collapsed Light", showBackground = true, widthDp = 390, heightDp = 1100)
@Preview(name = "Hub Collapsed Dark", showBackground = true, widthDp = 390, heightDp = 1100, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HubCollapsedPreview() {
    HubFrame {
        CapabilityHub(
            state = hubState(activeId = "daily-chat"),
            onCancel = {},
            onResolveLink = {},
            onDownloadModel = { _, _ -> },
            deviceMemory = PreviewMemory,
        )
    }
}

@Preview(name = "Hub Expanded Light", showBackground = true, widthDp = 390, heightDp = 1200)
@Preview(name = "Hub Expanded Dark", showBackground = true, widthDp = 390, heightDp = 1200, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HubExpandedPreview() {
    HubFrame {
        CapabilityHub(
            state = hubState(partialId = "vision"),
            onCancel = {},
            onResolveLink = {},
            onDownloadModel = { _, _ -> },
            deviceMemory = PreviewMemory,
        )
    }
}

@Preview(name = "Hub Downloading Light", showBackground = true, widthDp = 390, heightDp = 1200)
@Preview(name = "Hub Downloading Dark", showBackground = true, widthDp = 390, heightDp = 1200, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HubDownloadingPreview() {
    HubFrame {
        CapabilityHub(
            state = hubState(partialId = "vision").copy(
                capabilityInstall = CapabilityInstallProgress(
                    capabilityId = "vision",
                    index = 1,
                    total = 2,
                    percent = 42,
                    mirrorLabel = "魔搭",
                    bytesPerSecond = 3_355_443L,
                ),
            ),
            onCancel = {},
            onResolveLink = {},
            onDownloadModel = { _, _ -> },
            deviceMemory = PreviewMemory,
        )
    }
}

@Preview(name = "Hub Tech Light", showBackground = true, widthDp = 390, heightDp = 1200)
@Preview(name = "Hub Tech Dark", showBackground = true, widthDp = 390, heightDp = 1200, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HubTechDetailsPreview() {
    HubFrame {
        CapabilityHub(
            state = hubState(activeId = "daily-chat"),
            onCancel = {},
            onResolveLink = {},
            onDownloadModel = { _, _ -> },
            deviceMemory = PreviewMemory,
        )
    }
}

@Preview(name = "Settings Light", showBackground = true, widthDp = 390, heightDp = 1280)
@Preview(name = "Settings Dark", showBackground = true, widthDp = 390, heightDp = 1280, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SettingsSectionsPreview() {
    SettingsFrame(settingsState())
}

@Preview(name = "Settings Locked Light", showBackground = true, widthDp = 390, heightDp = 1280)
@Preview(name = "Settings Locked Dark", showBackground = true, widthDp = 390, heightDp = 1280, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SettingsLockedPreview() {
    SettingsFrame(settingsState().copy(generating = true, vulkanBuilt = true, vulkanAvailable = true, vulkanDeviceName = "Adreno"))
}

@Composable
private fun SettingsFrame(state: ChatUiState) {
    val controls = resolveSettingsControlsState(
        isGenerating = state.generating,
        isReloading = state.busy,
        vulkanAvailable = vulkanOptionEnabled(state.vulkanBuilt, state.vulkanAvailable),
        webSearch = state.webSearch,
        mirror = state.mirrorPreference,
    )
    HubFrame {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            InferenceEngineSettings(state, controls, onSelectThreads = {}, onSelectBackend = {})
            AssistantSettings(state, controls, onSaveSearch = { _, _, _ -> }, onToggleSearch = { false })
        }
    }
}

@Composable
private fun HubFrame(content: @Composable () -> Unit) {
    CartridgeTheme {
        Box(Modifier.background(cartridgeColors().canvas).padding(16.dp)) {
            content()
        }
    }
}

private fun hubState(activeId: String? = null, partialId: String? = null): ChatUiState {
    val base = CapabilityCatalog.artifact("qwen25-3b-q4km")
    return ChatUiState(
        modelReady = true,
        modelLabel = base?.fileName ?: "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
        modelSha256 = base?.sha256.orEmpty(),
        modelBytes = base?.sizeBytes ?: 0L,
        capabilityId = activeId,
        capabilityPlans = previewPlans(activeId, partialId),
        cartridges = listOf(previewCartridge()),
        mountedId = "notes",
        names = mapOf("notes" to "笔记"),
        modelProfile = DetectedModelProfile(
            modality = ModelModality.TEXT,
            architecture = "qwen2",
            requiresCompanionMmproj = false,
            hasCompanionMmproj = false,
            detectionSource = "preview",
        ),
        nThreads = 4,
        mirrorPreference = MirrorPreference.AUTO,
    )
}

private fun previewPlans(activeId: String?, partialId: String?): Map<String, DependencyPlan> {
    return CapabilityCatalog.capabilities.associate { capability ->
        val artifacts = listOfNotNull(
            CapabilityCatalog.artifact(capability.baseArtifactId),
            capability.optionalMmprojArtifactId?.let { CapabilityCatalog.artifact(it) },
        )
        val status = when (capability.id) {
            activeId -> CapabilityInstallStatus.INSTALLED
            partialId -> CapabilityInstallStatus.PARTIAL_REUSE
            else -> CapabilityInstallStatus.NOT_INSTALLED
        }
        val reused = when (status) {
            CapabilityInstallStatus.INSTALLED -> artifacts
            CapabilityInstallStatus.PARTIAL_REUSE -> artifacts.take(1)
            CapabilityInstallStatus.NOT_INSTALLED -> emptyList()
        }
        val missing = artifacts.filter { artifact -> reused.none { it.id == artifact.id } }
        capability.id to DependencyPlan(
            requiredArtifacts = artifacts,
            reusedArtifacts = reused,
            missingArtifacts = missing,
            totalDownloadBytes = missing.sumOf { it.sizeBytes.coerceAtLeast(0L) },
            status = status,
        )
    }
}

private fun settingsState(): ChatUiState {
    val base = CapabilityCatalog.artifact("qwen25-3b-q4km")
    return ChatUiState(
        modelReady = true,
        modelLabel = base?.fileName ?: "qwen2.5-3b-instruct-q4_k_m.gguf",
        modelSha256 = base?.sha256 ?: "a".repeat(64),
        modelBytes = base?.sizeBytes ?: 0L,
        mmprojReady = true,
        mmprojLabel = "mmproj-Qwen2.5-VL-3B.gguf",
        nThreads = 6,
        backend = InferenceBackend.CPU,
        vulkanBuilt = false,
        vulkanAvailable = false,
        mirrorPreference = MirrorPreference.MODELSCOPE_FIRST,
        webSearch = true,
        searchProvider = "tavily",
        cartridges = listOf(previewCartridge()),
        names = mapOf("notes" to "笔记"),
    )
}

@Preview(name = "Start Empty Light", showBackground = true, widthDp = 390, heightDp = 160)
@Preview(name = "Start Empty Dark", showBackground = true, widthDp = 390, heightDp = 160, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun StartEmptyPreview() {
    HubFrame {
        TitleBar(
            capsuleLabel = modelCapsuleLabel(false, ""),
            modalityBadge = null,
            cartridgeLabel = null,
            onCartridge = {},
            onMic = {},
            onMenu = {},
            onSettings = {},
            onCapabilities = {},
        )
    }
}

@Preview(name = "Start Loaded Light", showBackground = true, widthDp = 390, heightDp = 200)
@Preview(name = "Start Loaded Dark", showBackground = true, widthDp = 390, heightDp = 200, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun StartLoadedPreview() {
    val strip = cartridgeBar(true, "hello")
    HubFrame {
        TitleBar(
            capsuleLabel = modelCapsuleLabel(true, "base.gguf"),
            modalityBadge = "TEXT",
            cartridgeLabel = strip.label,
            onCartridge = {},
            onMic = {},
            onMenu = {},
            onSettings = {},
            onCapabilities = {},
        )
    }
}

@Preview(name = "Cartridge Picker Light", showBackground = true, widthDp = 390, heightDp = 520)
@Preview(name = "Cartridge Picker Dark", showBackground = true, widthDp = 390, heightDp = 520, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CartridgePickerPreview() {
    CartridgeTheme {
        CartridgePickerSheet(
            cartridges = listOf(previewCartridge()),
            names = mapOf("notes" to "笔记"),
            mountedId = "notes",
            busy = false,
            onDismiss = {},
            onMount = {},
            onEject = {},
            onDelete = {},
            onImport = {},
            onRename = {},
        )
    }
}

@Preview(name = "Voice Switch Light", showBackground = true, widthDp = 390, heightDp = 420)
@Preview(name = "Voice Switch Dark", showBackground = true, widthDp = 390, heightDp = 420, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceSwitchPreview() {
    CartridgeTheme {
        VoiceModelSwitchSheet(
            installed = emptyList(),
            onDismiss = {},
            onUseInstalled = {},
            onImportLocal = {},
            onOpenHub = {},
        )
    }
}

private fun previewCartridge() = InstalledCartridge(
    manifest = CartridgeManifest(
        id = "notes",
        name = "笔记",
        version = "1.0",
        baseModelSha256 = "ab".repeat(32),
        adapterFile = "adapter.gguf",
        scale = 1f,
        systemPrompt = "",
        sampling = SamplingSpec(temperature = 0.7f, topP = 0.9f),
        grammarFile = null,
    ),
    adapterPath = "/preview/adapter.gguf",
    grammarPath = null,
)
