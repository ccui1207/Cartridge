package dev.cartridge.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import dev.cartridge.R
import dev.cartridge.data.decodeChatImage

@Composable
internal fun ChatImage(path: String, modifier: Modifier) {
    val bitmap = remember(path) { decodeChatImage(path)?.asImageBitmap() } ?: return
    Image(bitmap, contentDescription = stringResource(R.string.ui_image), modifier = modifier, contentScale = ContentScale.Crop)
}
