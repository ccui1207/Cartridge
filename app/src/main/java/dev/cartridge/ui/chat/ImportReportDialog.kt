package dev.cartridge.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.cartridge.R
import dev.cartridge.data.formatBytes
import dev.cartridge.data.modality.ModelImportReport
import dev.cartridge.ui.theme.Hairline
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
    val arch = report.architecture ?: stringResource(R.string.ui_unknown_arch)
    val template = stringResource(if (report.hasChatTemplate) R.string.ui_template else R.string.ui_no_template)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .widthIn(max = 340.dp)
                .aspectRatio(1f)
                .background(colors.surface, RectangleShape)
                .border(Hairline, colors.hairline, RectangleShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.ui_import_model),
                    color = colors.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                )
                Text(
                    "GGUF v${report.headerVersion}",
                    color = colors.muted,
                    style = MonoMeta,
                    modifier = Modifier
                        .border(Hairline, colors.hairline, RectangleShape)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    report.fileName,
                    color = colors.ink,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.canvas, RectangleShape)
                        .border(Hairline, colors.hairline, RectangleShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "${formatBytes(report.sizeBytes)}  ·  $arch",
                        color = colors.ink,
                        style = MonoMeta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    report.contextLength?.let {
                        Text(
                            stringResource(R.string.ui_context, it),
                            color = colors.muted,
                            style = MonoMeta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        template,
                        color = colors.muted,
                        style = MonoMeta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (report.warnings.isNotEmpty() || report.blocker != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        report.warnings.forEach { warning ->
                            Text("· $warning", color = colors.muted, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                        report.blocker?.let { blocker ->
                            Text(blocker, color = colors.danger, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))
            Row(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.ui_cancel), color = colors.muted, fontSize = 14.sp)
                }
                Box(Modifier.width(Hairline).fillMaxHeight().background(colors.hairline))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(if (report.canImport) colors.inverse else colors.surface)
                        .clickable(enabled = report.canImport, onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.ui_continue_import),
                        color = if (report.canImport) colors.onInverse else colors.muted,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}
