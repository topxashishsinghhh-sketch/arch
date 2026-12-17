package com.arch.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ============================================================================
// COLOR SCHEMES
// ============================================================================

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF64B5F6),        // Light blue
    primaryContainer = Color(0xFF1565C0),
    secondary = Color(0xFF81C784),       // Light green
    secondaryContainer = Color(0xFF2E7D32),
    tertiary = Color(0xFFFFB74D),        // Light amber
    tertiaryContainer = Color(0xFFF57F17),
    surface = Color(0xFF1E1E1E),
    surfaceVariant = Color(0xFF2D2D2D),
    background = Color(0xFF121212),
    error = Color(0xFFEF5350),
    onPrimary = Color(0xFF000000),
    onSecondary = Color(0xFF000000),
    onSurface = Color(0xFFFFFFFF),
    outline = Color(0xFF666666),
    outlineVariant = Color(0xFF444444)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF1565C0),
    primaryContainer = Color(0xFFBBDEFB),
    secondary = Color(0xFF2E7D32),
    secondaryContainer = Color(0xFFC8E6C9),
    tertiary = Color(0xFFF57F17),
    tertiaryContainer = Color(0xFFFFF3E0),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF5F5F5),
    background = Color(0xFFFAFAFA),
    error = Color(0xFFC62828),
    onPrimary = Color(0xFFFFFFFF),
    onSecondary = Color(0xFFFFFFFF),
    onSurface = Color(0xFF000000),
    outline = Color(0xFF999999),
    outlineVariant = Color(0xFFCCCCCC)
)

// ============================================================================
// THEME COMPOSABLE
// ============================================================================

@Composable
fun SkydiveTheme(
    darkTheme: Boolean = true, // Default to dark for developer tool
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = Shapes,
        content = content
    )
}

// ============================================================================
// TYPOGRAPHY
// ============================================================================

val Typography = androidx.compose.material3.Typography(
    displayLarge = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 57.sp,
        lineHeight = 64.sp,
        letterSpacing = -0.25.sp
    ),
    displayMedium = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 45.sp,
        lineHeight = 52.sp
    ),
    displaySmall = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 36.sp,
        lineHeight = 44.sp
    ),
    headlineLarge = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 32.sp,
        lineHeight = 40.sp
    ),
    headlineMedium = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 28.sp,
        lineHeight = 36.sp
    ),
    headlineSmall = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 24.sp,
        lineHeight = 32.sp
    ),
    titleLarge = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    titleSmall = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp
    ),
    bodySmall = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontיות.fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    ),
    labelLarge = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    ),
    labelSmall = androidx.compose.material3.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
)

// ============================================================================
// SHAPES
// ============================================================================

val Shapes = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
)

// ============================================================================
// CUSTOM COLORS
// ============================================================================

object SkydiveColors {
    // Status colors
    val Connected = Color(0xFF4CAF50)    // Green
    val Connecting = Color(0xFFFF9800)   // Orange
    val Disconnected = Color(0xFF9E9E9E) // Grey
    val Error = Color(0xFFF44336)        // Red
    val Warning = Color(0xFFFFC107)      // Amber
    
    // Mode colors
    val DryRun = Color(0xFF2196F3)       // Blue
    val Background = Color(0xFF9C27B0)   // Purple
    val Drive = Color(0xFF4CAF50)        // Green
    val Guide = Color(0xFFFF9800)        // Orange
    
    // Command status
    val CommandPending = Color(0xFF2196F3)
    val CommandRunning = Color(0xFFFF9800)
    val CommandSuccess = Color(0xFF4CAF50)
    val CommandFailed = Color(0xFFF44336)
    
    // Overlay
    val OverlayBg = Color(0xCC000000)
    val OverlayCard = Color(0xFF1E1E1E)
}

// ============================================================================
// EXTENSIONS
// ============================================================================

@Composable
fun ModeColor(mode: com.archai.skydive.protocol.Mode): Color {
    return when (mode) {
        com.archai.skydive.protocol.Mode.DRY_RUN -> SkydiveColors.DryRun
        com.archai.skydive.protocol.Mode.BACKGROUND -> SkydiveColors.Background
        com.archai.skydive.protocol.Mode.DRIVE -> SkydiveColors.Drive
        com.archai.skydive.protocol.Mode.GUIDE -> SkydiveColors.Guide
    }
}

@Composable
fun StateColor(state: com.archai.skydive.session.SessionState): Color {
    return when (state) {
        com.archai.skydive.session.SessionState.RUNNING -> SkydiveColors.Connected
        com.archai.skydive.session.SessionState.STARTING,
        com.archai.skydive.session.SessionState.CONNECTING -> SkydiveColors.Connecting
        com.archai.skydive.session.SessionState.PAUSED -> SkydiveColors.Warning
        com.archai.skydive.session.SessionState.ERROR -> SkydiveColors.Error
        else -> SkydiveColors.Disconnected
    }
}
