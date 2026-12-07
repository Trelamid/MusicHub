package com.musichub.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.musichub.data.AppTheme

private val Night = darkColorScheme(
    primary = Color(0xFF75E6B5), onPrimary = Color(0xFF073729),
    primaryContainer = Color(0xFF1E4F3E), onPrimaryContainer = Color(0xFFB8F4D6),
    secondary = Color(0xFFB1C9C0), secondaryContainer = Color(0xFF294038),
    onSecondaryContainer = Color(0xFFD4E8DE),
    background = Color(0xFF101714), onBackground = Color(0xFFE7EFEA),
    surface = Color(0xFF17201C), onSurface = Color(0xFFE7EFEA),
    surfaceVariant = Color(0xFF26362E), onSurfaceVariant = Color(0xFFB5C9BE),
    surfaceContainer = Color(0xFF1B2721), surfaceContainerHigh = Color(0xFF23332B),
    outline = Color(0xFF788C80), outlineVariant = Color(0xFF34463C)
)

private val Day = lightColorScheme(
    primary = Color(0xFF126A4B), onPrimary = Color.White,
    primaryContainer = Color(0xFFCBF3DE), onPrimaryContainer = Color(0xFF0C4833),
    secondary = Color(0xFF4F685C), secondaryContainer = Color(0xFFDDEBE3),
    onSecondaryContainer = Color(0xFF244035),
    background = Color(0xFFF7FAF8), onBackground = Color(0xFF16221B),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF16221B),
    surfaceVariant = Color(0xFFE1EAE4), onSurfaceVariant = Color(0xFF475B50),
    surfaceContainer = Color(0xFFEEF4EF), surfaceContainerHigh = Color(0xFFE4EFE7),
    outline = Color(0xFF73877B), outlineVariant = Color(0xFFCFDDD4)
)

@Composable
fun HubTheme(theme: AppTheme, content: @Composable () -> Unit) {
    val dark = when (theme) {
        AppTheme.DARK -> true
        AppTheme.LIGHT -> false
        AppTheme.SYSTEM -> isSystemInDarkTheme()
    }
    val view = LocalView.current
    val activity = LocalActivity.current
    SideEffect {
        activity?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = if (dark) Night else Day) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (dark) HubWallpaper(Modifier.matchParentSize())
            content()
        }
    }
}
