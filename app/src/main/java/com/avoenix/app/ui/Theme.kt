package com.avoenix.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avoenix.app.core.ThemeMode
import com.avoenix.app.core.Tokens

fun Tokens.Set.c(argb: Int) = Color(argb)

@Composable
fun AvoenixTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val t = Tokens.of(mode)
    val scheme = (if (t.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Color(t.accent), onPrimary = Color(t.onAccent),
        primaryContainer = Color(t.raisedHigh), onPrimaryContainer = Color(t.text),
        secondary = Color(t.accent), onSecondary = Color(t.onAccent),
        secondaryContainer = Color(t.raisedHigh), onSecondaryContainer = Color(t.text),
        background = Color(t.bg), onBackground = Color(t.text),
        surface = Color(t.bg), onSurface = Color(t.text),
        surfaceVariant = Color(t.raised), onSurfaceVariant = Color(t.muted),
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Color(t.bg), surfaceContainerLow = Color(t.surface),
        surfaceContainer = Color(t.surface), surfaceContainerHigh = Color(t.raised),
        surfaceContainerHighest = Color(t.raisedHigh),
        outline = Color(t.stroke), outlineVariant = Color(t.stroke),
        error = Color(t.danger), onError = Color.White, errorContainer = Color(t.raised), onErrorContainer = Color(t.danger),
        scrim = Color.Black
    )
    val base = FontFamily.Default
    val type = Typography(
        headlineMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp),
        titleLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
        titleMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
        titleSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = TextStyle(fontFamily = base, fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = base, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = base, fontSize = 12.sp, lineHeight = 17.sp),
        labelLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
        labelSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.8.sp)
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp)
    )
    MaterialTheme(colorScheme = scheme, typography = type, shapes = shapes, content = content)
}

/** Semantic colours that Material's scheme has no slot for. */
object Semantic {
    fun ok(mode: ThemeMode) = Color(Tokens.of(mode).ok)
    fun warn(mode: ThemeMode) = Color(Tokens.of(mode).warn)
    fun danger(mode: ThemeMode) = Color(Tokens.of(mode).danger)
}
