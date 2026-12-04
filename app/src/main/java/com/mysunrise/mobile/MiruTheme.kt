package com.mysunrise.mobile

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class MiruThemeMode(val label: String) { SYSTEM("시스템"), LIGHT("라이트"), DARK("다크") }

internal fun miruAppearance(context: Context) = context.getSharedPreferences("miru_appearance", Context.MODE_PRIVATE)

internal fun readMiruTheme(context: Context): MiruThemeMode {
    val name = miruAppearance(context).getString("theme", null)
    return MiruThemeMode.entries.firstOrNull { it.name == name } ?: MiruThemeMode.SYSTEM
}

@Composable
internal fun MiruTheme(mode: MiruThemeMode, content: @Composable () -> Unit) {
    val dark = mode == MiruThemeMode.DARK || mode == MiruThemeMode.SYSTEM && isSystemInDarkTheme()
    val type = Typography()
    MaterialTheme(colorScheme = if (dark) darkColorScheme(
        primary = Color(0xFFB9CCFF), onPrimary = Color(0xFF14274C),
        primaryContainer = Color(0xFF293A61), onPrimaryContainer = Color(0xFFE5EDFF),
        tertiary = Color(0xFFF4C69C), onTertiary = Color(0xFF44290F),
        tertiaryContainer = Color(0xFF55381E), onTertiaryContainer = Color(0xFFFFDCC0),
        background = Color(0xFF10172B), onBackground = Color(0xFFF0F3FE),
        surface = Color(0xFF1B253D), onSurface = Color(0xFFF0F3FE),
        surfaceVariant = Color(0xFF2D3A57), onSurfaceVariant = Color(0xFFD0DAF0),
        surfaceContainer = Color(0xFF202B44), surfaceContainerHigh = Color(0xFF27344F),
        outline = Color(0xFF9DAAC7), outlineVariant = Color(0xFF4D5D7B),
    ) else lightColorScheme(
        primary = Color(0xFF364F91), onPrimary = Color.White,
        primaryContainer = Color(0xFFDDE6FF), onPrimaryContainer = Color(0xFF1B305C),
        tertiary = Color(0xFF824D26), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFFCE3CC), onTertiaryContainer = Color(0xFF45280F),
        background = Color(0xFFEDF2FC), surface = Color(0xFFF9FBFF), onSurface = Color(0xFF1B2945),
        surfaceVariant = Color(0xFFE1E9F9), onSurfaceVariant = Color(0xFF425372),
        surfaceContainer = Color(0xFFF0F4FC), surfaceContainerHigh = Color(0xFFE9EFFB),
        outline = Color(0xFF617394), outlineVariant = Color(0xFFB6C5E2),
    ), typography = type.copy(
        headlineLarge = type.headlineLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, letterSpacing = (-.8).sp),
        headlineMedium = type.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp),
        headlineSmall = type.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        titleLarge = type.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-.2).sp),
        bodyMedium = type.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        labelLarge = type.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    ), shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(19.dp), large = RoundedCornerShape(30.dp)), content = content)
}

@Composable
internal fun miruBackdrop(): Brush = with(MaterialTheme.colorScheme) {
    Brush.verticalGradient(listOf(background, surface))
}

@Composable
internal fun MiruGlassPanel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(colors.surface.copy(alpha = .94f), colors.surfaceContainerHigh.copy(alpha = .88f))))
            .padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
    }
    val panel = modifier.fillMaxWidth()
    val border = BorderStroke(1.dp, colors.outlineVariant)
    val shape = MaterialTheme.shapes.large
    if (onClick == null) Surface(panel, shape = shape, color = Color.Transparent, border = border, content = body)
    else Surface(onClick, panel, shape = shape, color = Color.Transparent, border = border, content = body)
}

@Composable
internal fun MiruAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit) {
    FilledTonalButton(onClick, modifier.heightIn(min = 48.dp), enabled = enabled,
        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 9.dp), content = content)
}

@Composable
internal fun MiruTextField(value: String, onValueChange: (String) -> Unit, label: String) {
    OutlinedTextField(value, onValueChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh))
}
