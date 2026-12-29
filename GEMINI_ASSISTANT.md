# Gemini family assistant

The FamilyTracker Android app includes a separate Gemini tab.

## Setup

1. Open the **Gemini** tab in the app.
2. If Gemini is not configured, tap **Настроить Gemini**.
3. Create an API key in [Google AI Studio](https://aistudio.google.com/app/apikey) and paste it into the app.
4. The key is sent over HTTPS and stored server-side in the family's protected Supabase Vault. It is not saved in Android preferences or returned to the app. Only the family account owner can replace it.

The app never prints or logs the API key. The Gemini status endpoint returns only a configured/not-configured flag.

## Features

- Text chat with the last 12 conversation turns as context.
- Speech input through Android's speech-recognition activity.
- Text-to-speech playback for assistant replies and the daily poem.
- A daily greeting, a short Google News RSS headline list, and a rotating Omar Khayyam poem.
- The same 20 language codes as the app's localization assets.

## Data boundaries

The assistant receives the text the user submits and the recent chat turns shown in the Gemini tab. It does not receive family location, SOS history, contacts, or private chats automatically. News links open externally in the browser.

The Gemini page presents the time-based greeting first, then current headlines, then the daily poem.
