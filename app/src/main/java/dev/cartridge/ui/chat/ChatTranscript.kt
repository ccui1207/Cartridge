package dev.cartridge.ui.chat

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.cartridge.displayName
import dev.cartridge.ui.ChatMessage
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
import java.util.Locale

private val EmptyPrompts = listOf(
    "用三句话解释这段代码",
    "把下面的内容整理成清单",
    "写一个简短的 Kotlin 函数",
)

@Composable
internal fun ModelGate(
    state: ChatUiState,
    modifier: Modifier,
    onPickModel: () -> Unit,
    onBeginTrial: () -> Unit,
) {
    val colors = cartridgeColors()
    val installed = state.capabilityPlans[dev.cartridge.ui.trial.TrialTasks.BASE_CAPABILITY]
        ?.missingArtifacts?.isEmpty() == true
    val progress = state.capabilityInstall?.takeIf { it.capabilityId == dev.cartridge.ui.trial.TrialTasks.BASE_CAPABILITY && !it.done }
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.busy && state.status.isNotEmpty()) {
            Text(
                state.status,
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
            )
        }
        if (progress != null) {
            Text(
                "正在下载 ${progress.percent}%",
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        Text(
            dev.cartridge.ui.trial.TrialTasks.downloadLabel(installed),
            modifier = Modifier
                .background(colors.inverse, Capsule)
                .clickable(enabled = progress == null && !state.busy, onClick = onBeginTrial)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            color = colors.onInverse,
            fontSize = 14.sp,
        )
        Text(
            "导入本地模型",
            modifier = Modifier
                .border(Hairline, colors.hairline, Capsule)
                .clickable(enabled = progress == null && !state.busy, onClick = onPickModel)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            color = colors.ink,
            fontSize = 14.sp,
        )
    }
}

@Composable
internal fun Transcript(
    state: ChatUiState,
    modifier: Modifier,
    onPrompt: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text, state.status) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.lastIndex)
    }
    if (state.messages.isEmpty()) {
        EmptyTranscript(state, onPrompt, modifier)
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(28.dp),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 20.dp),
    ) {
        items(state.messages.size) { index ->
            MessageRow(state, index)
        }
    }
}

@Composable
private fun EmptyTranscript(state: ChatUiState, onPrompt: (String) -> Unit, modifier: Modifier) {
    val colors = cartridgeColors()
    val mounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
    val cartridge = mounted?.let { displayName(state.names[it.manifest.id], it.manifest.name) }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (cartridge != null) {
            Text(
                cartridge,
                color = colors.faint,
                style = MonoMeta.copy(fontSize = 12.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(
            Modifier.padding(top = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EmptyPrompts.forEach { prompt ->
                Text(
                    prompt,
                    modifier = Modifier
                        .border(Hairline, colors.hairline, Capsule)
                        .clickable(enabled = state.modelReady && !state.busy && !state.generating) { onPrompt(prompt) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    color = colors.ink,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            message.imagePath?.let { path ->
                ChatImage(path, Modifier.heightIn(max = 220.dp).clip(CardShape))
            }
            when {
                message.text.isNotEmpty() -> CartridgeMarkdownText(message.text)
                streaming -> BreathingDot()
            }
            if (message.sources.isNotEmpty()) SourceRow(message.sources)
            if (!streaming) {
                val isTrialBase = dev.cartridge.ui.trial.showsTrialTasks(state.modelReady, state.modelSha256)
                val task = if (message.trialTaskId != null || isTrialBase) {
                    dev.cartridge.ui.trial.trialTaskFor(message.text, message.trialTaskId)
                } else {
                    null
                }
                if (task != null) {
                    dev.cartridge.ui.trial.TrialOutput(task, message.text)
                }
                if (message.text.isNotEmpty()) {
                    AssistantActions(message.text, if (last) formatTurnTelemetry(state.telemetry) else null)
                }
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

private fun formatTurnTelemetry(telemetry: Telemetry): String? {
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
