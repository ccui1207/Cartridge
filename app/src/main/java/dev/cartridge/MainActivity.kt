package dev.cartridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.cartridge.ui.CartridgeActions
import dev.cartridge.ui.ChatActions
import dev.cartridge.ui.ChatScreen
import dev.cartridge.ui.ChatViewModel
import dev.cartridge.ui.ConversationActions
import dev.cartridge.ui.MessageActions
import dev.cartridge.ui.ModelActions
import dev.cartridge.ui.SettingsActions
import dev.cartridge.ui.settings.ModelTuningActions

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(0xFFFAFAFA.toInt(), 0xFF0B0C0E.toInt()),
            navigationBarStyle = SystemBarStyle.auto(0xFFFAFAFA.toInt(), 0xFF0B0C0E.toInt()),
        )
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)
        setContent {
            val viewModel: ChatViewModel = viewModel()
            DisposableEffect(viewModel) {
                val observer = object : DefaultLifecycleObserver {
                    override fun onStop(owner: LifecycleOwner) = viewModel.voice.stop()
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            ChatRoute(viewModel, rememberChatActions(viewModel))
        }
    }

    @Composable
    private fun rememberChatActions(vm: ChatViewModel): ChatActions {
        val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // The speech engine also handles denial and reports it to the voice page.
            vm.voice.startListening()
        }
        val download = rememberDownloadRequest(vm)
        val pickModel = vm.rememberPicker(ActivityResultContracts.OpenMultipleDocuments(), arrayOf("*/*")) {
            if (it.isNotEmpty()) vm.loadModel(it)
        }
        val pickCartridge = vm.rememberPicker(
            ActivityResultContracts.OpenDocument(),
            arrayOf("application/zip", "application/octet-stream", "*/*"),
        ) { it?.let(vm::importCartridge) }
        val pickProjection = vm.rememberPicker(ActivityResultContracts.OpenDocument(), arrayOf("*/*")) {
            it?.let(vm::loadMmproj)
        }
        val pickImage = vm.rememberPicker(PickVisualMedia(), PickVisualMediaRequest(PickVisualMedia.ImageOnly)) {
            it?.let(vm::attachImage)
        }
        return remember(vm, download, microphone, pickModel, pickCartridge, pickProjection, pickImage) {
            ChatActions(
                messages = MessageActions(
                    onDraft = vm::updateDraft,
                    onSend = vm::send,
                    onStop = vm::stop,
                    onPickImage = pickImage,
                    onClearImage = vm::clearPendingImage,
                    onRequestListening = {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            vm.voice.startListening()
                        } else {
                            microphone.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                ),
                conversations = ConversationActions(
                    onNewConversation = vm::newConversation,
                    onOpenConversation = vm::openConversation,
                    onDeleteConversation = vm::deleteConversation,
                ),
                models = ModelActions(
                    onBeginTrial = vm::beginTrial,
                    onPickModel = pickModel,
                    onConfirmImport = vm::confirmImport,
                    onCancelImport = vm::cancelImport,
                    onPickMmproj = pickProjection,
                    onUnloadMmproj = vm::unloadMmproj,
                    onActivateCapability = vm::activateCapability,
                    onInstallCapability = { download(DownloadRequest.Capability(it)) },
                    onCancelCapabilityInstall = vm::cancelCapabilityInstall,
                    onSelectMirror = vm::setMirrorPreference,
                    onResolveModelLink = vm::resolveModelLink,
                    onDownloadResolvedModel = { id, projection -> download(DownloadRequest.Remote(id, projection)) },
                    onSwitchModel = vm::switchModel,
                    onRemoveModel = vm::removeModel,
                ),
                cartridges = CartridgeActions(
                    onImportCartridge = pickCartridge,
                    onMount = vm::mount,
                    onEject = vm::eject,
                    onDeleteCartridge = vm::deleteCartridge,
                    onRename = vm::renameCartridge,
                ),
                settings = SettingsActions(
                    onToggleSearch = vm::toggleWebSearch,
                    onSaveSearch = vm::saveSearch,
                    onSelectThreads = vm::setThreads,
                    onSelectBackend = vm::setBackend,
                    onProbeVulkan = vm::probeVulkanDevice,
                    tuning = ModelTuningActions(
                        onTemplate = vm::setPromptTemplate,
                        onContext = vm::setContextTokens,
                        onTemperature = vm::setTemperature,
                        onTopP = vm::setTopP,
                        onTopK = vm::setTopK,
                        onMaxTokens = vm::setMaxTokens,
                        onReset = vm::resetTuning,
                    ),
                ),
            )
        }
    }

    @Composable
    private fun rememberDownloadRequest(vm: ChatViewModel): (DownloadRequest) -> Unit {
        var prompted by rememberSaveable { mutableStateOf(false) }
        var pending by rememberSaveable { mutableStateOf<DownloadRequest?>(null) }
        fun start(request: DownloadRequest) {
            when (request) {
                is DownloadRequest.Capability -> vm.installCapability(request.id)
                is DownloadRequest.Remote -> vm.downloadResolvedModel(request.id, request.withProjection)
            }
        }
        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Notification permission is optional. Resume the same request after either answer.
            val request = pending
            pending = null
            request?.let(::start)
        }
        return remember(vm, notifications) {
            { request ->
                if (Build.VERSION.SDK_INT >= 33 && !prompted &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    prompted = true
                    pending = request
                    notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    start(request)
                }
            }
        }
    }
}

// Keep token-by-token updates outside the activity-result registration scope.
@Composable
private fun ChatRoute(vm: ChatViewModel, actions: ChatActions) {
    val state by vm.ui.collectAsState()
    ChatScreen(state, vm.voice, actions)
}

private sealed interface DownloadRequest : java.io.Serializable {
    data class Capability(val id: String) : DownloadRequest
    data class Remote(val id: String, val withProjection: Boolean) : DownloadRequest
}

@Composable
private fun <I, O> ChatViewModel.rememberPicker(
    contract: ActivityResultContract<I, O>,
    input: I,
    onResult: (O) -> Unit,
): () -> Unit {
    val currentInput by rememberUpdatedState(input)
    val launcher = rememberLauncherForActivityResult(contract) { result ->
        onPickerFinished()
        onResult(result)
    }
    return remember(this, launcher) {
        {
            onPickerOpened()
            launcher.launch(currentInput)
        }
    }
}
