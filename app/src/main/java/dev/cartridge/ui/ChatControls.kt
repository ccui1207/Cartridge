package dev.cartridge.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.catalog.ModelHubSheet
import dev.cartridge.ui.chat.CartridgePickerSheet
import dev.cartridge.ui.settings.RenameDialog
import dev.cartridge.ui.settings.SettingsSheet

@Composable
internal fun ChatControls(
    tab: ControlTab,
    state: ChatUiState,
    actions: ChatActions,
    onNavigate: (ControlTab?) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val models = actions.models
    val settings = actions.settings
    val cartridges = actions.cartridges
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(tab, state.modelReady) {
        if (tab == ControlTab.ENGINE) settings.onProbeVulkan()
        if (tab == ControlTab.CARTRIDGES && !state.modelReady) onNavigate(ControlTab.MODELS)
    }

    // File pickers and switches return to the main screen. Management actions stay in the panel.
    fun closeThen(action: () -> Unit) {
        onNavigate(null)
        action()
    }

    TopControlPanel(
        tab = tab,
        allowBlur = !state.generating && !state.busy && state.backend == InferenceBackend.CPU,
        onSelect = onNavigate,
        onDismiss = { onNavigate(null) },
    ) {
        when (tab) {
            ControlTab.OVERVIEW -> ControlOverview(state) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onNavigate(it)
            }
            ControlTab.ENGINE, ControlTab.SETTINGS -> SettingsSheet(
                engineOnly = tab == ControlTab.ENGINE,
                state = state,
                onSaveSearch = settings.onSaveSearch,
                onSelectThreads = settings.onSelectThreads,
                onSelectBackend = settings.onSelectBackend,
                tuning = settings.tuning,
                onToggleSearch = settings.onToggleSearch,
            )
            ControlTab.MODELS -> ModelHubSheet(
                state = state,
                onActivate = { id -> closeThen { models.onActivateCapability(id) } },
                onPickModel = { closeThen(models.onPickModel) },
                onPickMmproj = { closeThen(models.onPickMmproj) },
                onUnloadMmproj = models.onUnloadMmproj,
                onSelectMirror = models.onSelectMirror,
                onCancelCapabilityInstall = models.onCancelCapabilityInstall,
                onResolveModelLink = models.onResolveModelLink,
                onDownloadResolvedModel = models.onDownloadResolvedModel,
                onSwitchModel = { id -> closeThen { models.onSwitchModel(id) } },
                onRemoveModel = models.onRemoveModel,
            )
            ControlTab.CARTRIDGES -> CartridgePickerSheet(
                cartridges = state.cartridges,
                modelSha = state.modelSha256,
                names = state.names,
                mountedId = state.mountedId,
                busy = state.busy || state.generating,
                onMount = { id -> closeThen { cartridges.onMount(id) } },
                onEject = { closeThen(cartridges.onEject) },
                onDelete = cartridges.onDeleteCartridge,
                onImport = { closeThen(cartridges.onImportCartridge) },
                onRename = { renameId = it },
            )
        }
    }
    if (renameId != null) {
        RenameDialog(
            state = state,
            renameId = renameId,
            onDismiss = { renameId = null },
            onRename = { id, name ->
                cartridges.onRename(id, name)
                renameId = null
            },
        )
    }
}
