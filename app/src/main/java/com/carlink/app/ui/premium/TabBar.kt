package com.carlink.app.ui.premium

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.carlink.app.ui.theme.CarLinkTokens
import com.carlink.app.ui.theme.UiProfile

data class TabItem(val key: String, val label: String, @DrawableRes val icon: Int, @DrawableRes val selectedIcon: Int)

/** Height a screen leaves free at the bottom for the floating tab bar (bar + its margin). */
@Composable
fun tabBarSpace(): Dp = if (CarLinkTokens.profile == UiProfile.CAR) 124.dp else 92.dp

/**
 * The floating glass tab bar of MotoPlay's main screens (Home, Rides, Settings), as in the
 * user's other Android apps: a capsule that floats above the content, the selected tab on an
 * accent-tinted pill.
 */
@Composable
fun FloatingTabBar(items: List<TabItem>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val car = CarLinkTokens.profile == UiProfile.CAR
    FloatingGlass(modifier, shape = CircleShape, contentPadding = PaddingValues(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEach { item ->
                val on = item.key == selected
                val tint by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, label = "tab")
                val fill by animateColorAsState(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent, label = "tabFill")
                Column(
                    Modifier.clip(CircleShape).background(fill)
                        .clickable(role = Role.Tab) { onSelect(item.key) }
                        .semantics { this.selected = on }
                        .heightIn(min = if (car) 84.dp else 56.dp).widthIn(min = if (car) 132.dp else 84.dp)
                        .padding(horizontal = if (car) 22.dp else 16.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Icon(painterResource(if (on) item.selectedIcon else item.icon), null, Modifier.size(if (car) 32.dp else 24.dp), tint = tint)
                    Spacer(Modifier.height(2.dp))
                    Text(item.label, style = if (car) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                        color = tint, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}
