package top.krushiler.tracktalk.data.storage

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

enum class ThemeMode {
    Light,
    Dark,
    System,
    ;

    val storageValue: String
        get() = when (this) {
            Light -> "light"
            Dark -> "dark"
            System -> "system"
        }

    companion object {
        fun fromStorage(value: String?): ThemeMode = when (value) {
            "light" -> Light
            "dark" -> Dark
            else -> System
        }
    }
}

interface ThemeSettings {
    fun current(): ThemeMode

    fun observe(): Flow<ThemeMode>

    suspend fun set(mode: ThemeMode)
}

class MemoryThemeSettings : ThemeSettings {
    private val state = MutableStateFlow(ThemeMode.System)

    override fun current(): ThemeMode = state.value

    override fun observe(): Flow<ThemeMode> = state

    override suspend fun set(mode: ThemeMode) {
        state.value = mode
    }
}

expect fun createThemeSettings(): ThemeSettings
