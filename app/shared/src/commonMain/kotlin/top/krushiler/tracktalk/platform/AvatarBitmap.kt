package top.krushiler.tracktalk.platform

import androidx.compose.ui.graphics.ImageBitmap

internal expect fun decodeAvatarBitmap(bytes: ByteArray): ImageBitmap?
