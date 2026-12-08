package top.krushiler.tracktalk.presentation.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

class AppPalette(
    val bg: Color,
    val canvas: Color,
    val surface: Color,
    val primary: Color,
    val primaryDark: Color,
    val primarySoft: Color,
    val primaryRing: Color,
    val purple: Color,
    val online: Color,
    val offline: Color,
    val live: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val hairline: Color,
    val inputFill: Color,
    val danger: Color,
    val dangerSoft: Color,
    val warning: Color,
    val successSoft: Color,
    val slate400: Color,
    val slate300: Color,
    val inverse: Color,
    val onInverse: Color,
    val loginGradient: Brush,
    val primaryGradient: Brush,
)

val AvatarPalette = listOf(
    Color(0xFF8B5CF6),
    Color(0xFFF59E0B),
    Color(0xFFEC4899),
    Color(0xFF10B981),
    Color(0xFF2563EB),
    Color(0xFFEF4444),
    Color(0xFF06B6D4),
    Color(0xFF7C3AED),
)

private val BrandPrimary = Color(0xFF2563EB)
private val BrandPrimaryDark = Color(0xFF1D4ED8)
private val BrandPurple = Color(0xFF7C3AED)
private val BrandOnline = Color(0xFF22C55E)
private val BrandOffline = Color(0xFF94A3B8)
private val BrandLive = Color(0xFF3B82F6)
private val BrandDanger = Color(0xFFEF4444)
private val BrandWarning = Color(0xFFF59E0B)
private val BrandGradient = Brush.linearGradient(listOf(BrandPrimary, BrandPurple))

val LightAppColors = AppPalette(
    bg = Color(0xFFF4F5F9),
    canvas = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF),
    primary = BrandPrimary,
    primaryDark = BrandPrimaryDark,
    primarySoft = Color(0xFFEFF6FF),
    primaryRing = Color(0xFFBFDBFE),
    purple = BrandPurple,
    online = BrandOnline,
    offline = BrandOffline,
    live = BrandLive,
    text = Color(0xFF0F172A),
    muted = Color(0xFF64748B),
    border = Color(0xFFE2E8F0),
    hairline = Color(0xFFF1F5F9),
    inputFill = Color(0xFFF1F5F9),
    danger = BrandDanger,
    dangerSoft = Color(0xFFFEF2F2),
    warning = BrandWarning,
    successSoft = Color(0xFFF0FDF4),
    slate400 = Color(0xFF94A3B8),
    slate300 = Color(0xFFCBD5E1),
    inverse = Color(0xFF0F172A),
    onInverse = Color.White,
    loginGradient = Brush.linearGradient(
        colors = listOf(Color(0xFFEEF2FF), Color(0xFFF0F9FF), Color(0xFFF5F3FF)),
    ),
    primaryGradient = BrandGradient,
)

val DarkAppColors = AppPalette(
    bg = Color(0xFF020617),
    canvas = Color(0xFF0F172A),
    surface = Color(0xFF1E293B),
    primary = BrandPrimary,
    primaryDark = BrandPrimaryDark,
    primarySoft = Color(0xFF1E3A5F),
    primaryRing = Color(0xFF1D4ED8),
    purple = BrandPurple,
    online = BrandOnline,
    offline = BrandOffline,
    live = BrandLive,
    text = Color(0xFFF8FAFC),
    muted = Color(0xFF94A3B8),
    border = Color(0xFF334155),
    hairline = Color(0xFF273449),
    inputFill = Color(0xFF0F172A),
    danger = BrandDanger,
    dangerSoft = Color(0xFF3F1D1D),
    warning = BrandWarning,
    successSoft = Color(0xFF052E16),
    slate400 = Color(0xFF94A3B8),
    slate300 = Color(0xFF64748B),
    inverse = Color(0xFFF8FAFC),
    onInverse = Color(0xFF0F172A),
    loginGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF1E1B4B), Color(0xFF0F172A), Color(0xFF172554)),
    ),
    primaryGradient = BrandGradient,
)

val LocalAppColors = staticCompositionLocalOf { LightAppColors }

val LocalDarkTheme = staticCompositionLocalOf { false }
