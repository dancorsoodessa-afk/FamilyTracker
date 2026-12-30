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
- Manual playback for each assistant reply.
- File attachments: images, PDF, plain text, CSV, supported audio and MP4 video (maximum 9 MB per file).
- The assistant screen contains only the assistant and its chat; news feeds and daily poems are not shown.

## Data boundaries

The assistant receives only the prompt, recent chat turns, and a file explicitly selected by the user. It does not receive family location, SOS history, contacts, or private chats automatically. The API key remains server-side.

## Личный блокнот и задачи
- Заметки и задачи хранятся локально в отдельной базе Room на устройстве.
- В сообщении Gemini приложение передаёт текст заметок и задач (до 16 000 символов) как контекст только для ответа на текущий запрос. Этот контекст не синхронизируется в Supabase.
- Gemini должен использовать статусы выполнения и сроки из блокнота, не придумывать выполненные действия и просить подтверждение перед изменением записей.
- Напоминания о задачах планируются на устройстве через WorkManager и не требуют постоянного подключения к интернету.
