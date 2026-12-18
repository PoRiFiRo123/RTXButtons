package com.carlink.app.ui.ridemap

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.carlink.app.R
import com.carlink.app.ui.premium.RoundGlassIconButton
import com.carlink.app.ui.theme.CarLinkTokens

/**
 * MotoPlay: the ride map in a build without Mapbox (no MAPBOX_DOWNLOADS_TOKEN when it was built).
 * Says what the map needs; src/ridemapOn holds the real screen.
 */
@Composable
fun RideMapScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val margin = CarLinkTokens.dimens.screenMargin
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(margin)) {
        RoundGlassIconButton(R.drawable.carlink_ic_arrow_back, stringResource(R.string.carlink_map_back), onBack,
            Modifier.align(Alignment.TopStart))
        Column(Modifier.align(Alignment.Center).widthIn(max = 640.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(painterResource(R.drawable.carlink_ic_navigation), null, Modifier.size(72.dp), tint = scheme.primary)
            Text(stringResource(R.string.carlink_map_off_title), style = MaterialTheme.typography.headlineMedium,
                color = scheme.onSurface, textAlign = TextAlign.Center)
            Text(stringResource(R.string.carlink_map_off_body), style = MaterialTheme.typography.bodyLarge,
                color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
