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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.cartridge.ui.ChatScreen
import dev.cartridge.ui.ChatViewModel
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
            val state by viewModel.ui.collectAsState()
            DisposableEffect(viewModel) {
                val observer = object : DefaultLifecycleObserver {
                    override fun onStop(owner: LifecycleOwner) = viewModel.voice.stop()
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                viewModel.voice.startListening()
            }
            var notificationPrompted by rememberSaveable { mutableStateOf(false) }
            var pendingDownload by rememberSaveable { mutableStateOf<String?>(null) }
            var includeProjection by rememberSaveable { mutableStateOf(false) }
            fun startDownload(action: String, withProjection: Boolean) {
                val id = action.substringAfter(':')
                when (action.substringBefore(':')) {
                    "catalog" -> viewModel.downloadCatalog(id)
                    "capability" -> viewModel.installCapability(id)
                    "remote" -> viewModel.downloadResolvedModel(id, withProjection)
                }
            }
            val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                val action = pendingDownload
                pendingDownload = null
                if (action != null) startDownload(action, includeProjection)
            }
            fun requestDownload(action: String, withProjection: Boolean = false) {
                if (Build.VERSION.SDK_INT >= 33 && !notificationPrompted &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPrompted = true
                    pendingDownload = action
                    includeProjection = withProjection
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    startDownload(action, withProjection)
                }
            }
            val pickModel = rememberMultiPicker { uris ->
                if (uris.isNotEmpty()) viewModel.loadModel(uris)
            }
            val pickCartridge = rememberPicker { uri ->
                if (uri != null) viewModel.importCartridge(uri)
            }
            val pickMmproj = rememberPicker { uri ->
                if (uri != null) viewModel.loadMmproj(uri)
            }
            val pickImage = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
                viewModel.onPickerFinished()
                if (uri != null) viewModel.attachImage(uri)
            }
            ChatScreen(
                state = state,
                voice = viewModel.voice,
                onRequestListening = {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        viewModel.voice.startListening()
                    } else {
                        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onBeginTrial = viewModel::beginTrial,
                onPickModel = {
                    viewModel.onPickerOpened()
                    pickModel.launch(arrayOf("*/*"))
                },
                onConfirmImport = viewModel::confirmImport,
                onCancelImport = viewModel::cancelImport,
                onImportCartridge = {
                    viewModel.onPickerOpened()
                    pickCartridge.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                },
                onMount = viewModel::mount,
                onEject = viewModel::eject,
                onDraft = viewModel::updateDraft,
                onSend = viewModel::send,
                onStop = viewModel::stop,
                onRename = viewModel::renameCartridge,
                onPickImage = {
                    viewModel.onPickerOpened()
                    pickImage.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                },
                onClearImage = viewModel::clearPendingImage,
                onPickMmproj = {
                    viewModel.onPickerOpened()
                    pickMmproj.launch(arrayOf("*/*"))
                },
                onUnloadMmproj = viewModel::unloadMmproj,
                onNewConversation = viewModel::newConversation,
                onOpenConversation = viewModel::openConversation,
                onDeleteConversation = viewModel::deleteConversation,
                onToggleSearch = viewModel::toggleWebSearch,
                onSaveSearch = viewModel::saveSearch,
                onSelectThreads = viewModel::setThreads,
                onSelectBackend = viewModel::setBackend,
                tuning = ModelTuningActions(
                    onTemplate = viewModel::setPromptTemplate,
                    onContext = viewModel::setContextTokens,
                    onTemperature = viewModel::setTemperature,
                    onTopP = viewModel::setTopP,
                    onTopK = viewModel::setTopK,
                    onMaxTokens = viewModel::setMaxTokens,
                    onReset = viewModel::resetTuning,
                ),
                onProbeVulkan = viewModel::probeVulkanDevice,
                onDownloadCatalog = { requestDownload("catalog:$it") },
                onCancelCatalog = viewModel::cancelCatalog,
                onMountCatalog = viewModel::mountCatalog,
                onActivateCapability = viewModel::activateCapability,
                onInstallCapability = { requestDownload("capability:$it") },
                onCancelCapabilityInstall = viewModel::cancelCapabilityInstall,
                onSelectMirror = viewModel::setMirrorPreference,
                onResolveModelLink = viewModel::resolveModelLink,
                onDownloadResolvedModel = { id, companion -> requestDownload("remote:$id", companion) },
                onDeleteCartridge = viewModel::deleteCartridge,
                onSwitchModel = viewModel::switchModel,
                onRemoveModel = viewModel::removeModel,
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun rememberMultiPicker(
    onResult: (List<android.net.Uri>) -> Unit,
): androidx.activity.result.ActivityResultLauncher<Array<String>> {
    val viewModel: ChatViewModel = viewModel()
    return rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        viewModel.onPickerFinished()
        onResult(uris)
    }
}

@androidx.compose.runtime.Composable
private fun rememberPicker(
    onResult: (android.net.Uri?) -> Unit,
): androidx.activity.result.ActivityResultLauncher<Array<String>> {
    val viewModel: ChatViewModel = viewModel()
    return rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        viewModel.onPickerFinished()
        onResult(uri)
    }
}
