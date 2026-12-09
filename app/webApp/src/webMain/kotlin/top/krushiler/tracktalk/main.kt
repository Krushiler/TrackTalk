package top.krushiler.tracktalk

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    prepareWebApp {
        ComposeViewport {
            App()
        }
    }
}

internal expect fun prepareWebApp(start: () -> Unit)
