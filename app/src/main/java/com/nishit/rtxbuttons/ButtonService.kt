package com.nishit.rtxbuttons

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pretends to be a music player so Android sends the bike's media buttons here
 * instead of to Spotify/YouTube Music, then turns each press into an action.
 */
class ButtonService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var track: AudioTrack? = null
    private val downAt = HashMap<Int, Long>()
    private val longFired = HashSet<Int>()
    private val noUpFallback = HashMap<Int, Runnable>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        createSession()
        goForeground()
        if (Prefs.silent(this)) startSilence()
        KeyBus.post("Listening for handlebar buttons")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RECLAIM) reclaim()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        stopSilence()
        session?.release()
        session = null
        KeyBus.post("Stopped listening")
        super.onDestroy()
    }

    // ---- media session: where the button presses arrive ----

    private fun createSession() {
        val s = MediaSession(this, "RTXButtons")
        @Suppress("DEPRECATION")
        s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        s.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                val ev = keyEventFrom(mediaButtonIntent)
                    ?: return super.onMediaButtonEvent(mediaButtonIntent)
                onKey(ev)
                return true
            }

            // Some Bluetooth devices send commands instead of key presses.
            override fun onPlay() = fire(KeyEvent.KEYCODE_MEDIA_PLAY, false)
            override fun onPause() = fire(KeyEvent.KEYCODE_MEDIA_PAUSE, false)
            override fun onSkipToNext() = fire(KeyEvent.KEYCODE_MEDIA_NEXT, false)
            override fun onSkipToPrevious() = fire(KeyEvent.KEYCODE_MEDIA_PREVIOUS, false)
            override fun onStop() = fire(KeyEvent.KEYCODE_MEDIA_STOP, false)
            override fun onFastForward() = fire(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, false)
            override fun onRewind() = fire(KeyEvent.KEYCODE_MEDIA_REWIND, false)
        }, handler)

        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
                )
                .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                .build()
        )
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "RTX Buttons")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Handlebar control active")
                .build()
        )
        s.isActive = true
        session = s
    }

    private fun keyEventFrom(i: Intent): KeyEvent? =
        if (Build.VERSION.SDK_INT >= 33) {
            i.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            i.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
        }

    /** Short press fires on release; long press fires once held past LONG_MS. */
    private fun onKey(ev: KeyEvent) {
        val code = ev.keyCode
        when (ev.action) {
            KeyEvent.ACTION_DOWN -> {
                if (ev.repeatCount == 0) {
                    downAt[code] = ev.eventTime
                    longFired.remove(code)
                    // If the bike never sends a release, still count it as a press.
                    val r = Runnable {
                        noUpFallback.remove(code)
                        if (downAt.remove(code) != null && !longFired.contains(code)) fire(code, false)
                    }
                    noUpFallback.put(code, r)?.let { handler.removeCallbacks(it) }
                    handler.postDelayed(r, NO_UP_MS)
                } else {
                    val start = downAt[code] ?: ev.downTime
                    if (!longFired.contains(code) && ev.eventTime - start >= LONG_MS) {
                        longFired.add(code)
                        fire(code, true)
                    }
                }
            }
            KeyEvent.ACTION_UP -> {
                noUpFallback.remove(code)?.let { handler.removeCallbacks(it) }
                if (longFired.remove(code)) {
                    downAt.remove(code)
                    return
                }
                val start = downAt.remove(code)
                val long = start != null && ev.eventTime - start >= LONG_MS
                fire(code, long)
            }
        }
    }

    private fun fire(code: Int, long: Boolean) {
        val name = KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
        Prefs.markSeen(this, name)
        val act = Prefs.action(this, name, long)
        val test = Prefs.testMode(this)
        val ok = test || ActionService.perform(act)
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val note = when {
            test -> "  [test mode]"
            !ok && act == Act.OPEN_APP_A || !ok && act == Act.OPEN_APP_B -> "  [pick the app first]"
            !ok && act == Act.LAST_APP -> "  [no previous app yet]"
            !ok -> "  [accessibility is OFF]"
            else -> ""
        }
        KeyBus.post("$time  $name${if (long) " (long)" else ""} → ${act.label}$note")
    }

    // ---- silent audio: keeps this app "the music player" for button routing ----

    private fun startSilence() {
        if (track != null) return
        try {
            val rate = 8000
            val bytes = ByteArray(rate * 2) // 1 s of 16-bit mono silence
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(bytes.size)
                .build()
            t.write(bytes, 0, bytes.size)
            t.setLoopPoints(0, rate, -1)
            t.play()
            track = t
        } catch (e: Exception) {
            KeyBus.post("Silent audio failed: ${e.message}")
        }
    }

    private fun stopSilence() {
        track?.let {
            try {
                it.stop()
            } catch (_: Exception) {
            }
            it.release()
        }
        track = null
    }

    /** Take the buttons back after a music app grabbed them. */
    private fun reclaim() {
        stopSilence()
        if (Prefs.silent(this)) startSilence()
        session?.isActive = false
        session?.isActive = true
        KeyBus.post("Buttons reclaimed")
    }

    // ---- foreground notification ----

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "RTX Buttons", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val reclaim = PendingIntent.getService(
            this, 1, Intent(this, ButtonService::class.java).setAction(ACTION_RECLAIM),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = builder()
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("RTX Buttons active")
            .setContentText("Handlebar buttons control this phone")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_rotate),
                    "Reclaim buttons", reclaim
                ).build()
            )
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session?.sessionToken)
                    .setShowActionsInCompactView(0)
            )
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    @Suppress("DEPRECATION")
    private fun builder(): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)

    companion object {
        const val ACTION_RECLAIM = "com.nishit.rtxbuttons.RECLAIM"
        private const val CHANNEL = "rtx"
        private const val NOTIF_ID = 1
        private const val LONG_MS = 600L
        private const val NO_UP_MS = 1500L

        @Volatile
        var running = false

        fun start(c: Context) {
            val i = Intent(c, ButtonService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }

        fun reclaim(c: Context) {
            if (running) c.startService(Intent(c, ButtonService::class.java).setAction(ACTION_RECLAIM))
        }
    }
}
