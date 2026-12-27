#!/usr/bin/env python3
"""Regression guard for location, polling, and Android privacy defaults."""
from pathlib import Path
import re
import sys

service = Path("app/src/main/java/ru/moyasemya/familytracker/LocationForegroundService.kt").read_text(encoding="utf-8")
main = Path("app/src/main/java/ru/moyasemya/familytracker/MainActivity.kt").read_text(encoding="utf-8")
manifest = Path("app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")

errors = []

def require(condition, message):
    if not condition:
        errors.append(message)

request = re.search(r"LocationRequest\.Builder\(Priority\.PRIORITY_BALANCED_POWER_ACCURACY,\s*(\d+)L\)", service)
require(request is not None and int(request.group(1)) >= 60_000,
        "Background location must use balanced accuracy and an interval >= 60 seconds.")
require("Priority.PRIORITY_HIGH_ACCURACY" not in service,
        "Continuous foreground tracking must not request high-accuracy GPS.")
minimum_distance = re.search(r"setMinUpdateDistanceMeters\((\d+)f\)", service)
require(minimum_distance is not None and int(minimum_distance.group(1)) >= 50,
        "Location updates must be distance-filtered (>= 50 m).")
batch = re.search(r"setMaxUpdateDelayMillis\((\d+)L\)", service)
require(batch is not None and int(batch.group(1)) >= 120_000,
        "Location updates must permit batching (>= 2 minutes).")
require("movedMeters < 75f" in service and "now - lastUploadedAt < 180_000L" in service,
        "Duplicate location uploads must be filtered by movement and elapsed time.")
require("Log." not in service,
        "Location service must not write location or network errors to Logcat.")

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
print(" - balanced, batched, distance-filtered background location")
print(" - no continuous high-accuracy GPS request")
print(" - UI/network polling is lifecycle-aware")
print(" - privacy-sensitive manifest defaults verified")
