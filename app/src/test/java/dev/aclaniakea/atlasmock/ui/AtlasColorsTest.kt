package dev.aclaniakea.atlasmock.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class AtlasColorsTest {
    @Test fun lightThemeTextHasAccessibleContrast() = checkTextContrast(AtlasLightColors)
    @Test fun darkThemeTextHasAccessibleContrast() = checkTextContrast(AtlasDarkColors)

    private fun checkTextContrast(colors: ColorScheme) {
        val pairs = listOf(
            "primary" to (colors.onPrimary to colors.primary),
            "primaryContainer" to (colors.onPrimaryContainer to colors.primaryContainer),
            "secondary" to (colors.onSecondary to colors.secondary),
            "secondaryContainer" to (colors.onSecondaryContainer to colors.secondaryContainer),
            "tertiary" to (colors.onTertiary to colors.tertiary),
            "tertiaryContainer" to (colors.onTertiaryContainer to colors.tertiaryContainer),
            "error" to (colors.onError to colors.error),
            "errorContainer" to (colors.onErrorContainer to colors.errorContainer),
            "surface" to (colors.onSurface to colors.surface),
            "card" to (colors.onSurface to colors.surfaceContainerLow),
            "card supporting text" to (colors.onSurfaceVariant to colors.surfaceContainerLow),
            "overlay" to (colors.onSurface to colors.surfaceContainerHigh),
            "inverse surface" to (colors.inverseOnSurface to colors.inverseSurface),
        )
        pairs.forEach { (role, pair) ->
            val ratio = contrast(pair.first, pair.second)
            assertTrue("$role text contrast $ratio must be at least 4.5:1", ratio >= 4.5)
        }
    }

    private fun contrast(first: Color, second: Color): Double {
        val a = first.luminance().toDouble()
        val b = second.luminance().toDouble()
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
}
