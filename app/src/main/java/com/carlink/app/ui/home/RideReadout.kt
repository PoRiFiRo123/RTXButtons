package com.carlink.app.ui.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.carlink.app.R
import com.carlink.app.settings.RideGuard
import com.carlink.app.ui.theme.CarLinkTokens
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * MotoPlay's riding dashboard, inside Home's dial while no phone is connected: GPS speed in km/h,
 * the time, the phone's battery and its temperature (from [RideGuard], warm colours when hot).
 * GPS runs only while this is on screen.
 */
@Composable
internal fun RideReadout(side: Dp, small: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val colors = CarLinkTokens.colors
    val speed by rememberSpeedKmh()
    val now by rememberMinuteClock()
    val guard by RideGuard.status.collectAsState()
    val context = LocalContext.current
    val time = remember(now) { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now)) }

    // Sized from the dial, not the theme: the car profile's display type is too big for the disc.
    val density = LocalDensity.current
    fun Dp.asSp() = with(density) { this@asSp.toSp() }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(speed?.roundToInt()?.toString() ?: stringResource(R.string.carlink_ride_speed_waiting),
            style = MaterialTheme.typography.displayLarge.tabular().copy(fontSize = (side * 0.22f).asSp(),
                lineHeight = (side * 0.25f).asSp()),
            color = scheme.onSurface, maxLines = 1)
        Text(stringResource(R.string.carlink_ride_speed_unit),
            style = MaterialTheme.typography.labelLarge.copy(fontSize = (side * 0.065f).asSp()),
            color = scheme.onSurfaceVariant, maxLines = 1)
        val details = buildList {
            add(time)
            guard.batteryPercent?.let { add(if (guard.charging) "$it% ⚡" else "$it%") }
            if (!small) guard.temperatureC?.let { add(context.getString(R.string.carlink_guard_degrees, it)) }
        }
        Spacer(Modifier.height(side * 0.02f))
        Text(details.joinToString(" · "), textAlign = TextAlign.Center, maxLines = 1,
            style = MaterialTheme.typography.titleSmall.tabular().copy(fontSize = (side * 0.058f).asSp()),
            color = when (guard.heat) {
                RideGuard.Heat.CRITICAL -> scheme.error
                RideGuard.Heat.HOT -> colors.warning
                RideGuard.Heat.NORMAL -> scheme.onSurfaceVariant
            })
    }
}

private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

/** The current time, refreshed at each minute. */
@Composable
private fun rememberMinuteClock(): State<Long> {
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val current = System.currentTimeMillis()
            now.longValue = current
            delay(60_000L - current % 60_000L + 50L)
        }
    }
    return now
}

/** GPS speed in km/h while composed; null until a fix with speed arrives or without location access. */
@Composable
private fun rememberSpeedKmh(): State<Float?> {
    val context = LocalContext.current
    val speed = remember { mutableStateOf<Float?>(null) }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val listener = LocationListener { location: Location ->
            speed.value = if (location.hasSpeed()) location.speed * 3.6f else speed.value
        }
        val started = manager != null && startGps(context, manager, listener)
        onDispose { if (started) runCatching { manager?.removeUpdates(listener) } }
    }
    return speed
}

@SuppressLint("MissingPermission") // Checked just below.
private fun startGps(context: Context, manager: LocationManager, listener: LocationListener): Boolean {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        return false
    }
    return runCatching {
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, listener, Looper.getMainLooper())
    }.isSuccess
}
