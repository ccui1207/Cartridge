package dev.cartridge.ui.adaptive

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
internal fun voiceActionLabel(action: VoiceAction): String = when (action) {
    VoiceAction.DOWNLOAD_LANGUAGE_PACK -> "下载语音包"
    VoiceAction.USE_ENGLISH -> "改用英文识别"
    VoiceAction.OPEN_VOICE_SETTINGS -> "系统语音设置"
    VoiceAction.OPEN_TTS_SETTINGS -> "系统播报设置"
}

internal fun voiceStageFocus(captionsOpen: Boolean, guidanceVisible: Boolean): VoiceStageFocus = when {
    guidanceVisible -> VoiceStageFocus.GUIDANCE
    captionsOpen -> VoiceStageFocus.CAPTIONS
    else -> VoiceStageFocus.STAGE
}

/**
 * Real ASR labels only. [sourceLabel] is `SpeechSource.label` when the engine has reported one.
 * An attached engine that has not reported a source yet stays blank. No engine is 未接入.
 */
internal fun voiceSourceLabel(sourceLabel: String?, audioAttached: Boolean): String = when {
    !sourceLabel.isNullOrBlank() -> sourceLabel
    audioAttached -> ""
    else -> "未接入"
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
