package com.carlink.app.ui.ridemap

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Spoken turn instructions with Android's own text-to-speech (navigation audio, so it ducks music). */
internal class RideVoice(context: Context) {
    private var ready = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            tts.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            val india = Locale("en", "IN")
            if (tts.isLanguageAvailable(india) >= TextToSpeech.LANG_AVAILABLE) tts.language = india
        }
    }

    fun speak(text: String) {
        if (ready && text.isNotBlank()) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "motoplay-turn")
    }

    fun shutdown() {
        runCatching { tts.stop(); tts.shutdown() }
    }
}
