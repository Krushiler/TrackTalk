package top.krushiler.tracktalk.data.storage

import kotlinx.browser.localStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

actual fun createThemeSettings(): ThemeSettings = BrowserThemeSettings()

private class BrowserThemeSettings : ThemeSettings {
    private val state = MutableStateFlow(read())

    override fun current(): ThemeMode = state.value

    override fun observe(): Flow<ThemeMode> = state

    override suspend fun set(mode: ThemeMode) {
        write(mode.storageValue)
        state.value = mode
    }

    private fun read(): ThemeMode = try {
        ThemeMode.fromStorage(localStorage.getItem(KEY))
    } catch (_: Throwable) {
        ThemeMode.System
    }

    private fun write(value: String) {
        try {
            localStorage.setItem(KEY, value)
        } catch (_: Throwable) {
            // Private browsing can reject storage. The choice stays in memory for this page.
        }
    }

    private companion object {
        const val KEY = "theme_mode"
    }
}
