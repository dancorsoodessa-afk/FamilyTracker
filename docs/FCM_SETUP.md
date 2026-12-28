# Firebase Cloud Messaging configuration

## Current connection status — 29.12.2026

- A dedicated Google Cloud project was created: `moyasemya-familytracker-2026`.
- Firebase Management API and Firebase Cloud Messaging API are enabled for that project.
- Adding Firebase through the Management API currently returns `403 PERMISSION_DENIED`. Google documents that this can also happen until the Firebase Terms of Service are accepted in Firebase Console.
- GitHub currently has only the four Android signing secrets; all four `FIREBASE_*` build secrets listed below are still absent.
- The Supabase sender secret `FIREBASE_SERVICE_ACCOUNT_JSON` has not yet been verified or installed.
- No manual `google-services.json` download is required by this branch.


The Android FCM client and Supabase sender are implemented, but delivery is not considered ready until a Firebase project is connected and the health check reports both server configuration and a registered device.

## Android build configuration

Add these repository Actions secrets. The release workflow intentionally fails if any are missing:

- `FIREBASE_API_KEY`
- `FIREBASE_APP_ID`
- `FIREBASE_PROJECT_ID`
- `FIREBASE_SENDER_ID`

The app initializes Firebase from these build-time values; no `google-services.json` or private service account is shipped in the APK.

## Supabase sender configuration

Add the full Firebase service-account JSON as an Edge Function secret named:

- `FIREBASE_SERVICE_ACCOUNT_JSON`

The service account must belong to the same Firebase project and have permission to send Firebase Cloud Messaging messages. Enable the Firebase Cloud Messaging API for that project.

Never place this JSON in Android resources, Git, or the app's BuildConfig.

## Runtime flow

1. After a family session loads, the app initializes Firebase Messaging.
2. WorkManager retrieves the current FCM token and registers it through `family-push-register`.
3. The registration endpoint validates the authenticated device profile and stores the token in the service-only `device_push_tokens` table.
4. Message and SOS senders call `family-push`; the server verifies conversation/family membership before sending high-priority data messages.
5. The safety screen calls the push health action and shows whether the server credential and this device's token are actually present.

A green Android build is not proof of FCM delivery. Release acceptance requires a real second device and a received message/SOS while the app is backgrounded.
