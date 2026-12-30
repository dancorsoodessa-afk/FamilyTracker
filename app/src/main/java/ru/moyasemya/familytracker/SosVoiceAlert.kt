package ru.moyasemya.familytracker

import android.content.Context

object SosVoiceAlert {
    fun start(context: Context, alertId: String, languageTag: String = "ru") {
        SosAlertForegroundService.start(context.applicationContext, alertId, languageTag)
    }

    fun stop(context: Context, alertId: String) {
        SosAlertForegroundService.stop(context.applicationContext, alertId)
    }
}
