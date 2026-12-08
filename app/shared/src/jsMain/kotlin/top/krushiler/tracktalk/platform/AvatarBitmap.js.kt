package top.krushiler.tracktalk.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap

internal actual fun decodeAvatarBitmap(bytes: ByteArray): ImageBitmap? = bytes.decodeToImageBitmap()
