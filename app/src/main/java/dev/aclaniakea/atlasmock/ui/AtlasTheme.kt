package dev.aclaniakea.atlasmock.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import dev.aclaniakea.atlasmock.model.ThemeMode

private val AtlasLightColors = lightColorScheme(
    primary = Color(0xFF006A67),
    secondary = Color(0xFF4A6361),
    tertiary = Color(0xFF4B607C),
)

private val AtlasDarkColors = darkColorScheme(
    primary = Color(0xFF4FDAD5),
    secondary = Color(0xFFB1CCCA),
    tertiary = Color(0xFFB3C8E8),
)

@Composable
fun AtlasTheme(
    monetEnabled: Boolean,
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val colors = when {
        monetEnabled && Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(context)
        monetEnabled && Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        dark -> AtlasDarkColors
        else -> AtlasLightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}
