package dev.cartridge.ui.catalog

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.catalog.Artifact
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.catalog.mirrorLabel
import dev.cartridge.data.download.CapabilityInstaller
import dev.cartridge.data.formatBytes
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.adaptive.modalityBadge
import dev.cartridge.ui.chat.shortModelName
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.CodeBlockShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.MonoMeta
import dev.cartridge.ui.theme.Pill
import dev.cartridge.ui.theme.Tag
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun CurrentModelCard(state: ChatUiState, memory: DeviceMemorySnapshot) {
    val colors = cartridgeColors()
    val ram = DeviceMemoryAdvisor.ramLabel(memory.totalMemBytes)
    ModelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("CURRENT MODEL", modifier = Modifier.weight(1f), color = colors.muted, style = MonoMeta)
            if (ram != null) Text(ram, color = colors.muted, style = MonoMeta)
        }
        if (!state.modelReady) {
            Text("尚未加载基座", color = colors.ink, fontSize = 14.sp)
        } else {
            val verified = CapabilityCatalog.artifacts.any {
                it.type == ArtifactType.BASE_MODEL && it.sha256.equals(state.modelSha256, ignoreCase = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    shortModelName(state.modelLabel),
                    modifier = Modifier.weight(1f),
                    color = colors.ink,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    modalityBadge(state.modelProfile.modality),
                    modifier = Modifier
                        .clip(Capsule)
                        .border(Hairline, colors.hairline, Capsule)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    color = colors.ink,
                    style = MonoMeta,
                )
            }
            val meta = buildList {
                if (state.modelBytes > 0L) add(formatBytes(state.modelBytes))
                if (state.modelSha256.isNotBlank()) add("SHA-256 ${state.modelSha256.take(8)}")
            }.joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, color = colors.muted, style = MonoMeta)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SourceChip(if (verified) "目录已验证" else "本地自定义基座")
                val mounted = state.mountedId?.let { id -> state.cartridges.firstOrNull { it.manifest.id == id } }
                if (mounted != null) {
                    val name = state.names[mounted.manifest.id]?.takeIf(String::isNotBlank) ?: mounted.manifest.name
                    SourceChip("已挂载 $name")
                }
            }
        }
    }
}

@Composable
internal fun RemoteModelImport(
    state: ChatUiState,
    onResolve: (String) -> Unit,
    onDownload: (String, Boolean) -> Unit,
    onCancel: () -> Unit,
    initiallyExpanded: Boolean = false,
) {
    val colors = cartridgeColors()
    val resolution = state.remoteImport
    val progress = state.capabilityInstall?.takeIf { it.capabilityId == CapabilityInstaller.REMOTE_ID }
    val transferring = progress != null && !progress.done && progress.error == null
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var link by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var includeMmproj by rememberSaveable { mutableStateOf(true) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .border(Hairline, colors.hairline, CardShape)
                .background(colors.surface)
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "从魔搭 / Hugging Face 链接导入",
                modifier = Modifier.weight(1f),
                color = colors.ink,
                fontSize = 14.sp,
            )
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = colors.muted,
                modifier = Modifier.size(18.dp).rotate(if (expanded) 180f else 0f),
            )
        }
        if (transferring) {
            ModelCard {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(colors.hairline),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress.percent.coerceIn(0, 100) / 100f)
                            .height(3.dp)
                            .background(colors.ink),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        buildString {
                            append("${progress.index}/${progress.total} · ${progress.percent}%")
                            if (progress.mirrorLabel.isNotBlank()) append(" · ").append(progress.mirrorLabel)
                            formatMegabytesPerSecond(progress.bytesPerSecond)?.let { append(" · ").append(it) }
                        },
                        modifier = Modifier.weight(1f),
                        color = colors.muted,
                        style = MonoMeta,
                    )
                    InlineAction("取消", enabled = true, onClick = onCancel)
                }
            }
        }
        progress?.error?.let { Text(it, color = colors.danger, fontSize = 13.sp) }
        AnimatedVisibility(expanded) {
            ModelCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicTextField(
                        value = link,
                        onValueChange = { link = it },
                        modifier = Modifier
                            .weight(1f)
                            .clip(CodeBlockShape)
                            .border(Hairline, colors.hairline, CodeBlockShape)
                            .background(colors.canvas)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        singleLine = true,
                        textStyle = TextStyle(color = colors.ink, fontSize = 13.sp),
                        cursorBrush = SolidColor(colors.ink),
                        decorationBox = { inner ->
                            Box {
                                if (link.isEmpty()) Text("仓库链接或 GGUF 直链", color = colors.muted, fontSize = 13.sp)
                                inner()
                            }
                        },
                    )
                    InlineAction("解析", enabled = link.isNotBlank() && !resolution.loading, inverse = true, onClick = {
                        submitted = link.trim()
                        selected = null
                        includeMmproj = true
                        onResolve(submitted)
                    })
                }
                if (link.trim() == submitted) {
                    if (resolution.loading) ModelMetadata("正在解析模型文件…")
                    resolution.error?.let { Text(it, color = colors.danger, fontSize = 13.sp) }
                    resolution.result?.let { result ->
                        val source = if (result.isDirectLink) "用户直链导入" else mirrorLabel(result.source)
                        ModelMetadata("${result.title} · $source")
                        if (result.onlySplitShards) {
                            Text("暂不支持分片 GGUF 模型", color = colors.ink, fontSize = 13.sp)
                        }
                        result.models.forEach { option ->
                            val model = option.model
                            if (option.isSplitShard) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(CardShape)
                                        .border(Hairline, colors.hairline, CardShape)
                                        .padding(8.dp),
                                ) {
                                    Text(model.displayName, color = colors.muted, fontSize = 13.sp)
                                    ModelMetadata("分片模型 · 暂不支持")
                                }
                                return@forEach
                            }
                            val active = selected == model.id
                            val projectionOnly = model.type == ArtifactType.MMPROJ
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(CardShape)
                                    .border(Hairline, if (active) colors.ink else colors.hairline, CardShape)
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(model.displayName, color = colors.ink, fontSize = 13.sp)
                                ModelMetadata(
                                    listOfNotNull(
                                        model.quantization,
                                        artifactInfo(model, resolution.reusedHashes),
                                        option.mmproj?.let { "配套投影" },
                                        "视觉投影".takeIf { projectionOnly },
                                    ).joinToString(" · "),
                                )
                                if (active) {
                                    if (projectionOnly) {
                                        ModelMetadata(if (state.modelReady) "请确认投影与当前基座配套" else "请先加载配套基座")
                                    }
                                    option.mmproj?.let { projection ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .toggleable(includeMmproj, role = Role.Checkbox) { includeMmproj = it },
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(includeMmproj, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                                            ModelMetadata("下载并绑定 ${projection.fileName} · ${artifactInfo(projection, resolution.reusedHashes)}")
                                        }
                                    }
                                    val reused = model.sha256 in resolution.reusedHashes &&
                                        (!includeMmproj || option.mmproj == null || option.mmproj.sha256 in resolution.reusedHashes)
                                    InlineAction(
                                        label = when {
                                            reused && projectionOnly -> "绑定本地投影"
                                            reused -> "加载本地文件"
                                            projectionOnly -> "确认下载并绑定"
                                            else -> "确认下载并加载"
                                        },
                                        enabled = !state.busy && !transferring && (!projectionOnly || state.modelReady),
                                        inverse = true,
                                        onClick = { onDownload(model.id, includeMmproj) },
                                    )
                                } else {
                                    InlineAction("选择", enabled = !transferring, onClick = {
                                        selected = model.id
                                        includeMmproj = true
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun artifactInfo(artifact: Artifact, reused: Set<String>): String {
    val size = if (artifact.sizeBytes > 0) formatBytes(artifact.sizeBytes) else "体积未知"
    val hash = when {
        artifact.sha256 in reused -> "SHA-256 已命中本地"
        artifact.sha256.isNotBlank() -> "SHA-256 ${artifact.sha256.take(8)}"
        else -> "下载后计算 SHA-256"
    }
    return "$size · $hash"
}

@Composable
private fun ModelCard(content: @Composable () -> Unit) {
    val colors = cartridgeColors()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .border(Hairline, colors.hairline, CardShape)
            .background(colors.surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
private fun ModelMetadata(value: String) {
    Text(value, color = cartridgeColors().muted, style = MonoMeta)
}

@Composable
private fun SourceChip(label: String) {
    val colors = cartridgeColors()
    Text(
        label,
        modifier = Modifier
            .clip(Tag)
            .border(Hairline, colors.hairline, Tag)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = colors.ink,
        style = MonoMeta,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun InlineAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    inverse: Boolean = false,
) {
    val colors = cartridgeColors()
    Text(
        label,
        modifier = Modifier
            .clip(Pill)
            .background(if (inverse && enabled) colors.inverse else Color.Transparent)
            .border(Hairline, if (inverse && enabled) colors.inverse else colors.hairline, Pill)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        color = when {
            !enabled -> colors.faint
            inverse -> colors.onInverse
            else -> colors.ink
        },
        fontSize = 13.sp,
    )
}
