package dev.cartridge.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import dev.cartridge.data.decodeChatImage

@Composable
internal fun ChatImage(path: String, modifier: Modifier) {
    val bitmap = remember(path) { decodeChatImage(path)?.asImageBitmap() } ?: return
    Image(bitmap, contentDescription = "图片", modifier = modifier, contentScale = ContentScale.Crop)
}
