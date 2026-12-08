package com.rinkstream.pricehawk.ui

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

private val Light = lightColorScheme(
    primary = Color(0xFF0E5E4E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC6EBDD),
    onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4B635B),
    tertiary = Color(0xFFB3541E),
    background = Color(0xFFF8F6F2),
    surface = Color(0xFFF8F6F2),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8BD5BE),
    onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF0E5E4E),
    onPrimaryContainer = Color(0xFFC6EBDD),
    tertiary = Color(0xFFFFB68F),
)

/** Colours for price movement that read well in both themes. */
object PriceColors {
    val down = Color(0xFF1B8A4B)
    val up = Color(0xFFC0392B)
    val warn = Color(0xFFB7791F)
}

@Composable
fun PriceHawkTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> {
            val ctx = LocalContext.current
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
