package dev.cartridge.ui.catalog

import androidx.compose.ui.res.stringResource
import dev.cartridge.R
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
            Text(stringResource(R.string.hub_current), modifier = Modifier.weight(1f), color = colors.muted, style = MonoMeta)
            if (ram != null) Text(ram, color = colors.muted, style = MonoMeta)
        }
        if (!state.modelReady) {
            Text(stringResource(R.string.hub_none), color = colors.ink, fontSize = 14.sp)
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
                SourceChip(if (verified) stringResource(R.string.hub_verified) else stringResource(R.string.hub_local))
                val mounted = state.mountedId?.let { id -> state.cartridges.firstOrNull { it.manifest.id == id } }
                if (mounted != null) {
                    val name = state.names[mounted.manifest.id]?.takeIf(String::isNotBlank) ?: mounted.manifest.name
                    SourceChip(stringResource(R.string.hub_mounted, name))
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
                stringResource(R.string.hub_link),
                modifier = Modifier.weight(1f),
                color = colors.ink,
                fontSize = 14.sp,
            )
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) stringResource(R.string.hub_collapse) else stringResource(R.string.hub_expand),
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
                    InlineAction(stringResource(R.string.hub_cancel), enabled = true, onClick = onCancel)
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
                                if (link.isEmpty()) Text(stringResource(R.string.hub_paste), color = colors.muted, fontSize = 13.sp)
                                inner()
                            }
                        },
                    )
                    InlineAction(stringResource(R.string.hub_resolve), enabled = link.isNotBlank() && !resolution.loading, inverse = true, onClick = {
                        submitted = link.trim()
                        selected = null
                        includeMmproj = true
                        onResolve(submitted)
                    })
                }
                if (link.trim() == submitted) {
                    if (resolution.loading) ModelMetadata(stringResource(R.string.hub_fetching))
                    resolution.error?.let { Text(it, color = colors.danger, fontSize = 13.sp) }
                    resolution.result?.let { result ->
                        val source = if (result.isDirectLink) stringResource(R.string.hub_direct) else mirrorLabel(result.source)
                        ModelMetadata("${result.title} · $source")
                        if (result.onlySplitShards) {
                            Text(stringResource(R.string.hub_split), color = colors.ink, fontSize = 13.sp)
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
                                    ModelMetadata(stringResource(R.string.hub_unsupported))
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
                                        option.mmproj?.let { stringResource(R.string.hub_paired) },
                                        stringResource(R.string.hub_projector).takeIf { projectionOnly },
                                    ).joinToString(" · "),
                                )
                                if (active) {
                                    if (projectionOnly) {
                                        ModelMetadata(if (state.modelReady) stringResource(R.string.hub_check) else stringResource(R.string.hub_load_first))
                                    }
                                    option.mmproj?.let { projection ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .toggleable(includeMmproj, role = Role.Checkbox) { includeMmproj = it },
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(includeMmproj, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                                            ModelMetadata(stringResource(R.string.hub_attach_file, projection.fileName, artifactInfo(projection, resolution.reusedHashes)))
                                        }
                                    }
                                    val reused = model.sha256 in resolution.reusedHashes &&
                                        (!includeMmproj || option.mmproj == null || option.mmproj.sha256 in resolution.reusedHashes)
                                    InlineAction(
                                        label = when {
                                            reused && projectionOnly -> stringResource(R.string.hub_attach_local)
                                            reused -> stringResource(R.string.hub_load_local)
                                            projectionOnly -> stringResource(R.string.hub_download_attach)
                                            else -> stringResource(R.string.hub_download_load)
                                        },
                                        enabled = !state.busy && !transferring && (!projectionOnly || state.modelReady),
                                        inverse = true,
                                        onClick = { onDownload(model.id, includeMmproj) },
                                    )
                                } else {
                                    InlineAction(stringResource(R.string.hub_choose), enabled = !transferring, onClick = {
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

@Composable
private fun artifactInfo(artifact: Artifact, reused: Set<String>): String {
    val size = if (artifact.sizeBytes > 0) formatBytes(artifact.sizeBytes) else stringResource(R.string.hub_unknown)
    val hash = when {
        artifact.sha256 in reused -> stringResource(R.string.hub_found)
        artifact.sha256.isNotBlank() -> "SHA-256 ${artifact.sha256.take(8)}"
        else -> stringResource(R.string.hub_hash)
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
