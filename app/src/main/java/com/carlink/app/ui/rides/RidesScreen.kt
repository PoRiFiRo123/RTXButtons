package com.carlink.app.ui.rides

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carlink.app.R
import com.carlink.app.rides.Rides
import com.carlink.app.rides.RidesState
import com.carlink.app.rides.TripStatus
import com.carlink.app.ui.premium.FloatingGlass
import com.carlink.app.ui.premium.GlassCard
import com.carlink.app.ui.theme.CarLinkTokens

/** A page inside Rides: the list, a group, a trip, the trip editor, the live map. */
internal sealed interface RidesPageKey {
    data object Home : RidesPageKey
    data class GroupPage(val id: String) : RidesPageKey
    data class TripPage(val id: String) : RidesPageKey
    data class EditTrip(val groupId: String, val tripId: String?) : RidesPageKey
    data class Live(val groupId: String, val tripId: String?) : RidesPageKey
    data object Me : RidesPageKey
    data object Bike : RidesPageKey
    data class MyRide(val id: String) : RidesPageKey
}

private fun RidesPageKey.save(): String = when (this) {
    RidesPageKey.Home -> "home"
    is RidesPageKey.GroupPage -> "group|$id"
    is RidesPageKey.TripPage -> "trip|$id"
    is RidesPageKey.EditTrip -> "edit|$groupId|${tripId ?: ""}"
    is RidesPageKey.Live -> "live|$groupId|${tripId ?: ""}"
    RidesPageKey.Me -> "me"
    RidesPageKey.Bike -> "bike"
    is RidesPageKey.MyRide -> "ride|$id"
}

private fun restore(s: String): RidesPageKey {
    val p = s.split('|')
    return when (p[0]) {
        "group" -> RidesPageKey.GroupPage(p[1])
        "trip" -> RidesPageKey.TripPage(p[1])
        "edit" -> RidesPageKey.EditTrip(p[1], p.getOrNull(2)?.ifEmpty { null })
        "live" -> RidesPageKey.Live(p[1], p.getOrNull(2)?.ifEmpty { null })
        "me" -> RidesPageKey.Me
        "bike" -> RidesPageKey.Bike
        "ride" -> RidesPageKey.MyRide(p[1])
        else -> RidesPageKey.Home
    }
}

/** Navigation inside Rides, given to every page. */
internal class RidesNav(private val push: (RidesPageKey) -> Unit, val back: () -> Unit) {
    fun open(page: RidesPageKey) = push(page)
}

/**
 * MotoPlay Rides: riding groups, trips and the live riders map. The Rides tab's root; it keeps its
 * own page stack so Back walks Rides before leaving it.
 *
 * @param joinCode an invite link's code to offer joining ("motoplay://join/CODE").
 * @param openLive open the live trip's map right away (the bike screen's Map tile).
 */
@Composable
fun RidesScreen(bottomInset: Dp, joinCode: String?, openLive: Boolean, onConsumed: () -> Unit,
                onAtRoot: (Boolean) -> Unit = {}, onLeaveLive: (() -> Unit)? = null) {
    val state by Rides.state.collectAsStateWithLifecycle()
    val bikeLog by com.carlink.app.rides.Garage.items.collectAsStateWithLifecycle()
    var stack by rememberSaveable { mutableStateOf(listOf("home")) }
    var pendingJoin by rememberSaveable { mutableStateOf<String?>(null) }
    val pages = stack.map(::restore)
    val nav = remember { RidesNav(push = { page -> stack = stack + page.save() }, back = { stack = stack.dropLast(1).ifEmpty { listOf("home") } }) }
    LaunchedEffect(joinCode, openLive, state.liveTrip?.id) {
        if (joinCode != null) { pendingJoin = joinCode; stack = listOf("home"); onConsumed() }
        if (openLive) {
            val live = state.liveTrip
            if (live != null) stack = listOf("home", RidesPageKey.Live(live.groupId, live.id).save())
            onConsumed()
        }
    }
    LaunchedEffect(stack.size) { onAtRoot(stack.size <= 1) }
    BackHandler(enabled = stack.size > 1) {
        val leaving = pages.last()
        nav.back()
        if (leaving is RidesPageKey.Live && stack.size <= 1) onLeaveLive?.invoke()
    }
    AnimatedContent(pages.last(), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "rides") { page ->
        when (page) {
            RidesPageKey.Home -> RidesHome(state, nav, bottomInset, pendingJoin, onJoinHandled = { pendingJoin = null })
            is RidesPageKey.GroupPage -> GroupPage(state, page.id, nav)
            is RidesPageKey.TripPage -> TripPage(state, page.id, nav)
            is RidesPageKey.EditTrip -> TripEditor(state, page.groupId, page.tripId, nav)
            is RidesPageKey.Live -> LiveMapPage(state, page.groupId, page.tripId, onBack = {
                nav.back()
                if (stack.size <= 1) onLeaveLive?.invoke()
            })
            RidesPageKey.Me -> ProfilePage(state, nav)
            RidesPageKey.Bike -> BikePage(state, bikeLog, nav)
            is RidesPageKey.MyRide -> MyRidePage(bikeLog, page.id, nav)
        }
    }
}

/** Rides' root: sign-in, or the live trip, the rider's groups and what's coming up. */
@Composable
internal fun RidesHome(state: RidesState, nav: RidesNav, bottomInset: Dp, pendingJoin: String?, onJoinHandled: () -> Unit) {
    val context = LocalContext.current
    var sheet by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingJoin, state.signedIn) { if (pendingJoin != null && state.signedIn) sheet = "join" }
    RidesPage(stringResource(R.string.carlink_rides_title), onBack = null, bottomInset = bottomInset, trailing = {
        if (state.signedIn) {
            FloatingGlass(Modifier.size(CarLinkTokens.dimens.minTouch), onClick = { nav.open(RidesPageKey.Me) }) {
                Box(Modifier.align(Alignment.Center)) { Avatar(state.me?.name ?: "", MaterialTheme.colorScheme.primary, CarLinkTokens.dimens.minTouch - 8.dp) }
            }
        }
    }) {
        when {
            !state.configured -> NotSetUpCard()
            !state.signedIn -> SignInCard(state.error) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Rides.signInUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            !state.loadedOnce -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> SignedInHome(state, nav, onSheet = { sheet = it })
        }
        // My bike works without signing in; signed in, it sits right under the live trip and sharing.
        if (!state.signedIn || !state.configured) {
            val log by com.carlink.app.rides.Garage.items.collectAsStateWithLifecycle()
            BikeCard(log) { nav.open(RidesPageKey.Bike) }
        }
    }
    when (sheet) {
        "create" -> GroupEditorSheet(null, onDone = { sheet = null })
        "join" -> JoinSheet(pendingJoin, onDone = { sheet = null; onJoinHandled() })
        "share" -> ManualShareSheet(state, null, onDone = { sheet = null })
    }
}

@Composable
private fun SignedInHome(state: RidesState, nav: RidesNav, onSheet: (String) -> Unit) {
    val context = LocalContext.current
    val sharing by Rides.sharing.collectAsStateWithLifecycle()
    if (state.error != null) ErrorBanner(state.error)
    state.liveTrip?.let { live ->
        LiveTripCard(state, live.id, onOpen = { nav.open(RidesPageKey.Live(live.groupId, live.id)) },
            onDetails = { nav.open(RidesPageKey.TripPage(live.id)) })
    }
    SharingCard(state, sharing, onShare = { onSheet("share") })
    val log by com.carlink.app.rides.Garage.items.collectAsStateWithLifecycle()
    BikeCard(log) { nav.open(RidesPageKey.Bike) }
    SectionTitle(stringResource(R.string.carlink_rides_groups))
    if (state.groups.isEmpty()) {
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlyphTile(R.drawable.carlink_ic_groups_filled, MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.carlink_rides_no_groups_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.carlink_rides_no_groups_body), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else {
        RowsCard {
            state.groups.forEachIndexed { i, group ->
                if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                val next = state.trips[group.id].orEmpty().filter { it.status != TripStatus.DONE }.minByOrNull { it.startsAt }
                ListRow(group.name,
                    subtitle = buildString {
                        append(context.resources.getQuantityString(R.plurals.carlink_rides_riders, group.members, group.members))
                        if (next != null) append(" · ").append(
                            if (next.status == TripStatus.LIVE) context.getString(R.string.carlink_rides_live_now) else whenText(context, next.startsAt))
                    },
                    onClick = { nav.open(RidesPageKey.GroupPage(group.id)) },
                    leading = { GlyphTile(groupIcon(group.icon), MaterialTheme.colorScheme.primary) },
                    trailing = { if (group.role.canManage) Pill(roleLabel(group.role), MaterialTheme.colorScheme.primary) })
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton(stringResource(R.string.carlink_rides_create_group), { onSheet("create") }, Modifier.weight(1f), icon = R.drawable.carlink_ic_add)
        BigButton(stringResource(R.string.carlink_rides_join_group), { onSheet("join") }, Modifier.weight(1f),
            icon = R.drawable.carlink_ic_group_add, tonal = true)
    }
    val upcoming = state.allTrips.filter { it.status == TripStatus.PLANNED && it.startsAt > System.currentTimeMillis() - 6 * 3600_000L }
        .sortedBy { it.startsAt }.take(5)
    if (upcoming.isNotEmpty()) {
        SectionTitle(stringResource(R.string.carlink_rides_upcoming))
        RowsCard {
            upcoming.forEachIndexed { i, trip ->
                if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                ListRow(trip.title, subtitle = "${state.group(trip.groupId)?.name ?: ""} · ${whenText(context, trip.startsAt)}",
                    onClick = { nav.open(RidesPageKey.TripPage(trip.id)) },
                    leading = { GlyphTile(R.drawable.carlink_ic_event, CarLinkTokens.colors.orange) })
            }
        }
    }
}

@Composable
internal fun ErrorBanner(text: String) {
    GlassCard(Modifier.fillMaxWidth(), onClick = { Rides.clearError() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.carlink_ic_error), null, Modifier.size(22.dp), tint = CarLinkTokens.colors.red)
            Spacer(Modifier.width(12.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon(painterResource(R.drawable.carlink_ic_close), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NotSetUpCard() {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlyphTile(R.drawable.carlink_ic_groups_filled, CarLinkTokens.colors.orange)
            Text(stringResource(R.string.carlink_rides_not_set_up_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.carlink_rides_not_set_up_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SignInCard(error: String?, onSignIn: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GlyphTile(R.drawable.carlink_ic_two_wheeler_filled, MaterialTheme.colorScheme.primary, if (isCarSize) 72.dp else 56.dp)
            Text(stringResource(R.string.carlink_rides_welcome_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.carlink_rides_welcome_body), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Feature(R.drawable.carlink_ic_groups, R.string.carlink_rides_feature_groups)
            Feature(R.drawable.carlink_ic_event, R.string.carlink_rides_feature_trips)
            Feature(R.drawable.carlink_ic_near_me, R.string.carlink_rides_feature_map)
            Spacer(Modifier.height(4.dp))
            BigButton(stringResource(R.string.carlink_rides_sign_in_google), onSignIn, icon = R.drawable.carlink_ic_person)
            if (error != null) Text(error, style = MaterialTheme.typography.bodyMedium, color = CarLinkTokens.colors.red)
        }
    }
}

@Composable
private fun Feature(icon: Int, text: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The running trip: who's riding, open the map. Also used on Home. */
@Composable
fun LiveTripCard(state: RidesState, tripId: String, onOpen: () -> Unit, onDetails: (() -> Unit)? = null, compact: Boolean = false) {
    val context = LocalContext.current
    val trip = state.trip(tripId) ?: return
    val green = CarLinkTokens.colors.green
    GlassCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphTile(R.drawable.carlink_ic_near_me_filled, green, if (compact) 40.dp else if (isCarSize) 56.dp else 44.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(stringResource(R.string.carlink_rides_live), green, filled = true)
                    Spacer(Modifier.width(8.dp))
                    Text(state.group(trip.groupId)?.name ?: "", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Spacer(Modifier.height(4.dp))
                Text(trip.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val dest = trip.dest?.name?.takeIf { it.isNotBlank() }
                Text(listOfNotNull(dest?.let { context.getString(R.string.carlink_rides_to, it) },
                    context.resources.getQuantityString(R.plurals.carlink_rides_going, trip.going, trip.going)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.carlink_rides_open_map), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Sharing my position now (trip or manual), with Stop; or the Share now button. */
@Composable
private fun SharingCard(state: RidesState, sharing: com.carlink.app.rides.Sharing?, onShare: () -> Unit) {
    val context = LocalContext.current
    if (sharing == null) {
        if (state.groups.isNotEmpty()) RowsCard {
            ListRow(stringResource(R.string.carlink_rides_share_now), subtitle = stringResource(R.string.carlink_rides_share_now_body),
                onClick = onShare, leading = { GlyphTile(R.drawable.carlink_ic_near_me, MaterialTheme.colorScheme.primary) })
        }
        return
    }
    val group = state.group(sharing.groupId)?.name ?: ""
    RowsCard {
        ListRow(stringResource(R.string.carlink_rides_sharing_title),
            subtitle = if (sharing.tripId != null) context.getString(R.string.carlink_rides_sharing_trip, group)
                else context.getString(R.string.carlink_rides_sharing_until, group,
                    android.text.format.DateFormat.getTimeFormat(context).format(sharing.until ?: 0L)),
            chevron = false,
            leading = { GlyphTile(R.drawable.carlink_ic_near_me_filled, CarLinkTokens.colors.green) },
            trailing = {
                Text(stringResource(R.string.carlink_rides_stop), Modifier.padding(4.dp), style = MaterialTheme.typography.labelLarge,
                    color = CarLinkTokens.colors.red)
            },
            onClick = { Rides.stopSharing() })
    }
}

@Composable
internal fun isDarkCanvas(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f
