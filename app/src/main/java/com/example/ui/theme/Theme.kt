package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.domain.model.AppThemeMode

private val TokyoLightColorScheme = lightColorScheme(
    primary = DeepNavy,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8EEF9),
    onPrimaryContainer = DeepNavy,
    secondary = TransitTeal,
    onSecondary = Color.White,
    secondaryContainer = TransitTealContainer,
    onSecondaryContainer = OnTransitTealContainer,
    tertiary = TacticalAmber,
    onTertiary = Color.White,
    tertiaryContainer = TacticalAmberContainer,
    onTertiaryContainer = OnTacticalAmberContainer,
    background = LightBackground,
    onBackground = OnLightPrimaryText,
    surface = LightSurface,
    onSurface = OnLightPrimaryText,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = OnLightSecondaryText,
    outline = OutlineLight,
    error = OniRed,
    onError = Color.White,
    errorContainer = OniRedContainer,
    onErrorContainer = OniRedTextOnContainer,
)

private val TokyoDarkColorScheme = darkColorScheme(
    primary = Color(0xFF93B4FF),
    onPrimary = DeepNavy,
    primaryContainer = NavyElevated,
    onPrimaryContainer = Color(0xFFE0EAFF),
    secondary = TransitTealLight,
    onSecondary = Color(0xFF002022),
    secondaryContainer = Color(0xFF004F56),
    onSecondaryContainer = TransitTealContainer,
    tertiary = TacticalAmberBright,
    onTertiary = Color(0xFF2B1300),
    tertiaryContainer = Color(0xFF662B00),
    onTertiaryContainer = TacticalAmberContainer,
    background = DarkBackground,
    onBackground = OnDarkPrimaryText,
    surface = DarkSurface,
    onSurface = OnDarkPrimaryText,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = OnDarkSecondaryText,
    outline = OutlineDark,
    error = Color(0xFFFF8A80),
    onError = Color(0xFF490006),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFFDAD6),
)

val TokyoTagShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun resolveIsDarkTheme(themeMode: AppThemeMode): Boolean = when (themeMode) {
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun TokyoTagTheme(
    themeMode: AppThemeMode = AppThemeMode.LIGHT,
    content: @Composable () -> Unit,
) {
    val isDark = resolveIsDarkTheme(themeMode)
    val colorScheme = if (isDark) TokyoDarkColorScheme else TokyoLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = TokyoTagTypography,
        shapes = TokyoTagShapes,
        content = content,
    )
}
