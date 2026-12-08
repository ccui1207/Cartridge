package dev.cartridge.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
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
import dev.cartridge.ui.chat.CartridgeRow
import dev.cartridge.ui.chat.Composer
import dev.cartridge.ui.chat.ModelGate
import dev.cartridge.ui.chat.TelemetryBar
import dev.cartridge.ui.chat.TitleBar
import dev.cartridge.ui.chat.Transcript
import dev.cartridge.ui.drawer.SessionDrawer
import dev.cartridge.ui.settings.RenameDialog
import dev.cartridge.ui.settings.SettingsSheet
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.theme.CartridgeTheme
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    state: ChatUiState,
    voice: RealtimeVoiceController,
    onRequestListening: () -> Unit,
    onPickModel: () -> Unit,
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
) {
    CartridgeTheme {
        val colors = cartridgeColors()
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        var settingsOpen by rememberSaveable { mutableStateOf(false) }
        var openCapabilities by rememberSaveable { mutableStateOf(false) }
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
            scrimColor = Color.Black.copy(alpha = 0.32f),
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
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    TitleBar(
                        modelLabel = if (state.modelReady) state.modelLabel else "",
                        modalityBadge = badge,
                        voiceActive = voiceVisible,
                        onToggleVoice = if (state.modelReady && !state.busy) {
                            { voiceOverride = !voiceVisible }
                        } else null,
                        onMenu = { scope.launch { drawerState.open() } },
                        onSettings = {
                            openCapabilities = false
                            settingsOpen = true
                        },
                        onCapabilities = {
                            openCapabilities = true
                            settingsOpen = true
                        },
                    )
                    TelemetryBar(state.telemetry, Modifier.padding(horizontal = 16.dp))
                    if (state.modelReady) {
                        CartridgeRow(
                            state = state,
                            onImportCartridge = onImportCartridge,
                            onMount = { voice.stop(); onMount(it) },
                            onEject = { voice.stop(); onEject() },
                            onRename = { renameId = it },
                        )
                    }
                    val notice = state.status.takeIf { it.isNotEmpty() && it !in LiveStatus }
                    if (state.modelReady && notice != null) {
                        Text(
                            text = notice,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                            color = colors.muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                    }
                    if (state.hint.isNotEmpty()) {
                        Text(
                            text = state.hint,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            color = colors.muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                    }
                    if (state.error.isNotEmpty()) {
                        Text(
                            text = state.error,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            color = colors.ink,
                            fontSize = 13.sp,
                        )
                    }
                    if (!state.modelReady) {
                        ModelGate(state, Modifier.weight(1f))
                    } else if (voiceVisible) {
                        DisposableEffect(voice) { onDispose { voice.stop() } }
                        RealtimeVoiceStage(
                            voice, Modifier.weight(1f), onRequestListening,
                            onReturnToText = { voiceOverride = false },
                        ) {
                            Transcript(state, Modifier.fillMaxSize())
                        }
                        Composer(
                            state, onDraft, { voice.stop(); onSend() }, { voice.stop(); onStop() },
                            onPickImage, onClearImage, imageEnabled = false,
                        ) {
                            if (!onToggleSearch()) settingsOpen = true
                        }
                    } else {
                        if (showsMmprojGuide(state.modelProfile)) {
                            MmprojGuide(
                                offerDownload = offerMmprojDownload,
                                onDownload = { onInstallCapability("vision") },
                                onBind = onPickMmproj,
                            )
                        }
                        Transcript(state, Modifier.weight(1f))
                        Composer(
                            state,
                            onDraft,
                            onSend,
                            onStop,
                            onPickImage,
                            onClearImage,
                            imageEnabled = showsImageCapture(state.modelProfile),
                        ) {
                            if (!onToggleSearch()) settingsOpen = true
                        }
                    }
                }
            }
            if (settingsOpen) {
                SettingsSheet(
                    state = state,
                    onDismiss = { settingsOpen = false },
                    onPickModel = {
                        settingsOpen = false
                        onPickModel()
                    },
                    onPickMmproj = {
                        settingsOpen = false
                        onPickMmproj()
                    },
                    onImportCartridge = {
                        settingsOpen = false
                        onImportCartridge()
                    },
                    onUnloadMmproj = onUnloadMmproj,
                    onStartRename = { renameId = it },
                    onSaveSearch = onSaveSearch,
                    onSelectThreads = onSelectThreads,
                    onSelectBackend = onSelectBackend,
                    onDownloadCatalog = onDownloadCatalog,
                    onCancelCatalog = onCancelCatalog,
                    onMountCatalog = onMountCatalog,
                    onInstallCapability = onInstallCapability,
                    onActivateCapability = onActivateCapability,
                    onCancelCapabilityInstall = onCancelCapabilityInstall,
                    onSelectMirror = onSelectMirror,
                    onResolveModelLink = onResolveModelLink,
                    onDownloadResolvedModel = onDownloadResolvedModel,
                    startOnCapabilities = openCapabilities,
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
