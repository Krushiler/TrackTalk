package top.krushiler.tracktalk

import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController

fun MainViewController() = ComposeUIViewController(
    configure = {
        // Screens lift focused fields with ime insets. The default behavior also pans the
        // scene by the keyboard height from a stale focus rect, so the chat composer jumps
        // by two keyboards until the first character.
        onFocusBehavior = OnFocusBehavior.DoNothing
    },
) { App() }