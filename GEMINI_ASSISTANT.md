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

## Личный блокнот, календарь и агент
- Блокнот и календарь — личные данные конкретного телефона. Они хранятся в отдельных локальных базах Room и не синхронизируются между участниками семьи.
- Содержимое заметок и календаря не отправляется в Supabase, семейные чаты, семейную базу или серверную функцию Gemini.
- По явному согласию владельца телефона личный агент отправляет контекст напрямую в Google Gemini API по HTTPS. Google получает переданные заметки и события для анализа; они не должны включаться в журналы приложения или Supabase.
- Ключ Gemini для личного агента хранится локально в зашифрованном виде с использованием Android Keystore. Для обычного семейного чата семейный ключ может отдельно сохраняться в защищённом хранилище Supabase.
- При открытии приложения агент запускает анализ личного блокнота и календаря, а WorkManager выполняет ежедневный анализ при наличии сети. Сводка сохраняется локально; напоминания Android планируются на устройстве.
- Агент предлагает варианты напоминаний, но не изменяет записи и не создаёт новые напоминания без отдельного действия пользователя.
- Резервное копирование Android отключено (allowBackup=false), чтобы личные данные не попадали в системную облачную резервную копию.
