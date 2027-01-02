#!/usr/bin/env python3
"""Regression guard for location, polling, and Android privacy defaults."""
from pathlib import Path
import re
import sys

service = Path("app/src/main/java/ru/moyasemya/familytracker/LocationForegroundService.kt").read_text(encoding="utf-8")
main = Path("app/src/main/java/ru/moyasemya/familytracker/MainActivity.kt").read_text(encoding="utf-8")
manifest = Path("app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
sos = Path("app/src/main/java/ru/moyasemya/familytracker/SosAlertForegroundService.kt").read_text(encoding="utf-8")
sos_monitor = Path("app/src/main/java/ru/moyasemya/familytracker/SosMonitorService.kt").read_text(encoding="utf-8")
backend = Path("app/src/main/java/ru/moyasemya/familytracker/FamilyBackend.kt").read_text(encoding="utf-8")
greeting = Path("app/src/main/java/ru/moyasemya/familytracker/FamilyGreeting.kt").read_text(encoding="utf-8")

errors = []

def require(condition, message):
    if not condition:
        errors.append(message)

require('"Внимание, внимание"' in sos and "TextToSpeech" in sos and
        "MediaPlayer" not in sos and "GeminiSosAudioClient" not in sos,
        "SOS voice must use Android TextToSpeech and must not depend on Gemini, cached audio, or network access.")
require('android:name=".SosMonitorService"' in manifest and
        'android:foregroundServiceType="remoteMessaging"' in manifest and
        "FOREGROUND_SERVICE_REMOTE_MESSAGING" in manifest and
        "START_STICKY" in sos_monitor and "loadSosAlerts()" in sos_monitor,
        "Incoming SOS must use the declared remote-messaging foreground service and keep polling while active.")
require("SosAlertForegroundService.isMuted" in sos_monitor,
        "Locally muted SOS alerts must not restart the alert service on every poll.")
require("familyConversationId" in main and "createDirectConversation" in main,
        "Both the shared family chat and private member chats must remain available.")
require("showMapMemberDetails" in main and "selectedMapMember" in main,
        "The separate participant details card must remain available.")
require("translateChatMessages" in backend and "family-translate" in backend and
        "auto_translate_chat" in main,
        "Automatic chat translation must remain available.")
require("Доброе утро, моя семья!" in greeting and "Доброе утро, моя семья" in main,
        "The morning family greeting must remain visible and available in the app.")

require("LocationManager.GPS_PROVIDER" in service and "LocationManager.NETWORK_PROVIDER" in service,
        "Background location must use Android platform GPS/network providers.")
require("locationManager.requestLocationUpdates(" in service and "60_000L" in service,
        "Background location must use a throttled Android LocationManager request.")
require("50f" in service,
        "Background location must be distance-filtered (>= 50 m).")
require("evaluateSafeZones(snapshot)" in service and "PendingEventDeliveryWorker" in service,
        "Safe-zone transitions must be evaluated locally and queued for offline delivery.")
require("FusedLocationProviderClient" not in service and "com.google.android.gms.location" not in service,
        "Background location must not depend on Google Play Services.")
require("requestCurrentPlatformLocation(context)" in main and
        "com.google.android.gms.location" not in main,
        "Map location must use Android platform location APIs.")
route = Path("app/src/main/java/ru/moyasemya/familytracker/RoutePlanner.kt").read_text(encoding="utf-8")
require("requestCurrentPlatformLocation(" in route and
        "com.google.android.gms.location" not in route and
        "FusedLocationProviderClient" not in route,
        "Route planning and active navigation must use Android platform location APIs.")
require("com.google.android.gms.location" not in Path("app/src/main/java/ru/moyasemya/familytracker/GeofenceRegistration.kt").read_text(encoding="utf-8"),
        "Safe-zone registration must not depend on Google Play geofencing.")

require(main.count("repeatOnLifecycle(Lifecycle.State.STARTED)") >= 3,
        "Network polling loops must stop when the app is not in STARTED lifecycle state.")
require("delay(60000)" in main and "delay(45000)" in main,
        "Family/member/chat refresh intervals must not regress to rapid polling.")
require("delay(10_000)" not in main and "delay(5000)" not in main,
        "Rapid periodic polling (10s or less) was reintroduced.")
require(main.count("getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY") <= 1,
        "Map must not repeatedly request fresh location from a polling loop.")
require("arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)" in main,
        "Foreground location request must ask only for foreground permissions.")
require("backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)" in main,
        "Background location permission must be requested separately for geofencing.")
require("fun deviceProfileId(): String?" in Path("app/src/main/java/ru/moyasemya/familytracker/FamilyBackend.kt").read_text(encoding="utf-8"),
        "Map must have access to the current device profile ID.")
require('row.optString("profile_id") == ownProfileId' in main,
        "Family map must filter the current device by stable profile ID to avoid a duplicate self marker.")

require('android:allowBackup="false"' in manifest,
        "Android backup must remain disabled for location and family data.")
require('android:usesCleartextTraffic="false"' in manifest,
        "Cleartext network traffic must remain disabled.")
require('android:name=".LocationForegroundService"' in manifest and
        'android:foregroundServiceType="location"' in manifest and
        'android:exported="false"' in manifest,
        "Location service must remain a non-exported location foreground service.")

if errors:
    print("ANDROID PERFORMANCE/PRIVACY GATE: FAILED")
    for error in errors:
        print(" - " + error)
    sys.exit(1)

print("ANDROID PERFORMANCE/PRIVACY GATE: PASSED")
print(" - native Android location with 60-second interval and 50 m distance filter")
print(" - local safe-zone transitions are queued for offline delivery")
print(" - UI/network polling is lifecycle-aware")
print(" - privacy-sensitive manifest defaults verified")
