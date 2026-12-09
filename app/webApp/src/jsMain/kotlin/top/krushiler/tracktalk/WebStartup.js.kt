package top.krushiler.tracktalk

import org.jetbrains.skiko.wasm.onWasmReady
import org.maplibre.compose.browser.installMaplibreCompose

internal actual fun prepareWebApp(start: () -> Unit) {
    onWasmReady {
        installMaplibreCompose()
        start()
    }
}
