package dev.cartridge.ui.chat

import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.cartridge.BundledCartridges
import dev.cartridge.data.formatBytes
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.Telemetry
import dev.cartridge.ui.markdown.CartridgeMarkdownText
import dev.cartridge.ui.markdown.QuietCopy
import dev.cartridge.ui.theme.AiBody
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.MonoMeta
import dev.cartridge.ui.theme.Tag
import dev.cartridge.ui.theme.TurnShape
import dev.cartridge.ui.theme.cartridgeColors
import dev.cartridge.ui.trial.TrialTasks
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun ModelGate(
    state: ChatUiState,
    modifier: Modifier,
    onPickModel: () -> Unit,
    onBeginTrial: () -> Unit,
    onCancelTrial: () -> Unit,
) {
    val colors = cartridgeColors()
    val installed = state.capabilityPlans[TrialTasks.BASE_CAPABILITY]
        ?.missingArtifacts?.isEmpty() == true
    val progress = state.capabilityInstall?.takeIf {
        it.capabilityId == TrialTasks.BASE_CAPABILITY && !it.done && it.error == null
    }
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.ui_welcome), color = colors.ink, fontSize = 23.sp, textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.ui_welcome_hint),
            color = colors.muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        if (progress != null) {
            Text(
                stringResource(R.string.ui_downloading, progress.percent),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
            Text(
                stringResource(R.string.ui_cancel_download),
                modifier = Modifier.clickable(onClick = onCancelTrial).padding(12.dp),
                color = colors.ink,
                fontSize = 14.sp,
            )
        } else {
            Text(
                if (installed) stringResource(R.string.ui_open_model)
                else stringResource(R.string.ui_download_model, formatBytes(TrialTasks.baseBytes())),
                modifier = Modifier
                    .clip(Capsule)
                    .background(colors.inverse)
                    .clickable(enabled = !state.busy, onClick = onBeginTrial)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                textAlign = TextAlign.Center,
                color = colors.onInverse,
                fontSize = 14.sp,
            )
        }
        Text(
            stringResource(R.string.ui_local_model),
            modifier = Modifier
                .clip(Capsule)
                .border(Hairline, colors.hairline, Capsule)
                .clickable(enabled = progress == null && !state.busy, onClick = onPickModel)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            color = colors.ink,
            fontSize = 14.sp,
        )
    }
}

@Composable
internal fun StartupLoading(status: String, modifier: Modifier = Modifier) {
    val colors = cartridgeColors()
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            color = colors.muted,
            strokeWidth = 2.dp,
        )
        Text(
            status.ifBlank { stringResource(R.string.ui_loading) },
            color = colors.ink,
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun Transcript(
    state: ChatUiState,
    modifier: Modifier,
    onPrompt: (String) -> Unit,
    @StringRes title: Int? = null,
    examples: List<Int>? = null,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.sessionId, state.messages.size) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(0)
    }
    if (state.messages.isEmpty()) {
        EmptyTranscript(state, onPrompt, modifier, title, examples)
        return
    }
    val colors = cartridgeColors()
    Box(modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.matchParentSize(),
            state = listState,
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.Bottom),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 16.dp),
        ) {
            items(state.messages.size, key = { state.messages.lastIndex - it }) { index ->
                MessageRow(state, state.messages.lastIndex - index)
            }
        }
        if (listState.canScrollBackward) {
            Text(
                stringResource(R.string.ui_latest),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
                    .clip(Capsule).background(colors.inverse)
                    .clickable { scope.launch { listState.scrollToItem(0) } }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                color = colors.onInverse,
                fontSize = 13.sp,
            )
        }
    }
}

/** A bundled example only makes sense with its exact base and mounted adapter. */
@StringRes
internal fun demoHint(mountedId: String?, modelSha256: String): Int? {
    if (mountedId == null || mountedId !in BundledCartridges.available(modelSha256, emptyList())) return null
    return when (mountedId) {
        "issue-triage" -> R.string.ui_triage_hint
        "sentiment" -> R.string.ui_sentiment_hint
        else -> null
    }
}

@Composable
private fun EmptyTranscript(
    state: ChatUiState,
    onPrompt: (String) -> Unit,
    modifier: Modifier,
    @StringRes title: Int?,
    examples: List<Int>?,
) {
    val colors = cartridgeColors()
    val mounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
    val hint = demoHint(mounted?.manifest?.id, state.modelSha256)
    val prompts = examples ?: when {
        hint != null -> listOf(R.string.ui_demo_prompt)
        mounted != null -> emptyList()
        else -> listOf(R.string.ui_prompt_explain, R.string.ui_prompt_list, R.string.ui_prompt_code)
    }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            title != null -> Text(stringResource(title), color = colors.ink, fontSize = 23.sp)
            hint != null -> Text(stringResource(hint), color = colors.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
        if (state.draft.isBlank()) {
            prompts.forEach { id ->
                val prompt = stringResource(id)
                Text(
                    prompt,
                    modifier = Modifier
                        .clip(CardShape)
                        .border(Hairline, colors.hairline, CardShape)
                        .clickable(enabled = state.modelReady && !state.busy && !state.generating) { onPrompt(prompt) }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun MessageRow(state: ChatUiState, index: Int) {
    val message = state.messages[index]
    val colors = cartridgeColors()
    val last = index == state.messages.lastIndex
    val streaming = last && state.generating
    if (message.role != "user") {
        val task = message.trialTaskId?.let(TrialTasks::task)
        val telemetry = if (last) formatTurnTelemetry(state.telemetry) else null
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            message.imagePath?.let { path ->
                ChatImage(path, Modifier.heightIn(max = 220.dp).clip(CardShape))
            }
            when {
                task != null && streaming -> Text(stringResource(R.string.ui_trial_generating, stringResource(task.title)), color = colors.muted, fontSize = 14.sp)
                task != null -> dev.cartridge.ui.trial.TrialOutput(task, message.text, telemetry)
                message.text.isNotEmpty() -> CartridgeMarkdownText(message.text)
                streaming -> BreathingDot()
            }
            if (message.sources.isNotEmpty()) SourceRow(message.sources)
            if (!streaming && task == null && message.text.isNotEmpty()) {
                AssistantActions(message.text, telemetry)
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Column(
            Modifier.fillMaxWidth(0.82f),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            message.imagePath?.let { path ->
                ChatImage(path, Modifier.widthIn(max = 200.dp).heightIn(max = 200.dp).clip(CardShape))
            }
            if (message.text.isNotEmpty()) {
                Text(
                    text = message.text,
                    modifier = Modifier
                        .border(Hairline, colors.hairline, TurnShape)
                        .background(colors.surfaceMuted, TurnShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    color = colors.ink,
                    style = AiBody,
                )
            }
        }
    }
}

@Composable
private fun AssistantActions(text: String, telemetry: String?) {
    val colors = cartridgeColors()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            telemetry.orEmpty(),
            modifier = Modifier.weight(1f),
            color = colors.faint,
            style = MonoMeta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        QuietCopy(text)
    }
}

@Composable
private fun BreathingDot() {
    val colors = cartridgeColors()
    val alpha by rememberInfiniteTransition(label = "prefill").animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "prefill-dot",
    )
    Text(
        "●",
        color = colors.muted.copy(alpha = alpha),
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
    )
}

internal fun formatTurnTelemetry(telemetry: Telemetry): String? {
    if (telemetry.ttftMs < 0 && telemetry.tokensPerSecond <= 0f) return null
    val parts = mutableListOf<String>()
    if (telemetry.ttftMs >= 0) parts += "${telemetry.ttftMs} ms"
    if (telemetry.tokensPerSecond > 0f) {
        parts += String.format(Locale.US, "%.1f tok/s", telemetry.tokensPerSecond)
    }
    if (telemetry.backendLabel.isNotBlank()) parts += telemetry.backendLabel
    return parts.joinToString("  ·  ")
}

@Composable
private fun SourceRow(sources: List<dev.cartridge.search.SourceLink>) {
    val colors = cartridgeColors()
    val context = LocalContext.current
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(sources.size) { index ->
            val source = sources[index]
            Text(
                text = source.label,
                modifier = Modifier
                    .border(Hairline, colors.hairline, Tag)
                    .clickable {
                        if (source.url.startsWith("http://") || source.url.startsWith("https://")) {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                color = colors.muted,
                style = MonoMeta,
                maxLines = 1,
            )
        }
    }
}
