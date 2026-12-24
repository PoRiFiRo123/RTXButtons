package com.carlink.app.ui.rides

import android.annotation.SuppressLint
import android.app.DatePickerDialog
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carlink.app.R
import com.carlink.app.rides.BikeMath
import com.carlink.app.rides.Costs
import com.carlink.app.rides.Garage
import com.carlink.app.rides.GoogleMapsApp
import com.carlink.app.rides.LogItem
import com.carlink.app.rides.Place
import com.carlink.app.rides.Reminders
import com.carlink.app.rides.RideRecorder
import com.carlink.app.rides.RidesState
import com.carlink.app.rides.Time
import com.carlink.app.ui.premium.GlassCard
import com.carlink.app.ui.premium.GlassSheet
import com.carlink.app.ui.premium.SheetHeader
import com.carlink.app.ui.theme.CarLinkTokens
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private fun number(value: Double): String = if (value % 1.0 == 0.0) "%,d".format(value.toLong()) else "%,.1f".format(value)
private fun day(millis: Long): String = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(millis)
/** What a rider typed: "1,200.5" or "1200,5" both work out. */
internal fun typedNumber(text: String): Double? = text.trim().replace(",", "").toDoubleOrNull()?.takeIf { it > 0 && it < 10_000_000 }

/** Rides' root card: opens My bike, and says when something is due. */
@Composable
internal fun BikeCard(items: List<LogItem>, onOpen: () -> Unit) {
    val context = LocalContext.current
    val recording by RideRecorder.km.collectAsStateWithLifecycle()
    val due = Garage.due(items).firstOrNull()
    RowsCard {
        ListRow(Garage.of("bike", items).firstOrNull()?.text("name") ?: stringResource(R.string.carlink_bike_title),
            subtitle = when {
                recording != null -> stringResource(R.string.carlink_record_running)
                due != null -> Reminders.dueText(context, due)
                else -> stringResource(R.string.carlink_bike_card_body)
            },
            onClick = onOpen, leading = { GlyphTile(R.drawable.carlink_ic_two_wheeler_filled, if (due != null) CarLinkTokens.colors.red else CarLinkTokens.colors.orange) })
    }
}

/** My bike: mileage and range, what is due, the parked spot, solo rides, and the fuel, service and paper logs. */
@Composable
internal fun BikePage(state: RidesState, items: List<LogItem>, nav: RidesNav) {
    val context = LocalContext.current
    var sheet by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<LogItem?>(null) }
    var noFix by remember { mutableStateOf(false) }
    val recording by RideRecorder.km.collectAsStateWithLifecycle()
    val bike = Garage.of("bike", items).firstOrNull()
    val mileage = BikeMath.mileage(Garage.fills(items))
    val tank = bike?.num("tank")
    val odo = Garage.odometer(items)
    val record = rememberSharePermissions { if (it) RideRecorder.start(context) }
    val park = rememberSharePermissions {
        val fix = lastFix(context)
        noFix = fix == null
        if (fix != null) Garage.park(fix.latitude, fix.longitude)
    }

    RidesPage(bike?.text("name") ?: stringResource(R.string.carlink_bike_title), onBack = nav.back, trailing = {
        com.carlink.app.ui.premium.RoundGlassIconButton(R.drawable.carlink_ic_edit, stringResource(R.string.carlink_bike_edit), { sheet = "bike" })
    }) {
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    val none = stringResource(R.string.carlink_bike_none)
                    Fact(stringResource(R.string.carlink_bike_mileage), mileage?.let { stringResource(R.string.carlink_bike_kmpl, "%.1f".format(it)) } ?: none, Modifier.weight(1f))
                    Fact(stringResource(R.string.carlink_bike_range), if (mileage != null && tank != null) stringResource(R.string.carlink_bike_km, number(Math.floor(mileage * tank))) else none, Modifier.weight(1f))
                    Fact(stringResource(R.string.carlink_bike_odo), odo?.let { stringResource(R.string.carlink_bike_km, number(it)) } ?: none, Modifier.weight(1f))
                }
                if (mileage == null) Text(stringResource(R.string.carlink_bike_mileage_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val due = Garage.due(items)
        if (due.isNotEmpty()) {
            SectionTitle(stringResource(R.string.carlink_bike_due))
            RowsCard {
                due.forEachIndexed { i, d ->
                    if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                    ListRow(Reminders.dueText(context, d), leading = { GlyphTile(R.drawable.carlink_ic_warning, if (d.overdue) CarLinkTokens.colors.red else CarLinkTokens.colors.orange) })
                }
            }
        }
        RowsCard {
            val parked = Garage.of("park", items).firstOrNull()
            if (parked != null) {
                ListRow(stringResource(R.string.carlink_bike_parked, agoText(context, (System.currentTimeMillis() - parked.at) / 1000)),
                    subtitle = stringResource(R.string.carlink_bike_parked_body),
                    onClick = { GoogleMapsApp.walk(context, Place("", parked.num("lat"), parked.num("lng"))) },
                    leading = { GlyphTile(R.drawable.carlink_ic_local_parking, MaterialTheme.colorScheme.primary) })
                Hairline(inset = if (isCarSize) 78.dp else 64.dp)
            }
            ListRow(stringResource(R.string.carlink_bike_park_here),
                subtitle = stringResource(if (noFix) R.string.carlink_bike_park_no_fix else R.string.carlink_bike_park_here_body),
                onClick = park, chevron = false, leading = { GlyphTile(R.drawable.carlink_ic_pin_drop, CarLinkTokens.colors.green) })
        }

        SectionTitle(stringResource(R.string.carlink_bike_rides))
        val km = recording
        if (km != null) RowsCard {
            ListRow(stringResource(R.string.carlink_record_running), subtitle = stringResource(R.string.carlink_record_line, "%.1f".format(km)),
                onClick = { RideRecorder.stop(context) }, chevron = false, leading = { GlyphTile(R.drawable.carlink_ic_radio_button_checked, CarLinkTokens.colors.red) },
                trailing = { Text(stringResource(R.string.carlink_record_stop), style = MaterialTheme.typography.labelLarge, color = CarLinkTokens.colors.red) })
        } else BigButton(stringResource(R.string.carlink_record_start), record, icon = R.drawable.carlink_ic_radio_button_checked)
        val rides = Garage.of("ride", items)
        if (rides.isEmpty()) Hint(stringResource(R.string.carlink_bike_no_rides))
        else RowsCard {
            rides.take(30).forEachIndexed { i, r ->
                if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                ListRow(whenText(context, r.at), subtitle = stringResource(R.string.carlink_ride_line, "%.1f".format(r.num("km") ?: 0.0),
                    minutesText(context, r.num("min") ?: 0.0)), onClick = { nav.open(RidesPageKey.MyRide(r.id)) },
                    leading = { GlyphTile(R.drawable.carlink_ic_route, CarLinkTokens.colors.green) })
            }
        }

        LogSection(R.string.carlink_bike_fuel, R.string.carlink_bike_add_fuel, { sheet = "fuel" }, Garage.of("fuel", items), { deleting = it },
            R.drawable.carlink_ic_local_gas_station) { f ->
            day(f.at) to context.getString(R.string.carlink_bike_fuel_line, number(f.num("litres") ?: 0.0),
                Costs.rupees(Math.round((f.num("rupees") ?: 0.0) * 100)), number(f.num("odo") ?: 0.0))
        }
        LogSection(R.string.carlink_bike_service, R.string.carlink_bike_add_service, { sheet = "service" }, Garage.of("service", items), { deleting = it },
            R.drawable.carlink_ic_build) { s ->
            (s.text("title") ?: "") to listOfNotNull(day(s.at), s.num("odo")?.let { context.getString(R.string.carlink_bike_km, number(it)) }).joinToString(" · ")
        }
        LogSection(R.string.carlink_bike_papers, R.string.carlink_bike_add_paper, { sheet = "paper" }, Garage.of("paper", items), { deleting = it },
            R.drawable.carlink_ic_verified_user) { p ->
            (p.text("title") ?: "") to context.getString(R.string.carlink_bike_paper_until, day(Time.parse(p.text("expires")) ?: 0L))
        }
        if (!state.signedIn) Hint(stringResource(R.string.carlink_bike_sync))
    }

    when (sheet) {
        "bike" -> BikeSheet(bike, odo) { sheet = null }
        "fuel" -> FuelSheet { sheet = null }
        "service" -> ServiceSheet(odo) { sheet = null }
        "paper" -> PaperSheet { sheet = null }
    }
    deleting?.let { item ->
        ConfirmDialog(stringResource(R.string.carlink_bike_delete_q), stringResource(R.string.carlink_bike_delete_body),
            stringResource(R.string.carlink_bike_delete), onConfirm = { Garage.delete(item.id) }, onDismiss = { deleting = null })
    }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun LogSection(title: Int, add: Int, onAdd: () -> Unit, list: List<LogItem>, onDelete: (LogItem) -> Unit, icon: Int,
                       line: (LogItem) -> Pair<String, String>) {
    SectionTitle(stringResource(title))
    RowsCard {
        list.take(12).forEach { item ->
            val (top, bottom) = line(item)
            ListRow(top, subtitle = bottom, onClick = { onDelete(item) }, chevron = false,
                leading = { GlyphTile(icon, MaterialTheme.colorScheme.secondary) })
            Hairline(inset = if (isCarSize) 78.dp else 64.dp)
        }
        ListRow(stringResource(add), titleColor = MaterialTheme.colorScheme.primary, onClick = onAdd, chevron = false,
            leading = { GlyphTile(R.drawable.carlink_ic_add, MaterialTheme.colorScheme.primary) })
    }
}

/** The newest position any provider has, for "I parked here". */
@SuppressLint("MissingPermission")
internal fun lastFix(context: Context): Location? {
    if (!hasLocation(context)) return null
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    return runCatching { manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time } }.getOrNull()
        ?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000L }
}

@Composable
private fun FormSheet(title: Int, ready: Boolean, onDone: () -> Unit, onSave: () -> Unit, fields: @Composable () -> Unit) {
    GlassSheet(onDismiss = onDone) {
        SheetHeader(stringResource(title))
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            fields()
            BigButton(stringResource(R.string.carlink_rides_save), { onSave(); onDone() }, enabled = ready)
        }
    }
}

@Composable
internal fun NumberField(label: Int, value: String, onChange: (String) -> Unit) =
    Field(stringResource(label), value, onChange, max = 10, keyboard = KeyboardType.Decimal)

@Composable
private fun BikeSheet(bike: LogItem?, odo: Double?, onDone: () -> Unit) {
    var name by remember { mutableStateOf(bike?.text("name") ?: "TVS Apache RTX") }
    var tank by remember { mutableStateOf(bike?.num("tank")?.let { "%s".format(if (it % 1.0 == 0.0) it.toLong() else it) } ?: "") }
    var now by remember { mutableStateOf(odo?.toLong()?.toString() ?: "") }
    FormSheet(R.string.carlink_bike_edit, name.isNotBlank(), onDone, { Garage.saveBike(name.trim(), typedNumber(tank), typedNumber(now)) }) {
        Field(stringResource(R.string.carlink_bike_name), name, { name = it }, max = 40, capitalization = KeyboardCapitalization.Words)
        NumberField(R.string.carlink_bike_tank, tank) { tank = it }
        NumberField(R.string.carlink_bike_odo_now, now) { now = it }
    }
}

@Composable
private fun FuelSheet(onDone: () -> Unit) {
    var litres by remember { mutableStateOf("") }
    var paid by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf("") }
    var full by remember { mutableStateOf(true) }
    FormSheet(R.string.carlink_bike_add_fuel, typedNumber(litres) != null && typedNumber(odo) != null, onDone, {
        Garage.save("fuel", JSONObject().put("litres", typedNumber(litres)).put("rupees", typedNumber(paid) ?: 0.0).put("odo", typedNumber(odo)).put("full", full))
    }) {
        NumberField(R.string.carlink_bike_litres, litres) { litres = it }
        NumberField(R.string.carlink_bike_paid, paid) { paid = it }
        NumberField(R.string.carlink_bike_service_odo, odo) { odo = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.carlink_bike_full), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.carlink_bike_full_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(full, { full = it })
        }
    }
}

@Composable
private fun ServiceSheet(current: Double?, onDone: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf(current?.toLong()?.toString() ?: "") }
    var km by remember { mutableStateOf("") }
    var months by remember { mutableStateOf("") }
    FormSheet(R.string.carlink_bike_add_service, title.isNotBlank(), onDone, {
        Garage.save("service", JSONObject().put("title", title.trim()).put("odo", typedNumber(odo) ?: JSONObject.NULL)
            .put("everyKm", typedNumber(km) ?: JSONObject.NULL).put("everyMonths", typedNumber(months)?.toInt() ?: JSONObject.NULL))
    }) {
        Field(stringResource(R.string.carlink_bike_service_name), title, { title = it }, stringResource(R.string.carlink_bike_service_hint), max = 40)
        NumberField(R.string.carlink_bike_service_odo, odo) { odo = it }
        NumberField(R.string.carlink_bike_service_km, km) { km = it }
        NumberField(R.string.carlink_bike_service_months, months) { months = it }
    }
}

@Composable
private fun PaperSheet(onDone: () -> Unit) {
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var until by remember { mutableStateOf<Long?>(null) }
    FormSheet(R.string.carlink_bike_add_paper, title.isNotBlank() && until != null, onDone, {
        Garage.save("paper", JSONObject().put("title", title.trim()).put("expires", Time.format(until ?: 0L)))
    }) {
        Field(stringResource(R.string.carlink_bike_paper_name), title, { title = it }, stringResource(R.string.carlink_bike_paper_hint), max = 40)
        BigButton(until?.let { stringResource(R.string.carlink_bike_paper_until, day(it)) } ?: stringResource(R.string.carlink_bike_paper_date), {
            val cal = Calendar.getInstance().apply { timeInMillis = until ?: timeInMillis }
            DatePickerDialog(context, { _, y, m, d ->
                // The last minute of that day: valid through it.
                until = Calendar.getInstance().apply { set(y, m, d, 23, 59, 0) }.timeInMillis
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
        }, icon = R.drawable.carlink_ic_event, tonal = true)
    }
}

/** One of the rider's own rides: the route, distance and time, a card to share, delete. */
@Composable
internal fun MyRidePage(items: List<LogItem>, id: String, nav: RidesNav) {
    val context = LocalContext.current
    val ride = items.firstOrNull { it.id == id }
    if (ride == null) { LaunchedEffect(Unit) { nav.back() }; return }
    var confirm by remember { mutableStateOf(false) }
    val path = remember(ride.id) { ride.path }
    val km = ride.num("km") ?: 0.0
    val minutes = ride.num("min") ?: 0.0
    RidesPage(stringResource(R.string.carlink_ride_title), onBack = nav.back) {
        if (path.isNotEmpty()) {
            val camera = remember { RideMapCamera() }
            Box(Modifier.fillMaxWidth().height(if (isCarSize) 360.dp else 280.dp).clip(MaterialTheme.shapes.large)) {
                RidersMap(Modifier.fillMaxSize(), emptyList(), listOf(MapLine(path, MaterialTheme.colorScheme.primary, 6f)), isDarkCanvas(), camera, start = path.first())
            }
            LaunchedEffect(id) { kotlinx.coroutines.delay(300); camera.fit(path) }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(whenText(context, ride.at), style = MaterialTheme.typography.titleMedium)
                Row {
                    Fact(stringResource(R.string.carlink_ride_distance), stringResource(R.string.carlink_bike_km, "%.1f".format(km)), Modifier.weight(1f))
                    Fact(stringResource(R.string.carlink_ride_time), minutesText(context, minutes), Modifier.weight(1f))
                }
            }
        }
        BigButton(stringResource(R.string.carlink_ride_share), {
            RideCard.share(context, context.getString(R.string.carlink_ride_title), ride.at, km, minutes, null, path)
        }, icon = R.drawable.carlink_ic_image)
        RowsCard {
            ListRow(stringResource(R.string.carlink_bike_delete), titleColor = CarLinkTokens.colors.red, chevron = false, onClick = { confirm = true },
                leading = { GlyphTile(R.drawable.carlink_ic_delete, CarLinkTokens.colors.red) })
        }
    }
    if (confirm) ConfirmDialog(stringResource(R.string.carlink_bike_delete_q), stringResource(R.string.carlink_bike_delete_body),
        stringResource(R.string.carlink_bike_delete), onConfirm = { Garage.delete(id); nav.back() }, onDismiss = { confirm = false })
}
