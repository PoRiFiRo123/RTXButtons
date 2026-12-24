package com.carlink.app.ui.rides

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carlink.app.R
import com.carlink.app.rides.BikeMath
import com.carlink.app.rides.Costs
import com.carlink.app.rides.Expense
import com.carlink.app.rides.Garage
import com.carlink.app.rides.HazardKind
import com.carlink.app.rides.Member
import com.carlink.app.rides.RideWeather
import com.carlink.app.rides.Rides
import com.carlink.app.rides.RidesState
import com.carlink.app.rides.Rsvp
import com.carlink.app.rides.ShareService
import com.carlink.app.rides.Trip
import com.carlink.app.rides.TripStatus
import com.carlink.app.ui.premium.GlassCard
import com.carlink.app.ui.premium.GlassSheet
import com.carlink.app.ui.premium.SheetHeader
import com.carlink.app.ui.theme.CarLinkTokens

/** Rain at each place when the riders get there; nothing while loading, too far ahead or offline. */
@Composable
internal fun RainSection(trip: Trip) {
    if (trip.status == TripStatus.DONE || trip.route.isEmpty()) return
    var forecast by remember(trip.id) { mutableStateOf<List<RideWeather.Forecast>?>(null) }
    LaunchedEffect(trip.id, trip.startsAt, trip.route) {
        // A live trip counts from when it really started.
        forecast = RideWeather.forecast(RideWeather.spots(trip.route, trip.startedAt ?: trip.startsAt))
    }
    forecast?.takeIf { it.isNotEmpty() }?.let { RainCard(it) }
}

@Composable
internal fun RainCard(forecast: List<RideWeather.Forecast>) {
    val context = LocalContext.current
    val wet = forecast.filter { it.wet }
    SectionTitle(stringResource(R.string.carlink_rain_title))
    RowsCard {
        if (wet.isEmpty()) ListRow(stringResource(R.string.carlink_rain_dry), subtitle = stringResource(R.string.carlink_rain_dry_body),
            leading = { GlyphTile(R.drawable.carlink_ic_light_mode, CarLinkTokens.colors.orange) })
        wet.forEachIndexed { i, f ->
            if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
            ListRow(f.spot.name?.ifBlank { null } ?: stringResource(if (f.spot.name == null) R.string.carlink_rain_halfway else R.string.carlink_rides_pinned_place),
                subtitle = whenText(context, f.spot.at) + " · " + stringResource(R.string.carlink_rain_line, f.rainChance, Math.round(f.tempC).toInt()),
                leading = { GlyphTile(R.drawable.carlink_ic_rainy, MaterialTheme.colorScheme.primary) })
        }
    }
    Hint(stringResource(R.string.carlink_rain_credit))
}

/** Fuel stops this ride needs, from my bike's tank and real mileage. */
@Composable
internal fun FuelSection(trip: Trip) {
    val items by Garage.items.collectAsStateWithLifecycle()
    val tank = Garage.of("bike", items).firstOrNull()?.num("tank") ?: return
    val mileage = BikeMath.mileage(Garage.fills(items)) ?: return
    if (trip.status == TripStatus.DONE || trip.route.size < 2) return
    val km = BikeMath.roadKm(trip.route.map { it.lat!! to it.lng!! })
    val stops = BikeMath.fuelStops(km, tank, mileage)
    RowsCard {
        ListRow(if (stops == 0) stringResource(R.string.carlink_fuel_none) else pluralStringResource(R.plurals.carlink_fuel_stops, stops, stops),
            subtitle = stringResource(R.string.carlink_fuel_line, km.toInt(), (tank * mileage).toInt()),
            leading = { GlyphTile(R.drawable.carlink_ic_local_gas_station, if (stops == 0) CarLinkTokens.colors.green else CarLinkTokens.colors.orange) })
    }
}

/** Who rides in front and who last; organisers choose. */
@Composable
internal fun RolesSection(trip: Trip, members: List<Member>, canManage: Boolean) {
    if (trip.status == TripStatus.DONE || (!canManage && trip.leadId == null && trip.sweepId == null)) return
    var picking by remember { mutableStateOf<String?>(null) }
    fun name(id: String?) = members.firstOrNull { it.userId == id }?.name
    SectionTitle(stringResource(R.string.carlink_roles_title))
    RowsCard {
        ListRow(name(trip.leadId) ?: stringResource(R.string.carlink_roles_none), subtitle = stringResource(R.string.carlink_roles_lead_body),
            onClick = if (canManage) ({ picking = "lead" }) else null, leading = { GlyphTile(R.drawable.carlink_ic_flag, CarLinkTokens.colors.green) },
            trailing = { Pill(stringResource(R.string.carlink_roles_lead), CarLinkTokens.colors.green) })
        Hairline(inset = if (isCarSize) 78.dp else 64.dp)
        ListRow(name(trip.sweepId) ?: stringResource(R.string.carlink_roles_none), subtitle = stringResource(R.string.carlink_roles_sweep_body),
            onClick = if (canManage) ({ picking = "sweep" }) else null, leading = { GlyphTile(R.drawable.carlink_ic_two_wheeler, CarLinkTokens.colors.orange) },
            trailing = { Pill(stringResource(R.string.carlink_roles_sweep), CarLinkTokens.colors.orange) })
    }
    picking?.let { which ->
        val lead = which == "lead"
        GlassSheet(onDismiss = { picking = null }) {
            SheetHeader(stringResource(if (lead) R.string.carlink_roles_lead else R.string.carlink_roles_sweep),
                stringResource(if (lead) R.string.carlink_roles_lead_body else R.string.carlink_roles_sweep_body))
            Spacer(Modifier.height(16.dp))
            RowsCard {
                (members.filter { trip.rsvps[it.userId] != Rsvp.NO }.map { it.userId to it.name } + (null to stringResource(R.string.carlink_roles_none)))
                    .forEachIndexed { i, (id, label) ->
                        if (i > 0) Hairline()
                        ListRow(label, chevron = false, onClick = {
                            Rides.setRoles(trip.id, if (lead) id else trip.leadId, if (lead) trip.sweepId else id)
                            picking = null
                        }, trailing = {
                            if (id == (if (lead) trip.leadId else trip.sweepId)) Icon(painterResource(R.drawable.carlink_ic_check), null,
                                Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        })
                    }
            }
        }
    }
}

/** Shared costs: loads them, and adds, deletes and settles. */
@Composable
internal fun CostsSection(state: RidesState, trip: Trip, members: List<Member>, preview: List<Expense>? = null) {
    var expenses by remember(trip.id) { mutableStateOf(preview) }
    var failed by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Expense?>(null) }
    LaunchedEffect(trip.id, reload) {
        if (preview != null) return@LaunchedEffect
        val loaded = Rides.expenses(trip.id)
        failed = loaded == null && expenses == null
        if (loaded != null) expenses = loaded
    }
    val context = LocalContext.current
    val me = state.me
    fun name(id: String) = members.firstOrNull { it.userId == id }?.name ?: "?"
    val list = expenses.orEmpty()
    SectionTitle(stringResource(R.string.carlink_costs_title))
    if (failed) Hint(stringResource(R.string.carlink_costs_failed))
    else if (list.isEmpty()) Hint(stringResource(R.string.carlink_costs_empty))
    RowsCard {
        list.forEach { e ->
            val mayDelete = e.paidBy == me?.id || state.myRole(trip.groupId).canManage
            ListRow(e.title, subtitle = stringResource(R.string.carlink_costs_line, name(e.paidBy), e.shares.size),
                onClick = if (mayDelete) ({ deleting = e }) else null, chevron = false,
                leading = { GlyphTile(R.drawable.carlink_ic_currency_rupee, MaterialTheme.colorScheme.secondary) },
                trailing = { Text(Costs.rupees(e.paise), style = MaterialTheme.typography.titleMedium) })
            Hairline(inset = if (isCarSize) 78.dp else 64.dp)
        }
        ListRow(stringResource(R.string.carlink_costs_add), subtitle = if (list.isEmpty()) null else stringResource(R.string.carlink_costs_total, Costs.rupees(list.sumOf { it.paise })),
            titleColor = MaterialTheme.colorScheme.primary, onClick = { adding = true }, chevron = false,
            leading = { GlyphTile(R.drawable.carlink_ic_add, MaterialTheme.colorScheme.primary) })
    }
    if (list.isNotEmpty()) {
        val payments = Costs.settle(list)
        if (payments.isEmpty()) Hint(stringResource(R.string.carlink_costs_even))
        else RowsCard {
            payments.forEachIndexed { i, p ->
                if (i > 0) Hairline()
                val mine = p.from == me?.id
                ListRow(when {
                    mine -> stringResource(R.string.carlink_costs_you_pay, name(p.to))
                    p.to == me?.id -> stringResource(R.string.carlink_costs_pay_me, name(p.from))
                    else -> stringResource(R.string.carlink_costs_pays, name(p.from), name(p.to))
                }, subtitle = Costs.rupees(p.paise), chevron = false, onClick = if (!mine) null else ({
                    val to = members.firstOrNull { it.userId == p.to }
                    val upi = to?.upi
                    val text = when {
                        upi == null -> context.getString(R.string.carlink_costs_no_upi_body, to?.name ?: "?")
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Costs.upiLink(upi, to.name, p.paise, trip.title)))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess -> null
                        else -> context.getString(R.string.carlink_costs_no_app, Costs.rupees(p.paise), upi)
                    }
                    if (text != null) Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                }), trailing = { if (mine) Text(stringResource(R.string.carlink_costs_pay), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) })
            }
        }
    }
    if (adding) CostSheet(trip, members, me?.id, onDone = { adding = false }, onSaved = { reload++ })
    deleting?.let { e ->
        ConfirmDialog(stringResource(R.string.carlink_costs_delete_q), "${e.title}, ${Costs.rupees(e.paise)}", stringResource(R.string.carlink_rides_delete),
            onConfirm = { Rides.deleteExpense(e.id) { reload++ } }, onDismiss = { deleting = null })
    }
}

@Composable
private fun CostSheet(trip: Trip, members: List<Member>, me: String?, onDone: () -> Unit, onSaved: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Those who said they're going, and always the one paying.
    var shares by remember {
        mutableStateOf(members.map { it.userId }.filter { trip.rsvps[it] == Rsvp.GOING || it == me }.toSet())
    }
    val paise = typedNumber(amount)?.let { Math.round(it * 100) }
    GlassSheet(onDismiss = onDone) {
        SheetHeader(stringResource(R.string.carlink_costs_add))
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(stringResource(R.string.carlink_costs_what), title, { title = it }, stringResource(R.string.carlink_costs_what_hint), max = 60)
            NumberField(R.string.carlink_costs_amount, amount) { amount = it }
            SectionTitle(stringResource(R.string.carlink_costs_split))
            RowsCard {
                members.forEachIndexed { i, m ->
                    if (i > 0) Hairline()
                    ListRow(m.name, chevron = false, onClick = { shares = if (m.userId in shares) shares - m.userId else shares + m.userId }, trailing = {
                        if (m.userId in shares) Icon(painterResource(R.drawable.carlink_ic_check), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                    })
                }
            }
            BigButton(stringResource(R.string.carlink_rides_save), {
                busy = true
                Rides.addExpense(trip.id, title.trim(), paise ?: 0, shares.toList()) { ok -> busy = false; if (ok) { onSaved(); onDone() } }
            }, enabled = title.isNotBlank() && paise != null && paise in 1..1_000_000_000 && shares.isNotEmpty() && !busy)
        }
    }
}

/** What's on the road, in one tap each (gloves). */
@Composable
internal fun HazardSheet(ready: Boolean, onPick: (HazardKind) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    GlassSheet(onDismiss = onDone) {
        SheetHeader(stringResource(R.string.carlink_hazard_title), stringResource(if (ready) R.string.carlink_hazard_body else R.string.carlink_hazard_no_fix))
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HazardKind.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { kind ->
                        BigButton(ShareService.hazardName(context, kind), { onPick(kind) }, Modifier.weight(1f), tonal = true, color = CarLinkTokens.colors.orange, enabled = ready)
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
