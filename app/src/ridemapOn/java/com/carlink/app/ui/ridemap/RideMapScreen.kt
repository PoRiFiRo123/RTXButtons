package com.carlink.app.ui.ridemap

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.carlink.app.R
import com.carlink.app.settings.RideMapPrefs
import com.carlink.app.ui.premium.IonButton
import com.carlink.app.ui.premium.glassBorder
import com.carlink.app.ui.theme.CarLinkTokens
import com.mapbox.maps.MapInitOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.plugin.Plugin
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * MotoPlay's ride map: the neon map in 3D following the rider, place search, a route preview and
 * turn-by-turn guidance with spoken directions. The map is Mapbox's; every card on it is
 * MotoPlay's, solid (not glass: there is no backdrop to blur over a live map) and large enough to
 * read at a glance. Back leaves the map; during a ride it asks for a second press.
 */
@Composable
fun RideMapScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { RideMapController(context.applicationContext, scope) }
    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }
    val appDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val theme = remember { RideMapPrefs.theme(context) }
    val styleUri = RideMapStyles.uri(theme, appDark)
    val tokenMissing = remember { context.getString(R.string.mapbox_access_token).isBlank() }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        controller.onPermissionResult()
    }
    LaunchedEffect(Unit) {
        if (!controller.hasLocationPermission()) {
            permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    var searchOpen by remember { mutableStateOf(false) }
    var backArmedAt by remember { mutableLongStateOf(0L) }
    val endPrompt = stringResource(R.string.carlink_map_end)
    BackHandler(enabled = searchOpen) { searchOpen = false; controller.clearSearch() }
    BackHandler(enabled = !searchOpen && controller.preview != null) { controller.cancelPreview() }
    // A ride needs two Backs within 3 s, so a stray press does not end the guidance.
    BackHandler(enabled = !searchOpen && controller.preview == null && controller.guiding) {
        val now = System.currentTimeMillis()
        if (now - backArmedAt < 3_000L) onBack() else {
            backArmedAt = now
            controller.message = endPrompt + "?"
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                // MotoPlay drives the map's lifecycle itself (onStart here, onStop/onDestroy on release),
                // so the view does not outlive the screen while HomeActivity stays.
                val plugins = MapInitOptions.defaultPluginList.filterNot { it.id == Plugin.MAPBOX_LIFECYCLE_PLUGIN_ID }
                MapView(ctx, MapInitOptions(ctx, plugins = plugins, styleUri = styleUri)).also {
                    it.onStart()
                    controller.bindMap(it)
                }
            },
            update = { controller.setStyle(styleUri) },
            onRelease = { view ->
                controller.unbindMap(view)
                view.onStop()
                view.onDestroy()
            },
            modifier = Modifier.fillMaxSize(),
        )

        val dimens = CarLinkTokens.dimens
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(dimens.compactMargin)) {
            val wide = maxWidth > maxHeight
            val cardWidth = if (wide) 460.dp else maxWidth

            // Top: back, then the next turn (riding) or the search pill.
            Row(Modifier.fillMaxWidth().align(Alignment.TopStart), verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(dimens.targetGap)) {
                MapRoundButton(R.drawable.carlink_ic_arrow_back, stringResource(R.string.carlink_map_back)) {
                    if (controller.guiding) {
                        val now = System.currentTimeMillis()
                        if (now - backArmedAt < 3_000L) onBack() else { backArmedAt = now; controller.message = "$endPrompt?" }
                    } else onBack()
                }
                val turn = controller.turn
                when {
                    controller.guiding && controller.arrived -> ArrivedCard(Modifier.widthIn(max = cardWidth).weight(1f, fill = false),
                        onClose = controller::end)
                    controller.guiding && turn != null -> TurnCard(turn, Modifier.widthIn(max = cardWidth).weight(1f, fill = false))
                    !controller.guiding && controller.preview == null && !searchOpen ->
                        SearchPill(Modifier.widthIn(max = cardWidth).weight(1f, fill = false)) { searchOpen = true }
                }
            }

            // Right: voice, whole route and recentre.
            Column(Modifier.align(Alignment.CenterEnd), verticalArrangement = Arrangement.spacedBy(dimens.targetGap)) {
                if (controller.guiding) {
                    MapRoundButton(if (controller.voiceOn) R.drawable.carlink_ic_volume_up_filled else R.drawable.carlink_ic_volume_up,
                        stringResource(if (controller.voiceOn) R.string.carlink_map_voice_on else R.string.carlink_map_voice_off),
                        onClick = controller::toggleVoice)
                    MapRoundButton(R.drawable.carlink_ic_open_with, stringResource(R.string.carlink_map_overview), onClick = controller::overview)
                }
                if (!controller.cameraFollowing) {
                    MapRoundButton(R.drawable.carlink_ic_navigation_filled, stringResource(R.string.carlink_map_recenter),
                        onClick = controller::recenter)
                }
            }

            // Bottom: speed on the left; the preview or the ride's remaining time beside it.
            Row(Modifier.fillMaxWidth().align(Alignment.BottomStart), verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(dimens.targetGap)) {
                SpeedBadge(controller.speedKmh, controller.speedLimitKmh, if (wide) 96.dp else 84.dp)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(dimens.targetGap)) {
                    val message = controller.message ?: if (tokenMissing) stringResource(R.string.carlink_map_token_missing) else null
                    if (message != null) {
                        MapPanel(Modifier.widthIn(max = cardWidth).clickable { controller.message = null }) {
                            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (controller.routing) {
                        MapPanel(Modifier.widthIn(max = cardWidth)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(12.dp))
                                Text(stringResource(R.string.carlink_map_finding_route), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    controller.preview?.let { preview ->
                        PreviewCard(preview, Modifier.widthIn(max = cardWidth), onRide = controller::ride,
                            onClose = controller::cancelPreview)
                    }
                    val left = controller.remaining
                    if (controller.guiding && !controller.arrived && left != null) {
                        RideCard(left, Modifier.widthIn(max = cardWidth), onEnd = controller::end)
                    }
                }
            }

            if (searchOpen) {
                SearchPanel(controller, Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxWidth(),
                    onPick = { place -> searchOpen = false; controller.pick(place) },
                    onClose = { searchOpen = false; controller.clearSearch() })
            }
        }
    }

    // The "End?" prompt goes away by itself.
    LaunchedEffect(controller.message) {
        if (controller.message != null) {
            delay(4_000L)
            controller.message = null
        }
    }
}

// ---- Cards ----

/** A solid card for the map (glass needs a backdrop to blur, and a live map has none). */
@Composable
private fun MapPanel(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(22.dp), content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.clip(shape).background(scheme.surface.copy(alpha = 0.94f)).border(glassBorder(), shape).padding(16.dp)) {
        content()
    }
}

@Composable
private fun MapRoundButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val size = CarLinkTokens.dimens.minTouch.coerceAtLeast(52.dp)
    Box(Modifier.size(size).clip(CircleShape).background(scheme.surface.copy(alpha = 0.94f))
        .border(glassBorder(), CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(size * 0.48f), tint = scheme.onSurface)
    }
}

@Composable
private fun SearchPill(modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(modifier.heightIn(min = CarLinkTokens.dimens.minTouch.coerceAtLeast(52.dp)).clip(shape)
        .background(scheme.surface.copy(alpha = 0.94f)).border(glassBorder(), shape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.carlink_ic_search), null, Modifier.size(22.dp), tint = scheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.carlink_map_where_to), style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurfaceVariant, maxLines = 1)
    }
}

/** The next turn: a big arrow, the distance to it, and the road. */
@Composable
private fun TurnCard(turn: TurnInfo, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    MapPanel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(scheme.primary), contentAlignment = Alignment.Center) {
                TurnArrow(turn.type, turn.modifier, turn.drivingSide, scheme.onPrimary, Modifier.size(52.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(formatDistance(turn.meters, rounded = true), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = scheme.onSurface, maxLines = 1)
                if (turn.text.isNotBlank()) {
                    Text(turn.text, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(preview: RoutePreview, modifier: Modifier, onRide: () -> Unit, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    MapPanel(modifier) {
        Column {
            Text(preview.place.name, style = MaterialTheme.typography.titleLarge, color = scheme.onSurface, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            preview.place.address?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Text(tripLine(preview.trip), style = MaterialTheme.typography.titleMedium, color = scheme.primary, maxLines = 1)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(CarLinkTokens.dimens.targetGap), verticalAlignment = Alignment.CenterVertically) {
                IonButton(stringResource(R.string.carlink_map_ride), onRide, Modifier.weight(1f), icon = R.drawable.carlink_ic_navigation)
                MapRoundButton(R.drawable.carlink_ic_close, stringResource(R.string.carlink_map_close), onClose)
            }
        }
    }
}

/** During a ride: time and distance left, arrival time, and End. */
@Composable
private fun RideCard(left: Trip, modifier: Modifier, onEnd: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    MapPanel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(formatDuration(left.seconds), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = scheme.onSurface, maxLines = 1)
                Text("${formatDistance(left.meters, rounded = false)} · ${stringResource(R.string.carlink_map_arrive_at, arrivalTime(left.seconds))}",
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(scheme.error)
                .clickable(role = Role.Button, onClick = onEnd).padding(horizontal = 22.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.carlink_map_end), style = MaterialTheme.typography.titleMedium, color = scheme.onError)
            }
        }
    }
}

@Composable
private fun ArrivedCard(modifier: Modifier, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    MapPanel(modifier.clickable(onClick = onClose)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.carlink_ic_check_circle_filled), null, Modifier.size(40.dp), tint = CarLinkTokens.colors.success)
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.carlink_map_arrived), style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        }
    }
}

/** GPS speed with the road's limit beside it; the ring turns red above the limit. */
@Composable
private fun SpeedBadge(speed: Int?, limit: Int?, side: Dp) {
    val scheme = MaterialTheme.colorScheme
    val over = speed != null && limit != null && speed > limit + 3
    Row(verticalAlignment = Alignment.Bottom) {
        Box(Modifier.size(side).clip(CircleShape).background(scheme.surface.copy(alpha = 0.94f))
            .border(4.dp, if (over) scheme.error else scheme.primary.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(speed?.toString() ?: stringResource(R.string.carlink_ride_speed_waiting),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"), color = if (over) scheme.error else scheme.onSurface, maxLines = 1)
                Text(stringResource(R.string.carlink_ride_speed_unit), style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant, maxLines = 1)
            }
        }
        if (limit != null) {
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(side * 0.52f).clip(CircleShape).background(Color.White).border(4.dp, Color(0xFFD32F2F), CircleShape),
                contentAlignment = Alignment.Center) {
                Text(limit.toString(), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.Black, maxLines = 1)
            }
        }
    }
}

/** Search: a box, then results (or the recent places while the box is empty). */
@Composable
private fun SearchPanel(controller: RideMapController, modifier: Modifier, onPick: (RideMapPrefs.Place) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val recents = remember { RideMapPrefs.recents(context) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    MapPanel(modifier) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it; controller.search(it) }, Modifier.weight(1f).focusRequester(focus),
                    singleLine = true, placeholder = { Text(stringResource(R.string.carlink_map_search_hint)) },
                    leadingIcon = { Icon(painterResource(R.drawable.carlink_ic_search), null) },
                    shape = RoundedCornerShape(18.dp))
                Spacer(Modifier.width(8.dp))
                MapRoundButton(R.drawable.carlink_ic_close, stringResource(R.string.carlink_map_close), onClose)
            }
            val results = controller.results
            val list = results ?: recents
            Spacer(Modifier.height(10.dp))
            when {
                controller.searching -> Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                results != null && results.isEmpty() -> Text(stringResource(R.string.carlink_map_no_results),
                    Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                list.isNotEmpty() -> {
                    Text(stringResource(if (results != null) R.string.carlink_map_results else R.string.carlink_map_recent).uppercase(),
                        Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(list) { place -> PlaceRow(place, results == null) { onPick(place) } }
                    }
                }
            }
            Text(stringResource(R.string.carlink_map_hold_to_pick), Modifier.padding(8.dp),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlaceRow(place: RideMapPrefs.Place, recent: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)
        .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(if (recent) R.drawable.carlink_ic_schedule else R.drawable.carlink_ic_location_on), null,
            Modifier.size(22.dp), tint = scheme.primary)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(place.name, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            place.address?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---- Formatting ----

@Composable
private fun formatDistance(meters: Double, rounded: Boolean): String = when {
    meters >= 1000 -> stringResource(R.string.carlink_map_km, meters / 1000.0)
    rounded && meters >= 100 -> stringResource(R.string.carlink_map_m, ((meters / 50).roundToInt() * 50))
    rounded -> stringResource(R.string.carlink_map_m, ((meters / 10).roundToInt() * 10))
    else -> stringResource(R.string.carlink_map_m, meters.roundToInt())
}

@Composable
private fun formatDuration(seconds: Double): String {
    val minutes = (seconds / 60).roundToInt().coerceAtLeast(1)
    return if (minutes >= 60) stringResource(R.string.carlink_map_hours_minutes, minutes / 60, minutes % 60)
    else stringResource(R.string.carlink_map_minutes, minutes)
}

private fun arrivalTime(seconds: Double): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(System.currentTimeMillis() + (seconds * 1000).toLong()))

@Composable
private fun tripLine(trip: Trip): String =
    stringResource(R.string.carlink_map_eta, formatDuration(trip.seconds), formatDistance(trip.meters, rounded = false),
        stringResource(R.string.carlink_map_arrive_at, arrivalTime(trip.seconds)))
