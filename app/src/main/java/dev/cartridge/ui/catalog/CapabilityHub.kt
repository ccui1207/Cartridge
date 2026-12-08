package dev.cartridge.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.catalog.ArtifactAvailability
import dev.cartridge.data.catalog.Capability
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.catalog.CapabilityInstallProgress
import dev.cartridge.data.catalog.CapabilityInstallStatus
import dev.cartridge.data.catalog.CapabilityInstaller
import dev.cartridge.data.catalog.DependencyPlan
import dev.cartridge.data.modality.ModelModality
import dev.cartridge.data.catalog.capabilityStatusText
import dev.cartridge.data.catalog.mirrorLabel
import dev.cartridge.data.formatBytes
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.settings.CompactAction
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

private val Card = RoundedCornerShape(16.dp)
private val Warn = Color(0xFFC45C5C)

@Composable
internal fun CapabilityHub(
    state: ChatUiState,
    onInstall: (String) -> Unit,
    onActivate: (String) -> Unit,
    onCancel: () -> Unit,
    onPasteLink: (String) -> Unit,
) {
    val colors = cartridgeColors()
    var link by rememberSaveable { mutableStateOf("") }
    val remote = state.capabilityInstall?.takeIf { it.capabilityId == CapabilityInstaller.REMOTE_ID }
    Column(Modifier.fillMaxWidth()) {
        listOf(
            ModelModality.TEXT to "纯文本",
            ModelModality.MULTIMODAL_VISION to "视觉",
            ModelModality.REALTIME_VOICE to "实时",
        ).forEach { (modality, label) ->
            val items = CapabilityCatalog.capabilities.filter {
                it.modality == modality && it.availability != ArtifactAvailability.COMING_SOON
            }
            if (items.isEmpty()) return@forEach
            Text(
                label,
                modifier = Modifier.padding(bottom = 8.dp),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
            items.forEach { capability ->
                CapabilityCard(
                    capability = capability,
                    state = state,
                    onInstall = { onInstall(capability.id) },
                    onActivate = { onActivate(capability.id) },
                    onCancel = onCancel,
                )
                Spacer(Modifier.height(12.dp))
            }
        }
        Text(
            "粘贴链接",
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = link,
                onValueChange = { link = it },
                modifier = Modifier
                    .weight(1f)
                    .border(Hairline, colors.hairline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = colors.ink, fontSize = 13.sp),
                cursorBrush = SolidColor(colors.ink),
                singleLine = true,
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (link.isEmpty()) {
                            Text("ModelScope / Hugging Face .gguf", color = colors.muted, fontSize = 13.sp)
                        }
                        inner()
                    }
                },
            )
            CompactAction("拉取", enabled = link.isNotBlank(), inverse = true, onClick = { onPasteLink(link.trim()) })
        }
        if (remote != null && remote.error == null && !remote.done) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${remote.percent}%  ${remote.mirrorLabel}",
                    modifier = Modifier.weight(1f),
                    color = colors.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
                CompactAction("取消", enabled = true, onClick = onCancel)
            }
        }
        val remoteError = remote?.error
        if (remoteError != null) {
            Text(remoteError, modifier = Modifier.padding(top = 6.dp), color = Warn, fontSize = 12.sp)
        }
    }
}

@Composable
private fun CapabilityCard(
    capability: Capability,
    state: ChatUiState,
    onInstall: () -> Unit,
    onActivate: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = cartridgeColors()
    val plan = state.capabilityPlans[capability.id]
    val active = state.capabilityId == capability.id
    val install = state.capabilityInstall?.takeIf { it.capabilityId == capability.id }
    var confirm by rememberSaveable(capability.id) { mutableStateOf(false) }
    var details by rememberSaveable(capability.id) { mutableStateOf(false) }
    val coming = capability.availability == ArtifactAvailability.COMING_SOON
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Card)
            .border(Hairline, colors.hairline, Card)
            .background(colors.surface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(capability.title, color = colors.ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            capability.subtitle,
            modifier = Modifier.padding(top = 4.dp),
            color = colors.muted,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            capabilityStatusText(capability, plan, active),
            modifier = Modifier.padding(top = 8.dp),
            color = colors.signal,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        if (install?.error != null) {
            Text(install.error, modifier = Modifier.padding(top = 6.dp), color = Warn, fontSize = 12.sp)
        }
        if (confirm && plan != null && !coming) {
            InstallConfirm(capability, plan, onConfirm = {
                confirm = false
                onInstall()
            })
        }
        if (details) {
            CapabilityDetails(capability)
        }
        Row(Modifier.padding(top = 10.dp).align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (details) "收起" else "详情",
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { details = !details }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                color = colors.muted,
                fontSize = 13.sp,
            )
            when {
                install != null && !install.done && install.error == null -> {
                    Text(
                        "${install.index}/${install.total}  ${install.percent}%  ${install.mirrorLabel}",
                        modifier = Modifier.padding(end = 8.dp),
                        color = colors.muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                    CompactAction("取消", enabled = true, onClick = onCancel)
                }
                coming -> CompactAction("即将推出", enabled = false, onClick = {})
                active -> CompactAction("使用中", enabled = false, onClick = {})
                plan?.status == CapabilityInstallStatus.INSTALLED -> CompactAction(
                    "切换",
                    enabled = !state.busy && !state.generating,
                    inverse = true,
                    onClick = onActivate,
                )
                else -> CompactAction(
                    "获取",
                    enabled = !state.busy,
                    onClick = { confirm = true },
                )
            }
        }
    }
}

@Composable
private fun InstallConfirm(capability: Capability, plan: DependencyPlan, onConfirm: () -> Unit) {
    val colors = cartridgeColors()
    val reused = plan.reusedArtifacts.firstOrNull { it.id == capability.baseArtifactId }
    Text(
        buildString {
            append("本次需下载 ")
            append(formatBytes(plan.totalDownloadBytes))
            if (reused != null) {
                append("，将复用本地基座 ")
                append(reused.displayName)
            }
        },
        modifier = Modifier.padding(top = 8.dp),
        color = colors.ink,
        fontSize = 13.sp,
    )
    CompactAction("开始下载", enabled = true, inverse = true, onClick = onConfirm)
}

@Composable
private fun CapabilityDetails(capability: Capability) {
    val colors = cartridgeColors()
    val base = CapabilityCatalog.artifact(capability.baseArtifactId)
    val mirror = base?.mirrors?.firstOrNull()?.let { mirrorLabel(it.source) } ?: "—"
    val sha = base?.sha256?.take(8) ?: "—"
    Text(
        listOfNotNull(base?.displayName, base?.quantization).joinToString(" · "),
        modifier = Modifier.padding(top = 8.dp),
        color = colors.muted,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
    )
    Text(
        "$mirror  ·  $sha",
        color = colors.muted,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
    )
}
