# Подпись релизного APK

Релизная сборка запускается вручную через GitHub Actions → Signed Android Release → Run workflow либо тегом вида v0.2.1.

В настройках репозитория (Settings → Secrets and variables → Actions) нужно один раз создать четыре Repository secrets:

- ANDROID_KEYSTORE_BASE64 — содержимое keystore в Base64 (без переносов строк).
- ANDROID_KEYSTORE_PASSWORD — пароль хранилища.
- ANDROID_KEY_ALIAS — alias ключа.
- ANDROID_KEY_PASSWORD — пароль ключа.

Keystore не хранить в Git и не отправлять в чат. Сохранить резервную копию keystore и пароли в надёжном месте: без того же ключа нельзя выпускать совместимые обновления уже установленного приложения.

После настройки workflow собирает release APK, проверяет подпись через apksigner и публикует APK вместе с SHA-256 как Actions artifact. Если secrets не настроены, workflow намеренно завершится ошибкой и не выдаст неподписанный APK за релиз.
