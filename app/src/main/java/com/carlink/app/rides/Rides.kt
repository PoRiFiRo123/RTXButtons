package com.carlink.app.rides

import com.carlink.app.R
import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** What the Rides screens show; one immutable snapshot, replaced on every refresh. */
data class RidesState(
    val configured: Boolean = RidesConfig.configured,
    val signedIn: Boolean = false,
    val me: Profile? = null,
    val groups: List<Group> = emptyList(),
    val members: Map<String, List<Member>> = emptyMap(),
    val trips: Map<String, List<Trip>> = emptyMap(),
    val loading: Boolean = false,
    val error: String? = null,
    val loadedOnce: Boolean = false,
) {
    val allTrips: List<Trip> get() = trips.values.flatten()
    /** The live trip shown on Home and opened from the bike screen's Map tile (newest first). */
    val liveTrip: Trip? get() = allTrips.filter { it.status == TripStatus.LIVE }.maxByOrNull { it.startedAt ?: 0L }
    fun group(id: String?) = groups.firstOrNull { it.id == id }
    fun trip(id: String?) = allTrips.firstOrNull { it.id == id }
    fun myRole(groupId: String) = group(groupId)?.role ?: Role.RIDER
    fun canManageTrip(trip: Trip) = myRole(trip.groupId).canManage || trip.createdBy == me?.id
}

/** A position share in progress: for a live trip, or a manual share until [until]. */
data class Sharing(val groupId: String, val tripId: String?, val until: Long?)

/**
 * The Rides data in the main process: sign-in, groups, trips, live positions and alerts, all over
 * [RidesApi]. Screens collect [state]; the live map watches one group's positions ([watch]);
 * [ShareService] sends this phone's position.
 */
object Rides {
    private const val TAG = "MotoPlay-Rides"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private lateinit var store: AuthStore
    private lateinit var api: RidesApi

    private val _state = MutableStateFlow(RidesState())
    val state: StateFlow<RidesState> = _state.asStateFlow()

    private val _positions = MutableStateFlow<Map<String, List<RiderPosition>>>(emptyMap())
    /** Fresh positions per watched group. */
    val positions: StateFlow<Map<String, List<RiderPosition>>> = _positions.asStateFlow()

    private val _alerts = MutableSharedFlow<RideAlert>(extraBufferCapacity = 16)
    /** Alerts from other riders, as they arrive while a group is watched. */
    val alerts: SharedFlow<RideAlert> = _alerts.asSharedFlow()

    /** A request to open Rides ("rides", "join:CODE", "live"), from Home's trip card, links and notifications. */
    val request = MutableStateFlow<String?>(null)

    private val _sharing = MutableStateFlow<Sharing?>(null)
    val sharing: StateFlow<Sharing?> = _sharing.asStateFlow()

    /** Whether this phone's position reaches the server, and the group's reach this phone (the live map says so). */
    data class Link(val sent: Boolean = false, val sendProblem: String? = null, val pollProblem: String? = null)
    private val _link = MutableStateFlow(Link())
    val link: StateFlow<Link> = _link.asStateFlow()

    private val _hazards = MutableStateFlow<Map<String, List<Hazard>>>(emptyMap())
    /** Reported hazards per watched group. */
    val hazards: StateFlow<Map<String, List<Hazard>>> = _hazards.asStateFlow()
    private val hazardsAt = mutableMapOf<String, Long>()
    private lateinit var track: OfflineTrack
    private var flushing = false

    private val watched = mutableMapOf<String, Int>()
    private var watchJob: Job? = null
    private var refreshJob: Job? = null
    private var foreground = 0
    private val lastAlertId = mutableMapOf<String, Long>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        store = AuthStore(app)
        api = RidesApi(store)
        track = OfflineTrack(java.io.File(app.filesDir, "motoplay_track_queue.jsonl"))
        Garage.init(app)
        _sharing.value = ShareService.restore(app)
        RidePrefs.updateChords(app)
        _state.value = RidesState(signedIn = api.session != null)
        if (api.session != null) refresh()
    }

    internal fun apiOrNull(): RidesApi? = if (::api.isInitialized && RidesConfig.configured) api else null

    val myId: String? get() = if (::api.isInitialized) api.session?.userId else null

    // region Sign-in

    fun signInUri(): Uri = RidesConfig.signInUri()

    /** The deep link back from Google sign-in (motoplay://auth-callback#access_token=…). */
    fun onAuthRedirect(uri: Uri): Boolean {
        if (uri.scheme != "motoplay" || uri.host != "auth-callback") return false
        val error = uri.getQueryParameter("error_description") ?: Uri.parse("x://x?" + (uri.fragment ?: "")).getQueryParameter("error_description")
        if (api.adoptRedirect(uri) == null) {
            _state.value = _state.value.copy(error = error ?: "Sign-in didn't finish. Try again.")
            return true
        }
        _state.value = _state.value.copy(signedIn = true, error = null)
        refresh()
        return true
    }

    fun signOut() = launchAction {
        ShareService.stop(app)
        flushTrack()
        api.signOut()
        Garage.onSignedOut()
        _positions.value = emptyMap()
        _state.value = RidesState()
    }

    fun deleteAccount(done: (Boolean) -> Unit) = launchAction(done) {
        ShareService.stop(app)
        api.rpc("delete_me")
        api.setSession(null)
        Garage.onSignedOut()
        _state.value = RidesState()
    }

    // endregion

    // region Refresh

    /** The app came to the front (HomeActivity), or left it. */
    fun setForeground(front: Boolean) {
        foreground = (foreground + if (front) 1 else -1).coerceAtLeast(0)
        if (front) refresh()
        if (foreground > 0 && refreshJob?.isActive != true) {
            refreshJob = scope.launch {
                while (isActive && foreground > 0) {
                    delay(30_000)
                    if (api.session != null) load(quiet = true)
                }
            }
        }
    }

    fun refresh() {
        if (!RidesConfig.configured || api.session == null) return
        scope.launch { load(quiet = false) }
    }

    private suspend fun load(quiet: Boolean) {
        val me = api.session?.userId ?: return
        if (!quiet) _state.value = _state.value.copy(loading = true)
        try {
            val profile = api.select("profiles?select=id,name,bike,upi&id=eq.$me").objects().firstOrNull()
                ?.let { Profile(it.getString("id"), it.optString("name"), it.optStringOrNull("bike"), it.optStringOrNull("upi")) }
            val mine = api.select("group_members?select=role,group:groups(*)&user_id=eq.$me").objects()
            val ids = mine.mapNotNull { it.optJSONObject("group")?.getString("id") }
            val members = if (ids.isEmpty()) emptyMap() else api.select(
                "group_members?select=group_id,user_id,role,profile:profiles(name,bike,upi)&group_id=in.(${ids.joinToString(",")})&order=joined_at.asc")
                .objects().groupBy({ it.getString("group_id") }) { m ->
                    val p = m.optJSONObject("profile")
                    Member(m.getString("user_id"), p?.optString("name") ?: "Rider", p?.optStringOrNull("bike"), Role.of(m.optString("role")), p?.optStringOrNull("upi"))
                }
            val trips = if (ids.isEmpty()) emptyMap() else api.select(
                "trips?select=*,trip_rsvps(user_id,answer)&group_id=in.(${ids.joinToString(",")})&order=starts_at.desc&limit=300")
                .objects().map(Rows::trip).groupBy { it.groupId }
            val groups = mine.mapNotNull { row ->
                row.optJSONObject("group")?.let { g ->
                    Rows.group(g, Role.of(row.optString("role")), members[g.getString("id")]?.size ?: 0)
                }
            }.sortedBy { it.name.lowercase() }
            _state.value = _state.value.copy(signedIn = true, me = profile, groups = groups, members = members, trips = trips,
                loading = false, error = null, loadedOnce = true)
            followLiveTrip()
            Reminders.remember(app, _state.value)
            flushTrack()
            Garage.sync()
        } catch (e: RidesError) {
            Log.w(TAG, "refresh failed: ${e.message}")
            _state.value = if (e.status == 401 && api.session == null) RidesState()
                else _state.value.copy(loading = false, error = if (quiet) _state.value.error else e.message, loadedOnce = true)
        } catch (e: Exception) {
            Log.w(TAG, "refresh failed", e)
            _state.value = _state.value.copy(loading = false, error = if (quiet) _state.value.error else "No connection", loadedOnce = true)
        }
    }

    /** Share automatically while a trip I'm on is live; stop when it ends. */
    private fun followLiveTrip() {
        val s = _state.value
        val live = s.liveTrip
        val current = _sharing.value
        val me = s.me?.id
        if (live != null && (current == null || (current.tripId == null && current.groupId == live.groupId))) {
            val answer = live.rsvps[me]
            if (answer != Rsvp.NO && foreground > 0 && ShareService.canShare(app)) startSharing(live.groupId, live.id, null)
        }
        if (current?.tripId != null && s.trip(current.tripId)?.status != TripStatus.LIVE && s.loadedOnce) {
            if (current.until != null && current.until > System.currentTimeMillis()) startSharing(current.groupId, null, current.until)
            else stopSharing()
        }
    }

    // endregion

    // region Live positions and alerts

    /** The live map watches a group: its positions and alerts every 5 s while watched. */
    fun watch(groupId: String): () -> Unit {
        watched[groupId] = (watched[groupId] ?: 0) + 1
        if (watchJob?.isActive != true) {
            watchJob = scope.launch {
                while (isActive && watched.isNotEmpty()) {
                    watched.keys.toList().forEach { pollGroup(it, announce = true) }
                    delay(5_000)
                }
            }
        }
        return {
            val n = (watched[groupId] ?: 1) - 1
            if (n <= 0) watched.remove(groupId) else watched[groupId] = n
        }
    }

    /** One poll of a group's positions and new alerts; used by the map and by [ShareService]. */
    suspend fun pollGroup(groupId: String, announce: Boolean): List<RideAlert> {
        if (api.session == null) return emptyList()
        return try {
            val list = api.select("positions?select=*,profile:profiles(name)&group_id=eq.$groupId").objects().map(Rows::position)
            _positions.value = _positions.value + (groupId to list)
            _link.update { it.copy(pollProblem = null) }
            val since = lastAlertId[groupId]
            val query = if (since == null) "alerts?select=*,profile:profiles(name)&group_id=eq.$groupId&order=id.desc&limit=1"
                else "alerts?select=*,profile:profiles(name)&group_id=eq.$groupId&id=gt.$since&order=id.asc"
            val rows = api.select(query).objects().map(Rows::alert)
            rows.maxOfOrNull { it.id }?.let { lastAlertId[groupId] = maxOf(it, since ?: 0L) }
            val fresh = if (since == null) emptyList() else rows.filter { it.userId != myId }
            if (announce) fresh.forEach { _alerts.tryEmit(it) }
            if (_sharing.value?.groupId == groupId) fresh.forEach { alert ->
                val title = ShareService.alertTitle(app, alert)
                com.carlink.app.switcher.RiderStrip.flash(title)
                Speaker.say(app, title)
            }
            if (System.currentTimeMillis() - (hazardsAt[groupId] ?: 0L) > 20_000) loadHazards(groupId)
            fresh
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "poll failed: ${e.message}")
            _link.update { it.copy(pollProblem = problem(e)) }
            emptyList()
        }
    }

    fun sendAlert(groupId: String, tripId: String?, kind: AlertKind, text: String? = null, done: (Boolean) -> Unit = {}) = launchAction(done) {
        val body = JSONObject().put("group_id", groupId).put("user_id", myId).put("kind", kind.wire)
            .put("trip_id", tripId ?: JSONObject.NULL).put("text", text ?: JSONObject.NULL)
        api.call("POST", "/rest/v1/alerts", body.toString(), prefer = "return=minimal")
    }

    private suspend fun loadHazards(groupId: String) {
        val rows = api.select("hazards?select=*&group_id=eq.$groupId&order=id.desc&limit=100").objects().mapNotNull(Rows::hazard)
        hazardsAt[groupId] = System.currentTimeMillis()
        _hazards.value = _hazards.value + (groupId to rows)
    }

    fun reportHazard(groupId: String, kind: HazardKind, lat: Double, lng: Double, done: (Boolean) -> Unit) = launchAction(done) {
        api.call("POST", "/rest/v1/hazards", JSONObject().put("group_id", groupId).put("user_id", myId).put("kind", kind.wire)
            .put("lat", lat).put("lng", lng).toString(), "return=minimal")
        loadHazards(groupId)
    }

    /** Takes a hazard off the map: the one who reported it, or an admin. */
    fun clearHazard(hazard: Hazard, done: (Boolean) -> Unit = {}) = launchAction(done) {
        api.call("DELETE", "/rest/v1/hazards?id=eq.${hazard.id}", prefer = "return=minimal")
        loadHazards(hazard.groupId)
    }

    // endregion

    // region Sharing

    fun startSharing(groupId: String, tripId: String?, until: Long?) {
        // One group at a time: the one before stops seeing this phone now, not when its timer ends.
        _sharing.value?.groupId?.takeIf { it != groupId }?.let { old ->
            scope.launch { runCatching { api.rpc("stop_sharing", JSONObject().put("p_group", old)) } }
        }
        val sharing = Sharing(groupId, tripId, until)
        _sharing.value = sharing
        _link.update { it.copy(sent = false, sendProblem = null) }
        // A group trip records its own track; a solo recording ends here.
        if (tripId != null) RideRecorder.stop(app)
        RidePrefs.updateChords(app)
        ShareService.start(app, sharing)
    }

    fun stopSharing() {
        val current = _sharing.value
        _sharing.value = null
        ShareService.stop(app)
        if (current != null) scope.launch {
            flushTrack()
            runCatching { api.rpc("stop_sharing", JSONObject().put("p_group", current.groupId)) }
        }
    }

    internal fun sharingEnded() {
        _sharing.value = null
        RidePrefs.updateChords(app)
        com.carlink.app.switcher.RiderStrip.clear()
    }

    /** A point of the running trip: kept on the phone until the server has it. */
    internal fun recordPoint(tripId: String, lat: Double, lng: Double, speed: Float?, at: Long) =
        track.add(OfflineTrack.Point(tripId, lat, lng, speed, at))

    /** Sends the waiting points, oldest first. Offline they stay; a trip the server refuses is dropped. */
    suspend fun flushTrack() {
        if (flushing || api.session == null) return
        flushing = true
        try {
            while (true) {
                val batch = track.batch()
                if (batch.isEmpty()) break
                try {
                    api.rpc("share_points", JSONObject().put("p_trip", batch.first().tripId).put("p_points", OfflineTrack.body(batch)))
                } catch (e: RidesError) {
                    if (e.status == 401 || e.status == 0 || e.status == 429 || e.status >= 500) break
                    Log.w(TAG, "track refused: ${e.message}")
                }
                track.remove(batch)
            }
        } catch (e: Exception) {
            Log.w(TAG, "track waits: ${e.message}")
        } finally { flushing = false }
    }

    /** Sends this phone's fix (from [ShareService]). Returns false when the server refused it. */
    suspend fun sendPosition(share: Sharing, lat: Double, lng: Double, speed: Float?, heading: Float?, accuracy: Float?, track: Boolean): Boolean? = try {
        api.rpc("share_position", JSONObject()
            .put("p_group", share.groupId).put("p_lat", lat).put("p_lng", lng)
            .put("p_speed", speed?.toDouble() ?: JSONObject.NULL).put("p_heading", heading?.toDouble() ?: JSONObject.NULL)
            .put("p_accuracy", accuracy?.toDouble() ?: JSONObject.NULL)
            .put("p_trip", share.tripId ?: JSONObject.NULL)
            .put("p_until", share.until?.let { Time.format(it) } ?: JSONObject.NULL)
            .put("p_track", track))
        _link.update { it.copy(sent = true, sendProblem = null) }
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) { // offline or the server is down: keep trying; refused: stop
        Log.w(TAG, "position not sent: ${e.message}")
        _link.update { it.copy(sendProblem = problem(e)) }
        if (e is RidesError && e.status in 400..499) null else false
    }

    private fun problem(e: Exception): String =
        (e as? RidesError)?.takeIf { it.status > 0 }?.message ?: app.getString(R.string.carlink_rides_offline_short)

    /** Is the trip being shared still live? (ShareService, every minute.) */
    suspend fun tripStillLive(tripId: String): Boolean = try {
        api.select("trips?select=status&id=eq.$tripId").objects().firstOrNull()?.optString("status") == "live"
    } catch (e: Exception) { true }

    /** Is a trip live right now? Unlike [tripStillLive], no connection means no. (Reminders) */
    suspend fun isTripLive(tripId: String): Boolean = runCatching {
        api.session != null && api.select("trips?select=status&id=eq.$tripId").objects().firstOrNull()?.optString("status") == "live"
    }.getOrDefault(false)

    // endregion

    // region Groups

    fun createGroup(name: String, description: String?, icon: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.rpc("create_group", JSONObject().put("p_name", name).put("p_description", description ?: JSONObject.NULL).put("p_icon", icon))
    }

    fun updateGroup(id: String, name: String, description: String?, icon: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.call("PATCH", "/rest/v1/groups?id=eq.$id",
            JSONObject().put("name", name).put("description", description ?: JSONObject.NULL).put("icon", icon).toString(), "return=minimal")
    }

    fun deleteGroup(id: String, done: (Boolean) -> Unit) = launchAction(done) {
        if (_sharing.value?.groupId == id) stopSharing()
        api.call("DELETE", "/rest/v1/groups?id=eq.$id", prefer = "return=minimal")
    }

    fun leaveGroup(id: String, done: (Boolean) -> Unit) = launchAction(done) {
        if (_sharing.value?.groupId == id) stopSharing()
        api.call("DELETE", "/rest/v1/group_members?group_id=eq.$id&user_id=eq.$myId", prefer = "return=minimal")
    }

    suspend fun peekInvite(code: String): InvitePeek? = runCatching {
        JSONArray(api.rpc("peek_invite", JSONObject().put("p_code", code.trim().uppercase()))).objects().firstOrNull()
            ?.let { InvitePeek(it.getString("id"), it.optString("name"), it.optString("icon"), it.optInt("members")) }
    }.getOrNull()

    fun joinGroup(code: String, done: (Boolean) -> Unit) = launchAction(done) {
        val joined = JSONObject(api.rpc("join_group", JSONObject().put("p_code", code.trim().uppercase())))
        store.lastGroup = joined.optString("id")
    }

    fun newInviteCode(groupId: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.rpc("new_group_code", JSONObject().put("p_group", groupId))
    }

    fun setRole(groupId: String, userId: String, role: Role, done: (Boolean) -> Unit) = launchAction(done) {
        api.rpc("set_member_role", JSONObject().put("p_group", groupId).put("p_user", userId).put("p_role", role.name.lowercase()))
    }

    fun transfer(groupId: String, userId: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.rpc("transfer_group", JSONObject().put("p_group", groupId).put("p_user", userId))
    }

    fun removeMember(groupId: String, userId: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.call("DELETE", "/rest/v1/group_members?group_id=eq.$groupId&user_id=eq.$userId", prefer = "return=minimal")
    }

    fun updateProfile(name: String, bike: String?, upi: String?, done: (Boolean) -> Unit) = launchAction(done) {
        api.call("PATCH", "/rest/v1/profiles?id=eq.$myId",
            JSONObject().put("name", name).put("bike", bike ?: JSONObject.NULL)
                .put("upi", upi ?: JSONObject.NULL).toString(), "return=minimal")
    }

    // endregion

    // region Trips

    fun saveTrip(groupId: String, id: String?, title: String, notes: String?, startsAt: Long, meet: Place?, dest: Place?,
                 stops: List<Place>, done: (Boolean) -> Unit) = launchAction(done) {
        val body = JSONObject().put("title", title).put("notes", notes ?: JSONObject.NULL)
            .put("starts_at", Time.format(startsAt))
            .put("meet_name", meet?.name ?: JSONObject.NULL).put("meet_lat", meet?.lat ?: JSONObject.NULL).put("meet_lng", meet?.lng ?: JSONObject.NULL)
            .put("dest_name", dest?.name ?: JSONObject.NULL).put("dest_lat", dest?.lat ?: JSONObject.NULL).put("dest_lng", dest?.lng ?: JSONObject.NULL)
            .put("stops", JSONArray(stops.map { it.toJson() }))
        if (id == null) {
            body.put("group_id", groupId).put("created_by", myId)
            api.call("POST", "/rest/v1/trips", body.toString(), "return=minimal")
        } else {
            api.call("PATCH", "/rest/v1/trips?id=eq.$id", body.toString(), "return=minimal")
        }
    }

    fun deleteTrip(id: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.call("DELETE", "/rest/v1/trips?id=eq.$id", prefer = "return=minimal")
    }

    fun rsvp(tripId: String, answer: Rsvp, done: (Boolean) -> Unit = {}) = launchAction(done) {
        api.call("POST", "/rest/v1/trip_rsvps?on_conflict=trip_id,user_id",
            JSONObject().put("trip_id", tripId).put("user_id", myId).put("answer", answer.wire).toString(),
            "resolution=merge-duplicates,return=minimal")
    }

    fun startTrip(trip: Trip, done: (Boolean) -> Unit) = launchAction(done) {
        api.rpc("start_trip", JSONObject().put("p_trip", trip.id))
        if (ShareService.canShare(app)) startSharing(trip.groupId, trip.id, null)
    }

    fun endTrip(trip: Trip, done: (Boolean) -> Unit) = launchAction(done) {
        api.rpc("end_trip", JSONObject().put("p_trip", trip.id))
        if (_sharing.value?.tripId == trip.id) stopSharing()
    }

    fun setRoles(tripId: String, lead: String?, sweep: String?, done: (Boolean) -> Unit = {}) = launchAction(done) {
        api.call("PATCH", "/rest/v1/trips?id=eq.$tripId",
            JSONObject().put("lead_id", lead ?: JSONObject.NULL).put("sweep_id", sweep ?: JSONObject.NULL).toString(), "return=minimal")
    }

    /** Null when it couldn't be loaded. */
    suspend fun expenses(tripId: String): List<Expense>? = runCatching {
        api.select("trip_expenses?select=*&trip_id=eq.$tripId&order=created_at.asc").objects().map(Rows::expense)
    }.getOrNull()

    fun addExpense(tripId: String, title: String, paise: Long, shares: List<String>, done: (Boolean) -> Unit) = launchAction(done) {
        api.call("POST", "/rest/v1/trip_expenses", JSONObject().put("trip_id", tripId).put("paid_by", myId).put("title", title)
            .put("paise", paise).put("shares", JSONArray(shares)).toString(), "return=minimal")
    }

    fun deleteExpense(id: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.call("DELETE", "/rest/v1/trip_expenses?id=eq.$id", prefer = "return=minimal")
    }

    fun deleteMyTrack(tripId: String, done: (Boolean) -> Unit) = launchAction(done) {
        api.rpc("delete_my_track", JSONObject().put("p_trip", tripId))
    }

    suspend fun tripStats(tripId: String): List<RiderStat> = runCatching {
        JSONArray(api.rpc("trip_stats", JSONObject().put("p_trip", tripId))).objects().map {
            RiderStat(it.getString("user_id"), it.optString("name"), it.optDouble("distance_km", 0.0),
                it.optDouble("moving_min", 0.0), it.optDouble("top_kmh", 0.0), it.optInt("points"))
        }
    }.getOrDefault(emptyList())

    suspend fun tripTrack(tripId: String): List<TrackPoint> = runCatching {
        JSONArray(api.rpc("trip_track", JSONObject().put("p_trip", tripId))).objects().map {
            TrackPoint(it.getString("user_id"), it.getDouble("lat"), it.getDouble("lng"))
        }
    }.getOrDefault(emptyList())

    // endregion

    /** Runs a change, reports success, shows the error on failure and refreshes either way. */
    private fun launchAction(done: (Boolean) -> Unit = {}, block: suspend () -> Unit) {
        scope.launch {
            val ok = try {
                block(); true
            } catch (e: Exception) {
                Log.w(TAG, "action failed", e)
                _state.value = _state.value.copy(error = (e as? RidesError)?.message ?: "No connection")
                false
            }
            done(ok)
            if (api.session != null) load(quiet = true)
        }
    }

    fun clearError() { _state.value = _state.value.copy(error = null) }

    /** Screenshot gallery and previews: show a fixed state. */
    internal fun preview(state: RidesState) { _state.value = state }

    val lastGroup: String? get() = store.lastGroup
}
