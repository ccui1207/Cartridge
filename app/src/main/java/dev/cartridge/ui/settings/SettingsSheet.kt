package dev.cartridge.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.engine.vulkanOptionEnabled
import dev.cartridge.ui.ChatUiState

@Composable
internal fun SettingsSheet(
    state: ChatUiState,
    engineOnly: Boolean,
    onSaveSearch: (String, String, String) -> Unit,
    onSelectThreads: (Int) -> Unit,
    onSelectBackend: (InferenceBackend) -> Unit,
    onToggleSearch: () -> Boolean,
    tuning: ModelTuningActions,
) {
    val controls = resolveSettingsControlsState(
        isGenerating = state.generating,
        isReloading = state.busy,
        vulkanAvailable = vulkanOptionEnabled(state.vulkanBuilt, state.vulkanAvailable),
        webSearch = state.webSearch,
        mirror = state.mirrorPreference,
    )
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (engineOnly) {
            item { InferenceEngineSettings(state, controls, onSelectThreads, onSelectBackend) }
        } else {
            item { ModelTuningSettings(state, tuning) }
            item { AssistantSettings(state, controls, onSaveSearch, onToggleSearch) }
        }
    }
}
