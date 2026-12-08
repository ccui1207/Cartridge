package dev.cartridge.ui.adaptive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VoiceSessionState {
    READY,
    LISTENING,
    THINKING,
    SPEAKING,
}

/**
 * Audio session contract for a future realtime backend.
 * This build does not call llama.cpp audio JNI that the pinned tree does not expose.
 */
interface RealtimeVoiceController {
    val session: StateFlow<VoiceSessionState>
    val audioAttached: Boolean
    fun startListening()
    fun interrupt()
    fun stop()
}

class UnboundRealtimeVoiceController : RealtimeVoiceController {
    private val _session = MutableStateFlow(VoiceSessionState.READY)
    override val session: StateFlow<VoiceSessionState> = _session.asStateFlow()
    override val audioAttached: Boolean = false

    override fun startListening() {
        _session.value = VoiceSessionState.READY
    }

    override fun interrupt() {
        _session.value = VoiceSessionState.READY
    }

    override fun stop() {
        _session.value = VoiceSessionState.READY
    }
}
