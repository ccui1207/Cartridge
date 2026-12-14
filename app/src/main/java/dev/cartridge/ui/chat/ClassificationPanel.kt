package dev.cartridge.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.cartridge.CartridgeManifest
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.markdown.QuietCopy
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.MonoMeta
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Never infer a successful classification from a partial or out-of-schema answer. */
internal fun parseClassification(raw: String, labels: List<String>): String? {
    if (raw.length !in 1..512) return null
    val obj = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
    if (obj.size != 1) return null
    val label = obj["label"] as? JsonPrimitive ?: return null
    return label.content.takeIf { label.isString && it in labels }
}

@Composable
internal fun ClassificationPanel(
    state: ChatUiState,
    card: CartridgeManifest,
    onDraft: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = cartridgeColors()
    val history = rememberLazyListState()
    val messages = state.messages
    val hint = demoHint(card.id, state.modelSha256)
    LaunchedEffect(state.sessionId, messages.size) {
        if (messages.isNotEmpty()) history.scrollToItem(0)
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Text(
            stringResource(hint ?: R.string.classify_title),
            modifier = Modifier.padding(top = 12.dp),
            color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(card.labels, key = { it }) { label ->
                Text(
                    label, Modifier.background(colors.surfaceMuted, Capsule).padding(horizontal = 12.dp, vertical = 6.dp),
                    color = colors.ink, style = MonoMeta,
                )
            }
        }
        LazyColumn(
            state = history, reverseLayout = true,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Top),
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(stringResource(R.string.classify_info), color = colors.muted, fontSize = 14.sp)
                    if (hint != null && state.draft.isBlank()) {
                        val sample = stringResource(R.string.ui_demo_prompt)
                        Text(
                            sample, Modifier.fillMaxWidth().padding(top = 18.dp)
                                .border(Hairline, colors.hairline, CardShape)
                                .clickable(enabled = !state.busy) { onDraft(sample) }.padding(16.dp),
                            color = colors.ink, fontSize = 15.sp,
                        )
                    }
                }
            }
            items(messages.size, key = { messages.lastIndex - it }) { offset ->
                val reply = messages[messages.lastIndex - offset]
                if (reply.role == "user") {
                    Text(
                        reply.text,
                        Modifier.fillMaxWidth().clickable(
                            enabled = state.draft.isBlank() && !state.busy && !state.generating,
                            onClickLabel = stringResource(R.string.classify_reuse),
                        ) { onDraft(reply.text) }.padding(vertical = 12.dp),
                        color = colors.ink, fontSize = 15.sp,
                    )
                } else {
                    val running = offset == 0 && state.generating
                    val label = remember(reply.text, running, card.labels) {
                        if (running) null else parseClassification(reply.text, card.labels)
                    }
                    Column(
                        Modifier.fillMaxWidth().background(colors.surfaceMuted, CardShape).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            if (running) stringResource(R.string.classify_running)
                            else label ?: stringResource(R.string.classify_invalid),
                            color = when {
                                running -> colors.muted
                                label == null -> colors.amber
                                else -> colors.signal
                            },
                            fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        )
                        if (!running && reply.text.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(reply.text, Modifier.weight(1f), color = colors.ink, style = MonoMeta)
                                QuietCopy(reply.text)
                            }
                        }
                        if (!running && offset == 0) formatTurnTelemetry(state.telemetry)?.let {
                            Text(it, color = colors.muted, style = MonoMeta)
                        }
                    }
                }
            }
        }
    }
}
