package dev.cartridge.ui.adaptive

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.data.voice.RealtimeVoiceController
import dev.cartridge.data.voice.VoiceAction
import dev.cartridge.data.voice.VoiceSessionState
import dev.cartridge.ui.ChatMessage
import dev.cartridge.ui.chat.shortModelName
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Tag
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun RealtimeVoiceStage(
    controller: RealtimeVoiceController,
    modelLabel: String,
    messages: List<ChatMessage>,
    onRequestListening: () -> Unit,
    onSwitchModel: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
    initialCaptionsOpen: Boolean = false,
) {
    val colors = cartridgeColors()
    val session by controller.session.collectAsState()
    val voice by controller.presentation.collectAsState()
    val level by animateFloatAsState(
        targetValue = if (session == VoiceSessionState.LISTENING) normalizeRmsDb(voice.rmsDb) else 0f,
        animationSpec = tween(135),
        label = "microphone level",
    )
    var captionsOpen by rememberSaveable { mutableStateOf(initialCaptionsOpen) }
    val guidance = voiceGuidanceVisible(controller.audioAttached, voice.actions)
    val focus = voiceStageFocus(captionsOpen, guidance)
    val sourceLabel = voiceSourceLabel(voice.source, controller.audioAttached)?.let { stringResource(it) }.orEmpty()
    val captions = voiceCaptionLines(messages, voice.partial)
    val faded = if (focus == VoiceStageFocus.STAGE && voice.error == null) {
        fadedVoiceLines(voice.partial, voice.transcript, voice.reply)
    } else {
        emptyList()
    }
    Column(modifier.fillMaxSize().background(colors.canvas)) {
        VoiceTopBar(
            modelLabel = modelLabel,
            sourceLabel = sourceLabel,
            captionsOpen = captionsOpen,
            onToggleCaptions = { captionsOpen = !captionsOpen },
            onSwitchModel = onSwitchModel,
            onOpenSettings = onOpenSettings,
        )
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val expanded = focus == VoiceStageFocus.CAPTIONS
                val fit = minOf(maxWidth * if (expanded) 0.72f else 0.58f, maxHeight * 0.52f)
                val scale by animateFloatAsState(if (expanded) 1.08f else 1f, tween(240), label = "core scale")
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                ) {
                    VoiceCoreVisualizer(session = session, level = level, modifier = Modifier.size(fit))
                    Text(
                        stringResource(
                            when (session) {
                                VoiceSessionState.READY -> R.string.ui_voice_ready
                                VoiceSessionState.LISTENING -> R.string.ui_voice_listening
                                VoiceSessionState.THINKING -> R.string.ui_voice_thinking
                                VoiceSessionState.SPEAKING -> R.string.ui_voice_speaking
                            },
                        ),
                        modifier = Modifier.padding(top = 14.dp),
                        color = colors.ink,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                    if (session == VoiceSessionState.THINKING || session == VoiceSessionState.SPEAKING) {
                        Text(
                            stringResource(R.string.ui_voice_interrupt_hint),
                            modifier = Modifier.padding(top = 4.dp),
                            color = colors.faint,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                    if (focus == VoiceStageFocus.STAGE && voice.error != null) {
                        Text(
                            voice.error.orEmpty(),
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                            color = colors.ink,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                    faded.forEach { line ->
                        Text(
                            line,
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 2.dp),
                            color = colors.faint,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            when (focus) {
                VoiceStageFocus.CAPTIONS -> VoiceCaptionList(captions, Modifier.weight(1.15f))
                VoiceStageFocus.GUIDANCE -> VoiceGuidanceCard(
                    message = voice.error,
                    audioAttached = controller.audioAttached,
                    actions = voice.actions,
                    onAction = { action ->
                        when (action) {
                            VoiceAction.DOWNLOAD_LANGUAGE_PACK -> controller.downloadLanguagePack()
                            VoiceAction.USE_ENGLISH -> controller.useEnglish()
                            else -> Unit
                        }
                    },
                )
                VoiceStageFocus.STAGE -> Unit
            }
        }
        VoiceTransport(
            session = session,
            onPrimary = {
                when (voicePrimaryAction(session)) {
                    VoicePrimaryAction.START -> onRequestListening()
                    VoicePrimaryAction.STOP -> controller.stop()
                    VoicePrimaryAction.INTERRUPT -> controller.interrupt()
                }
            },
        )
    }
}

@Composable
private fun VoiceTopBar(
    modelLabel: String,
    sourceLabel: String,
    captionsOpen: Boolean,
    onToggleCaptions: () -> Unit,
    onSwitchModel: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = cartridgeColors()
    val captionsLabel = stringResource(if (captionsOpen) R.string.ui_voice_hide_cc else R.string.ui_voice_show_cc)
    val settingsLabel = stringResource(R.string.ui_settings)
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).padding(start = 16.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        shortModelName(modelLabel),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(Tag)
                            .clickable(onClick = onSwitchModel),
                        color = colors.ink,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "LIVE",
                        modifier = Modifier
                            .border(Hairline, colors.hairline, Tag)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = colors.ink,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                    )
                }
                if (sourceLabel.isNotEmpty()) {
                    Text(
                        sourceLabel,
                        color = colors.muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .border(if (captionsOpen) Hairline else 0.dp, if (captionsOpen) colors.ink else colors.canvas, CircleShape)
                    .clickable(onClick = onToggleCaptions)
                    .semantics { contentDescription = captionsLabel },
                contentAlignment = Alignment.Center,
            ) {
                Text("CC", color = colors.ink, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenSettings)
                    .semantics { contentDescription = settingsLabel },
                contentAlignment = Alignment.Center,
            ) {
                VoiceSettingsGlyph(colors.ink)
            }
        }
        Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))
    }
}

@Composable
private fun VoiceCaptionList(lines: List<VoiceCaptionLine>, modifier: Modifier = Modifier) {
    val colors = cartridgeColors()
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size, lines.lastOrNull()?.text) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .border(Hairline, colors.hairline, CardShape),
        state = listState,
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(lines.size) { index ->
            val line = lines[index]
            Text(
                line.text,
                color = if (line.user) colors.muted else colors.ink,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun VoiceGuidanceCard(
    message: String?,
    audioAttached: Boolean,
    actions: List<VoiceAction>,
    onAction: (VoiceAction) -> Unit,
) {
    val colors = cartridgeColors()
    val context = LocalContext.current
    var settingsUnavailable by rememberSaveable { mutableStateOf(false) }
    val text = when {
        !audioAttached -> stringResource(R.string.ui_voice_unavailable)
        settingsUnavailable -> stringResource(R.string.ui_voice_settings_hint)
        message.isNullOrBlank() -> stringResource(R.string.ui_voice_asr_hint)
        else -> message
    }
    Column(
        Modifier
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .fillMaxWidth()
            .border(Hairline, colors.hairline, CardShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text, color = colors.ink, fontSize = 13.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (audioAttached) {
                actions.forEach { action ->
                    StageTextButton(stringResource(voiceActionLabel(action)), onClick = {
                        when (action) {
                            VoiceAction.OPEN_VOICE_SETTINGS ->
                                settingsUnavailable = !openVoiceInputSettings(context)
                            VoiceAction.OPEN_TTS_SETTINGS ->
                                settingsUnavailable = !openTtsSettings(context)
                            else -> onAction(action)
                        }
                    })
                }
            }
        }
    }
}

@Composable
private fun StageTextButton(label: String, onClick: () -> Unit) {
    val colors = cartridgeColors()
    Box(
        Modifier
            .height(48.dp)
            .border(Hairline, colors.hairline, Tag)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = colors.ink, fontSize = 13.sp)
    }
}

@Composable
private fun VoiceTransport(
    session: VoiceSessionState,
    onPrimary: () -> Unit,
) {
    val colors = cartridgeColors()
    val action = voicePrimaryAction(session)
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(top = 8.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val listening = action == VoicePrimaryAction.STOP
        val description = when (action) {
            VoicePrimaryAction.START -> stringResource(R.string.ui_voice_start)
            VoicePrimaryAction.STOP -> stringResource(R.string.ui_voice_stop)
            VoicePrimaryAction.INTERRUPT -> stringResource(R.string.ui_voice_interrupt)
        }
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(if (listening) colors.inverse else colors.surfaceMuted)
                .border(Hairline, colors.hairline, CircleShape)
                .clickable(onClick = onPrimary)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            when (action) {
                VoicePrimaryAction.START -> StageMicGlyph(colors.ink)
                VoicePrimaryAction.STOP -> Box(
                    Modifier.size(14.dp).background(colors.onInverse, Tag),
                )
                VoicePrimaryAction.INTERRUPT -> InterruptGlyph(colors.ink)
            }
        }
    }
}

@Composable
internal fun VoiceCoreVisualizer(
    session: VoiceSessionState,
    level: Float,
    modifier: Modifier = Modifier,
) {
    val colors = cartridgeColors()
    val motion = rememberInfiniteTransition(label = "voice core")
    val pulse by motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (session == VoiceSessionState.READY) 2800 else 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    val spin by motion.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing)),
        label = "arc",
    )
    Canvas(modifier) {
        val stroke = Hairline.toPx()
        val min = size.minDimension
        val center = Offset(size.width / 2f, size.height / 2f)
        when (session) {
            VoiceSessionState.READY -> {
                drawCircle(colors.hairline, radius = min / 2f - stroke, center = center, style = Stroke(stroke))
                drawCircle(
                    colors.ink.copy(alpha = 0.28f + 0.22f * pulse),
                    radius = min * (0.10f + 0.025f * pulse),
                    center = center,
                    style = Stroke(stroke),
                )
            }
            VoiceSessionState.LISTENING -> {
                val amount = level.coerceIn(0f, 1f)
                val core = min * (0.11f + 0.07f * amount)
                drawCircle(colors.ink, radius = core, center = center, style = Stroke(stroke))
                repeat(3) { index ->
                    val spread = (index + 1) / 3f
                    val radius = core + min * 0.34f * spread * (0.22f + 0.78f * amount)
                    drawCircle(
                        colors.ink.copy(alpha = 0.62f - index * 0.16f),
                        radius = radius,
                        center = center,
                        style = Stroke(stroke),
                    )
                }
            }
            VoiceSessionState.THINKING -> {
                drawCircle(colors.hairline, radius = min / 2f - stroke, center = center, style = Stroke(stroke))
                val diameter = min - stroke * 2f
                drawArc(
                    color = colors.ink,
                    startAngle = spin,
                    sweepAngle = 68f,
                    useCenter = false,
                    topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f),
                    size = Size(diameter, diameter),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            VoiceSessionState.SPEAKING -> {
                drawCircle(colors.hairline, radius = min / 2f - stroke, center = center, style = Stroke(stroke))
                drawCircle(
                    colors.ink.copy(alpha = 0.55f + 0.35f * pulse),
                    radius = min * (0.20f + 0.06f * pulse),
                    center = center,
                    style = Stroke(stroke),
                )
            }
        }
    }
}

internal fun openVoiceInputSettings(context: android.content.Context): Boolean {
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
    if (runCatching {
            context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(flags))
        }.isSuccess
    ) {
        return true
    }
    return runCatching {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(flags))
    }.isSuccess
}

/** System text-to-speech settings. The action is not public, so fall back to the settings home. */
internal fun openTtsSettings(context: android.content.Context): Boolean {
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
    val candidates = listOf(
        Intent("com.android.settings.TTS_SETTINGS").addFlags(flags),
        Intent("android.settings.TTS_SETTINGS").addFlags(flags),
        Intent(Settings.ACTION_SETTINGS).addFlags(flags),
    )
    return candidates.any { intent ->
        runCatching { context.startActivity(intent) }.isSuccess
    }
}

@Composable
private fun VoiceSettingsGlyph(tint: androidx.compose.ui.graphics.Color) {
    Canvas(Modifier.size(18.dp)) {
        val stroke = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.12f, size.height * 0.28f), Offset(size.width * 0.88f, size.height * 0.28f), stroke.width)
        drawLine(tint, Offset(size.width * 0.12f, size.height * 0.72f), Offset(size.width * 0.88f, size.height * 0.72f), stroke.width)
        drawCircle(tint, radius = 2.2.dp.toPx(), center = Offset(size.width * 0.32f, size.height * 0.28f))
        drawCircle(tint, radius = 2.2.dp.toPx(), center = Offset(size.width * 0.68f, size.height * 0.72f))
    }
}

@Composable
private fun StageMicGlyph(tint: androidx.compose.ui.graphics.Color) {
    Canvas(Modifier.size(22.dp)) {
        val stroke = Stroke(1.4.dp.toPx())
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.34f, size.height * 0.08f),
            size = Size(size.width * 0.32f, size.height * 0.42f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width * 0.16f, size.width * 0.16f),
            style = stroke,
        )
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(size.width * 0.18f, size.height * 0.28f),
            size = Size(size.width * 0.64f, size.height * 0.38f),
            style = stroke,
        )
        drawLine(tint, Offset(size.width / 2f, size.height * 0.68f), Offset(size.width / 2f, size.height * 0.86f), stroke.width)
    }
}

@Composable
private fun InterruptGlyph(tint: androidx.compose.ui.graphics.Color) {
    Canvas(Modifier.size(18.dp)) {
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.18f, size.height * 0.16f),
            size = Size(size.width * 0.18f, size.height * 0.68f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx(), 1.dp.toPx()),
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.64f, size.height * 0.16f),
            size = Size(size.width * 0.18f, size.height * 0.68f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx(), 1.dp.toPx()),
        )
    }
}
