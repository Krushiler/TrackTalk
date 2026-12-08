@file:OptIn(ExperimentalWasmJsInterop::class)

package top.krushiler.tracktalk.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsString
import kotlin.js.toJsString
import top.krushiler.tracktalk.data.storage.ThemeMode

@Suppress("UNUSED_PARAMETER")
@Composable
actual fun ApplySystemBars(mode: ThemeMode, dark: Boolean) {
    val scheme = mode.colorScheme
    SideEffect {
        setDocumentColorScheme(scheme.toJsString())
    }
}

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(scheme) => { document.documentElement.style.colorScheme = scheme }")
private fun setDocumentColorScheme(scheme: JsString) {
    error("Implemented in JavaScript")
}

private val ThemeMode.colorScheme: String
    get() = when (this) {
        ThemeMode.Dark -> "dark"
        ThemeMode.Light -> "light"
        ThemeMode.System -> "light dark"
    }
