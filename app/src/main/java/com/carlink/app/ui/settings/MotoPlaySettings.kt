package com.carlink.app.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlink.app.R
import com.carlink.app.rides.RidePrefs
import com.carlink.app.settings.BikeLink
import com.carlink.app.settings.RideGuard
import com.carlink.app.settings.RideMapPrefs
import com.carlink.app.switcher.SwitcherController
import com.carlink.app.ui.premium.GlassSheet
import com.carlink.app.ui.premium.SheetHeader

/**
 * MotoPlay's Bike group under Settings → Car: the bike's Bluetooth, starting and stopping with it,
 * and the heat and battery guard. Each control applies at once (no reconnect).
 */
@Composable
internal fun MotoPlayBikeGroup() {
    val context = LocalContext.current
    var bikeName by remember { mutableStateOf(BikeLink.name(context)) }
    var bikeSet by remember { mutableStateOf(BikeLink.address(context) != null) }
    var auto by remember { mutableStateOf(BikeLink.autoStartStop(context)) }
    var guard by remember { mutableStateOf(RideGuard.enabled(context)) }
    var picking by remember { mutableStateOf(false) }

    GlassGroup(header = { GroupHeader(stringResource(R.string.carlink_settings_group_bike)) }) {
        ChoiceRow(stringResource(R.string.carlink_settings_bike),
            bikeName ?: stringResource(R.string.carlink_settings_not_set),
            { picking = true },
            description = stringResource(R.string.carlink_settings_bike_detail), icon = R.drawable.carlink_ic_bluetooth)
        GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_bike_auto), auto && bikeSet,
            { on -> auto = on; BikeLink.setAutoStartStop(context, on) },
            description = stringResource(R.string.carlink_settings_bike_auto_detail),
            icon = R.drawable.carlink_ic_power_settings_new, enabled = bikeSet)
        GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_guard), guard,
            { on -> guard = on; RideGuard.setEnabled(context, on) },
            description = stringResource(R.string.carlink_settings_guard_detail),
            icon = R.drawable.carlink_ic_battery_charging_full)
    }

    if (picking) {
        val devices = remember { BikeLink.bondedDevices(context) }
        GlassSheet(onDismiss = { picking = false }) {
            SheetHeader(stringResource(R.string.carlink_settings_bike_pick_title),
                stringResource(R.string.carlink_settings_bike_pick_body))
            Spacer(Modifier.height(16.dp))
            if (devices.isEmpty()) {
                Text(stringResource(R.string.carlink_settings_bike_empty), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            GlassGroup {
                devices.forEachIndexed { index, (name, address) ->
                    if (index > 0) GroupDivider()
                    LinkRow(name, {
                        BikeLink.setBike(context, address, name)
                        bikeName = name; bikeSet = true; picking = false
                    }, description = address, icon = R.drawable.carlink_ic_bluetooth)
                }
                if (bikeSet) {
                    if (devices.isNotEmpty()) GroupDivider()
                    LinkRow(stringResource(R.string.carlink_settings_bike_none), {
                        BikeLink.setBike(context, null, null)
                        bikeName = null; bikeSet = false; picking = false
                    }, icon = R.drawable.carlink_ic_bluetooth_disabled)
                }
            }
        }
    }
}

/** MotoPlay's Riding group under Settings → Car: alerts, handlebar messages and the bike screen. Each applies at once. */
@Composable
internal fun MotoPlayRidingGroup() {
    val context = LocalContext.current
    var spoken by remember { mutableStateOf(RidePrefs.spoken(context)) }
    var buttons by remember { mutableStateOf(RidePrefs.buttons(context)) }
    var strip by remember { mutableStateOf(RidePrefs.strip(context)) }
    var record by remember { mutableStateOf(RidePrefs.record(context)) }
    var sunlight by remember { mutableStateOf(RidePrefs.sunlight(context)) }
    var glove by remember { mutableStateOf(RidePrefs.glove(context)) }
    GlassGroup(header = { GroupHeader(stringResource(R.string.carlink_settings_group_ride)) }) {
        SwitchRow(stringResource(R.string.carlink_settings_spoken), spoken, { on -> spoken = on; RidePrefs.setSpoken(context, on) },
            description = stringResource(R.string.carlink_settings_spoken_detail), icon = R.drawable.carlink_ic_volume_up)
        GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_buttons), buttons, { on -> buttons = on; RidePrefs.setButtons(context, on) },
            description = stringResource(R.string.carlink_settings_buttons_detail), icon = R.drawable.carlink_ic_skip_next)
        GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_strip), strip, { on -> strip = on; RidePrefs.setStrip(context, on); SwitcherController.onRideSettingChanged() },
            description = stringResource(R.string.carlink_settings_strip_detail), icon = R.drawable.carlink_ic_near_me)
        GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_record), record, { on -> record = on; RidePrefs.setRecord(context, on) },
            description = stringResource(R.string.carlink_settings_record_detail), icon = R.drawable.carlink_ic_route)
        GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_sunlight), sunlight, { on -> sunlight = on; RidePrefs.setSunlight(context, on); SwitcherController.onRideSettingChanged() },
            description = stringResource(R.string.carlink_settings_sunlight_detail), icon = R.drawable.carlink_ic_light_mode)
        GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_glove), glove, { on -> glove = on; RidePrefs.setGlove(context, on) },
            description = stringResource(R.string.carlink_settings_glove_detail), icon = R.drawable.carlink_ic_open_with)
    }
}

/** MotoPlay's Map group under Settings → Car; each applies the next time the map opens. */
@Composable
internal fun MotoPlayMapGroup() {
    val context = LocalContext.current
    var theme by remember { mutableStateOf(RideMapPrefs.theme(context)) }
    var traffic by remember { mutableStateOf(RideMapPrefs.traffic(context)) }
    var bikeStart by remember { mutableStateOf(RideMapPrefs.openOnBikeStart(context)) }
    var picking by remember { mutableStateOf(false) }
    val themes = listOf(
        Preset(RideMapPrefs.Theme.AUTO, stringResource(R.string.carlink_settings_map_theme_auto),
            stringResource(R.string.carlink_settings_map_theme_auto_caption)),
        Preset(RideMapPrefs.Theme.DARK, stringResource(R.string.carlink_settings_map_theme_dark),
            stringResource(R.string.carlink_settings_map_theme_dark_caption)),
        Preset(RideMapPrefs.Theme.LIGHT, stringResource(R.string.carlink_settings_map_theme_light),
            stringResource(R.string.carlink_settings_map_theme_light_caption)),
    )

    val google = RideMapPrefs.google(context)
    var pickingType by remember { mutableStateOf(false) }
    val types = listOf(
        Preset(false, stringResource(R.string.carlink_settings_map_free), stringResource(R.string.carlink_settings_map_free_caption)),
        Preset(true, stringResource(R.string.carlink_settings_map_google), stringResource(R.string.carlink_settings_map_google_caption)),
    ).filter { !it.value || RideMapPrefs.googleAvailable }

    GlassGroup(header = { GroupHeader(stringResource(R.string.carlink_settings_group_map)) }) {
        ChoiceRow(stringResource(R.string.carlink_settings_map_type), types.first { it.value == google }.title, { pickingType = true },
            description = stringResource(if (RideMapPrefs.googleAvailable) R.string.carlink_settings_map_type_detail
                else R.string.carlink_settings_map_type_no_google),
            icon = R.drawable.carlink_ic_map)
        GroupDivider()
        ChoiceRow(stringResource(R.string.carlink_settings_map_theme), themes.first { it.value == theme }.title, { picking = true },
            description = stringResource(R.string.carlink_settings_map_theme_detail),
            icon = R.drawable.carlink_ic_dark_mode)
        GroupDivider()
        if (google) SwitchRow(stringResource(R.string.carlink_map_traffic), traffic,
            { on -> traffic = on; RideMapPrefs.setTraffic(context, on) },
            description = stringResource(R.string.carlink_settings_map_traffic_detail), icon = R.drawable.carlink_ic_traffic)
        if (google) GroupDivider()
        SwitchRow(stringResource(R.string.carlink_settings_map_bike_start), bikeStart,
            { on -> bikeStart = on; RideMapPrefs.setOpenOnBikeStart(context, on) },
            description = stringResource(R.string.carlink_settings_map_bike_start_detail),
            icon = R.drawable.carlink_ic_power_settings_new)
    }

    if (pickingType) ChoiceSheet(stringResource(R.string.carlink_settings_map_type),
        stringResource(if (RideMapPrefs.googleAvailable) R.string.carlink_settings_map_type_detail else R.string.carlink_settings_map_type_no_google),
        nextConnection = false, options = types, selected = google,
        onSelect = { RideMapPrefs.setGoogle(context, it); pickingType = false }, onDismiss = { pickingType = false })
    if (picking) ChoiceSheet(stringResource(R.string.carlink_settings_map_theme),
        stringResource(R.string.carlink_settings_map_theme_detail), nextConnection = false, options = themes,
        selected = theme, onSelect = { theme = it; RideMapPrefs.setTheme(context, it); picking = false },
        onDismiss = { picking = false })
}
