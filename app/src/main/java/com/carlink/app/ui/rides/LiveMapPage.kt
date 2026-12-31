package com.carlink.app.ui.rides

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carlink.app.R
import com.carlink.app.rides.AlertKind
import com.carlink.app.rides.Geo
import com.carlink.app.rides.RideAlert
import com.carlink.app.rides.Rides
import com.carlink.app.rides.RidesState
import com.carlink.app.rides.ShareService
import com.carlink.app.rides.TripStatus
import com.carlink.app.ui.premium.FloatingGlass
import com.carlink.app.ui.premium.GlassCard
import com.carlink.app.ui.theme.CarLinkTokens
import com.carlink.app.ui.theme.UiProfile
import kotlinx.coroutines.delay

/**
 * The live riders map: every sharing rider with name and speed ("last seen" when their signal is
 * old), the trip's places, Follow me / Fit all, fell-behind warnings, Regroup and Fuel stop
 * messages, and this phone's own sharing switch. Big targets: it is used on the bike screen too.
 */
@Composable
internal fun LiveMapPage(state: RidesState, groupId: String, tripId: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val dark = isDarkCanvas()
    val group = state.group(groupId)
    val trip = state.trip(tripId)?.takeIf { it.status == TripStatus.LIVE }
    val positions by Rides.positions.collectAsStateWithLifecycle()
    val sharing by Rides.sharing.collectAsStateWithLifecycle()
    val link by Rides.link.collectAsStateWithLifecycle()
    val me = state.me?.id
    val myFix by rememberMyLocation()
    val camera = remember { RideMapCamera() }
    var follow by remember { mutableStateOf(false) }
    var fitted by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var banner by remember { mutableStateOf<String?>(null) }
    var shareSheet by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    // How far up the bottom panel reaches: the map keeps its logo and riders above it.
    var panelTop by remember { mutableStateOf(0.dp) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val traffic = remember { com.carlink.app.settings.RideMapPrefs.traffic(context) }
    val car = CarLinkTokens.profile == UiProfile.CAR

    DisposableEffect(groupId) { val stop = Rides.watch(groupId); onDispose { stop() } }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = System.currentTimeMillis() } }
    LaunchedEffect(Unit) {
        Rides.alerts.collect { alert: RideAlert ->
            if (alert.groupId == groupId) {
                banner = ShareService.alertTitle(context, alert)
                delay(8_000)
                banner = null
            }
        }
    }

    // Riders on this trip (or sharing with the group); my own dot comes from this phone's GPS.
    val riders = positions[groupId].orEmpty().filter { trip == null || it.tripId == trip.id || it.tripId == null }
    val behind = if (trip != null) Geo.fellBehind(riders, now = now).map { it.userId }.toSet() else emptySet()
    val pins = buildList {
        trip?.meet?.takeIf { it.hasPoint }?.let { add(MapPin("meet", it.lat!!, it.lng!!, "M", color = CarLinkTokens.colors.green, kind = PinKind.MEET)) }
        trip?.stops?.forEachIndexed { i, p -> if (p.hasPoint) add(MapPin("stop$i", p.lat!!, p.lng!!, "${i + 1}", color = CarLinkTokens.colors.orange, kind = PinKind.STOP)) }
        trip?.dest?.takeIf { it.hasPoint }?.let { add(MapPin("dest", it.lat!!, it.lng!!, "F", color = CarLinkTokens.colors.red, kind = PinKind.DEST)) }
        riders.filter { it.userId != me }.forEach { r ->
            val stale = r.stale(now)
            add(MapPin(r.userId, r.lat, r.lng, when (r.userId) {
                trip?.leadId -> r.name + " · " + context.getString(R.string.carlink_roles_lead)
                trip?.sweepId -> r.name + " · " + context.getString(R.string.carlink_roles_sweep)
                else -> r.name
            },
                sub = if (stale) context.getString(R.string.carlink_rides_last_seen, agoText(context, r.ageSeconds(now)))
                    else if (r.userId in behind) context.getString(R.string.carlink_rides_behind_short)
                    else context.getString(R.string.carlink_rides_kmh, r.kmh.toInt()),
                color = if (r.userId in behind) CarLinkTokens.colors.red else riderColor(r.userId, dark), dim = stale))
        }
        val mine = myFix
        if (mine != null) add(MapPin("me", mine.latitude, mine.longitude, context.getString(R.string.carlink_rides_me),
            sub = context.getString(R.string.carlink_rides_kmh, (mine.speed * 3.6f).toInt()), color = MaterialTheme.colorScheme.primary, kind = PinKind.ME))
    }
    val hazards by Rides.hazards.collectAsStateWithLifecycle()
    // Everyone for "Fit all" means riders and places; a hazard far off must not zoom the map out.
    val hazardPins = hazards[groupId].orEmpty().map { h ->
        MapPin("hazard${h.id}", h.lat, h.lng, "!", color = CarLinkTokens.colors.red, kind = PinKind.STOP)
    }
    val everyone = pins.map { it.lat to it.lng }

    LaunchedEffect(everyone.size > 0) {
        if (!fitted && everyone.isNotEmpty()) { delay(400); camera.fit(everyone); fitted = true }
    }
    LaunchedEffect(myFix, follow) {
        val fix = myFix
        if (follow && fix != null) camera.center(fix.latitude, fix.longitude, 16.0)
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        RidersMap(Modifier.fillMaxSize(), pins + hazardPins, dark = dark, camera = camera, start = everyone.firstOrNull(),
            insets = androidx.compose.foundation.layout.PaddingValues(top = CarLinkTokens.dimens.minTouch + 40.dp, bottom = panelTop),
            traffic = traffic, onUserPan = { follow = false })

        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(if (car) 20.dp else 12.dp)) {
            // Top: back, title, sharing state.
            Row(verticalAlignment = Alignment.CenterVertically) {
                FloatingGlass(Modifier.size(CarLinkTokens.dimens.minTouch), onClick = onBack) {
                    Icon(painterResource(R.drawable.carlink_ic_arrow_back), stringResource(R.string.carlink_back),
                        Modifier.align(Alignment.Center).size(24.dp))
                }
                Spacer(Modifier.width(10.dp))
                FloatingGlass(Modifier.weight(1f, fill = false).heightIn(min = CarLinkTokens.dimens.minTouch),
                    shape = RoundedCornerShape(50), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
                    Column(Modifier.align(Alignment.CenterStart)) {
                        Text(trip?.title ?: group?.name ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        val fresh = riders.count { !it.stale(now) }
                        val lead = riders.firstOrNull { it.userId == trip?.leadId && !it.stale(now) }
                        val sweep = riders.firstOrNull { it.userId == trip?.sweepId && !it.stale(now) }
                        val gap = if (lead != null && sweep != null) " · " + context.getString(R.string.carlink_roles_gap,
                            com.carlink.app.rides.shortDistance(Geo.km(lead.lat, lead.lng, sweep.lat, sweep.lng))) else ""
                        val problem = link.pollProblem
                        Text(if (problem != null) stringResource(R.string.carlink_rides_poll_problem, problem)
                            else context.resources.getQuantityString(R.plurals.carlink_rides_on_map, fresh, fresh) + gap,
                            style = MaterialTheme.typography.bodySmall, maxLines = 2,
                            color = if (problem != null) CarLinkTokens.colors.red else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            AnimatedVisibility(banner != null || behind.isNotEmpty(), enter = fadeIn() + slideInVertically(), exit = fadeOut() + slideOutVertically()) {
                val text = banner ?: behind.mapNotNull { id -> riders.firstOrNull { it.userId == id }?.name }.let {
                    if (me in behind) context.getString(R.string.carlink_rides_you_behind_short)
                    else context.getString(R.string.carlink_rides_behind_title, it.joinToString(", "))
                }
                FloatingGlass(Modifier.widthIn(max = 560.dp), shape = RoundedCornerShape(18.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.carlink_ic_campaign), null, Modifier.size(22.dp),
                            tint = if (banner != null) MaterialTheme.colorScheme.primary else CarLinkTokens.colors.red)
                        Spacer(Modifier.width(10.dp))
                        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // Map buttons on the end side.
            Column(Modifier.align(Alignment.End), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MapButton(R.drawable.carlink_ic_my_location, stringResource(R.string.carlink_rides_follow_me), active = follow) {
                    follow = !follow
                    myFix?.let { if (follow) camera.center(it.latitude, it.longitude, 16.0) }
                }
                MapButton(R.drawable.carlink_ic_fit_screen, stringResource(R.string.carlink_rides_fit_all), active = false) {
                    follow = false
                    camera.fit(everyone)
                }
            }
            Spacer(Modifier.height(10.dp))
            // Bottom panel: messages and my sharing.
            GlassCard(Modifier.fillMaxWidth().widthIn(max = 900.dp).onGloballyPositioned { c ->
                val root = generateSequence(c.parentLayoutCoordinates) { it.parentLayoutCoordinates }.last()
                panelTop = with(density) { (root.size.height - c.positionInRoot().y).coerceAtLeast(0f).toDp() }
            }, contentPadding = androidx.compose.foundation.layout.PaddingValues(if (car) 18.dp else 12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    VoiceRow(groupId)
                    if (trip != null) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            QuickAlert(R.drawable.carlink_ic_groups, stringResource(R.string.carlink_rides_regroup)) {
                                Rides.sendAlert(groupId, trip.id, AlertKind.REGROUP) { banner = context.getString(R.string.carlink_rides_sent) }
                            }
                            QuickAlert(R.drawable.carlink_ic_local_gas_station, stringResource(R.string.carlink_rides_fuel_stop)) {
                                Rides.sendAlert(groupId, trip.id, AlertKind.FUEL) { banner = context.getString(R.string.carlink_rides_sent) }
                            }
                            QuickAlert(R.drawable.carlink_ic_warning, stringResource(R.string.carlink_hazard_report)) { reporting = true }
                            QuickAlert(R.drawable.carlink_ic_pause_circle, stringResource(R.string.carlink_rides_stopping)) {
                                Rides.sendAlert(groupId, trip.id, AlertKind.STOP) { banner = context.getString(R.string.carlink_rides_sent) }
                            }
                        }
                    }
                    val mine = sharing?.takeIf { it.groupId == groupId }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(if (mine != null) R.string.carlink_rides_you_are_sharing else R.string.carlink_rides_not_sharing),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(when {
                                mine == null -> sharing?.let { context.getString(R.string.carlink_rides_sharing_elsewhere, state.group(it.groupId)?.name ?: "") }
                                    ?: stringResource(R.string.carlink_rides_not_sharing_body)
                                link.sendProblem != null -> stringResource(R.string.carlink_rides_send_problem, link.sendProblem ?: "")
                                !link.sent -> stringResource(R.string.carlink_rides_finding)
                                mine.tripId != null -> context.getString(R.string.carlink_rides_sharing_trip, group?.name ?: "")
                                else -> context.getString(R.string.carlink_rides_sharing_until, group?.name ?: "",
                                    android.text.format.DateFormat.getTimeFormat(context).format(mine.until ?: 0L))
                            }, style = MaterialTheme.typography.bodySmall,
                                color = if (mine != null && link.sendProblem != null) CarLinkTokens.colors.red else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(12.dp))
                        if (mine != null) {
                            BigButton(stringResource(R.string.carlink_rides_stop), { Rides.stopSharing() }, Modifier.width(if (car) 180.dp else 132.dp),
                                color = CarLinkTokens.colors.red, tonal = true)
                        } else {
                            BigButton(stringResource(R.string.carlink_rides_share), { shareSheet = true }, Modifier.width(if (car) 180.dp else 132.dp),
                                icon = R.drawable.carlink_ic_near_me)
                        }
                    }
                }
            }
        }
    }
    if (reporting) HazardSheet(ready = myFix != null, onPick = { kind ->
        val fix = myFix
        reporting = false
        if (fix != null) Rides.reportHazard(groupId, kind, fix.latitude, fix.longitude) { ok -> if (ok) banner = context.getString(R.string.carlink_rides_sent) }
    }, onDone = { reporting = false })
    if (shareSheet) {
        if (trip != null) {
            val ask = rememberSharePermissions { granted -> if (granted) Rides.startSharing(groupId, trip.id, null); shareSheet = false }
            LaunchedEffect(Unit) { ask() }
        } else ManualShareSheet(state, groupId, onDone = { shareSheet = false })
    }
}

/** Group voice: join, who is connected, mute, leave. */
@Composable
private fun VoiceRow(groupId: String) {
    val context = LocalContext.current
    val call by com.carlink.app.rides.VoiceCall.state.collectAsStateWithLifecycle()
    val error by com.carlink.app.rides.VoiceCall.error.collectAsStateWithLifecycle()
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) com.carlink.app.rides.VoiceCall.join(context, groupId)
    }
    val mine = call?.takeIf { it.groupId == groupId }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val talking = mine?.peers.orEmpty().filter { it.connected }.joinToString(", ") { it.name }
            val waiting = mine?.peers.orEmpty().filter { !it.connected }.joinToString(", ") { it.name }
            Text(when {
                mine == null -> stringResource(R.string.carlink_voice_join)
                talking.isNotEmpty() -> stringResource(R.string.carlink_voice_with, talking)
                waiting.isNotEmpty() -> stringResource(R.string.carlink_voice_connecting, waiting)
                else -> stringResource(R.string.carlink_voice_waiting)
            }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(error ?: stringResource(R.string.carlink_voice_beta), style = MaterialTheme.typography.bodySmall, maxLines = 2,
                color = if (error != null) CarLinkTokens.colors.red else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        val car = CarLinkTokens.profile == UiProfile.CAR
        if (mine != null) {
            MapButton(if (mine.muted) R.drawable.carlink_ic_mic_off else R.drawable.carlink_ic_mic,
                stringResource(if (mine.muted) R.string.carlink_voice_unmute else R.string.carlink_voice_mute), active = !mine.muted) {
                com.carlink.app.rides.VoiceCall.setMuted(!mine.muted)
            }
            Spacer(Modifier.width(10.dp))
            BigButton(stringResource(R.string.carlink_voice_leave), { com.carlink.app.rides.VoiceCall.leave() }, Modifier.width(if (car) 180.dp else 132.dp),
                color = CarLinkTokens.colors.red, tonal = true)
        } else BigButton(stringResource(R.string.carlink_rides_join), {
            if (com.carlink.app.rides.VoiceCall.allowed(context)) com.carlink.app.rides.VoiceCall.join(context, groupId)
            else ask.launch(android.Manifest.permission.RECORD_AUDIO)
        }, Modifier.width(if (car) 180.dp else 132.dp), icon = R.drawable.carlink_ic_mic, tonal = true)
    }
}

@Composable
private fun MapButton(icon: Int, label: String, active: Boolean, onClick: () -> Unit) {
    val size = if (CarLinkTokens.profile == UiProfile.CAR) 76.dp else 52.dp
    FloatingGlass(Modifier.size(size), onClick = onClick) {
        Icon(painterResource(icon), label, Modifier.align(Alignment.Center).size(size * 0.45f),
            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun QuickAlert(icon: Int, label: String, onClick: () -> Unit) {
    val car = CarLinkTokens.profile == UiProfile.CAR
    Row(Modifier.heightIn(min = if (car) 64.dp else 44.dp)
        .clip(RoundedCornerShape(50))
        .background(CarLinkTokens.colors.fill)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
