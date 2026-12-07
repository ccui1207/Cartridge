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
) {
    CartridgeTheme {
        val colors = cartridgeColors()
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        var settingsOpen by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(settingsOpen) {
            if (settingsOpen) onProbeVulkan()
        }
        var renameId by rememberSaveable { mutableStateOf<String?>(null) }
        ModalNavigationDrawer(
            drawerState = drawerState,
            scrimColor = Color.Black.copy(alpha = 0.32f),
            drawerContent = {
                SessionDrawer(
                    state = state,
                    onNewConversation = {
                        scope.launch { drawerState.close() }
                        onNewConversation()
                    },
                    onOpenConversation = { id ->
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
                        onMenu = { scope.launch { drawerState.open() } },
                        onSettings = { settingsOpen = true },
                    )
                    TelemetryBar(state.telemetry, Modifier.padding(horizontal = 16.dp))
                    if (state.modelReady) {
                        CartridgeRow(
                            state = state,
                            onImportCartridge = onImportCartridge,
                            onMount = onMount,
                            onEject = onEject,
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
                    } else {
                        Transcript(state, Modifier.weight(1f))
                        Composer(state, onDraft, onSend, onStop, onPickImage, onClearImage) {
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
