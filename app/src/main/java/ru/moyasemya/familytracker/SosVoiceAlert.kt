package ru.moyasemya.familytracker

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

object SosVoiceAlert {
    /**
     * Plays the bundled MayDay SOS sound. The legacy parameters are retained
     * for call-site compatibility; the old spoken phrase is not used.
     */
    @Suppress("UNUSED_PARAMETER")
    fun speak(context: Context, phrase: String, languageTag: String = "ru") {
        val player = runCatching {
            MediaPlayer.create(context.applicationContext, R.raw.mayday_sos)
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
            player.setOnCompletionListener(object : MediaPlayer.OnCompletionListener {
                override fun onCompletion(completedPlayer: MediaPlayer) {
                    completedPlayer.release()
                }
            })
            player.start()
        }.onFailure {
            runCatching { player.release() }
        }
    }
}
