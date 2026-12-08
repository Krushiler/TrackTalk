package top.krushiler.tracktalk.presentation.theme

import androidx.compose.runtime.Composable
import top.krushiler.tracktalk.data.storage.ThemeMode

@Composable
expect fun ApplySystemBars(mode: ThemeMode, dark: Boolean)
