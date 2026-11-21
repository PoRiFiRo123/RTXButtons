package com.carlink.app.ui.premium

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.carlink.app.ui.theme.LocalLiteRendering
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass

/**
 * MotoPlay: Liquid Glass, in the spirit of iOS's material, on MotoPlay's own screens.
 *
 * [Atmosphere] captures its canvas into a [HazeState] and provides it here; every [GlassCard]
 * (cards, chips, glass buttons, settings groups) then refracts and blurs that canvas through
 * Haze's Glass effect. Where no canvas is provided (the switcher's overlay windows over the
 * CarPlay or Android Auto picture, sheets in their own window) or in lite rendering, glass keeps
 * CarLink's flat translucent look, so nothing is ever blurred over the projected picture.
 */
val LocalGlassBackdrop = staticCompositionLocalOf<HazeState?> { null }

/** Real glass behind this surface when a canvas is available; otherwise nothing. */
@Composable
fun Modifier.liquidGlass(shape: Shape): Modifier {
    val backdrop = LocalGlassBackdrop.current
    if (backdrop == null || LocalLiteRendering.current) return this
    val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(16.dp)
    val style = remember(rounded) {
        GlassStyle.regular.then {
            shape(rounded)
            // A whisper of white so the glass reads on the dark canvas without hiding the refraction.
            tint(Color.White.copy(alpha = 0.06f))
            // A soft top-lit highlight; Glass's default centre light left bright glints mid-surface.
            specularIntensity(0.3f)
            lightPosition(Alignment.TopCenter)
        }
    }
    return this.hazeGlass(input = HazeInput.Sources(backdrop), style = style)
}
