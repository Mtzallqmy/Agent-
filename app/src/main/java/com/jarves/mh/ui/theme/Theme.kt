package com.jarves.mh.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val PocketOrange = Color(0xFFF28C52)
val PocketBlue = Color(0xFF9BB0FF)
private val StudioViolet = Color(0xFFCBB6FF)
val PocketGreen = Color(0xFF69D69E)
val PocketBackground = Color(0xFF0B1020)
val PocketSurface = Color(0xFF151B2B)
val PocketSurfaceVariant = Color(0xFF222B40)
val PocketOutline = Color(0xFF2A3240)

private val DarkColors = darkColorScheme(
    primary = PocketBlue,
    onPrimary = Color(0xFF061B4F),
    primaryContainer = Color(0xFF23366A),
    onPrimaryContainer = Color(0xFFDEE5FF),
    secondary = StudioViolet,
    onSecondary = Color(0xFF382361),
    tertiary = PocketGreen,
    onTertiary = Color(0xFF00391E),
    background = PocketBackground,
    onBackground = Color(0xFFE6EDF3),
    surface = PocketSurface,
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = PocketSurfaceVariant,
    onSurfaceVariant = Color(0xFF9AA0A6),
    outline = PocketOutline,
    outlineVariant = Color(0xFF333B4A),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF284DB9),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE4FF),
    onPrimaryContainer = Color(0xFF071A4B),
    secondary = Color(0xFF6848AA),
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Color(0xFF1B8A5A),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF6F8FA),
    onBackground = Color(0xFF1F2328),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F2328),
    surfaceVariant = Color(0xFFEAEFF5),
    onSurfaceVariant = Color(0xFF57606A),
    outline = Color(0xFFD0D7DE),
    outlineVariant = Color(0xFFD8DEE4),
)

private val AmoledColors = DarkColors.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0D14),
    surfaceContainer = Color(0xFF101521),
    surfaceContainerHigh = PocketSurface,
    surfaceContainerHighest = PocketSurfaceVariant,
)

enum class AppThemeMode { SYSTEM, DARK, LIGHT, AMOLED, DYNAMIC }

@Composable
fun AppThemeMode.usesDarkColors(): Boolean = when (this) {
    AppThemeMode.DARK, AppThemeMode.AMOLED -> true
    AppThemeMode.LIGHT -> false
    AppThemeMode.SYSTEM, AppThemeMode.DYNAMIC -> isSystemInDarkTheme()
}

@Composable
fun PocketTheme(themeMode: AppThemeMode = AppThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val isDark = themeMode.usesDarkColors()
    val context = LocalContext.current
    val colors = when {
        themeMode == AppThemeMode.AMOLED -> AmoledColors
        themeMode == AppThemeMode.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        isDark -> DarkColors
        else -> LightColors
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}
