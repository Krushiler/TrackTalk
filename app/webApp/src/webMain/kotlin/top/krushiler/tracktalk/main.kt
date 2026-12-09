package top.krushiler.tracktalk

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val downloadUrl = document.querySelector("meta[name='tracktalk-download-url']")
        ?.getAttribute("content")
        ?.trim()
        .orEmpty()

    prepareWebApp {
        ComposeViewport {
            App(downloadUrl = downloadUrl)
        }
    }
}

internal expect fun prepareWebApp(start: () -> Unit)
