package com.flownotes.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val light = lightColorScheme(
    primary = Color(0xFF216B57),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD2E9DC),
    onPrimaryContainer = Color(0xFF174336),
    background = Color(0xFFF5F7F4),
    onBackground = Color(0xFF202B25),
    surface = Color(0xFFFBFCFA),
    onSurface = Color(0xFF202B25),
    surfaceVariant = Color(0xFFE3E9E3),
    onSurfaceVariant = Color(0xFF506057),
    surfaceContainer = Color(0xFFEFF3ED),
    surfaceContainerHigh = Color(0xFFE8EFE6),
    outline = Color(0xFF738278),
    outlineVariant = Color(0xFFD6E0D7),
    error = Color(0xFFA43F48),
)

private val dark = darkColorScheme(
    primary = Color(0xFF9AD6BE),
    onPrimary = Color(0xFF12392D),
    primaryContainer = Color(0xFF25473B),
    onPrimaryContainer = Color(0xFFD4EDDF),
    background = Color(0xFF141C19),
    onBackground = Color(0xFFEDF3EF),
    surface = Color(0xFF19231E),
    onSurface = Color(0xFFEDF3EF),
    surfaceVariant = Color(0xFF2A3A32),
    onSurfaceVariant = Color(0xFFAFBFB4),
    surfaceContainer = Color(0xFF212E27),
    surfaceContainerHigh = Color(0xFF283A31),
    outline = Color(0xFF8C9E92),
    outlineVariant = Color(0xFF3A4B41),
    error = Color(0xFFFFB2B4),
)

private val type = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
)

@Composable
fun FlowNotesTheme(useDark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (useDark) dark else light, typography = type, content = content)
}
