package com.carlink.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * MotoPlay's look, shared with the user's other apps (Room Lights, Paisa Pulse): the iOS system
 * palette (true black / grouped gray canvas, solid #1C1C1E / white cards, iOS greens, reds and
 * oranges), one accent the rider picks ([Accent]), and glass only on controls that float over
 * content (the tab bar, round buttons, map controls). Light and dark follow the system unless
 * Settings forces one.
 */
@Immutable
data class CarLinkExtColors(
    val onSurfaceTertiary: Color,
    /** "Live": connected, success checks; always with an icon. */
    val success: Color,
    /** "Caution": applies next connection, Lab frame. */
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val engineCarPlay: Color,
    val engineAndroidAuto: Color,
    /** Letterbox and projection hand-off. */
    val bgDeep: Color,
    /** Kept for older callers: the canvas has no lights any more (both equal the background). */
    val atmosphereLight: Color,
    val atmosphereFill: Color,
    /** Solid card surface (iOS secondary grouped background) and its pressed state. */
    val glassFill: Color,
    val glassFillPressed: Color,
    /** Card edges: none on solid cards (transparent), kept for callers that draw a border. */
    val glassStrokeTop: Color,
    val glassStrokeBottom: Color,
    /** Separators between rows inside a card. */
    val hairline: Color,
    /** iOS "fill": secondary buttons, segmented controls, text fields. */
    val fill: Color,
    /** Floating glass controls' tint over the canvas (tab bar, map buttons). */
    val floating: Color,
    val red: Color,
    val orange: Color,
    val green: Color,
)

/** The accent presets (iOS system colors; dark and light variants), plus a custom colour. */
enum class Accent(val dark: Color, val light: Color, val label: String) {
    ORANGE(Color(0xFFFF9F0A), Color(0xFFFF9500), "Orange"),
    YELLOW(Color(0xFFFFD60A), Color(0xFFFFCC00), "Yellow"),
    PINK(Color(0xFFFF375F), Color(0xFFFF2D55), "Pink"),
    PURPLE(Color(0xFFBF5AF2), Color(0xFFAF52DE), "Purple"),
    INDIGO(Color(0xFF7D7AFF), Color(0xFF5856D6), "Indigo"),
    BLUE(Color(0xFF0A84FF), Color(0xFF007AFF), "Blue"),
    TEAL(Color(0xFF40C8E0), Color(0xFF30B0C7), "Teal"),
    GREEN(Color(0xFF30D158), Color(0xFF34C759), "Green"),
    CUSTOM(Color(0xFFFF9F0A), Color(0xFFFF9500), "Custom");

    fun color(dark: Boolean, custom: Color?): Color = if (this == CUSTOM && custom != null) custom else if (dark) this.dark else light
}

/** Text on an accent fill: black on bright accents (yellow, green, teal, orange), white otherwise. */
fun onAccent(accent: Color): Color = if (accent.luminance() > 0.38f) Color.Black else Color.White

internal object CarLinkDark {
    private val text = Color(0xFFF5F5F7)
    private val text2 = Color(0x99EBEBF5)
    private val text3 = Color(0x4DEBEBF5)

    fun scheme(accent: Color): ColorScheme = darkColorScheme(
        primary = accent, onPrimary = onAccent(accent),
        primaryContainer = accent.copy(alpha = 0.22f).compositeOn(Color(0xFF1C1C1E)), onPrimaryContainer = text,
        secondary = Color(0xFF8E8E93), onSecondary = Color.Black,
        secondaryContainer = Color(0xFF2C2C2E), onSecondaryContainer = text,
        tertiary = Color(0xFF30D158), onTertiary = Color.Black,
        background = Color.Black, onBackground = text,
        surface = Color.Black, onSurface = text,
        surfaceVariant = Color(0xFF2C2C2E), onSurfaceVariant = text2,
        surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF1C1C1E),
        surfaceContainer = Color(0xFF1C1C1E), surfaceContainerHigh = Color(0xFF2C2C2E),
        surfaceContainerHighest = Color(0xFF3A3A3C),
        surfaceBright = Color(0xFF2C2C2E), surfaceDim = Color.Black,
        inverseSurface = text, inverseOnSurface = Color.Black, inversePrimary = accent,
        outline = text3, outlineVariant = Color(0x24FFFFFF),
        error = Color(0xFFFF453A), onError = Color.White,
        errorContainer = Color(0xFF3A1A18), onErrorContainer = Color(0xFFFFDAD6),
        scrim = Color.Black,
    )

    val ext = CarLinkExtColors(
        onSurfaceTertiary = Color(0xFF8D8D93),
        success = Color(0xFF30D158),
        warning = Color(0xFFFF9F0A), warningContainer = Color(0xFF3A2A10), onWarningContainer = Color(0xFFFFE3B8),
        engineCarPlay = text, engineAndroidAuto = Color(0xFF30D158),
        bgDeep = Color.Black,
        atmosphereLight = Color.Black, atmosphereFill = Color.Black,
        glassFill = Color(0xFF1C1C1E), glassFillPressed = Color(0xFF2C2C2E),
        glassStrokeTop = Color.Transparent, glassStrokeBottom = Color.Transparent,
        hairline = Color(0x24FFFFFF),
        fill = Color(0x3D767680), floating = Color(0xB31C1C1E),
        red = Color(0xFFFF453A), orange = Color(0xFFFF9F0A), green = Color(0xFF30D158),
    )
}

internal object CarLinkLight {
    private val text = Color.Black
    private val text2 = Color(0x993C3C43)
    private val text3 = Color(0x4D3C3C43)

    fun scheme(accent: Color): ColorScheme = lightColorScheme(
        primary = accent, onPrimary = onAccent(accent),
        primaryContainer = accent.copy(alpha = 0.16f).compositeOn(Color.White), onPrimaryContainer = text,
        secondary = Color(0xFF8E8E93), onSecondary = Color.White,
        secondaryContainer = Color(0xFFE5E5EA), onSecondaryContainer = text,
        tertiary = Color(0xFF34C759), onTertiary = Color.White,
        background = Color(0xFFF2F2F7), onBackground = text,
        surface = Color(0xFFF2F2F7), onSurface = text,
        surfaceVariant = Color(0xFFE5E5EA), onSurfaceVariant = text2,
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
        surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFE5E5EA),
        surfaceContainerHighest = Color(0xFFD1D1D6),
        surfaceBright = Color.White, surfaceDim = Color(0xFFE5E5EA),
        inverseSurface = Color(0xFF1C1C1E), inverseOnSurface = Color.White, inversePrimary = accent,
        outline = text3, outlineVariant = Color(0x4A3C3C43),
        error = Color(0xFFFF3B30), onError = Color.White,
        errorContainer = Color(0xFFFFE5E3), onErrorContainer = Color(0xFF410002),
        scrim = Color.Black,
    )

    val ext = CarLinkExtColors(
        onSurfaceTertiary = Color(0xFF8A8A8E),
        success = Color(0xFF248A3D),
        warning = Color(0xFFC93400), warningContainer = Color(0xFFFFE9CC), onWarningContainer = Color(0xFF2B1700),
        engineCarPlay = text, engineAndroidAuto = Color(0xFF248A3D),
        bgDeep = Color.Black,
        atmosphereLight = Color(0xFFF2F2F7), atmosphereFill = Color(0xFFF2F2F7),
        glassFill = Color.White, glassFillPressed = Color(0xFFE5E5EA),
        glassStrokeTop = Color.Transparent, glassStrokeBottom = Color.Transparent,
        hairline = Color(0x4A3C3C43),
        fill = Color(0x1F787880), floating = Color(0xCCFFFFFF),
        red = Color(0xFFFF3B30), orange = Color(0xFFFF9500), green = Color(0xFF34C759),
    )
}

/** [this] (translucent) over an opaque [background], as one opaque colour. */
internal fun Color.compositeOn(background: Color): Color {
    val a = alpha
    return Color(red * a + background.red * (1 - a), green * a + background.green * (1 - a), blue * a + background.blue * (1 - a), 1f)
}

val LocalCarLinkColors = staticCompositionLocalOf { CarLinkDark.ext }
