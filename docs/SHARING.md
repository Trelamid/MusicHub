# Обмен треками и App Links

MusicHub передаёт только идентификатор ролика и, при отправке сообщения, публичные название и автора. Нет передачи аудиофайлов, токенов YouTube, локальных путей или URL аудиопотока.

## В приложении

Откройте плеер и нажмите кнопку рядом с названием трека. В нижней панели доступны Telegram, WhatsApp, копирование ссылки и «Ещё» (системное меню Android). Если нужного мессенджера нет, открывается системное меню. В исходном YouTube можно выбрать «Поделиться» → MusicHub. Обработчик принимает текстовые ссылки на отдельные видео youtube.com, music.youtube.com, youtu.be и MusicHub; плейлисты и прочие адреса не распознаются. При открытии ссылки сперва проверяется локальный сохранённый файл, затем при необходимости загружаются метаданные, и вызывается существующий аудиоплеер.

## Открытие обычных ссылок YouTube (v0.2.15)

1. В MusicHub откройте «Настройки → Открытие ссылок → Открывать ссылки YouTube».
2. На Android 12+ включите Open supported links («Открывать поддерживаемые ссылки») и в списке добавьте `youtube.com`, `www.youtube.com`, `m.youtube.com`, `music.youtube.com`, `youtu.be`.
3. Если Android не даёт выбрать домен, откройте системные настройки приложений YouTube и YouTube Music, отключите у них открытие соответствующих ссылок и вернитесь к MusicHub. Для отмены настройки снимите выбор доменов у MusicHub и при необходимости верните его прежнему приложению.
4. На Android 8–11 кнопка открывает сведения о MusicHub; выбор обработчика выполняется средствами ОС (в том числе диалогом выбора приложения). Названия пунктов зависят от прошивки.

Поддерживаются отдельные видео `/watch?v=VIDEO_ID`, короткие ссылки `youtu.be/VIDEO_ID`, `/shorts/VIDEO_ID` и `/live/VIDEO_ID` (воспроизведение зависит от доступности аудио существующему резолверу). Ссылки на канал, главную страницу или плейлист без идентификатора видео не принимаются. Ссылка `watch?v=...&list=...` открывает указанный трек, не импортирует плейлист. Обработчик не принимает посторонние домены или авторизационные URL. Google-аккаунт для этой функции не нужен.

MusicHub не владеет доменами YouTube и не может подтвердить для них Digital Asset Links. Фильтры YouTube отдельно объявлены без автоматической проверки; прежний фильтр собственного домена Pages сохранён. Android 12+ требует явного выбора доменов пользователем. На Android 8–11 наличие неподтверждённых хостов может влиять на автоматическую верификацию собственного домена; ручной выбор и кнопка открытия со страницы остаются резервными вариантами. Встроенные браузеры и приложения, напрямую вызывающие YouTube, могут игнорировать системный выбор. Подтверждение фактического поведения требует проверки на устройстве.

Проверка после выбора доменов (без явного имени пакета, чтобы проверить именно системную маршрутизацию):

```sh
adb shell pm get-app-links --user cur com.musichub
adb shell am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d 'https://youtu.be/dQw4w9WgXcQ'
adb shell am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d 'https://www.youtube.com/watch?v=dQw4w9WgXcQ'
```

[Документация Android о ручной привязке доменов](https://developer.android.com/training/app-links/verify-applinks#request-domain-approval).

## Production: Cloudflare Pages

Сайт размещён владельцем на Cloudflare Pages (Direct Upload). Панель Cloudflare подтвердила успешный deployment. Единственный production-хост: [musichub-app.pages.dev](https://musichub-app.pages.dev/). Отдельный сервер и база данных не нужны.

Начиная с v0.2.14 сборки используют только этот хост. Пример ссылки: https://musichub-app.pages.dev/track/?v=dQw4w9WgXcQ. Копирование и отправка через мессенджеры используют HTTPS. Если приложение установлено и система подтвердила App Links, ссылка открывает нужный трек в MusicHub. Иначе браузер показывает страницу с кнопкой «Открыть в MusicHub», загрузкой APK и резервной ссылкой YouTube. После установки необходимо повторно открыть исходную ссылку; deferred deep links не реализованы.

### Скачивание актуального APK

Кнопки на главной странице и странице трека ведут на `/MusicHub.apk`. Файл `web/_redirects` перенаправляет HTTP 302 на https://github.com/Trelamid/MusicHub/releases/latest/download/MusicHub.apk. Каждый публичный стабильный GitHub Release должен содержать проверенный подписанный asset с именем `MusicHub.apk` и быть отмечен Latest. Команда `make release` сразу создаёт файл `app/build/outputs/signed/MusicHub.apk`. При смене релиза сайт обновлять не нужно. Если asset отсутствует в Latest, ссылка вернёт 404. См. [порядок публикации](RELEASE.md).

### Обновление сайта

В Cloudflare Dashboard → Workers & Pages → musichub-app → Create a new deployment загрузите содержимое `web/` в корне архива (включая `.well-known`, `_headers` и `_redirects`). Выберите production deployment.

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

Используйте тот же релизный ключ, что при подписании v0.2.11. `web/.well-known/assetlinks.json` содержит его публичный SHA-256 отпечаток (не закрытый ключ). Файл из подготовленного ZIP проверен локально и соответствует этому сертификату. Debug APK обычно подписан другим ключом, поэтому автоматическая маршрутизация HTTPS может не подтверждаться: для такого APK используйте кнопку на странице или собственную схему MusicHub.

Хост фиксирован в сборке. Старый Workers-хост больше не поддерживается, переопределения через переменные окружения и Gradle properties удалены. Кнопка на странице использует собственную URI-схему `musichub://track/VIDEO_ID`; входящие ссылки YouTube продолжают работать.

### Проверка публичного хоста

```bash
curl -i 'https://musichub-app.pages.dev/.well-known/assetlinks.json'
curl -i 'https://musichub-app.pages.dev/track/?v=dQw4w9WgXcQ'
curl -I 'https://musichub-app.pages.dev/MusicHub.apk'
```

Для JSON требуется HTTP 200, `Content-Type: application/json`, корректный TLS, без перенаправлений, с пакетом `com.musichub` и отпечатком фактического сертификата подписанного APK. Страница трека должна отображать кнопки открытия и скачивания. При смене ключа обновите JSON. Не загружайте в Cloudflare закрытые ключи и APK signing passwords.

Deployment подтверждён скриншотом Cloudflare. Независимая HTTP-проверка нового хоста из среды разработки не завершена: инструмент проверки не смог открыть URL. Подтверждение Android App Links и установка нового APK на устройстве ещё обязательны.

Документация Cloudflare: https://developers.cloudflare.com/pages/get-started/direct-upload/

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
adb shell am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d 'https://musichub-app.pages.dev/track/?v=dQw4w9WgXcQ'
```

Проверьте холодный/тёплый запуск, замену предыдущей ожидающей ссылки новой, локальный трек в авиарежиме, недоступное видео, Telegram/WhatsApp и их отсутствие, ссылку с неверным ID, поворот экрана, отсутствие повторного запуска уже обработанного intent. На устройстве без MusicHub проверьте страницу и скачивание релиза. Android App Links требуют подтверждения домена системой; настройки пользователя и встроенные браузеры мессенджеров могут влиять на маршрутизацию.

Официальная документация: https://developer.android.com/training/app-links/configure-assetlinks
