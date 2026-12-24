package com.carlink.app.ui.rides

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.carlink.app.R
import com.carlink.app.rides.Role as RiderRole
import com.carlink.app.ui.premium.Atmosphere
import com.carlink.app.ui.premium.Eyebrow
import com.carlink.app.ui.premium.GlassCard
import com.carlink.app.ui.premium.RoundGlassIconButton
import com.carlink.app.ui.theme.Accent
import com.carlink.app.ui.theme.CarLinkTokens
import com.carlink.app.ui.theme.UiProfile
import com.carlink.app.ui.theme.WidthClass
import com.carlink.app.ui.theme.onAccent

internal val isCarSize: Boolean @Composable get() = CarLinkTokens.profile == UiProfile.CAR

/** Horizontal margin of Rides pages. */
internal val pageMargin: Dp @Composable get() =
    if (CarLinkTokens.layout.width == WidthClass.COMPACT) CarLinkTokens.dimens.compactMargin else CarLinkTokens.dimens.screenMargin

/**
 * A Rides page: plain canvas, a large title (with a round Back button below the root), trailing
 * actions, and a scrolling column of cards no wider than a comfortable reading width.
 */
@Composable
internal fun RidesPage(
    title: String,
    onBack: (() -> Unit)?,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    bottomInset: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val margin = pageMargin
    Atmosphere(Modifier.fillMaxSize()) {
      // Text on the canvas (titles, section labels) takes the canvas's colour, not the default black.
      androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().heightIn(min = CarLinkTokens.dimens.topBar).padding(horizontal = margin),
                verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    RoundGlassIconButton(R.drawable.carlink_ic_arrow_back, stringResource(R.string.carlink_back), onBack)
                    Spacer(Modifier.width(16.dp))
                }
                Text(title, Modifier.weight(1f).semantics { heading() },
                    style = if (onBack == null) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (trailing != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { trailing() }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = if (isCarSize) 1000.dp else 720.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = margin).padding(top = 8.dp, bottom = 24.dp + bottomInset),
                    verticalArrangement = Arrangement.spacedBy(if (isCarSize) 20.dp else 14.dp),
                    content = content,
                )
            }
        }
      }
    }
}

/** A group heading above cards, iOS style (small caps, secondary colour). */
@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Eyebrow(text, Modifier.weight(1f))
        if (action != null && onAction != null) {
            Text(action, Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onAction).padding(6.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** A card of rows separated by hairlines. */
@Composable
internal fun RowsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun Hairline(inset: Dp = 16.dp) {
    Box(Modifier.fillMaxWidth().padding(start = inset).height(1.dp).background(CarLinkTokens.colors.hairline))
}

/** One row: optional leading slot, title and subtitle, trailing slot; the whole row is the target. */
@Composable
internal fun ListRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    chevron: Boolean = onClick != null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (isCarSize) 84.dp else 56.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = if (isCarSize) 14.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
        if (chevron) {
            Spacer(Modifier.width(8.dp))
            Icon(painterResource(R.drawable.carlink_ic_chevron_right), null, Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A rounded square with a glyph on a tinted background (iOS settings icon style). */
@Composable
internal fun GlyphTile(@DrawableRes icon: Int, tint: Color, size: Dp = if (isCarSize) 48.dp else 34.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(tint), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(size * 0.58f), tint = onAccent(tint))
    }
}

/** A rider's initials on their colour. */
@Composable
internal fun Avatar(name: String, color: Color, size: Dp = if (isCarSize) 48.dp else 36.dp) {
    val initials = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(initials, color = onAccent(color), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

/** Each rider keeps one colour everywhere (the map, lists), from their id. */
internal fun riderColor(userId: String, dark: Boolean): Color {
    val palette = listOf(Accent.BLUE, Accent.ORANGE, Accent.GREEN, Accent.PINK, Accent.PURPLE, Accent.TEAL, Accent.INDIGO, Accent.YELLOW)
    val accent = palette[(userId.hashCode() and 0x7FFFFFFF) % palette.size]
    return if (dark) accent.dark else accent.light
}

/** A small pill (role, status). */
@Composable
internal fun Pill(text: String, color: Color, filled: Boolean = false) {
    Text(text, Modifier.clip(CircleShape).background(if (filled) color else color.copy(alpha = 0.16f))
        .padding(horizontal = 10.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium, color = if (filled) onAccent(color) else color, maxLines = 1)
}

/** A full-width filled action (accent, or red for a destructive one). */
@Composable
internal fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null,
                       color: Color = MaterialTheme.colorScheme.primary, tonal: Boolean = false, enabled: Boolean = true) {
    val fill = if (tonal) color.copy(alpha = 0.16f) else color
    val ink = if (tonal) color else onAccent(color)
    Row(
        modifier.fillMaxWidth().heightIn(min = if (isCarSize) 76.dp else 52.dp).clip(RoundedCornerShape(if (isCarSize) 20.dp else 14.dp))
            .background(if (enabled) fill else CarLinkTokens.colors.fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (enabled) ink else MaterialTheme.colorScheme.onSurfaceVariant
        if (icon != null) { Icon(painterResource(icon), null, Modifier.size(22.dp), tint = tint); Spacer(Modifier.width(10.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = tint, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

/** iOS segmented control. */
@Composable
internal fun <T> Segmented(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CarLinkTokens.colors.fill).padding(3.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(Modifier.weight(1f).heightIn(min = if (isCarSize) 56.dp else 38.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                .clickable(role = Role.RadioButton) { onSelect(value) }, contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** A text field on the iOS fill, with its label above. */
@Composable
internal fun Field(label: String, value: String, onChange: (String) -> Unit, placeholder: String = "", singleLine: Boolean = true,
                   max: Int = 60, capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
                   keyboard: androidx.compose.ui.text.input.KeyboardType = androidx.compose.ui.text.input.KeyboardType.Text) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        val style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
        BasicTextField(
            value = value, onValueChange = { onChange(it.take(max)) }, singleLine = singleLine, textStyle = style,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = capitalization, keyboardType = keyboard),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CarLinkTokens.colors.fill)
                .heightIn(min = if (singleLine) (if (isCarSize) 64.dp else 48.dp) else 96.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    inner()
                }
            },
        )
    }
}

@Composable
internal fun roleLabel(role: RiderRole): String = stringResource(when (role) {
    RiderRole.OWNER -> R.string.carlink_rides_role_owner
    RiderRole.ADMIN -> R.string.carlink_rides_role_admin
    RiderRole.RIDER -> R.string.carlink_rides_role_rider
})

/** The group icons a rider can pick. */
internal val groupIcons = listOf(
    "moto" to R.drawable.carlink_ic_two_wheeler, "route" to R.drawable.carlink_ic_route, "flag" to R.drawable.carlink_ic_flag,
    "speed" to R.drawable.carlink_ic_speed, "groups" to R.drawable.carlink_ic_groups, "pin" to R.drawable.carlink_ic_pin_drop,
)

internal fun groupIcon(name: String): Int = groupIcons.firstOrNull { it.first == name }?.second ?: R.drawable.carlink_ic_two_wheeler

/** Location (and, on Android 13+, notifications) for sharing; asks once, then calls back. */
@Composable
internal fun rememberSharePermissions(onResult: (Boolean) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        onResult(result[Manifest.permission.ACCESS_FINE_LOCATION] == true || result[Manifest.permission.ACCESS_COARSE_LOCATION] == true)
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    return {
        if (hasLocation(context)) onResult(true)
        else launcher.launch(buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray())
    }
}

internal fun hasLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** "Today, 6:30 AM" / "Sat 28 Dec, 6:30 AM". */
internal fun whenText(context: Context, millis: Long): String {
    val time = android.text.format.DateFormat.getTimeFormat(context).format(millis)
    val today = android.text.format.DateUtils.isToday(millis)
    val tomorrow = android.text.format.DateUtils.isToday(millis - 86_400_000L)
    val day = when {
        today -> context.getString(R.string.carlink_rides_today)
        tomorrow -> context.getString(R.string.carlink_rides_tomorrow)
        else -> java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(millis)
    }
    return "$day, $time"
}

internal fun minutesText(context: Context, minutes: Double): String {
    val m = minutes.toInt()
    return if (m < 60) context.getString(R.string.carlink_rides_minutes, m)
    else context.getString(R.string.carlink_rides_hours_minutes, m / 60, m % 60)
}

/** "just now" / "3 min ago" for a rider's last fix. */
internal fun agoText(context: Context, seconds: Long): String = when {
    seconds < 60 -> context.getString(R.string.carlink_rides_just_now)
    seconds < 3600 -> context.getString(R.string.carlink_rides_min_ago, (seconds / 60).toInt())
    else -> context.getString(R.string.carlink_rides_hours_ago, (seconds / 3600).toInt())
}
