package com.carlink.app.rides

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.carlink.app.R
import com.carlink.app.ui.HomeActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID

/**
 * Group voice (beta): the riders of a group talk over mobile data. Every phone connects to every
 * other one directly (WebRTC, up to six riders); Supabase only passes the connection offers
 * (`voice_poll`, `voice_signal`), never the sound. There is no relay server, so two phones whose
 * networks refuse direct connections can't hear each other.
 */
object VoiceCall {
    data class Peer(val session: String, val name: String, val connected: Boolean)
    data class State(val groupId: String, val peers: List<Peer> = emptyList(), val muted: Boolean = false)

    private const val TAG = "MotoPlay-Voice"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<State?>(null)
    /** The call this phone is in, or null. */
    val state: StateFlow<State?> = _state.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private lateinit var app: Context
    private var factory: PeerConnectionFactory? = null
    private var microphone: AudioTrack? = null
    private var session = ""
    private var job: Job? = null
    private var oldMode = AudioManager.MODE_NORMAL

    private class Link(val name: String, val connection: PeerConnection, val gathered: CompletableDeferred<Unit>) { var connected = false }
    private val links = linkedMapOf<String, Link>()

    fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun join(context: Context, groupId: String) {
        if (_state.value != null || !allowed(context)) return
        app = context.applicationContext
        _error.value = null
        session = UUID.randomUUID().toString()
        _state.value = State(groupId)
        val started = runCatching {
            ContextCompat.startForegroundService(app, Intent(app, VoiceService::class.java))
            startAudio()
        }
        if (started.isFailure) { Log.w(TAG, "voice could not start", started.exceptionOrNull()); return leave() }
        job = scope.launch {
            while (isActive) {
                poll(groupId)
                delay(2_000)
            }
        }
    }

    fun setMuted(muted: Boolean) {
        microphone?.setEnabled(!muted)
        _state.value = _state.value?.copy(muted = muted)
    }

    fun leave() {
        val current = _state.value ?: return
        _state.value = null
        job?.cancel(); job = null
        links.values.forEach { it.connection.dispose() }
        links.clear()
        microphone?.dispose(); microphone = null
        factory?.dispose(); factory = null
        stopAudio()
        app.stopService(Intent(app, VoiceService::class.java))
        scope.launch { runCatching { Rides.apiOrNull()?.rpc("voice_leave", JSONObject().put("p_group", current.groupId)) } }
    }

    private fun startAudio() {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
        val made = PeerConnectionFactory.builder()
            .setAudioDeviceModule(JavaAudioDeviceModule.builder(app).createAudioDeviceModule())
            .createPeerConnectionFactory()
        factory = made
        // Echo, wind and level are WebRTC's own filters.
        val constraints = MediaConstraints().apply {
            listOf("googEchoCancellation", "googNoiseSuppression", "googHighpassFilter", "googAutoGainControl").forEach {
                mandatory.add(MediaConstraints.KeyValuePair(it, "true"))
            }
        }
        microphone = made.createAudioTrack("mic", made.createAudioSource(constraints))
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        oldMode = audio.mode
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) {
            val devices = audio.availableCommunicationDevices
            val helmet = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (helmet != null) audio.setCommunicationDevice(helmet)
        } else @Suppress("DEPRECATION") {
            val headset = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            if (headset) { audio.startBluetoothSco(); audio.isBluetoothScoOn = true } else audio.isSpeakerphoneOn = true
        }
    }

    private fun stopAudio() {
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
        else @Suppress("DEPRECATION") { audio.isBluetoothScoOn = false; audio.stopBluetoothSco(); audio.isSpeakerphoneOn = false }
        audio.mode = oldMode
    }

    private suspend fun poll(groupId: String) {
        val api = Rides.apiOrNull()
        if (api?.session == null) return leave()
        val answer = try {
            JSONObject(api.rpc("voice_poll", JSONObject().put("p_group", groupId).put("p_session", session)))
        } catch (e: RidesError) {
            // Full, or no longer in the group; a server hiccup just tries again.
            if (e.status in 400..499 && e.status != 401 && e.status != 429) { _error.value = e.message; leave() }
            return
        } catch (e: Exception) { return }
        val present = answer.getJSONArray("peers").objects().associate { it.getString("session") to it.optString("name", "Rider") }
        links.keys.filter { it !in present }.forEach { links.remove(it)?.connection?.dispose() }
        for (signal in answer.getJSONArray("signals").objects()) {
            val from = signal.getString("from")
            val name = present[from] ?: continue
            runCatching {
                if (signal.getString("kind") == "offer") answerTo(groupId, from, name, signal.getString("sdp"))
                else links[from]?.connection?.setRemote(SessionDescription.Type.ANSWER, signal.getString("sdp"))
            }.onFailure { Log.w(TAG, "signal failed: ${it.message}"); links.remove(from)?.connection?.dispose() }
        }
        // The lower session makes the offer, so two phones never offer to each other at once.
        for ((peer, name) in present) if (peer !in links && session < peer) {
            runCatching { offerTo(groupId, peer, name) }.onFailure { Log.w(TAG, "offer failed: ${it.message}"); links.remove(peer)?.connection?.dispose() }
        }
        publish()
    }

    private fun publish() {
        _state.value = _state.value?.copy(peers = links.map { (id, l) -> Peer(id, l.name, l.connected) })
    }

    private fun link(peer: String, name: String): Link {
        links.remove(peer)?.connection?.dispose()
        val gathered = CompletableDeferred<Unit>()
        val config = PeerConnection.RTCConfiguration(listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()))
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        val connection = checkNotNull(factory?.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit)
            }
            override fun onConnectionChange(state: PeerConnection.PeerConnectionState?) {
                scope.launch {
                    val link = links[peer]?.takeIf { it.gathered === gathered } ?: return@launch
                    link.connected = state == PeerConnection.PeerConnectionState.CONNECTED
                    // Gone: the next poll builds it again while both are still in the call.
                    if (state == PeerConnection.PeerConnectionState.FAILED) links.remove(peer)?.connection?.dispose()
                    publish()
                }
            }
            override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceCandidate(candidate: IceCandidate?) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) = Unit
            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(channel: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
        })) { "no connection" }
        connection.addTrack(checkNotNull(microphone), listOf("voice"))
        return Link(name, connection, gathered).also { links[peer] = it }
    }

    private suspend fun offerTo(groupId: String, peer: String, name: String) {
        val link = link(peer, name)
        val offer = describe { link.connection.createOffer(it, MediaConstraints()) }
        link.connection.setLocal(offer)
        send(groupId, peer, "offer", link)
    }

    private suspend fun answerTo(groupId: String, peer: String, name: String, sdp: String) {
        val link = link(peer, name)
        link.connection.setRemote(SessionDescription.Type.OFFER, sdp)
        val answer = describe { link.connection.createAnswer(it, MediaConstraints()) }
        link.connection.setLocal(answer)
        send(groupId, peer, "answer", link)
    }

    /** One message with all the network routes in it, so a slow link needs one round trip. */
    private suspend fun send(groupId: String, peer: String, kind: String, link: Link) {
        withTimeoutOrNull(3_000) { link.gathered.await() }
        val sdp = checkNotNull(link.connection.localDescription).description
        checkNotNull(Rides.apiOrNull()).rpc("voice_signal", JSONObject().put("p_group", groupId).put("p_session", session)
            .put("p_to", peer).put("p_kind", kind).put("p_sdp", sdp))
    }

    private suspend fun describe(make: (SdpObserver) -> Unit): SessionDescription {
        val result = CompletableDeferred<SessionDescription>()
        make(observer(onMade = { result.complete(it) }, onFail = { result.completeExceptionally(IllegalStateException(it)) }))
        return result.await()
    }

    private suspend fun PeerConnection.setLocal(sdp: SessionDescription) = set { setLocalDescription(it, sdp) }
    private suspend fun PeerConnection.setRemote(type: SessionDescription.Type, sdp: String) = set { setRemoteDescription(it, SessionDescription(type, sdp)) }

    private suspend fun set(call: (SdpObserver) -> Unit) {
        val result = CompletableDeferred<Unit>()
        call(observer(onSet = { result.complete(Unit) }, onFail = { result.completeExceptionally(IllegalStateException(it)) }))
        result.await()
    }

    private fun observer(onMade: (SessionDescription) -> Unit = {}, onSet: () -> Unit = {}, onFail: (String) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) = onMade(sdp)
        override fun onSetSuccess() = onSet()
        override fun onCreateFailure(error: String?) = onFail(error ?: "failed")
        override fun onSetFailure(error: String?) = onFail(error ?: "failed")
    }
}

/** Keeps the microphone open for the call with the screen off; its notification leaves the call. */
class VoiceService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_LEAVE) { VoiceCall.leave(); stopSelf(); return START_NOT_STICKY }
        ShareService.ensureChannels(this)
        val leave = PendingIntent.getService(this, 6, Intent(this, VoiceService::class.java).setAction(ACTION_LEAVE), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 7, HomeActivity.ridesIntent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(this, ShareService.CHANNEL_SHARING).setSmallIcon(R.drawable.carlink_ic_mic)
            .setContentTitle(getString(R.string.carlink_voice_running)).setOngoing(true).setSilent(true).setContentIntent(open)
            .addAction(0, getString(R.string.carlink_voice_leave), leave).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(7303, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(7303, notification)
        return START_NOT_STICKY
    }

    private companion object { const val ACTION_LEAVE = "com.carlink.motoplay.VOICE_LEAVE" }
}
