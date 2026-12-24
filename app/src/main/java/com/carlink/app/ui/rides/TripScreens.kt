package com.carlink.app.ui.rides

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.carlink.app.R
import com.carlink.app.rides.GoogleMapsApp
import com.carlink.app.rides.Place
import com.carlink.app.rides.RiderStat
import com.carlink.app.rides.Rides
import com.carlink.app.rides.RidesState
import com.carlink.app.rides.Rsvp
import com.carlink.app.rides.TrackPoint
import com.carlink.app.rides.TripStatus
import com.carlink.app.ui.premium.FloatingGlass
import com.carlink.app.ui.premium.GlassCard
import com.carlink.app.ui.theme.CarLinkTokens
import java.util.Calendar

/** A trip: when and where, who's going, RSVP, start/end for the organisers, and after it, the stats. */
@Composable
internal fun TripPage(state: RidesState, tripId: String, nav: RidesNav, costsPreview: List<com.carlink.app.rides.Expense>? = null) {
    val context = LocalContext.current
    val trip = state.trip(tripId)
    if (trip == null) { LaunchedEffect(Unit) { nav.back() }; return }
    val me = state.me?.id
    val canManage = state.canManageTrip(trip)
    val members = state.members[trip.groupId].orEmpty()
    val dark = isDarkCanvas()
    var confirm by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trackVersion by remember { mutableStateOf(0) }
    val startSharing = rememberSharePermissions { _ ->
        busy = true
        Rides.startTrip(trip) { busy = false; if (it) nav.open(RidesPageKey.Live(trip.groupId, trip.id)) }
    }

    RidesPage(trip.title, onBack = nav.back, trailing = {
        if (canManage && trip.status == TripStatus.PLANNED) {
            com.carlink.app.ui.premium.RoundGlassIconButton(R.drawable.carlink_ic_edit, stringResource(R.string.carlink_rides_edit_trip),
                { nav.open(RidesPageKey.EditTrip(trip.groupId, trip.id)) })
        }
    }) {
        // Status and time.
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (label, color) = when (trip.status) {
                        TripStatus.LIVE -> stringResource(R.string.carlink_rides_live) to CarLinkTokens.colors.green
                        TripStatus.PLANNED -> stringResource(R.string.carlink_rides_planned) to CarLinkTokens.colors.orange
                        TripStatus.DONE -> stringResource(R.string.carlink_rides_done) to MaterialTheme.colorScheme.secondary
                    }
                    Pill(label, color, filled = trip.status == TripStatus.LIVE)
                    Spacer(Modifier.width(8.dp))
                    Text(state.group(trip.groupId)?.name ?: "", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(whenText(context, trip.startsAt), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                trip.notes?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        // The route on a map, places listed under it.
        val places = buildList {
            trip.meet?.let { add(Triple("M", it, CarLinkTokens.colors.green)) }
            trip.stops.forEachIndexed { i, p -> add(Triple("${i + 1}", p, CarLinkTokens.colors.orange)) }
            trip.dest?.let { add(Triple("F", it, CarLinkTokens.colors.red)) }
        }
        var track by remember { mutableStateOf<List<TrackPoint>>(emptyList()) }
        var stats by remember { mutableStateOf<List<RiderStat>?>(null) }
        LaunchedEffect(trip.id, trip.status, trackVersion) {
            if (trip.status != TripStatus.PLANNED) {
                track = Rides.tripTrack(trip.id)
                stats = Rides.tripStats(trip.id)
            }
        }
        val pins = places.filter { it.second.hasPoint }.map { (letter, p, color) ->
            MapPin(letter + p.name, p.lat!!, p.lng!!, letter, color = color, kind = PinKind.MEET)
        }
        val lines = track.groupBy { it.userId }.map { (user, pts) -> MapLine(pts.map { it.lat to it.lng }, riderColor(user, dark), 6f) }
        if (pins.isNotEmpty() || lines.isNotEmpty()) {
            val camera = remember { RideMapCamera() }
            val all = pins.map { it.lat to it.lng } + track.map { it.lat to it.lng }
            Box(Modifier.fillMaxWidth().height(if (isCarSize) 360.dp else 240.dp).clip(MaterialTheme.shapes.large)) {
                RidersMap(Modifier.fillMaxSize(), pins, lines, dark, camera, start = all.firstOrNull())
            }
            LaunchedEffect(all.size) { kotlinx.coroutines.delay(300); camera.fit(all) }
        }
        if (places.isNotEmpty()) {
            RowsCard {
                places.forEachIndexed { i, (letter, p, color) ->
                    if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                    val kind = when (letter) {
                        "M" -> R.string.carlink_rides_meeting_point
                        "F" -> R.string.carlink_rides_destination
                        else -> R.string.carlink_rides_stop_n
                    }
                    ListRow(p.name.ifBlank { stringResource(R.string.carlink_rides_pinned_place) },
                        subtitle = if (kind == R.string.carlink_rides_stop_n) stringResource(kind, letter.toInt()) else stringResource(kind),
                        chevron = false, leading = { PlaceBadge(letter, color) },
                        // A tap rides there: Google Maps, turn by turn.
                        onClick = if (GoogleMapsApp.spot(p) != null) ({ GoogleMapsApp.navigate(context, p); Unit }) else null,
                        trailing = {
                            if (GoogleMapsApp.spot(p) != null) Icon(painterResource(R.drawable.carlink_ic_navigation),
                                stringResource(R.string.carlink_map_navigate), Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                        })
                }
            }
            val end = trip.dest
            val via = listOfNotNull(trip.meet) + trip.stops
            if (trip.status != TripStatus.DONE && end != null && via.isNotEmpty() && GoogleMapsApp.spot(end) != null) {
                BigButton(stringResource(R.string.carlink_map_navigate_route), { GoogleMapsApp.navigate(context, end, via) },
                    icon = R.drawable.carlink_ic_route, tonal = true)
            }
        }

        RainSection(trip)
        FuelSection(trip)

        // Live: open the map; organisers start and end.
        when (trip.status) {
            TripStatus.LIVE -> {
                BigButton(stringResource(R.string.carlink_rides_open_live_map), { nav.open(RidesPageKey.Live(trip.groupId, trip.id)) },
                    icon = R.drawable.carlink_ic_near_me_filled, color = CarLinkTokens.colors.green)
                if (canManage) BigButton(stringResource(R.string.carlink_rides_end_trip), { confirm = "end" },
                    icon = R.drawable.carlink_ic_flag, color = CarLinkTokens.colors.red, tonal = true)
            }
            TripStatus.PLANNED -> if (canManage) BigButton(stringResource(R.string.carlink_rides_start_trip), startSharing,
                icon = R.drawable.carlink_ic_two_wheeler, enabled = !busy)
            TripStatus.DONE -> Unit
        }

        // RSVP and who's coming.
        if (trip.status != TripStatus.DONE) {
            SectionTitle(stringResource(R.string.carlink_rides_are_you_going))
            Segmented(listOf(Rsvp.GOING to stringResource(R.string.carlink_rides_going_answer),
                Rsvp.MAYBE to stringResource(R.string.carlink_rides_maybe), Rsvp.NO to stringResource(R.string.carlink_rides_not_going)),
                trip.rsvps[me], { Rides.rsvp(trip.id, it) })
        }
        val stat = stats
        if (trip.status == TripStatus.DONE || (stat != null && stat.isNotEmpty())) {
            SectionTitle(stringResource(R.string.carlink_rides_ride_stats))
            if (stat.isNullOrEmpty()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Text(stringResource(if (stat == null) R.string.carlink_rides_loading else R.string.carlink_rides_no_track),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                RowsCard {
                    stat.sortedByDescending { it.distanceKm }.forEachIndexed { i, s ->
                        if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 66.dp)
                        ListRow(s.name, subtitle = context.getString(R.string.carlink_rides_stat_line,
                            "%.1f".format(s.distanceKm), minutesText(context, s.movingMin), s.topKmh.toInt()),
                            chevron = false, leading = { Avatar(s.name, riderColor(s.userId, dark)) })
                    }
                }
            }
        }
        val myStat = stat?.firstOrNull { it.userId == me }
        if (trip.status == TripStatus.DONE && myStat != null && myStat.distanceKm > 0) {
            BigButton(stringResource(R.string.carlink_ride_share), {
                RideCard.share(context, trip.title, trip.startedAt ?: trip.startsAt, myStat.distanceKm, myStat.movingMin, stat.size,
                    track.filter { it.userId == me }.map { it.lat to it.lng })
            }, icon = R.drawable.carlink_ic_image, tonal = true)
        }
        RolesSection(trip, members, canManage)
        CostsSection(state, trip, members, costsPreview)
        SectionTitle(stringResource(R.string.carlink_rides_riders_title))
        RowsCard {
            val order = listOf(Rsvp.GOING, Rsvp.MAYBE, null, Rsvp.NO)
            members.sortedBy { order.indexOf(trip.rsvps[it.userId]) }.forEachIndexed { i, m ->
                if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 66.dp)
                val answer = trip.rsvps[m.userId]
                ListRow(m.name, chevron = false, leading = { Avatar(m.name, riderColor(m.userId, dark)) }, trailing = {
                    when (answer) {
                        Rsvp.GOING -> Pill(stringResource(R.string.carlink_rides_going_answer), CarLinkTokens.colors.green)
                        Rsvp.MAYBE -> Pill(stringResource(R.string.carlink_rides_maybe), CarLinkTokens.colors.orange)
                        Rsvp.NO -> Pill(stringResource(R.string.carlink_rides_not_going), MaterialTheme.colorScheme.secondary)
                        null -> Text(stringResource(R.string.carlink_rides_no_answer), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                })
            }
        }
        if (trip.status == TripStatus.DONE && myStat != null) {
            RowsCard {
                ListRow(stringResource(R.string.carlink_track_delete), chevron = false, onClick = { confirm = "track" },
                    leading = { GlyphTile(R.drawable.carlink_ic_route, MaterialTheme.colorScheme.secondary) })
            }
        }
        if (canManage && trip.status != TripStatus.LIVE) {
            RowsCard {
                ListRow(stringResource(R.string.carlink_rides_delete_trip), titleColor = CarLinkTokens.colors.red, chevron = false,
                    onClick = { confirm = "delete" }, leading = { GlyphTile(R.drawable.carlink_ic_delete, CarLinkTokens.colors.red) })
            }
        }
    }
    when (confirm) {
        "end" -> ConfirmDialog(stringResource(R.string.carlink_rides_end_trip_q), stringResource(R.string.carlink_rides_end_trip_body),
            stringResource(R.string.carlink_rides_end_trip), onConfirm = { Rides.endTrip(trip) {} }, onDismiss = { confirm = null })
        "track" -> ConfirmDialog(stringResource(R.string.carlink_track_delete_q), stringResource(R.string.carlink_track_delete_body),
            stringResource(R.string.carlink_rides_delete), onConfirm = { Rides.deleteMyTrack(trip.id) { trackVersion++ } }, onDismiss = { confirm = null })
        "delete" -> ConfirmDialog(stringResource(R.string.carlink_rides_delete_trip_q, trip.title), stringResource(R.string.carlink_rides_delete_trip_body),
            stringResource(R.string.carlink_rides_delete), onConfirm = { Rides.deleteTrip(trip.id) { if (it) nav.back() } }, onDismiss = { confirm = null })
    }
}

@Composable
private fun PlaceBadge(letter: String, color: androidx.compose.ui.graphics.Color) {
    Box(Modifier.size(if (isCarSize) 44.dp else 32.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(letter, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
    }
}

/** New or edited trip: name, date and time, meeting point, stops, destination, notes. */
@Composable
internal fun TripEditor(state: RidesState, groupId: String, tripId: String?, nav: RidesNav) {
    val context = LocalContext.current
    val existing = state.trip(tripId)
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    var startsAt by remember {
        mutableStateOf(existing?.startsAt ?: Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 6); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis)
    }
    var meet by remember { mutableStateOf(existing?.meet) }
    var dest by remember { mutableStateOf(existing?.dest) }
    val stops = remember { mutableStateListOf<Place>().apply { existing?.stops?.let(::addAll) } }
    var picking by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    RidesPage(stringResource(if (existing == null) R.string.carlink_rides_new_trip else R.string.carlink_rides_edit_trip), onBack = nav.back) {
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(stringResource(R.string.carlink_rides_trip_name), title, { title = it }, stringResource(R.string.carlink_rides_trip_name_hint),
                    max = 60, capitalization = KeyboardCapitalization.Words)
                Text(stringResource(R.string.carlink_rides_when), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val cal = Calendar.getInstance().apply { timeInMillis = startsAt }
                    BigButton(java.text.SimpleDateFormat("EEE d MMM yyyy", java.util.Locale.getDefault()).format(startsAt), {
                        DatePickerDialog(context, { _, y, m, d ->
                            startsAt = Calendar.getInstance().apply { timeInMillis = startsAt; set(y, m, d) }.timeInMillis
                        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
                    }, Modifier.weight(1.4f), icon = R.drawable.carlink_ic_event, tonal = true)
                    BigButton(android.text.format.DateFormat.getTimeFormat(context).format(startsAt), {
                        TimePickerDialog(context, { _, h, min ->
                            startsAt = Calendar.getInstance().apply { timeInMillis = startsAt; set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, min) }.timeInMillis
                        }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(context)).show()
                    }, Modifier.weight(1f), icon = R.drawable.carlink_ic_schedule, tonal = true)
                }
            }
        }
        SectionTitle(stringResource(R.string.carlink_rides_route))
        RowsCard {
            PlaceRow("M", CarLinkTokens.colors.green, stringResource(R.string.carlink_rides_meeting_point), meet,
                onEdit = { picking = "meet" }, onClear = { meet = null })
            stops.forEachIndexed { i, stop ->
                Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                PlaceRow("${i + 1}", CarLinkTokens.colors.orange, stringResource(R.string.carlink_rides_stop_n, i + 1), stop,
                    onEdit = { picking = "stop:$i" }, onClear = { stops.removeAt(i) })
            }
            Hairline(inset = if (isCarSize) 78.dp else 64.dp)
            PlaceRow("F", CarLinkTokens.colors.red, stringResource(R.string.carlink_rides_destination), dest,
                onEdit = { picking = "dest" }, onClear = { dest = null })
        }
        if (stops.size < 8) BigButton(stringResource(R.string.carlink_rides_add_stop), { picking = "stop:new" },
            icon = R.drawable.carlink_ic_add, tonal = true)
        GlassCard(Modifier.fillMaxWidth()) {
            Field(stringResource(R.string.carlink_rides_notes), notes, { notes = it }, stringResource(R.string.carlink_rides_notes_hint),
                singleLine = false, max = 500)
        }
        BigButton(stringResource(if (existing == null) R.string.carlink_rides_create_trip else R.string.carlink_rides_save), {
            busy = true
            Rides.saveTrip(groupId, existing?.id, title.trim(), notes.trim().ifEmpty { null }, startsAt, meet, dest, stops.toList()) { ok ->
                busy = false
                if (ok) nav.back()
            }
        }, enabled = title.isNotBlank() && !busy)
    }

    picking?.let { which ->
        val initial = when {
            which == "meet" -> meet
            which == "dest" -> dest
            which.startsWith("stop:") -> which.removePrefix("stop:").toIntOrNull()?.let { stops.getOrNull(it) }
            else -> null
        }
        PlacePicker(initial, onDone = { place ->
            if (place != null) when {
                which == "meet" -> meet = place
                which == "dest" -> dest = place
                which == "stop:new" -> stops.add(place)
                else -> which.removePrefix("stop:").toIntOrNull()?.let { i -> if (i in stops.indices) stops[i] = place }
            }
            picking = null
        })
    }
}

@Composable
private fun PlaceRow(letter: String, color: androidx.compose.ui.graphics.Color, kind: String, place: Place?, onEdit: () -> Unit, onClear: () -> Unit) {
    ListRow(place?.name?.ifBlank { stringResource(R.string.carlink_rides_pinned_place) } ?: stringResource(R.string.carlink_rides_add_place),
        subtitle = kind, onClick = onEdit, leading = { PlaceBadge(letter, color) },
        titleColor = if (place == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        chevron = place == null, trailing = {
            if (place != null) Icon(painterResource(R.drawable.carlink_ic_close), stringResource(R.string.carlink_rides_remove),
                Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClear).padding(6.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        })
}

/**
 * Pick a place: pan the map under the centre pin (or tap), name it, Done. Starts at the place
 * being edited or this phone's location.
 */
@Composable
internal fun PlacePicker(initial: Place?, onDone: (Place?) -> Unit) {
    val camera = remember { RideMapCamera() }
    val me by rememberMyLocation()
    var name by remember { mutableStateOf(initial?.name ?: "") }
    val dark = isDarkCanvas()
    val start = initial?.takeIf { it.hasPoint }?.let { it.lat!! to it.lng!! } ?: me?.let { it.latitude to it.longitude }
    var centred by remember { mutableStateOf(start != null) }
    LaunchedEffect(me) {
        val fix = me
        if (!centred && fix != null) { camera.center(fix.latitude, fix.longitude, 15.0); centred = true }
    }
    Dialog(onDismissRequest = { onDone(null) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // The card sits under the map, not over it, so Google's logo and the centre pin stay true.
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                RidersMap(Modifier.fillMaxSize(), emptyList(), dark = dark, camera = camera, start = start,
                    onTap = { lat, lng -> camera.center(lat, lng) })
                // The centre pin: its tip is the place.
                Icon(painterResource(R.drawable.carlink_ic_location_on), null,
                    Modifier.align(Alignment.Center).padding(bottom = 40.dp).size(48.dp), tint = MaterialTheme.colorScheme.primary)
                FloatingGlass(Modifier.align(Alignment.BottomEnd).padding(16.dp).size(CarLinkTokens.dimens.minTouch), onClick = {
                    me?.let { camera.center(it.latitude, it.longitude, 15.0) }
                }) {
                    Icon(painterResource(R.drawable.carlink_ic_my_location), stringResource(R.string.carlink_rides_my_location),
                        Modifier.align(Alignment.Center).size(24.dp))
                }
            }
            GlassCard(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(stringResource(R.string.carlink_rides_place_name), name, { name = it },
                        stringResource(R.string.carlink_rides_place_name_hint), max = 60, capitalization = KeyboardCapitalization.Words)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigButton(stringResource(R.string.carlink_rides_cancel), { onDone(null) }, Modifier.weight(1f), tonal = true)
                        // Without a map (no key) a named place still works: Google Maps finds it by name.
                        BigButton(stringResource(R.string.carlink_rides_use_this_place), {
                            val c = camera.centre()
                            onDone(Place(name.trim(), c?.first, c?.second))
                        }, Modifier.weight(1.4f), enabled = com.carlink.app.BuildConfig.GOOGLE_MAPS || name.isNotBlank())
                    }
                }
            }
        }
    }
}
