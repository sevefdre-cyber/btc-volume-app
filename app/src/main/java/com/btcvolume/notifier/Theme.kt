package com.btcvolume.notifier

import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Mode d'apparence choisi : SYSTEM, LIGHT ou DARK. */
object ThemeState {
    val mode = mutableStateOf("SYSTEM")
}

val LocalDark = staticCompositionLocalOf { true }

// Sombre : graphite profond, cartes légèrement relevées, accent jaune
private val DarkColors = darkColorScheme(
    primary = Color(0xFFF0B90B),
    onPrimary = Color(0xFF111111),
    primaryContainer = Color(0xFF2D2504),
    onPrimaryContainer = Color(0xFFFFE08A),
    background = Color(0xFF0A0D12),
    onBackground = Color(0xFFEAECEF),
    surface = Color(0xFF10141A),
    onSurface = Color(0xFFEAECEF),
    surfaceVariant = Color(0xFF151A21),
    onSurfaceVariant = Color(0xFF8B95A5),
    secondaryContainer = Color(0xFF232A33),
    onSecondaryContainer = Color(0xFFEAECEF),
    outline = Color(0xFF2B323C),
    outlineVariant = Color(0xFF1E242C)
)

// Clair : fond gris très doux, cartes blanches bordées, accent turquoise
private val LightColors = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3F4F1),
    onPrimaryContainer = Color(0xFF0B4F49),
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF111827),
    surface = Color.White,
    onSurface = Color(0xFF111827),
    surfaceVariant = Color.White,
    onSurfaceVariant = Color(0xFF5B6472),
    secondaryContainer = Color(0xFFE3F4F1),
    onSecondaryContainer = Color(0xFF0F766E),
    outline = Color(0xFFE1E6ED),
    outlineVariant = Color(0xFFEEF1F5)
)

private val BaseTypo = Typography()

/** Hiérarchie typographique resserrée ; chiffres tabulaires pour que les prix et les pourcentages restent alignés. */
private val AppTypography = Typography(
    headlineSmall = BaseTypo.headlineSmall.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleMedium = BaseTypo.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleSmall = BaseTypo.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
    bodyLarge = BaseTypo.bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum"),
    bodyMedium = BaseTypo.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, fontFeatureSettings = "tnum"),
    bodySmall = BaseTypo.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp, fontFeatureSettings = "tnum"),
    labelMedium = BaseTypo.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = BaseTypo.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold)
)

/** Coins plus arrondis, cohérents sur les champs, puces et cartes. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** Hausse / baisse : teintes adaptées à chaque mode pour rester lisibles. */
val UpColor: Color
    @Composable get() = if (LocalDark.current) Color(0xFF0ECB81) else Color(0xFF047857)

val DownColor: Color
    @Composable get() = if (LocalDark.current) Color(0xFFF6465D) else Color(0xFFB91C1C)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val mode = ThemeState.mode.value
    val dark = when (mode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> isSystemInDarkTheme()
    }
    val scheme = if (dark) DarkColors else LightColors
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            window.statusBarColor = scheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark
        }
    }
    CompositionLocalProvider(LocalDark provides dark) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
