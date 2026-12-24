package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.model.ThemeMode

private val DarkStudioScheme = darkColorScheme(
  primary = StudioAccentDark,
  onPrimary = StudioOnAccentDark,
  primaryContainer = StudioAccentContainerDark,
  onPrimaryContainer = StudioInkDark,
  secondary = StudioMutedDark,
  onSecondary = StudioBgDark,
  secondaryContainer = StudioSurfaceHighDark,
  onSecondaryContainer = StudioInkDark,
  background = StudioBgDark,
  onBackground = StudioInkDark,
  surface = StudioSurfaceDark,
  onSurface = StudioInkDark,
  surfaceVariant = StudioSurfaceHighDark,
  onSurfaceVariant = StudioMutedDark,
  outline = StudioOutlineDark,
  outlineVariant = StudioOutlineDark,
  error = StudioErrorDark,
  errorContainer = StudioErrorContainerDark,
  onErrorContainer = StudioErrorDark,
)

private val LightPaperScheme = lightColorScheme(
  primary = PaperAccentLight,
  onPrimary = PaperOnAccentLight,
  primaryContainer = PaperAccentContainerLight,
  onPrimaryContainer = PaperInkLight,
  secondary = PaperMutedLight,
  onSecondary = PaperSurfaceLight,
  secondaryContainer = PaperSurfaceHighLight,
  onSecondaryContainer = PaperInkLight,
  background = PaperBgLight,
  onBackground = PaperInkLight,
  surface = PaperSurfaceLight,
  onSurface = PaperInkLight,
  surfaceVariant = PaperSurfaceHighLight,
  onSurfaceVariant = PaperMutedLight,
  outline = PaperOutlineLight,
  outlineVariant = PaperOutlineLight,
  error = PaperErrorLight,
  errorContainer = PaperErrorContainerLight,
  onErrorContainer = PaperErrorLight,
)

private val ZushikiShapes = Shapes(
  small = RoundedCornerShape(8.dp),
  medium = RoundedCornerShape(12.dp),
  large = RoundedCornerShape(16.dp),
)

@Composable
fun ZushikiTheme(
  themeMode: ThemeMode = ThemeMode.DarkStudio,
  content: @Composable () -> Unit,
) {
  val systemDark = isSystemInDarkTheme()
  val colorScheme = when (themeMode) {
    ThemeMode.DarkStudio -> DarkStudioScheme
    ThemeMode.LightPaper -> LightPaperScheme
    ThemeMode.System -> if (systemDark) DarkStudioScheme else LightPaperScheme
    ThemeMode.Dynamic -> {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val ctx = LocalContext.current
        if (systemDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
      } else {
        if (systemDark) DarkStudioScheme else LightPaperScheme
      }
    }
  }

  MaterialTheme(
    colorScheme = colorScheme,
    typography = ZushikiTypography,
    shapes = ZushikiShapes,
    content = content,
  )
}
