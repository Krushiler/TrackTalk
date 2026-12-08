package top.krushiler.tracktalk.data.storage

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import top.krushiler.tracktalk.platform.context.androidAppContext
import top.krushiler.tracktalk.platform.context.hasAndroidAppContext

actual fun createThemeSettings(): ThemeSettings =
    if (hasAndroidAppContext()) {
        SharedPreferencesThemeSettings(androidAppContext)
    } else {
        MemoryThemeSettings()
    }

fun trackTalkStartsDark(context: Context): Boolean = when (readThemeMode(context)) {
    ThemeMode.Dark -> true
    ThemeMode.Light -> false
    ThemeMode.System ->
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}

private class SharedPreferencesThemeSettings(
    context: Context,
) : ThemeSettings {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun current(): ThemeMode = ThemeMode.fromStorage(prefs.getString(KEY, null))

    override fun observe(): Flow<ThemeMode> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == KEY) trySend(current())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(current())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    override suspend fun set(mode: ThemeMode) {
        prefs.edit().putString(KEY, mode.storageValue).apply()
    }
}

private fun readThemeMode(context: Context): ThemeMode {
    val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    return ThemeMode.fromStorage(prefs.getString(KEY, null))
}

private const val PREFS = "tracktalk_settings"
private const val KEY = "theme_mode"
