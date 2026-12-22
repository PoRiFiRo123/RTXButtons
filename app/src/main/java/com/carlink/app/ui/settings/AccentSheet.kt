package com.carlink.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.carlink.app.R
import com.carlink.app.ui.premium.GlassSheet
import com.carlink.app.ui.premium.SheetHeader
import com.carlink.app.ui.theme.Accent
import com.carlink.app.ui.theme.CarLinkTokens
import com.carlink.app.ui.theme.UiProfile
import com.carlink.app.ui.theme.onAccent

/** MotoPlay's accent: the eight presets, or a custom hue. Applies at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccentSheet(current: Accent, custom: Int?, onSelect: (Accent, Int?) -> Unit, onDismiss: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val swatch = if (CarLinkTokens.profile == UiProfile.CAR) 76.dp else 52.dp
    var hue by remember { mutableFloatStateOf(custom?.let { hueOf(Color(it)) } ?: 200f) }
    GlassSheet(onDismiss = onDismiss) {
        SheetHeader(stringResource(R.string.carlink_settings_accent), stringResource(R.string.carlink_settings_accent_detail))
        Spacer(Modifier.height(20.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Accent.entries.filter { it != Accent.CUSTOM }.forEach { accent ->
                Swatch(accent.color(dark, null), accent.label, accent == current, swatch) { onSelect(accent, null) }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.carlink_settings_accent_custom), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        val customColor = Color.hsv(hue, 0.78f, if (dark) 1f else 0.92f)
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)
                .background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.78f, 1f) })))
            Slider(hue, { hue = it }, valueRange = 0f..359f,
                onValueChangeFinished = { onSelect(Accent.CUSTOM, Color.hsv(hue, 0.78f, if (dark) 1f else 0.92f).toArgb()) },
                colors = SliderDefaults.colors(thumbColor = customColor, activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent))
        }
        Swatch(customColor, stringResource(R.string.carlink_settings_accent_custom), current == Accent.CUSTOM, swatch) {
            onSelect(Accent.CUSTOM, customColor.toArgb())
        }
    }
}

@Composable
private fun Swatch(color: Color, label: String, selected: Boolean, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(color)
        .border(if (selected) 3.dp else 0.dp, if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
        .clickable(role = Role.RadioButton, onClick = onClick).semantics { contentDescription = label }.padding(4.dp),
        contentAlignment = Alignment.Center) {
        if (selected) Icon(painterResource(R.drawable.carlink_ic_check), null, Modifier.size(size * 0.45f), tint = onAccent(color))
    }
}

private fun hueOf(color: Color): Float {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    return hsv[0]
}
