package dev.cartridge.ui.settings

import androidx.compose.ui.res.stringResource
import dev.cartridge.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Slot
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun RenameDialog(
    state: ChatUiState,
    renameId: String?,
    onDismiss: () -> Unit,
    onRename: (String, String) -> Unit,
) {
    val colors = cartridgeColors()
    val target = state.cartridges.firstOrNull { it.manifest.id == renameId } ?: return
    var text by remember(renameId) { mutableStateOf(state.names[target.manifest.id].orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.ink,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.hub_rename), fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(target.manifest.name, color = colors.muted, fontSize = 12.sp)
                BasicTextField(
                    value = text,
                    onValueChange = { text = it.take(40) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = colors.ink, fontSize = 15.sp),
                    cursorBrush = SolidColor(colors.ink),
                    singleLine = true,
                    decorationBox = { inner ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .border(Hairline, colors.hairline, Slot)
                                .background(colors.canvas, Slot)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            if (text.isEmpty()) Text(target.manifest.name, color = colors.muted, fontSize = 15.sp)
                            inner()
                        }
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onRename(target.manifest.id, text) }) { Text(stringResource(R.string.hub_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.hub_cancel), color = colors.muted) }
        },
    )
}
