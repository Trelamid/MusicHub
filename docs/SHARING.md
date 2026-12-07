# Обмен треками и App Links

MusicHub передаёт только идентификатор ролика и, при отправке сообщения, публичные название и автора. Нет передачи аудиофайлов, токенов YouTube, локальных путей или URL аудиопотока.

## В приложении

Откройте плеер и нажмите кнопку рядом с названием трека. В нижней панели доступны Telegram, WhatsApp, копирование ссылки и «Ещё» (системное меню Android). Если нужного мессенджера нет, открывается системное меню. В исходном YouTube можно выбрать «Поделиться» → MusicHub. Обработчик принимает текстовые ссылки на отдельные видео youtube.com, youtu.be и MusicHub; плейлисты и прочие адреса не распознаются. При открытии ссылки сперва проверяется локальный сохранённый файл, затем при необходимости загружаются метаданные, и вызывается существующий аудиоплеер.

## Production: Cloudflare Workers Static Assets

Сайт размещён владельцем на Cloudflare Workers со статическими файлами. В панели управления показан успешный deployment (Ready), production-хост: [musichub.6969inot69.workers.dev](https://musichub.6969inot69.workers.dev/). Cloudflare указывает, что запросы к Workers, обслуживающим только статические файлы, бесплатны. Отдельный домен, Workers Functions, сервер и база данных не нужны.

Сборка v0.2.13 по умолчанию использует этот хост. Пример ссылки: https://musichub.6969inot69.workers.dev/track/?v=dQw4w9WgXcQ. Копирование и отправка через мессенджеры используют HTTPS. Если приложение установлено и система подтвердила App Links, ссылка открывает нужный трек в MusicHub. Иначе браузер показывает страницу с кнопкой «Открыть в MusicHub», загрузкой APK и резервной ссылкой YouTube. После установки необходимо повторно открыть исходную ссылку; deferred deep links не реализованы.

### Обновление сайта

В Cloudflare Dashboard → Workers & Pages → musichub → New deployment загрузите содержимое `web/` в корне архива (включая `.well-known` и `_headers`). Assets directory: `/`, HTML handling: `auto-trailing-slash`, Not found handling: `none`.

Сборка ZIP (macOS/Linux, Python 3):

```bash
python3 -c 'from pathlib import Path; from zipfile import ZipFile, ZIP_DEFLATED; root=Path("web"); z=ZipFile("MusicHub-Cloudflare-Pages.zip", "w", ZIP_DEFLATED); [z.write(p, p.relative_to(root)) for p in sorted(root.rglob("*")) if p.is_file()]; z.close()'
```

`_headers` задаёт безопасные заголовки статических страниц и JSON-подтверждения. Не используйте preview URL или чужие домены.

### Сборка приложения

```bash
git pull --ff-only
make release
```

Используйте тот же релизный ключ, что при подписании v0.2.11. `web/.well-known/assetlinks.json` содержит его публичный SHA-256 отпечаток (не закрытый ключ). Файл из подготовленного ZIP проверен локально и соответствует этому сертификату. Debug APK обычно подписан другим ключом, поэтому автоматическая маршрутизация HTTPS может не подтверждаться: для такого APK используйте кнопку на странице, собственную схему MusicHub или отдельный тестовый домен.

Хост можно переопределить через `MUSICHUB_LINK_HOST` или Gradle `-PmusichubLinkHost=...`. Явное пустое значение (например, `MUSICHUB_LINK_HOST= make run`) отключает App Links и возвращает `musichub://track/VIDEO_ID` с публичной ссылкой YouTube в отправляемом сообщении.

### Проверка публичного хоста

```bash
curl -i 'https://musichub.6969inot69.workers.dev/.well-known/assetlinks.json'
curl -i 'https://musichub.6969inot69.workers.dev/track/?v=dQw4w9WgXcQ'
```

Для JSON требуется HTTP 200, `Content-Type: application/json`, корректный TLS, без перенаправлений, с пакетом `com.musichub` и отпечатком фактического сертификата подписанного APK. Страница трека должна отображать кнопки открытия и скачивания. При смене ключа обновите JSON. Не загружайте в Cloudflare закрытые ключи и APK signing passwords.

Deployment подтверждён скриншотом Cloudflare. Независимая HTTP/DNS-проверка из среды разработки не выполнена: адрес не разрешается в этой среде. Подтверждение Android App Links и установка нового APK на устройстве ещё обязательны.

Документация Cloudflare: https://developers.cloudflare.com/workers/static-assets/

## Проверка

```sh
make check
node scripts/test_track_landing.js
adb shell am start -a android.intent.action.VIEW -d 'musichub://track/dQw4w9WgXcQ' com.musichub
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://youtu.be/dQw4w9WgXcQ' com.musichub
```

На Android 12+ после установки подписанного APK с настроенным хостом:

```sh
adb shell pm verify-app-links --re-verify com.musichub
adb shell pm get-app-links com.musichub
adb shell am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d 'https://musichub.6969inot69.workers.dev/track/?v=dQw4w9WgXcQ'
```

Проверьте холодный/тёплый запуск, замену предыдущей ожидающей ссылки новой, локальный трек в авиарежиме, недоступное видео, Telegram/WhatsApp и их отсутствие, ссылку с неверным ID, поворот экрана, отсутствие повторного запуска уже обработанного intent. На устройстве без MusicHub проверьте страницу и скачивание релиза. Android App Links требуют подтверждения домена системой; настройки пользователя и встроенные браузеры мессенджеров могут влиять на маршрутизацию.

Официальная документация: https://developer.android.com/training/app-links/configure-assetlinks
