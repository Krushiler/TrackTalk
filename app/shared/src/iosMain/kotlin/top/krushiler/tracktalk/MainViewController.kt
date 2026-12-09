package top.krushiler.tracktalk

import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSProcessInfo

fun MainViewController() = ComposeUIViewController(
    configure = {
        // Screens lift focused fields with ime insets. The default behavior also pans the
        // scene by the keyboard height from a stale focus rect, so the chat composer jumps
        // by two keyboards until the first character.
        onFocusBehavior = OnFocusBehavior.DoNothing
    },
) {
    val baseUrl = NSProcessInfo.processInfo.environment["TRACKTALK_API_BASE_URL"] as? String
    App(baseUrl = baseUrl?.takeIf { it.isNotBlank() } ?: "https://api.gms.krushiler.top")
}
