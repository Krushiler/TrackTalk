package top.krushiler.tracktalk.data.storage

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import platform.Foundation.NSUserDefaults

actual fun createThemeSettings(): ThemeSettings = IosThemeSettings()

private class IosThemeSettings : ThemeSettings {
    private val defaults = NSUserDefaults.standardUserDefaults
    private val state = MutableStateFlow(read())

    override fun current(): ThemeMode = state.value

    override fun observe(): Flow<ThemeMode> = state

    override suspend fun set(mode: ThemeMode) {
        defaults.setObject(mode.storageValue, forKey = KEY)
        state.value = mode
    }

    private fun read(): ThemeMode = ThemeMode.fromStorage(defaults.stringForKey(KEY))

    private companion object {
        const val KEY = "theme_mode"
    }
}
