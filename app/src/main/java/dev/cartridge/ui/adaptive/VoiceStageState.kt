package dev.cartridge.ui.adaptive

import androidx.annotation.StringRes
import dev.cartridge.R
import dev.cartridge.data.voice.SpeechSource
import dev.cartridge.data.voice.VoiceAction
import dev.cartridge.data.voice.VoiceSessionState
import dev.cartridge.ui.ChatMessage

internal enum class VoicePrimaryAction {
    START,
    STOP,
    INTERRUPT,
}

internal enum class VoiceStageFocus {
    STAGE,
    CAPTIONS,
    GUIDANCE,
}

internal data class VoiceCaptionLine(val user: Boolean, val text: String)

/** Left hardware button. Interrupt returns to listening only because the existing controller does. */
internal fun voicePrimaryAction(session: VoiceSessionState): VoicePrimaryAction = when (session) {
    VoiceSessionState.READY -> VoicePrimaryAction.START
    VoiceSessionState.LISTENING -> VoicePrimaryAction.STOP
    VoiceSessionState.THINKING, VoiceSessionState.SPEAKING -> VoicePrimaryAction.INTERRUPT
}

/** Offline-pack or unbound audio takes the slot under the core so captions cannot cover it. */
internal fun voiceGuidanceVisible(audioAttached: Boolean, actions: List<VoiceAction>): Boolean =
    !audioAttached || actions.isNotEmpty()

/** Button label for a follow-up the voice stage can offer. */
@StringRes
internal fun voiceActionLabel(action: VoiceAction): Int = when (action) {
    VoiceAction.DOWNLOAD_LANGUAGE_PACK -> R.string.ui_voice_download
    VoiceAction.USE_ENGLISH -> R.string.ui_voice_english
    VoiceAction.OPEN_VOICE_SETTINGS -> R.string.ui_voice_input_settings
    VoiceAction.OPEN_TTS_SETTINGS -> R.string.ui_voice_tts_settings
}

internal fun voiceStageFocus(captionsOpen: Boolean, guidanceVisible: Boolean): VoiceStageFocus = when {
    guidanceVisible -> VoiceStageFocus.GUIDANCE
    captionsOpen -> VoiceStageFocus.CAPTIONS
    else -> VoiceStageFocus.STAGE
}

/** Until Android reports the recognizer, do not claim that it works offline. */
@StringRes
internal fun voiceSourceLabel(source: SpeechSource?, audioAttached: Boolean): Int? = when (source) {
    SpeechSource.ON_DEVICE -> R.string.ui_voice_local
    SpeechSource.SYSTEM -> R.string.ui_voice_system
    null -> if (audioAttached) null else R.string.ui_voice_unavailable
}

/** Chat transcript plus a real partial. Blank partials are omitted. */
internal fun voiceCaptionLines(messages: List<ChatMessage>, partial: String): List<VoiceCaptionLine> {
    val committed = messages.mapNotNull { message ->
        val text = message.text.trim()
        if (text.isEmpty()) null else VoiceCaptionLine(user = message.role == "user", text = text)
    }
    val live = partial.trim()
    if (live.isEmpty()) return committed
    val last = committed.lastOrNull()
    if (last != null && last.user && last.text == live) return committed
    return committed + VoiceCaptionLine(user = true, text = live)
}

/** At most two live lines. Empty when nothing is being said or spoken right now. */
internal fun fadedVoiceLines(partial: String, transcript: String, reply: String): List<String> {
    val spoken = partial.trim().ifEmpty { transcript.trim() }
    val answer = reply.trim()
    if (spoken.isEmpty() && answer.isEmpty()) return emptyList()
    return listOfNotNull(spoken.takeIf { it.isNotEmpty() }, answer.takeIf { it.isNotEmpty() }).take(2)
}
