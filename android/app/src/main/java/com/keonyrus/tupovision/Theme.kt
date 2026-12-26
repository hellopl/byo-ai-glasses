package com.keonyrus.tupovision

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The peach of the app icon; the same in both themes. */
val Peach = Color(0xFFFBAA84)

private val Dark =
    darkColorScheme(
        primary = Color(0xFFFFB595),
        onPrimary = Color(0xFF552008),
        primaryContainer = Color(0xFF72351B),
        onPrimaryContainer = Color(0xFFFFDBCD),
        secondary = Color(0xFFE7BEAD),
        onSecondary = Color(0xFF442A1F),
        secondaryContainer = Color(0xFF4A342B),
        onSecondaryContainer = Color(0xFFFFDBCD),
        tertiary = Color(0xFFE3C46D),
        onTertiary = Color(0xFF3D2F00),
        background = Color(0xFF151211),
        onBackground = Color(0xFFEFE0DB),
        surface = Color(0xFF151211),
        onSurface = Color(0xFFEFE0DB),
        surfaceVariant = Color(0xFF3A3330),
        onSurfaceVariant = Color(0xFFC9B8B1),
        surfaceContainerLowest = Color(0xFF100D0C),
        surfaceContainerLow = Color(0xFF1D1918),
        surfaceContainer = Color(0xFF221E1C),
        surfaceContainerHigh = Color(0xFF2D2826),
        surfaceContainerHighest = Color(0xFF383230),
        outline = Color(0xFFA08C84),
        outlineVariant = Color(0xFF4A413D),
        error = Color(0xFFFFB4AB),
        errorContainer = Color(0xFF5C2A24),
        onErrorContainer = Color(0xFFFFDAD6),
    )

private val Light =
    lightColorScheme(
        primary = Color(0xFF9A4523),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFFFDBCD),
        onPrimaryContainer = Color(0xFF5B2409),
        secondary = Color(0xFF77574A),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFFFDBCD),
        onSecondaryContainer = Color(0xFF5D4034),
        tertiary = Color(0xFF735C0C),
        onTertiary = Color.White,
        background = Color(0xFFFFF8F5),
        onBackground = Color(0xFF231916),
        surface = Color(0xFFFFF8F5),
        onSurface = Color(0xFF231916),
        surfaceVariant = Color(0xFFF1DFD8),
        onSurfaceVariant = Color(0xFF65544D),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFFFF1EB),
        surfaceContainer = Color(0xFFFBEAE4),
        surfaceContainerHigh = Color(0xFFF5E4DE),
        surfaceContainerHighest = Color(0xFFEFDFD8),
        outline = Color(0xFF85736C),
        outlineVariant = Color(0xFFD8C2BA),
        error = Color(0xFFBA1A1A),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF7A1A14),
    )

private val AppShapes =
    Shapes(
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(32.dp),
    )

private val AppTypography =
    Typography().run {
      copy(
          headlineLarge = headlineLarge.copy(fontWeight = FontWeight.SemiBold),
          headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
          titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
      )
    }

/** Light or dark, as on the phone. */
@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
  MaterialTheme(
      colorScheme = if (dark) Dark else Light,
      shapes = AppShapes,
      typography = AppTypography,
      content = content,
  )
}
