package dev.aclaniakea.atlasmock.ui

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.aclaniakea.atlasmock.model.ThemeMode

internal fun atlasColorScheme(context: Context, monetEnabled: Boolean, dark: Boolean): ColorScheme = when {
    monetEnabled && Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(context)
    monetEnabled && Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
    dark -> AtlasDarkColors
    else -> AtlasLightColors
}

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
    val colors = atlasColorScheme(context, monetEnabled, dark)
    MaterialTheme(colorScheme = colors, content = content)
}
