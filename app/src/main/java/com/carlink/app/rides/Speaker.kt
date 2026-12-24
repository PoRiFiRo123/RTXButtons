package com.carlink.app.rides

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Says ride alerts out loud, through whatever the phone plays to (the helmet over Bluetooth), with
 * the music turned down meanwhile, as navigation prompts do. Uses the phone's own speech engine.
 */
object Speaker {
    private const val TAG = "MotoPlay-Speaker"
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private val waiting = ArrayDeque<String>()
    private var speaking = 0
    private var focus: AudioFocusRequest? = null
    private lateinit var app: Context

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    fun say(context: Context, text: String) {
        if (text.isBlank() || !RidePrefs.spoken(context)) return
        val application = context.applicationContext
        main.post {
            app = application
            if (engine == null) {
                waiting.addLast(text)
                engine = TextToSpeech(app) { status -> main.post { onReady(status) } }
            } else if (!ready) waiting.addLast(text) else speak(text)
        }
    }

    private fun onReady(status: Int) {
        val tts = engine ?: return
        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "no speech engine ($status)")
            waiting.clear(); tts.shutdown(); engine = null
            return
        }
        val india = Locale("en", "IN")
        tts.language = if (tts.isLanguageAvailable(india) >= TextToSpeech.LANG_COUNTRY_AVAILABLE) india else Locale.ENGLISH
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { main.post(::finished) }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { main.post(::finished) }
        })
        ready = true
        while (waiting.isNotEmpty()) speak(waiting.removeFirst())
    }

    private fun speak(text: String) {
        if (speaking++ == 0) holdFocus()
        if (engine?.speak(text, TextToSpeech.QUEUE_ADD, null, "ride-${System.nanoTime()}") != TextToSpeech.SUCCESS) finished()
    }

    private fun finished() {
        speaking = (speaking - 1).coerceAtLeast(0)
        if (speaking == 0) releaseFocus()
    }

    private fun holdFocus() {
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
            focus = request
            audio.requestAudioFocus(request)
        } else @Suppress("DEPRECATION") audio.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
    }

    private fun releaseFocus() {
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) { focus?.let(audio::abandonAudioFocusRequest); focus = null }
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(null)
    }
}
