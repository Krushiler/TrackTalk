package top.krushiler.tracktalk.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.Font
import org.koin.compose.koinInject
import top.krushiler.tracktalk.data.storage.ThemeMode
import top.krushiler.tracktalk.data.storage.ThemeSettings
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.dm_sans_bold
import tracktalk.app.shared.generated.resources.dm_sans_semibold
import tracktalk.app.shared.generated.resources.inter_regular

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val settings = koinInject<ThemeSettings>()
    val mode by settings.observe().collectAsState(settings.current())
    val dark = when (mode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> isSystemInDarkTheme()
    }
    val colors = if (dark) DarkAppColors else LightAppColors
    ApplySystemBars(mode, dark)
    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalDarkTheme provides dark,
    ) {
        MaterialTheme(
            colorScheme = appColorScheme(colors, dark),
            typography = appTypography(colors),
            shapes = AppShapes,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = colors.canvas,
                contentColor = colors.text,
            ) {
                content()
            }
        }
    }
}

@Composable
private fun appColorScheme(colors: AppPalette, dark: Boolean) = if (dark) {
    darkColorScheme(
        primary = colors.primary,
        onPrimary = Color.White,
        primaryContainer = colors.primarySoft,
        onPrimaryContainer = colors.text,
        secondary = colors.purple,
        onSecondary = Color.White,
        background = colors.canvas,
        onBackground = colors.text,
        surface = colors.surface,
        onSurface = colors.text,
        surfaceVariant = colors.hairline,
        onSurfaceVariant = colors.muted,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surface,
        surfaceContainerHighest = colors.inputFill,
        error = colors.danger,
        onError = Color.White,
        errorContainer = colors.dangerSoft,
        onErrorContainer = colors.danger,
        outline = colors.border,
        outlineVariant = colors.hairline,
        inverseSurface = colors.inverse,
        inverseOnSurface = colors.onInverse,
    )
} else {
    lightColorScheme(
        primary = colors.primary,
        onPrimary = Color.White,
        primaryContainer = colors.primarySoft,
        onPrimaryContainer = colors.primaryDark,
        secondary = colors.purple,
        onSecondary = Color.White,
        background = colors.canvas,
        onBackground = colors.text,
        surface = colors.surface,
        onSurface = colors.text,
        surfaceVariant = colors.hairline,
        onSurfaceVariant = colors.muted,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surface,
        surfaceContainerHighest = colors.inputFill,
        error = colors.danger,
        onError = Color.White,
        errorContainer = colors.dangerSoft,
        onErrorContainer = colors.danger,
        outline = colors.border,
        outlineVariant = colors.hairline,
        inverseSurface = colors.inverse,
        inverseOnSurface = colors.onInverse,
    )
}

@Composable
private fun appTypography(colors: AppPalette): Typography {
    val dmSans = FontFamily(
        Font(Res.font.dm_sans_semibold, FontWeight.SemiBold),
        Font(Res.font.dm_sans_bold, FontWeight.Bold),
    )
    val inter = FontFamily(
        Font(Res.font.inter_regular, FontWeight.Normal),
    )
    return Typography(
        displaySmall = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.Bold,
            fontSize = 28.sp,
            letterSpacing = (-0.5).sp,
            color = colors.text,
        ),
        headlineMedium = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            color = colors.text,
        ),
        headlineSmall = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            color = colors.text,
        ),
        titleLarge = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = colors.text,
        ),
        titleMedium = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            color = colors.text,
        ),
        titleSmall = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            color = colors.text,
        ),
        bodyLarge = TextStyle(
            fontFamily = inter,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
            color = colors.text,
        ),
        bodyMedium = TextStyle(
            fontFamily = inter,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            color = colors.muted,
        ),
        bodySmall = TextStyle(
            fontFamily = inter,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            color = colors.muted,
        ),
        labelLarge = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = colors.muted,
        ),
        labelSmall = TextStyle(
            fontFamily = dmSans,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            letterSpacing = 0.8.sp,
            color = colors.slate400,
        ),
    )
}

@Composable
fun appTextFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = LocalAppColors.current.inputFill,
    unfocusedContainerColor = LocalAppColors.current.inputFill,
    disabledContainerColor = LocalAppColors.current.inputFill,
    errorContainerColor = LocalAppColors.current.inputFill,
    focusedIndicatorColor = LocalAppColors.current.primary,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    errorIndicatorColor = LocalAppColors.current.danger,
    cursorColor = LocalAppColors.current.primary,
    errorCursorColor = LocalAppColors.current.danger,
    focusedTextColor = LocalAppColors.current.text,
    unfocusedTextColor = LocalAppColors.current.text,
    focusedLabelColor = LocalAppColors.current.muted,
    unfocusedLabelColor = LocalAppColors.current.muted,
    focusedPlaceholderColor = LocalAppColors.current.slate400,
    unfocusedPlaceholderColor = LocalAppColors.current.slate400,
)
