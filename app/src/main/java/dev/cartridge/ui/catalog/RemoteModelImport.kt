package dev.cartridge.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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
import dev.cartridge.ui.settings.CompactAction
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun CurrentModelCard(state: ChatUiState) {
    val colors = cartridgeColors()
    ModelCard {
        ModelMetadata("CURRENT MODEL")
        if (!state.modelReady) {
            Text("尚未加载基座", color = colors.ink, fontSize = 14.sp)
            return@ModelCard
        }
        val verified = CapabilityCatalog.artifacts.any {
            it.type == ArtifactType.BASE_MODEL && it.sha256.equals(state.modelSha256, ignoreCase = true)
        }
        val modality = modalityBadge(state.modelProfile.modality)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(state.modelLabel, Modifier.weight(1f), color = colors.ink, fontSize = 14.sp)
            Text(
                modality,
                Modifier.border(Hairline, colors.hairline, RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        ModelMetadata("${formatBytes(state.modelBytes)} · SHA-256 ${state.modelSha256.take(8)}")
        ModelMetadata(if (verified) "目录已验证" else "本地自定义基座")
        if (state.mountedId != null) {
            val card = state.cartridges.firstOrNull { it.manifest.id == state.mountedId }
            card?.let {
                val name = state.names[it.manifest.id]?.takeIf(String::isNotBlank) ?: it.manifest.name
                ModelMetadata("已挂载 $name")
            }
        }
        if (!verified) ModelMetadata("目录仅复用 SHA-256 完全相同的文件。哈希不同的目录项仍需下载。")
    }
}

@Composable
internal fun RemoteModelImport(
    state: ChatUiState,
    onResolve: (String) -> Unit,
    onDownload: (String, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = cartridgeColors()
    val resolution = state.remoteImport
    val progress = state.capabilityInstall?.takeIf { it.capabilityId == CapabilityInstaller.REMOTE_ID }
    val transferring = progress != null && !progress.done && progress.error == null
    var expanded by rememberSaveable { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var includeMmproj by rememberSaveable { mutableStateOf(true) }

    ModelCard {
        CompactAction("从魔搭 / HF 链接导入", enabled = true, onClick = { expanded = !expanded })
        if (expanded) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = link,
                    onValueChange = { link = it },
                    modifier = Modifier.weight(1f)
                        .border(Hairline, colors.hairline, RoundedCornerShape(8.dp))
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
                CompactAction("解析", link.isNotBlank() && !resolution.loading, inverse = true, onClick = {
                    submitted = link.trim()
                    selected = null
                    includeMmproj = true
                    onResolve(submitted)
                })
            }
        }
        if (expanded && link.trim() == submitted) {
            if (resolution.loading) ModelMetadata("正在解析模型文件…")
            resolution.error?.let { Text(it, color = colors.ink, fontSize = 13.sp) }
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
                            Modifier.fillMaxWidth()
                                .border(Hairline, colors.hairline, RoundedCornerShape(8.dp))
                                .padding(8.dp),
                        ) {
                            Text(model.displayName, color = colors.muted, fontSize = 13.sp)
                            ModelMetadata("分片模型 · 暂不支持")
                        }
                        return@forEach
                    }
                    val active = selected == model.id
                    val projectionOnly = model.type == ArtifactType.MMPROJ
                    Column(Modifier.fillMaxWidth().border(Hairline, colors.hairline, RoundedCornerShape(8.dp)).padding(8.dp)) {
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
                            if (projectionOnly) ModelMetadata(
                                if (state.modelReady) "请确认投影与当前基座配套" else "请先加载配套基座",
                            )
                            option.mmproj?.let { projection ->
                                Row(
                                    Modifier.fillMaxWidth().toggleable(includeMmproj, role = Role.Checkbox) { includeMmproj = it },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(includeMmproj, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                                    ModelMetadata("下载并绑定 ${projection.fileName} · ${artifactInfo(projection, resolution.reusedHashes)}")
                                }
                            }
                            val reused = model.sha256 in resolution.reusedHashes &&
                                (!includeMmproj || option.mmproj == null || option.mmproj.sha256 in resolution.reusedHashes)
                            CompactAction(
                                when {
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
                            CompactAction("选择", enabled = !transferring, onClick = {
                                selected = model.id
                                includeMmproj = true
                            })
                        }
                    }
                }
            }
        }
        if (transferring) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${progress.index}/${progress.total} · ${progress.percent}% · ${progress.mirrorLabel}",
                    Modifier.weight(1f), color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                CompactAction("取消", enabled = true, onClick = onCancel)
            }
        }
        progress?.error?.let { Text(it, color = colors.ink, fontSize = 13.sp) }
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
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().background(colors.surface, shape).border(Hairline, colors.hairline, shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
private fun ModelMetadata(value: String) {
    Text(value, color = cartridgeColors().muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
}
