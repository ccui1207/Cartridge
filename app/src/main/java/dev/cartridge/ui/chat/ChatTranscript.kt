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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.cartridge.displayName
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
    onCancelTrial: () -> Unit,
) {
    val colors = cartridgeColors()
    val installed = state.capabilityPlans[TrialTasks.BASE_CAPABILITY]
        ?.missingArtifacts?.isEmpty() == true
    val progress = state.capabilityInstall?.takeIf {
        it.capabilityId == TrialTasks.BASE_CAPABILITY && !it.done && it.error == null
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("在手机上运行模型", color = colors.ink, fontSize = 23.sp, textAlign = TextAlign.Center)
        Text(
            "从 Qwen2.5-3B 开始，或导入自己的 GGUF 模型。",
            color = colors.muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        if (progress != null) {
            Text(
                "正在下载 ${progress.percent}%",
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
            Text(
                "取消下载",
                modifier = Modifier.clickable(onClick = onCancelTrial).padding(12.dp),
                color = colors.ink,
                fontSize = 14.sp,
            )
        } else {
            Text(
                TrialTasks.downloadLabel(installed),
                modifier = Modifier
                    .clip(Capsule)
                    .background(colors.inverse)
                    .clickable(enabled = !state.busy, onClick = onBeginTrial)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                color = colors.onInverse,
                fontSize = 14.sp,
            )
        }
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
            status.ifBlank { "正在加载基座模型" },
            color = colors.ink,
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
        )
        Text(
            "正在映射模型，请稍候",
            color = colors.muted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun Transcript(
    state: ChatUiState,
    modifier: Modifier,
    onPrompt: (String) -> Unit,
    mathPage: Boolean = false,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.sessionId, state.messages.size) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(0)
    }
    if (state.messages.isEmpty()) {
        EmptyTranscript(state, onPrompt, modifier, mathPage)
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
                "回到最新",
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

@Composable
private fun EmptyTranscript(state: ChatUiState, onPrompt: (String) -> Unit, modifier: Modifier, mathPage: Boolean) {
    val colors = cartridgeColors()
    val mounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
    val examples = if (mathPage) listOf("解方程 x² − 5x + 6 = 0，并写出步骤", "证明 √2 是无理数") else EmptyPrompts
    val cartridge = mounted?.let { displayName(state.names[it.manifest.id], it.manifest.name) }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (mathPage) Text("数学推理", color = colors.ink, fontSize = 23.sp)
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
            examples.forEach { prompt ->
                Text(
                    prompt,
                    modifier = Modifier
                        .border(Hairline, colors.hairline, Capsule)
                        .clickable(enabled = state.modelReady && !state.busy && !state.generating) { onPrompt(prompt) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    color = colors.ink,
                    fontSize = 13.sp,
                    maxLines = 2,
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
        val task = message.trialTaskId?.let(TrialTasks::task)
        val telemetry = if (last) formatTurnTelemetry(state.telemetry) else null
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            message.imagePath?.let { path ->
                ChatImage(path, Modifier.heightIn(max = 220.dp).clip(CardShape))
            }
            when {
                task != null && streaming -> Text("正在生成${task.title}…", color = colors.muted, fontSize = 14.sp)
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
