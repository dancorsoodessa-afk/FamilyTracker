package ru.moyasemya.familytracker

import android.app.Application

class FamilyTrackerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FamilyPushManager.initialize(this)
    }
}
