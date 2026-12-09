package dev.cartridge.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.formatBytes
import dev.cartridge.data.modality.ModelImportReport
import dev.cartridge.ui.theme.MonoMeta
import dev.cartridge.ui.theme.cartridgeColors

/** Shows what the GGUF header says before a multi-gigabyte copy starts. */
@Composable
internal fun ImportReportDialog(
    report: ModelImportReport,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = cartridgeColors()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.ink,
        tonalElevation = 0.dp,
        title = { Text("导入模型", fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    report.fileName,
                    color = colors.ink,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${formatBytes(report.sizeBytes)} · GGUF v${report.headerVersion} · ${report.architecture ?: "架构未知"}",
                    color = colors.muted,
                    style = MonoMeta,
                )
                report.contextLength?.let {
                    Text("上下文 $it tokens", color = colors.muted, style = MonoMeta)
                }
                Text(
                    if (report.hasChatTemplate) "含对话模板" else "无对话模板，将按架构自动选择",
                    color = colors.muted,
                    style = MonoMeta,
                )
                report.warnings.forEach { warning ->
                    Text("· $warning", color = colors.muted, fontSize = 12.sp)
                }
                report.blocker?.let { blocker ->
                    Text(blocker, color = colors.danger, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = report.canImport) {
                Text("继续导入", color = if (report.canImport) colors.ink else colors.muted)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.ink)
            }
        },
    )
}
