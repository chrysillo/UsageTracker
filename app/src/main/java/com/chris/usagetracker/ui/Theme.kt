@file:OptIn(ExperimentalTextApi::class)

package com.chris.usagetracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.chris.usagetracker.R

/**
 * Semantic colours. Each role means the same thing in both themes; only the shade changes so it
 * reads well on that ground: screen on is orange, battery green, temperature and errors red, and
 * each of the top five apps keeps one series colour on every screen.
 */
@Immutable
data class Palette(
    val dark: Boolean,
    val bg: Color,
    val raised: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val rule: Color,
    val ruleStrong: Color,
    val grid: Color,
    val track: Color,
    val sel: Color,
    val onSel: Color,
    val screenOn: Color,
    val battery: Color,
    val batteryTint: Color,
    val batteryMid: Color,
    val temperature: Color,
    val ok: Color,
    val warn: Color,
    val warnBg: Color,
    val onWarnBg: Color,
    val error: Color,
    val series: List<Color>,
    val other: Color,
    val screenOff: Color,
    val scrim: Color,
)

val LightPalette = Palette(
    dark = false,
    bg = Color(0xFFFAFAF7), raised = Color(0xFFF0EFEA),
    ink = Color(0xFF111111), ink2 = Color(0xFF53575C), ink3 = Color(0xFF6E7277),
    rule = Color(0xFFDFDED8), ruleStrong = Color(0xFF111111), grid = Color(0xFFE8E7E1), track = Color(0xFFE6E5DF),
    sel = Color(0xFF111111), onSel = Color(0xFFFFFFFF),
    screenOn = Color(0xFFE2560E), battery = Color(0xFF0E7A5A), batteryTint = Color(0x1F0E7A5A), batteryMid = Color(0xFFA7D5C6),
    temperature = Color(0xFFC42B1C), ok = Color(0xFF0E7A5A), warn = Color(0xFFB54700),
    warnBg = Color(0xFFFBE3D2), onWarnBg = Color(0xFF4A1F00), error = Color(0xFFC42B1C),
    series = listOf(Color(0xFF1F4FD1), Color(0xFFC79300), Color(0xFFC2367F), Color(0xFF6E56CF), Color(0xFF0F8FA3)),
    other = Color(0xFFCFCDC6), screenOff = Color(0xFF8A8E93), scrim = Color(0x73111111),
)

val DarkPalette = Palette(
    dark = true,
    bg = Color(0xFF0D0E10), raised = Color(0xFF1C1F23),
    ink = Color(0xFFECEEF1), ink2 = Color(0xFFA0A6AE), ink3 = Color(0xFF7D838C),
    rule = Color(0xFF25282D), ruleStrong = Color(0xFFC4C9D0), grid = Color(0xFF1E2125), track = Color(0xFF26292E),
    sel = Color(0xFFECEEF1), onSel = Color(0xFF0D0E10),
    screenOn = Color(0xFFFF8A3D), battery = Color(0xFF3DD6A8), batteryTint = Color(0x213DD6A8), batteryMid = Color(0xFF1F6B56),
    temperature = Color(0xFFFF7A6B), ok = Color(0xFF3DD6A8), warn = Color(0xFFFFA35C),
    warnBg = Color(0xFF33200F), onWarnBg = Color(0xFFFFDCC4), error = Color(0xFFFF7A6B),
    series = listOf(Color(0xFF7EA2FF), Color(0xFFF2C94C), Color(0xFFF07BC8), Color(0xFFB3A4FF), Color(0xFF5FD3E6)),
    other = Color(0xFF3E4249), screenOff = Color(0xFF6F757E), scrim = Color(0x9E000000),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

private fun sans(w: Int) = Font(R.font.inter_tight, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private fun mono(w: Int) = Font(R.font.jetbrains_mono, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

/** Inter Tight for text and big figures, JetBrains Mono for captions, axes and tabular numbers. */
val Sans = FontFamily(sans(400), sans(500), sans(600), sans(700))
val Mono = FontFamily(mono(400), mono(500), mono(700))

object Type {
    val display = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 56.sp, lineHeight = 58.sp, letterSpacing = (-1.5).sp, fontFeatureSettings = "tnum")
    val figure = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 32.sp, letterSpacing = (-0.5).sp, fontFeatureSettings = "tnum")
    val title = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 30.sp, letterSpacing = (-0.3).sp)
    val section = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 0.5.sp)
    val body = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp)
    val bodyStrong = body.copy(fontWeight = FontWeight.SemiBold)
    val small = TextStyle(fontFamily = Sans, fontSize = 13.sp, lineHeight = 19.sp)
    val cap = TextStyle(fontFamily = Mono, fontSize = 11.sp, letterSpacing = 0.6.sp)
    val num = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 13.sp)
    val axis = TextStyle(fontFamily = Mono, fontSize = 10.sp)
}

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) DarkPalette else LightPalette
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        background = p.bg, surface = p.bg, onBackground = p.ink, onSurface = p.ink, onSurfaceVariant = p.ink2,
        primary = p.ink, onPrimary = p.onSel, outline = p.ruleStrong, outlineVariant = p.rule,
        surfaceContainerLow = p.bg, surfaceContainer = p.raised, scrim = p.scrim, error = p.error,
    )
    val t = Typography()
    val typography = Typography(
        bodyLarge = t.bodyLarge.copy(fontFamily = Sans), bodyMedium = t.bodyMedium.copy(fontFamily = Sans),
        bodySmall = t.bodySmall.copy(fontFamily = Sans), labelLarge = t.labelLarge.copy(fontFamily = Sans),
        labelMedium = t.labelMedium.copy(fontFamily = Mono), labelSmall = t.labelSmall.copy(fontFamily = Mono),
        titleMedium = t.titleMedium.copy(fontFamily = Sans), headlineSmall = t.headlineSmall.copy(fontFamily = Sans),
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
