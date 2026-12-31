package com.carlink.app.ui.rides

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlink.app.R
import com.carlink.app.rides.Group
import com.carlink.app.rides.InvitePeek
import com.carlink.app.rides.Member
import com.carlink.app.rides.Rides
import com.carlink.app.rides.RidesState
import com.carlink.app.rides.Role
import com.carlink.app.rides.TripStatus
import com.carlink.app.ui.components.QrCode
import com.carlink.app.ui.premium.GlassCard
import com.carlink.app.ui.premium.GlassSheet
import com.carlink.app.ui.premium.SheetHeader
import com.carlink.app.ui.theme.CarLinkTokens

/** A group: its trips (live, coming up, past), its riders and what the rider may do with it. */
@Composable
internal fun GroupPage(state: RidesState, groupId: String, nav: RidesNav) {
    val context = LocalContext.current
    val group = state.group(groupId)
    if (group == null) {
        // Deleted or left: back to the list.
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val members = state.members[groupId].orEmpty()
    val trips = state.trips[groupId].orEmpty()
    val me = state.me?.id
    var sheet by remember { mutableStateOf<String?>(null) }
    var memberSheet by remember { mutableStateOf<Member?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val dark = isDarkCanvas()

    RidesPage(group.name, onBack = nav.back) {
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphTile(groupIcon(group.icon), MaterialTheme.colorScheme.primary, if (isCarSize) 64.dp else 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(context.resources.getQuantityString(R.plurals.carlink_rides_riders, group.members, group.members),
                        style = MaterialTheme.typography.titleMedium)
                    group.description?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Pill(roleLabel(group.role), MaterialTheme.colorScheme.primary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.carlink_rides_new_trip), { nav.open(RidesPageKey.EditTrip(groupId, null)) },
                Modifier.weight(1f), icon = R.drawable.carlink_ic_add)
            BigButton(stringResource(R.string.carlink_rides_invite), { sheet = "invite" }, Modifier.weight(1f),
                icon = R.drawable.carlink_ic_share, tonal = true)
        }
        RowsCard {
            ListRow(stringResource(R.string.carlink_rides_open_group_map), subtitle = stringResource(R.string.carlink_rides_open_group_map_body),
                onClick = { nav.open(RidesPageKey.Live(groupId, trips.firstOrNull { it.status == TripStatus.LIVE }?.id)) },
                leading = { GlyphTile(R.drawable.carlink_ic_near_me, CarLinkTokens.colors.green) })
        }

        val live = trips.filter { it.status == TripStatus.LIVE }
        val planned = trips.filter { it.status == TripStatus.PLANNED }.sortedBy { it.startsAt }
        val done = trips.filter { it.status == TripStatus.DONE }.sortedByDescending { it.endedAt ?: it.startsAt }
        if (live.isNotEmpty() || planned.isNotEmpty()) {
            SectionTitle(stringResource(R.string.carlink_rides_trips))
            RowsCard {
                (live + planned).forEachIndexed { i, trip ->
                    if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                    val isLive = trip.status == TripStatus.LIVE
                    ListRow(trip.title,
                        subtitle = if (isLive) stringResource(R.string.carlink_rides_live_now)
                            else whenText(context, trip.startsAt) + " · " +
                                context.resources.getQuantityString(R.plurals.carlink_rides_going, trip.going, trip.going),
                        onClick = { nav.open(RidesPageKey.TripPage(trip.id)) },
                        leading = { GlyphTile(if (isLive) R.drawable.carlink_ic_near_me_filled else R.drawable.carlink_ic_event,
                            if (isLive) CarLinkTokens.colors.green else CarLinkTokens.colors.orange) })
                }
            }
        } else {
            SectionTitle(stringResource(R.string.carlink_rides_trips))
            GlassCard(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.carlink_rides_no_trips), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (done.isNotEmpty()) {
            SectionTitle(stringResource(R.string.carlink_rides_history))
            RowsCard {
                done.take(20).forEachIndexed { i, trip ->
                    if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                    ListRow(trip.title, subtitle = whenText(context, trip.startedAt ?: trip.startsAt),
                        onClick = { nav.open(RidesPageKey.TripPage(trip.id)) },
                        leading = { GlyphTile(R.drawable.carlink_ic_history, MaterialTheme.colorScheme.secondary) })
                }
            }
        }

        SectionTitle(stringResource(R.string.carlink_rides_riders_title))
        RowsCard {
            members.forEachIndexed { i, member ->
                if (i > 0) Hairline(inset = if (isCarSize) 78.dp else 66.dp)
                val canAct = member.userId != me && (group.role == Role.OWNER || (group.role == Role.ADMIN && member.role == Role.RIDER))
                ListRow(if (member.userId == me) stringResource(R.string.carlink_rides_you, member.name) else member.name,
                    subtitle = member.bike,
                    onClick = if (canAct) ({ memberSheet = member }) else null,
                    leading = { Avatar(member.name, riderColor(member.userId, dark)) },
                    trailing = { if (member.role != Role.RIDER) Pill(roleLabel(member.role), MaterialTheme.colorScheme.primary) })
            }
        }

        SectionTitle(stringResource(R.string.carlink_rides_group_settings))
        RowsCard {
            if (group.role.canManage) {
                ListRow(stringResource(R.string.carlink_rides_edit_group), onClick = { sheet = "edit" },
                    leading = { GlyphTile(R.drawable.carlink_ic_edit, MaterialTheme.colorScheme.secondary) })
                Hairline(inset = if (isCarSize) 78.dp else 64.dp)
            }
            if (group.role == Role.OWNER) {
                ListRow(stringResource(R.string.carlink_rides_delete_group), titleColor = CarLinkTokens.colors.red, chevron = false,
                    onClick = { confirm = "delete" },
                    leading = { GlyphTile(R.drawable.carlink_ic_delete, CarLinkTokens.colors.red) })
            } else {
                ListRow(stringResource(R.string.carlink_rides_leave_group), titleColor = CarLinkTokens.colors.red, chevron = false,
                    onClick = { confirm = "leave" },
                    leading = { GlyphTile(R.drawable.carlink_ic_logout, CarLinkTokens.colors.red) })
            }
        }
        if (group.role == Role.OWNER) {
            Text(stringResource(R.string.carlink_rides_owner_leave_hint), Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    when (sheet) {
        "invite" -> InviteSheet(group, onDone = { sheet = null })
        "edit" -> GroupEditorSheet(group, onDone = { sheet = null })
    }
    memberSheet?.let { member -> MemberSheet(group, member, onDone = { memberSheet = null }) }
    when (confirm) {
        "delete" -> ConfirmDialog(stringResource(R.string.carlink_rides_delete_group_q, group.name),
            stringResource(R.string.carlink_rides_delete_group_body), stringResource(R.string.carlink_rides_delete),
            onConfirm = { Rides.deleteGroup(group.id) { if (it) nav.back() } }, onDismiss = { confirm = null })
        "leave" -> ConfirmDialog(stringResource(R.string.carlink_rides_leave_group_q, group.name),
            stringResource(R.string.carlink_rides_leave_group_body), stringResource(R.string.carlink_rides_leave),
            onConfirm = { Rides.leaveGroup(group.id) { if (it) nav.back() } }, onDismiss = { confirm = null })
    }
}

@Composable
internal fun ConfirmDialog(title: String, body: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = true) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton({ onConfirm(); onDismiss() }) {
                Text(action, color = if (destructive) CarLinkTokens.colors.red else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.carlink_rides_cancel)) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

/** Create or edit a group: name, description, icon. */
@Composable
internal fun GroupEditorSheet(group: Group?, onDone: () -> Unit) {
    var name by remember { mutableStateOf(group?.name ?: "") }
    var description by remember { mutableStateOf(group?.description ?: "") }
    var icon by remember { mutableStateOf(group?.icon ?: "moto") }
    var busy by remember { mutableStateOf(false) }
    GlassSheet(onDismiss = onDone) {
        SheetHeader(stringResource(if (group == null) R.string.carlink_rides_create_group else R.string.carlink_rides_edit_group))
        Spacer(Modifier.height(16.dp))
        Field(stringResource(R.string.carlink_rides_group_name), name, { name = it }, stringResource(R.string.carlink_rides_group_name_hint),
            max = 40, capitalization = KeyboardCapitalization.Words)
        Spacer(Modifier.height(12.dp))
        Field(stringResource(R.string.carlink_rides_group_description), description, { description = it },
            stringResource(R.string.carlink_rides_group_description_hint), singleLine = false, max = 200)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.carlink_rides_group_icon), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            groupIcons.forEach { (key, res) ->
                val on = key == icon
                Box(Modifier.size(if (isCarSize) 64.dp else 48.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (on) MaterialTheme.colorScheme.primary else CarLinkTokens.colors.fill)
                    .clickable(role = SemanticsRole.RadioButton) { icon = key }, contentAlignment = Alignment.Center) {
                    Icon(painterResource(res), null, Modifier.size(26.dp),
                        tint = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        BigButton(stringResource(if (group == null) R.string.carlink_rides_create else R.string.carlink_rides_save), {
            busy = true
            val trimmed = name.trim()
            val done: (Boolean) -> Unit = { ok -> busy = false; if (ok) onDone() }
            if (group == null) Rides.createGroup(trimmed, description.trim().ifEmpty { null }, icon, done)
            else Rides.updateGroup(group.id, trimmed, description.trim().ifEmpty { null }, icon, done)
        }, enabled = name.isNotBlank() && !busy)
    }
}

/** Invite: the code, a QR code that opens MotoPlay, Share and Copy, and (admins) a new code. */
@Composable
internal fun InviteSheet(group: Group, onDone: () -> Unit) {
    val context = LocalContext.current
    // An https page, so chat apps make it tappable; it opens motoplay://join/CODE (web/invite).
    val link = "https://motoplay-ride.vercel.app/#${group.inviteCode}"
    GlassSheet(onDismiss = onDone) {
        SheetHeader(stringResource(R.string.carlink_rides_invite_title, group.name), stringResource(R.string.carlink_rides_invite_body))
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.clip(RoundedCornerShape(20.dp)).background(androidx.compose.ui.graphics.Color.White).padding(12.dp)) {
                QrCode(link, if (isCarSize) 280.dp else 200.dp, stringResource(R.string.carlink_rides_invite_qr))
            }
            Spacer(Modifier.height(16.dp))
            Text(group.inviteCode.chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = if (isCarSize) 40.sp else 30.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 4.sp, textAlign = TextAlign.Center)
            Text(stringResource(R.string.carlink_rides_invite_code_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.carlink_rides_share), {
                val text = context.getString(R.string.carlink_invite_message, group.name, group.inviteCode, link)
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, Modifier.weight(1f), icon = R.drawable.carlink_ic_share)
            BigButton(stringResource(R.string.carlink_rides_copy), {
                copy(context, group.inviteCode)
            }, Modifier.weight(1f), icon = R.drawable.carlink_ic_content_copy, tonal = true)
        }
        if (group.role.canManage) {
            Spacer(Modifier.height(8.dp))
            TextButton({ Rides.newInviteCode(group.id) {} }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.carlink_rides_new_code), color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("MotoPlay", text))
    Toast.makeText(context, context.getString(R.string.carlink_rides_copied), Toast.LENGTH_SHORT).show()
}

/** Join by code (typed, or from an invite link): shows the group before joining. */
@Composable
internal fun JoinSheet(initial: String?, onDone: () -> Unit) {
    var code by remember { mutableStateOf(initial?.uppercase()?.filter { it.isLetterOrDigit() } ?: "") }
    var peek by remember { mutableStateOf<InvitePeek?>(null) }
    var looked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(code) {
        peek = null; looked = false
        if (code.length == 8) { peek = Rides.peekInvite(code); looked = true }
    }
    GlassSheet(onDismiss = onDone) {
        SheetHeader(stringResource(R.string.carlink_rides_join_group), stringResource(R.string.carlink_rides_join_body))
        Spacer(Modifier.height(16.dp))
        Field(stringResource(R.string.carlink_rides_invite_code), code, { code = it.uppercase().filter { c -> c.isLetterOrDigit() } },
            "ABCD 2345", max = 8, capitalization = KeyboardCapitalization.Characters)
        Spacer(Modifier.height(12.dp))
        val found = peek
        when {
            found != null -> GlassCard(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphTile(groupIcon(found.icon), MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(found.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(LocalContext.current.resources.getQuantityString(R.plurals.carlink_rides_riders, found.members, found.members),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            looked -> Text(stringResource(R.string.carlink_rides_code_not_found), style = MaterialTheme.typography.bodyMedium,
                color = CarLinkTokens.colors.red)
            code.length == 8 -> CircularProgressIndicator(Modifier.size(24.dp))
        }
        Spacer(Modifier.height(16.dp))
        BigButton(stringResource(R.string.carlink_rides_join), {
            busy = true
            Rides.joinGroup(code) { ok -> busy = false; if (ok) onDone() }
        }, enabled = peek != null && !busy)
    }
}

/** A rider's actions for the owner or an admin: make admin / rider, hand over the group, remove. */
@Composable
internal fun MemberSheet(group: Group, member: Member, onDone: () -> Unit) {
    var confirm by remember { mutableStateOf<String?>(null) }
    GlassSheet(onDismiss = onDone) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(member.name, riderColor(member.userId, isDarkCanvas()), if (isCarSize) 64.dp else 48.dp)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(member.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(roleLabel(member.role) + (member.bike?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        RowsCard {
            if (group.role == Role.OWNER) {
                if (member.role == Role.RIDER) ListRow(stringResource(R.string.carlink_rides_make_admin), chevron = false,
                    onClick = { Rides.setRole(group.id, member.userId, Role.ADMIN) { onDone() } },
                    leading = { GlyphTile(R.drawable.carlink_ic_person, MaterialTheme.colorScheme.primary) })
                else ListRow(stringResource(R.string.carlink_rides_make_rider), chevron = false,
                    onClick = { Rides.setRole(group.id, member.userId, Role.RIDER) { onDone() } },
                    leading = { GlyphTile(R.drawable.carlink_ic_person, MaterialTheme.colorScheme.secondary) })
                Hairline(inset = if (isCarSize) 78.dp else 64.dp)
                ListRow(stringResource(R.string.carlink_rides_hand_over), chevron = false, onClick = { confirm = "transfer" },
                    leading = { GlyphTile(R.drawable.carlink_ic_flag, CarLinkTokens.colors.orange) })
                Hairline(inset = if (isCarSize) 78.dp else 64.dp)
            }
            ListRow(stringResource(R.string.carlink_rides_remove), titleColor = CarLinkTokens.colors.red, chevron = false,
                onClick = { confirm = "remove" }, leading = { GlyphTile(R.drawable.carlink_ic_close, CarLinkTokens.colors.red) })
        }
    }
    when (confirm) {
        "transfer" -> ConfirmDialog(stringResource(R.string.carlink_rides_hand_over_q, member.name),
            stringResource(R.string.carlink_rides_hand_over_body), stringResource(R.string.carlink_rides_hand_over_action),
            onConfirm = { Rides.transfer(group.id, member.userId) { onDone() } }, onDismiss = { confirm = null }, destructive = false)
        "remove" -> ConfirmDialog(stringResource(R.string.carlink_rides_remove_q, member.name),
            stringResource(R.string.carlink_rides_remove_body), stringResource(R.string.carlink_rides_remove),
            onConfirm = { Rides.removeMember(group.id, member.userId) { onDone() } }, onDismiss = { confirm = null })
    }
}

/** Share my position with a group now, for 30 min, 1 h or 2 h. [group] is picked at first (the map it was opened from). */
@Composable
internal fun ManualShareSheet(state: RidesState, group: String?, onDone: () -> Unit) {
    var groupId by remember { mutableStateOf(group ?: state.groups.firstOrNull()?.id) }
    var minutes by remember { mutableStateOf(60) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberSharePermissions { granted ->
        val g = groupId
        if (granted && g != null) {
            Rides.startSharing(g, null, System.currentTimeMillis() + minutes * 60_000L)
            onDone()
        } else denied = true
    }
    GlassSheet(onDismiss = onDone) {
        SheetHeader(stringResource(R.string.carlink_rides_share_now), stringResource(R.string.carlink_rides_share_sheet_body))
        Spacer(Modifier.height(16.dp))
        // Always, also with one group: who will see me is the point of this sheet.
        if (state.groups.isNotEmpty()) {
            Text(stringResource(R.string.carlink_rides_share_with), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            RowsCard {
                state.groups.forEachIndexed { i, g ->
                    if (i > 0) Hairline()
                    ListRow(g.name, chevron = false, onClick = { groupId = g.id }, trailing = {
                        if (g.id == groupId) Icon(painterResource(R.drawable.carlink_ic_check), null, Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.primary)
                    })
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Segmented(listOf(30 to stringResource(R.string.carlink_rides_30_min), 60 to stringResource(R.string.carlink_rides_1_hour),
            120 to stringResource(R.string.carlink_rides_2_hours)), minutes, { minutes = it })
        if (denied) {
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.carlink_rides_location_needed), style = MaterialTheme.typography.bodyMedium, color = CarLinkTokens.colors.red)
        }
        Spacer(Modifier.height(16.dp))
        BigButton(stringResource(R.string.carlink_rides_start_sharing), ask, icon = R.drawable.carlink_ic_near_me, enabled = groupId != null)
    }
}

/** My profile: name and bike as other riders see them, sign out, delete account. */
@Composable
internal fun ProfilePage(state: RidesState, nav: RidesNav) {
    var name by remember(state.me?.name) { mutableStateOf(state.me?.name ?: "") }
    var bike by remember(state.me?.bike) { mutableStateOf(state.me?.bike ?: "") }
    var upi by remember(state.me?.upi) { mutableStateOf(state.me?.upi ?: "") }
    val upiOk = upi.isBlank() || Regex("[A-Za-z0-9._-]{2,}@[A-Za-z0-9.-]{2,}").matches(upi.trim())
    var confirm by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    RidesPage(stringResource(R.string.carlink_rides_profile), onBack = nav.back) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(name, MaterialTheme.colorScheme.primary, if (isCarSize) 96.dp else 76.dp)
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(stringResource(R.string.carlink_rides_your_name), name, { name = it; saved = false }, max = 40,
                    capitalization = KeyboardCapitalization.Words)
                Field(stringResource(R.string.carlink_rides_your_bike), bike, { bike = it; saved = false },
                    stringResource(R.string.carlink_rides_your_bike_hint), max = 40, capitalization = KeyboardCapitalization.Words)
                Field(stringResource(R.string.carlink_your_upi), upi, { upi = it; saved = false }, stringResource(R.string.carlink_your_upi_hint),
                    max = 80, capitalization = KeyboardCapitalization.None)
                Text(stringResource(if (upiOk) R.string.carlink_your_upi_body else R.string.carlink_upi_bad), style = MaterialTheme.typography.bodySmall,
                    color = if (upiOk) MaterialTheme.colorScheme.onSurfaceVariant else CarLinkTokens.colors.red)
                BigButton(stringResource(if (saved) R.string.carlink_rides_saved else R.string.carlink_rides_save), {
                    Rides.updateProfile(name.trim(), bike.trim().ifEmpty { null }, upi.trim().ifEmpty { null }) { saved = it }
                }, enabled = name.isNotBlank() && upiOk && !saved)
            }
        }
        Text(stringResource(R.string.carlink_rides_profile_hint), Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        RowsCard {
            ListRow(stringResource(R.string.carlink_rides_sign_out), chevron = false, onClick = { confirm = "out" },
                leading = { GlyphTile(R.drawable.carlink_ic_logout, MaterialTheme.colorScheme.secondary) })
            Hairline(inset = if (isCarSize) 78.dp else 64.dp)
            ListRow(stringResource(R.string.carlink_rides_delete_account), titleColor = CarLinkTokens.colors.red, chevron = false,
                onClick = { confirm = "delete" }, leading = { GlyphTile(R.drawable.carlink_ic_delete, CarLinkTokens.colors.red) })
        }
    }
    when (confirm) {
        "out" -> ConfirmDialog(stringResource(R.string.carlink_rides_sign_out_q), stringResource(R.string.carlink_rides_sign_out_body),
            stringResource(R.string.carlink_rides_sign_out), onConfirm = { Rides.signOut(); nav.back() }, onDismiss = { confirm = null })
        "delete" -> ConfirmDialog(stringResource(R.string.carlink_rides_delete_account_q), stringResource(R.string.carlink_rides_delete_account_body),
            stringResource(R.string.carlink_rides_delete), onConfirm = { Rides.deleteAccount { nav.back() } }, onDismiss = { confirm = null })
    }
}
