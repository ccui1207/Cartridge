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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import dev.cartridge.ui.ReplyPiece
import dev.cartridge.ui.formatReply
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.cartridge.displayName
import dev.cartridge.ui.ChatMessage
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.LiveStatus
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Slot
import dev.cartridge.ui.theme.cartridgeColors

private val UserBubble = RoundedCornerShape(20.dp)
private val Photo = RoundedCornerShape(14.dp)

@Composable
internal fun ModelGate(state: ChatUiState, modifier: Modifier) {
    val colors = cartridgeColors()
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (state.busy && state.status.isNotEmpty()) state.status else "选择基座 GGUF",
            color = colors.muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun Transcript(state: ChatUiState, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text, state.status) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.lastIndex)
    }
    if (state.messages.isEmpty()) {
        EmptyTranscript(state, modifier)
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        items(state.messages.size) { index ->
            val live = state.status.takeIf { it in LiveStatus && index == state.messages.lastIndex && state.messages[index].text.isEmpty() }
            MessageRow(state.messages[index], live)
        }
    }
}

@Composable
private fun EmptyTranscript(state: ChatUiState, modifier: Modifier) {
    val colors = cartridgeColors()
    Box(modifier.fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        if (state.telemetry.switchMs >= 0) {
            val badge = buildAnnotatedString {
                withStyle(SpanStyle(color = colors.muted)) { append("Switched to ") }
                withStyle(SpanStyle(color = colors.ink)) { append(state.telemetry.cartridgeName) }
                withStyle(SpanStyle(color = colors.muted)) { append("  ·  ") }
                withStyle(SpanStyle(color = colors.ink)) { append(state.telemetry.switchMs.toString()) }
                withStyle(SpanStyle(color = colors.muted)) { append(" ms") }
            }
            Text(
                text = badge,
                modifier = Modifier
                    .background(colors.surface, Slot)
                    .border(Hairline, colors.hairline, Slot)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        } else {
            val mounted = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
            val card = mounted?.let { displayName(state.names[it.manifest.id], it.manifest.name) } ?: "Base"
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    state.modelLabel.ifBlank { "Base" },
                    color = colors.muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.mmprojReady) {
                        Box(Modifier.size(6.dp).background(colors.signal, CircleShape))
                    }
                    Text(
                        if (state.mmprojReady) "mmproj" else "text",
                        color = colors.muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                }
                Text(card, color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun MessageRow(message: ChatMessage, liveStatus: String?) {
    val colors = cartridgeColors()
    val mine = message.role == "user"
    if (!mine) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            message.imagePath?.let { path -> ChatImage(path, Modifier.heightIn(max = 220.dp).clip(Photo)) }
            when {
                message.text.isNotEmpty() -> AssistantText(message.text)
                liveStatus != null -> BreathingStatus(liveStatus)
            }
            if (message.sources.isNotEmpty()) SourceRow(message.sources)
        }
        return
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message.imagePath?.let { path ->
            ChatImage(path, Modifier.widthIn(max = 220.dp).heightIn(max = 220.dp).clip(Photo))
        }
        if (message.text.isNotEmpty()) {
            Text(
                text = message.text,
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .background(colors.bubble, UserBubble)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                color = colors.ink,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )
        }
    }
}

@Composable
private fun AssistantText(text: String) {
    val colors = cartridgeColors()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        formatReply(text).forEach { piece ->
            when (piece) {
                is ReplyPiece.Formula -> Text(
                    text = piece.text,
                    color = colors.ink,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                )
                is ReplyPiece.Prose -> Text(
                    text = buildAnnotatedString {
                        piece.spans.forEach { span ->
                            val style = SpanStyle(
                                color = colors.ink,
                                fontWeight = if (span.bold) FontWeight.Medium else FontWeight.Normal,
                                fontFamily = if (span.code) FontFamily.Monospace else FontFamily.Default,
                            )
                            withStyle(style) { append(span.text) }
                        }
                    },
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                )
            }
        }
    }
}

@Composable
private fun BreathingStatus(text: String) {
    val colors = cartridgeColors()
    val alpha by rememberInfiniteTransition(label = "live").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "live-alpha",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).background(colors.muted.copy(alpha = alpha), CircleShape))
        Text(
            text = text,
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
    }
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
                    .border(Hairline, colors.hairline, Slot)
                    .clickable {
                        if (source.url.startsWith("http://") || source.url.startsWith("https://")) {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}
