package com.carlink.app.ui.ridemap

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.carlink.app.R
import com.carlink.app.rides.GoogleMapsApp
import com.carlink.app.rides.Place
import com.carlink.app.settings.RideMapPrefs
import com.carlink.app.ui.premium.FloatingGlass
import com.carlink.app.ui.rides.BigButton
import com.carlink.app.ui.rides.MapPin
import com.carlink.app.ui.rides.PinKind
import com.carlink.app.ui.rides.RideMapCamera
import com.carlink.app.ui.rides.RidersMap
import com.carlink.app.ui.rides.hasLocation
import com.carlink.app.ui.rides.rememberMyLocation
import com.carlink.app.ui.theme.CarLinkTokens
import com.carlink.app.ui.theme.UiProfile

/**
 * MotoPlay's Map: the free map, or Google Maps with live traffic, and this phone's position. Search, or press and
 * hold a spot, and the Google Maps app gives the turn-by-turn (two-wheeler).
 */
@Composable
fun RideMapScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    val car = CarLinkTokens.profile == UiProfile.CAR
    val touch = CarLinkTokens.dimens.minTouch
    val dark = when (RideMapPrefs.theme(context)) {
        RideMapPrefs.Theme.DARK -> true
        RideMapPrefs.Theme.LIGHT -> false
        RideMapPrefs.Theme.AUTO -> scheme.background.luminance() < 0.5f
    }
    var allowed by remember { mutableStateOf(hasLocation(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { allowed = hasLocation(context) }
    val askLocation = { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
    val fix by rememberMyLocation(allowed)
    val camera = remember { RideMapCamera() }
    var follow by rememberSaveable { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var traffic by remember { mutableStateOf(RideMapPrefs.traffic(context)) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val search = { if (query.isNotBlank()) { focus.clearFocus(); GoogleMapsApp.search(context, query) } }

    LaunchedEffect(Unit) { if (!allowed) askLocation() }
    LaunchedEffect(fix, follow) {
        val here = fix
        if (follow && here != null) { camera.center(here.latitude, here.longitude, if (zoomed) null else 16.0); zoomed = true }
    }

    val pins = buildList {
        picked?.let { add(MapPin("picked", it.first, it.second, "F", color = CarLinkTokens.colors.red, kind = PinKind.DEST)) }
        fix?.let {
            add(MapPin("me", it.latitude, it.longitude, stringResource(R.string.carlink_rides_me),
                sub = stringResource(R.string.carlink_rides_kmh, (it.speed * 3.6f).toInt()), color = scheme.primary, kind = PinKind.ME))
        }
    }
    val edge = if (car) 20.dp else 12.dp
    Box(Modifier.fillMaxSize().background(scheme.background)) {
        RidersMap(Modifier.fillMaxSize(), pins, dark = dark, camera = camera, traffic = traffic,
            start = fix?.let { it.latitude to it.longitude },
            insets = PaddingValues(top = touch + edge * 2, bottom = if (picked != null) (if (car) 130.dp else 100.dp) else 24.dp),
            onUserPan = { follow = false }, onTap = { _, _ -> picked = null },
            onLongPress = { lat, lng -> picked = lat to lng; follow = false })

        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(edge)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FloatingGlass(Modifier.size(touch), onClick = onBack) {
                    Icon(painterResource(R.drawable.carlink_ic_arrow_back), stringResource(R.string.carlink_map_back),
                        Modifier.align(Alignment.Center).size(24.dp))
                }
                Spacer(Modifier.width(10.dp))
                FloatingGlass(Modifier.weight(1f, fill = false).widthIn(max = 640.dp).fillMaxWidth().heightIn(min = touch), shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 18.dp)) {
                    Row(Modifier.align(Alignment.CenterStart).heightIn(min = touch), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.carlink_ic_search), null, Modifier.size(22.dp), tint = scheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        val style = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface)
                        BasicTextField(query, { query = it.take(120) }, Modifier.weight(1f), singleLine = true, textStyle = style,
                            cursorBrush = SolidColor(scheme.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search() }),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (query.isEmpty()) Text(stringResource(R.string.carlink_map_where_to), style = style,
                                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    inner()
                                }
                            })
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.align(Alignment.End), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (RideMapPrefs.google(context)) RoundMapButton(R.drawable.carlink_ic_traffic, stringResource(R.string.carlink_map_traffic), traffic) {
                    traffic = !traffic; RideMapPrefs.setTraffic(context, traffic)
                }
                RoundMapButton(R.drawable.carlink_ic_my_location, stringResource(R.string.carlink_map_recenter), follow) {
                    if (!allowed) askLocation()
                    zoomed = false; follow = true
                    fix?.let { camera.center(it.latitude, it.longitude, 16.0); zoomed = true }
                }
            }
            picked?.let { (lat, lng) ->
                Spacer(Modifier.padding(top = 12.dp))
                BigButton(stringResource(R.string.carlink_map_navigate), { GoogleMapsApp.navigate(context, Place("", lat, lng)) },
                    Modifier.widthIn(max = 640.dp).align(Alignment.CenterHorizontally), icon = R.drawable.carlink_ic_navigation)
            }
            // The map's credits stay free underneath.
            Spacer(Modifier.padding(top = 28.dp))
        }
    }
}

@Composable
private fun RoundMapButton(icon: Int, label: String, active: Boolean, onClick: () -> Unit) {
    FloatingGlass(Modifier.size(CarLinkTokens.dimens.minTouch), onClick = onClick) {
        Icon(painterResource(icon), label, Modifier.align(Alignment.Center).size(26.dp),
            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}
