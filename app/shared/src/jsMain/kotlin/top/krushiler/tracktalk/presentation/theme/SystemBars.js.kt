package top.krushiler.tracktalk.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import top.krushiler.tracktalk.data.storage.ThemeMode
import web.dom.document

@Suppress("UNUSED_PARAMETER")
@Composable
actual fun ApplySystemBars(mode: ThemeMode, dark: Boolean) {
    SideEffect {
        document.documentElement.style.colorScheme = mode.colorScheme
    }
}

private val ThemeMode.colorScheme: String
    get() = when (this) {
        ThemeMode.Dark -> "dark"
        ThemeMode.Light -> "light"
        ThemeMode.System -> "light dark"
    }
