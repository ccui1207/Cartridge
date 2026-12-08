package dev.cartridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.voice.RealtimeVoiceController
import dev.cartridge.ui.adaptive.MmprojGuide
import dev.cartridge.ui.adaptive.RealtimeVoiceStage
import dev.cartridge.ui.adaptive.modalityBadge
import dev.cartridge.ui.adaptive.showsImageCapture
import dev.cartridge.ui.adaptive.showsMmprojGuide
import dev.cartridge.ui.adaptive.showsVoiceStage
import dev.cartridge.cartridge.displayName
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.ui.catalog.ModelHubSheet
import dev.cartridge.ui.chat.CartridgePickerSheet
import dev.cartridge.ui.chat.Composer
import dev.cartridge.ui.chat.MicRoute
import dev.cartridge.ui.chat.ModelGate
import dev.cartridge.ui.chat.TitleBar
import dev.cartridge.ui.chat.VoiceModelSwitchSheet
import dev.cartridge.ui.chat.cartridgeBar
import dev.cartridge.ui.chat.installedVoiceModels
import dev.cartridge.ui.chat.micRoute
import dev.cartridge.ui.chat.modelCapsuleLabel
import dev.cartridge.ui.chat.Transcript
import dev.cartridge.ui.drawer.SessionDrawer
import dev.cartridge.ui.settings.RenameDialog
import dev.cartridge.ui.settings.SettingsSheet
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.theme.CartridgeTheme
import dev.cartridge.ui.theme.ModalScrim
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    state: ChatUiState,
    voice: RealtimeVoiceController,
    onRequestListening: () -> Unit,
    onPickModel: () -> Unit,
    onBeginTrial: () -> Unit,
    onApplyTrialExample: (String) -> Unit,
    onImportCartridge: () -> Unit,
    onMount: (String) -> Unit,
    onEject: () -> Unit,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRename: (String, String) -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
    onPickMmproj: () -> Unit,
    onUnloadMmproj: () -> Unit,
    onNewConversation: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onDeleteConversation: (Long) -> Unit,
    onToggleSearch: () -> Boolean,
    onSaveSearch: (String, String, String) -> Unit,
    onSelectThreads: (Int) -> Unit,
    onSelectBackend: (InferenceBackend) -> Unit,
    onProbeVulkan: () -> Unit,
    onDownloadCatalog: (String) -> Unit,
    onCancelCatalog: (String) -> Unit,
    onMountCatalog: (String) -> Unit,
    onInstallCapability: (String) -> Unit,
    onActivateCapability: (String) -> Unit,
    onCancelCapabilityInstall: () -> Unit,
    onSelectMirror: (MirrorPreference) -> Unit,
    onResolveModelLink: (String) -> Unit,
    onDownloadResolvedModel: (String, Boolean) -> Unit,
    onDeleteCartridge: (String) -> Unit,
) {
    CartridgeTheme {
        val colors = cartridgeColors()
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        var settingsOpen by rememberSaveable { mutableStateOf(false) }
        var hubOpen by rememberSaveable { mutableStateOf(false) }
        var hubImportVoice by rememberSaveable { mutableStateOf(false) }
        var cartridgeOpen by rememberSaveable { mutableStateOf(false) }
        var voiceSwitchOpen by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(settingsOpen) {
            if (settingsOpen) onProbeVulkan()
        }
        var renameId by rememberSaveable { mutableStateOf<String?>(null) }
        var voiceOverride by rememberSaveable(state.modelSha256) { mutableStateOf<Boolean?>(null) }
        val voiceVisible = state.modelReady && (voiceOverride ?: showsVoiceStage(state.modelProfile))
        LaunchedEffect(state.busy) {
            if (state.busy) voice.stop()
        }
        val badge = if (state.modelReady) modalityBadge(state.modelProfile.modality) else null
        val visionPlan = state.capabilityPlans["vision"]
        val offerMmprojDownload = showsMmprojGuide(state.modelProfile) &&
            visionPlan?.reusedArtifacts?.any { it.type == ArtifactType.BASE_MODEL } == true &&
            visionPlan.missingArtifacts.any { it.type == ArtifactType.MMPROJ }
        ModalNavigationDrawer(
            drawerState = drawerState,
            scrimColor = ModalScrim,
            drawerContent = {
                SessionDrawer(
                    state = state,
                    onNewConversation = {
                        voice.stop()
                        scope.launch { drawerState.close() }
                        onNewConversation()
                    },
                    onOpenConversation = { id ->
                        voice.stop()
                        scope.launch { drawerState.close() }
                        onOpenConversation(id)
                    },
                    onDeleteConversation = onDeleteConversation,
                )
            },
        ) {
            Scaffold(
                containerColor = colors.canvas,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
            ) { _ ->
                if (voiceVisible) {
                    DisposableEffect(voice) { onDispose { voice.stop() } }
                    RealtimeVoiceStage(
                        controller = voice,
                        modelLabel = state.modelLabel,
                        messages = state.messages,
                        onRequestListening = onRequestListening,
                        onReturnToText = { voiceOverride = false },
                        onSwitchModel = { voiceSwitchOpen = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    val mounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
                    val strip = cartridgeBar(
                        modelReady = state.modelReady,
                        mountedName = mounted?.let {
                            displayName(state.names[it.manifest.id].orEmpty(), it.manifest.name)
                        },
                    )
                    TitleBar(
                        capsuleLabel = modelCapsuleLabel(state.modelReady, state.modelLabel),
                        modalityBadge = badge,
                        cartridgeLabel = strip.label.takeIf { strip.visible },
                        onCartridge = { cartridgeOpen = true },
                        onMic = {
                            when (micRoute(state.modelReady, state.modelProfile.modality)) {
                                MicRoute.ENTER_STAGE -> if (!state.busy) voiceOverride = true
                                MicRoute.IMPORT_VOICE_MODEL -> voiceSwitchOpen = true
                            }
                        },
                        onMenu = { scope.launch { drawerState.open() } },
                        onSettings = { settingsOpen = true },
                        onCapabilities = {
                            hubImportVoice = false
                            hubOpen = true
                        },
                    )
                    val notice = state.status.takeIf { it.isNotEmpty() && it !in LiveStatus }
                    val notes = listOfNotNull(
                        notice?.let { colors.muted to it },
                        state.hint.takeIf { it.isNotEmpty() }?.let { colors.muted to it },
                        state.error.takeIf { it.isNotEmpty() }?.let { colors.danger to it },
                    )
                    if (notes.isNotEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            notes.forEach { (color, line) ->
                                Text(
                                    text = line,
                                    color = color,
                                    fontFamily = if (color == colors.danger) FontFamily.Default else FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (!state.modelReady) {
                        ModelGate(state, Modifier.weight(1f), onPickModel, onBeginTrial)
                    } else {
                        if (showsMmprojGuide(state.modelProfile)) {
                            MmprojGuide(
                                offerDownload = offerMmprojDownload,
                                onDownload = { onInstallCapability("vision") },
                                onBind = onPickMmproj,
                            )
                        }
                        Transcript(state, Modifier.weight(1f)) { prompt ->
                            onDraft(prompt)
                            onSend()
                        }
                        if (dev.cartridge.ui.trial.showsTrialTasks(state.modelReady, state.modelSha256)) {
                            val mounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
                            dev.cartridge.ui.trial.TrialTaskBar(
                                modeLabel = dev.cartridge.ui.trial.trialModeLabel(
                                    mounted?.let { displayName(state.names[it.manifest.id].orEmpty(), it.manifest.name) },
                                ),
                                onExample = onApplyTrialExample,
                            )
                        }
                        Composer(
                            state,
                            onDraft,
                            onSend,
                            onStop,
                            onPickImage,
                            onClearImage,
                            imageEnabled = showsImageCapture(state.modelProfile),
                        )
                    }
                }
            }
            if (settingsOpen) {
                SettingsSheet(
                    state = state,
                    onDismiss = { settingsOpen = false },
                    onSaveSearch = onSaveSearch,
                    onSelectThreads = onSelectThreads,
                    onSelectBackend = onSelectBackend,
                    onToggleSearch = onToggleSearch,
                )
            }
            if (hubOpen) {
                ModelHubSheet(
                    state = state,
                    onDismiss = { hubOpen = false },
                    onPickModel = {
                        hubOpen = false
                        onPickModel()
                    },
                    onPickMmproj = {
                        hubOpen = false
                        onPickMmproj()
                    },
                    onUnloadMmproj = onUnloadMmproj,
                    onSelectMirror = onSelectMirror,
                    onCancelCapabilityInstall = onCancelCapabilityInstall,
                    onResolveModelLink = onResolveModelLink,
                    onDownloadResolvedModel = onDownloadResolvedModel,
                    expandImport = hubImportVoice,
                )
            }
            if (cartridgeOpen) {
                CartridgePickerSheet(
                    cartridges = state.cartridges,
                    names = state.names,
                    mountedId = state.mountedId,
                    busy = state.busy || state.generating,
                    onDismiss = { cartridgeOpen = false },
                    onMount = {
                        voice.stop()
                        onMount(it)
                    },
                    onEject = {
                        voice.stop()
                        onEject()
                    },
                    onDelete = onDeleteCartridge,
                    onImport = {
                        cartridgeOpen = false
                        onImportCartridge()
                    },
                    onRename = { renameId = it },
                )
            }
            if (voiceSwitchOpen) {
                VoiceModelSwitchSheet(
                    installed = installedVoiceModels(CapabilityCatalog.capabilities, state.capabilityPlans),
                    onDismiss = { voiceSwitchOpen = false },
                    onUseInstalled = { id ->
                        voiceSwitchOpen = false
                        onActivateCapability(id)
                        voiceOverride = true
                    },
                    onImportLocal = {
                        voiceSwitchOpen = false
                        onPickModel()
                    },
                    onOpenHub = {
                        voiceSwitchOpen = false
                        hubImportVoice = true
                        hubOpen = true
                    },
                )
            }
            if (renameId != null) {
                RenameDialog(
                    state = state,
                    renameId = renameId,
                    onDismiss = { renameId = null },
                    onRename = { id, name ->
                        onRename(id, name)
                        renameId = null
                    },
                )
            }
        }
    }
}
