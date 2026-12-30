package ru.moyasemya.familytracker

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

object SosVoiceAlert {
    /**
     * Plays the user's bundled MayDay SOS sound.
     * The legacy parameters are retained for call-site compatibility; no TTS
     * phrase is spoken anymore.
     */
    @Suppress("UNUSED_PARAMETER")
    fun speak(context: Context, phrase: String, languageTag: String = "ru") {
        val appContext = context.applicationContext
        val player = runCatching {
            MediaPlayer.create(appContext, R.raw.mayday_sos)
        }.getOrNull() ?: return

        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setVolume(1.0f, 1.0f)
            player.isLooping = false
            player.setOnCompletionListener { it.release() }
            player.setOnErrorListener { mediaPlayer, _, _ ->
                mediaPlayer.release()
                true
            }
            player.start()
        }.onFailure {
            runCatching { player.release() }
        }
    }
}
