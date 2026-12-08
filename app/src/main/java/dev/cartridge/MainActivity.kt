package dev.cartridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.cartridge.ui.ChatScreen
import dev.cartridge.ui.ChatViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(0xFFF6F6F7.toInt(), 0xFF0C0C0E.toInt()),
            navigationBarStyle = SystemBarStyle.auto(0xFFF6F6F7.toInt(), 0xFF0C0C0E.toInt()),
        )
        super.onCreate(savedInstanceState)
        setContent {
            val viewModel: ChatViewModel = viewModel()
            val state by viewModel.ui.collectAsState()
            val pickModel = rememberPicker { uri ->
                if (uri != null) viewModel.loadModel(uri)
            }
            val pickCartridge = rememberPicker { uri ->
                if (uri != null) viewModel.importCartridge(uri)
            }
            val pickMmproj = rememberPicker { uri ->
                if (uri != null) viewModel.loadMmproj(uri)
            }
            val pickImage = androidx.activity.compose.rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
                viewModel.onPickerFinished()
                if (uri != null) viewModel.attachImage(uri)
            }
            ChatScreen(
                state = state,
                onPickModel = {
                    viewModel.onPickerOpened()
                    pickModel.launch(arrayOf("*/*"))
                },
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
                onProbeVulkan = viewModel::probeVulkanDevice,
                onDownloadCatalog = viewModel::downloadCatalog,
                onCancelCatalog = viewModel::cancelCatalog,
                onMountCatalog = viewModel::mountCatalog,
                onInstallCapability = viewModel::installCapability,
                onActivateCapability = viewModel::activateCapability,
                onCancelCapabilityInstall = viewModel::cancelCapabilityInstall,
                onSelectMirror = viewModel::setMirrorPreference,
                onPasteModelLink = viewModel::downloadPastedLink,
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun rememberPicker(
    onResult: (android.net.Uri?) -> Unit,
): androidx.activity.result.ActivityResultLauncher<Array<String>> {
    val viewModel: ChatViewModel = viewModel()
    return androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        viewModel.onPickerFinished()
        onResult(uri)
    }
}
