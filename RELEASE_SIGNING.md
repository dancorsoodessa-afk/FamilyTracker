# Подпись релизного APK

Релизная сборка запускается вручную через GitHub Actions → Signed Android Release → Run workflow либо тегом вида v0.2.1.

В настройках репозитория (Settings → Secrets and variables → Actions) нужно один раз создать четыре Repository secrets:

- ANDROID_KEYSTORE_BASE64 — содержимое keystore в Base64 (без переносов строк).
- ANDROID_KEYSTORE_PASSWORD — пароль хранилища.
- ANDROID_KEY_ALIAS — alias ключа.
- ANDROID_KEY_PASSWORD — пароль ключа.

Keystore не хранить в Git и не отправлять в чат. Сохранить резервную копию keystore и пароли в надёжном месте: без того же ключа нельзя выпускать совместимые обновления уже установленного приложения.

После настройки workflow собирает release APK и AAB, проверяет подпись через apksigner/jarsigner, сохраняет SHA-256 сертификата подписи и APK. Перед следующей публикацией workflow сравнивает сертификат с предыдущим релизом и запрещает смену ключа, а также требует увеличения versionCode. Если secrets не настроены, workflow завершится ошибкой и не выдаст неподписанный APK за релиз.
