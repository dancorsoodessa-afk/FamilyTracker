#!/usr/bin/env bash
set -euo pipefail

: "${EXPECTED_VERSION_CODE:?EXPECTED_VERSION_CODE is required}"
: "${PREVIOUS_SIGNED_APK:?PREVIOUS_SIGNED_APK is required}"
: "${CURRENT_SIGNED_APK:?CURRENT_SIGNED_APK is required}"

# Wait for the emulator to become fully available after a cold boot.
for attempt in $(seq 1 90); do
  if adb -s emulator-5554 get-state 2>/dev/null | grep -qx device; then
    break
  fi
  adb start-server
  sleep 2
done

adb -s emulator-5554 get-state | grep -qx device
timeout 30s adb -s emulator-5554 wait-for-device
timeout 180s adb -s emulator-5554 install "$PREVIOUS_SIGNED_APK"
timeout 180s adb -s emulator-5554 install -r "$CURRENT_SIGNED_APK"
timeout 30s adb -s emulator-5554 shell dumpsys package ru.moyasemya.familytracker | grep -F "versionCode=$EXPECTED_VERSION_CODE"
timeout 15s adb -s emulator-5554 logcat -c
timeout 45s adb -s emulator-5554 shell monkey -p ru.moyasemya.familytracker 1
sleep 8

if adb -s emulator-5554 logcat -d -s AndroidRuntime:E | grep -q "FATAL EXCEPTION"; then
  adb -s emulator-5554 logcat -d -s AndroidRuntime:E
  exit 1
fi

echo "Signed in-place update verified on Android API ${ANDROID_API_LEVEL:-unknown}."
