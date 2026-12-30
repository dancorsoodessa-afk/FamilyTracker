package ru.moyasemya.familytracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Retained as a compatibility-safe no-op for old installed manifests.
 * New safe-zone transitions are evaluated locally by LocationForegroundService.
 */
class GeofenceEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
