package dev.cartridge.ui.chat

import dev.cartridge.cartridge.displayName
import dev.cartridge.data.download.DownloadStatus
import dev.cartridge.data.voice.VoiceSessionState
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.adaptive.ChatShell
import dev.cartridge.ui.mountedCard

private val fileSuffix = Regex("""(?i)\.gguf$""")
private val quant = Regex("""(?i)[-_.](?:IQ\d[\w]*|Q\d[\w]*|BF16|F16|F32)$""")
private val tuning = Regex("""(?i)[-_.]instruct$""")

internal fun shortModelName(label: String): String {
    val file = label.trim().substringAfterLast('/').substringAfterLast('\\')
    val stem = file.replace(fileSuffix, "")
    return stem.replace(quant, "").ifBlank { stem }
}

internal val ChatUiState.mountedName: String?
    get() = mountedCard?.let {
        displayName(names[it.manifest.id].orEmpty(), it.manifest.name)
    }

internal enum class ActivitySignal { IDLE, LOADING, DOWNLOAD, GENERATING, LISTENING, SPEAKING }

internal data class CapsuleStatus(
    val model: String,
    val detail: String?,
    val signal: ActivitySignal,
    val percent: Int? = null,
)

internal fun capsuleStatus(state: ChatUiState, shell: ChatShell, voice: VoiceSessionState): CapsuleStatus {
    val download = state.capabilityInstall?.takeIf { !it.done && it.error == null }
    val file = state.downloads.values.firstOrNull { it is DownloadStatus.Downloading } as? DownloadStatus.Downloading
    val progress = download?.percent ?: file?.let {
        if (it.total > 0) (100.0 * it.downloaded / it.total).toInt() else null
    }
    val live = shell == ChatShell.REALTIME_VOICE
    val signal = when {
        live && voice == VoiceSessionState.LISTENING -> ActivitySignal.LISTENING
        live && voice == VoiceSessionState.SPEAKING -> ActivitySignal.SPEAKING
        state.generating || (live && voice == VoiceSessionState.THINKING) -> ActivitySignal.GENERATING
        download != null || file != null -> ActivitySignal.DOWNLOAD
        state.busy || state.restoringBase -> ActivitySignal.LOADING
        else -> ActivitySignal.IDLE
    }
    val detail = state.mountedName ?: shell.badge
    val model = if (state.modelReady) shortModelName(state.modelLabel).replace(tuning, "") else ""
    return CapsuleStatus(model, detail, signal, progress?.coerceIn(0, 100))
}
