# Gemini family assistant

The FamilyTracker Android app includes a dedicated Gemini assistant screen.

## Setup

1. Open the **Gemini** tab in the app.
2. Tap **Настроить Gemini**.
3. Create an API key in [Google AI Studio](https://aistudio.google.com/app/apikey) and paste it into the app.
4. The key is sent over HTTPS and stored in the family's protected Supabase Vault. It is not saved in Android preferences or returned to the app. Only the family account owner can configure it.

The app checks the connection when the assistant screen opens. Until a key is configured, the assistant shows the setup prompt instead of silently disabling chat.

## Assistant controls

- Text chat with the last 12 conversation turns as context.
- Speech-to-text input through Android speech recognition.
- Optional automatic speech playback for assistant replies, controlled by the speaker icon.
- SOS voice is local Android TextToSpeech and speaks the exact phrase «Внимание, внимание». It does not call Gemini or require a network connection. The app prefers an offline Russian voice; the actual voice and gender depend on the installed Android TTS engine.
- The personal calendar and notebook are processed by `LocalPersonalAgent` on the device. Their contents are not sent to Gemini. Gemini chat receives only the current prompt, recent turns, and a file the user explicitly selects.
- Manual playback for each assistant reply.
- File attachments: images, PDF, plain text, CSV, supported audio and MP4 video (maximum 9 MB per file).
- The assistant screen contains only the assistant and its chat; news feeds and daily poems are not shown.

## Data boundaries

The assistant receives only the prompt, recent chat turns, and a file explicitly selected by the user. It does not receive family location, SOS history, contacts, or private chats automatically. The API key remains server-side.
