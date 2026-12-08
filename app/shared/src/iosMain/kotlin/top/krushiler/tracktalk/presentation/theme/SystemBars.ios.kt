package top.krushiler.tracktalk.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.uikit.LocalUIViewController
import platform.UIKit.UIUserInterfaceStyle
import top.krushiler.tracktalk.data.storage.ThemeMode

@Suppress("UNUSED_PARAMETER")
@Composable
actual fun ApplySystemBars(mode: ThemeMode, dark: Boolean) {
    val controller = LocalUIViewController.current
    SideEffect {
        controller.overrideUserInterfaceStyle = when (mode) {
            ThemeMode.Dark -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
            ThemeMode.Light -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            ThemeMode.System -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
        }
    }
}
