package com.offlinewardrobe.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Indigo dye, turmeric and madder: three cloth dyes on a cool, neutral ground that does not tint the photos.
private val Light = lightColorScheme(
    primary = Color(0xFF2F3E78), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE1F7), onPrimaryContainer = Color(0xFF17204A),
    secondary = Color(0xFF7A5200), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE0A8), onSecondaryContainer = Color(0xFF2C1B00),
    tertiary = Color(0xFF93304B), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFD9DF), onTertiaryContainer = Color(0xFF3F0017),
    background = Color(0xFFF3F4F8), onBackground = Color(0xFF1A1C25),
    surface = Color(0xFFF3F4F8), onSurface = Color(0xFF1A1C25),
    surfaceVariant = Color(0xFFE1E4EE), onSurfaceVariant = Color(0xFF454A5C),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFE9EBF3), surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE1E4EE),
    outline = Color(0xFF6F7488), outlineVariant = Color(0xFFC5C9D8),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB9C4FF), onPrimary = Color(0xFF1B2756),
    primaryContainer = Color(0xFF34417A), onPrimaryContainer = Color(0xFFDCE1F7),
    secondary = Color(0xFFF3BE63), onSecondary = Color(0xFF412D00),
    secondaryContainer = Color(0xFF5E4200), onSecondaryContainer = Color(0xFFFFE0A8),
    tertiary = Color(0xFFFFB1C1), onTertiary = Color(0xFF5A1129),
    tertiaryContainer = Color(0xFF77293F), onTertiaryContainer = Color(0xFFFFD9DF),
    background = Color(0xFF11131B), onBackground = Color(0xFFE3E5EF),
    surface = Color(0xFF11131B), onSurface = Color(0xFFE3E5EF),
    surfaceVariant = Color(0xFF343848), onSurfaceVariant = Color(0xFFC5C9D8),
    surfaceContainerLowest = Color(0xFF0C0E14), surfaceContainerLow = Color(0xFF1B1E29),
    surfaceContainer = Color(0xFF1B1E29), surfaceContainerHigh = Color(0xFF252938),
    surfaceContainerHighest = Color(0xFF303546),
    outline = Color(0xFF8F94A8), outlineVariant = Color(0xFF454A5C),
)

private val Type = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** True when movement should be cut to a minimum. */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun WardrobeTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (dark) Dark else Light,
    shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)),
    typography = Type,
    content = content,
)
