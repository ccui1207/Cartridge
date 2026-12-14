package dev.cartridge.ui

import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.settings.ModelTuningActions

/** UI events are bound once per screen. Individual surfaces take only the group they use. */
internal class ChatActions(
    val messages: MessageActions,
    val conversations: ConversationActions,
    val models: ModelActions,
    val cartridges: CartridgeActions,
    val settings: SettingsActions,
)

internal class MessageActions(
    val onDraft: (String) -> Unit,
    val onSend: () -> Unit,
    val onStop: () -> Unit,
    val onPickImage: () -> Unit,
    val onClearImage: () -> Unit,
    val onRequestListening: () -> Unit,
)

internal class ConversationActions(
    val onNewConversation: () -> Unit,
    val onOpenConversation: (Long) -> Unit,
    val onDeleteConversation: (Long) -> Unit,
)

internal class ModelActions(
    val onBeginTrial: () -> Unit,
    val onPickModel: () -> Unit,
    val onConfirmImport: () -> Unit,
    val onCancelImport: () -> Unit,
    val onPickMmproj: () -> Unit,
    val onUnloadMmproj: () -> Unit,
    val onActivateCapability: (String) -> Unit,
    val onInstallCapability: (String) -> Unit,
    val onCancelCapabilityInstall: () -> Unit,
    val onSelectMirror: (MirrorPreference) -> Unit,
    val onResolveModelLink: (String) -> Unit,
    val onDownloadResolvedModel: (String, Boolean) -> Unit,
    val onSwitchModel: (String) -> Unit,
    val onRemoveModel: (String) -> Unit,
)

internal class CartridgeActions(
    val onImportCartridge: () -> Unit,
    val onMount: (String) -> Unit,
    val onEject: () -> Unit,
    val onDeleteCartridge: (String) -> Unit,
    val onRename: (String, String) -> Unit,
)

internal class SettingsActions(
    val onToggleSearch: () -> Boolean,
    val onSaveSearch: (String, String, String) -> Unit,
    val onSelectThreads: (Int) -> Unit,
    val onSelectBackend: (InferenceBackend) -> Unit,
    val onProbeVulkan: () -> Unit,
    val tuning: ModelTuningActions,
)
