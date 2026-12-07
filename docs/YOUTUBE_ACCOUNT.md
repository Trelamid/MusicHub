# Подключение Google-аккаунта для YouTube

С версии 0.2.14 MusicHub не запрашивает файл с cookies. Кнопка на пустом поиске или в настройках запускает системный выбор Google-аккаунта Android и официальное окно предоставления доступа. Можно выбрать аккаунт, уже используемый приложением YouTube на этом устройстве. Пароли вводятся только в системном интерфейсе Google, если он этого требует.

## Что доступно

YouTube Data API v3, scope https://www.googleapis.com/auth/youtube.readonly, запрос videos.list с myRating=like. До 50 понравившихся публичных видео с ненулевой длительностью; приватные видео и прямые эфиры исключаются. Это список понравившихся, а не рекомендации главной страницы. Официальный API не предоставляет персональную главную ленту или историю просмотров; передача сессии другого приложения не поддерживается. Не выполняется получение cookies.

Google Play Services управляет авторизацией. MusicHub хранит только выбранное имя аккаунта в приватных настройках (системное резервное копирование приложения выключено); краткоживущий access token используется в памяти только для youtube.googleapis.com. Токен не передаётся в поисковик, загрузчик, Media3, логи, архив медиатеки или внешний сервер. Данные API не сохраняются в отдельный кэш. Старый локальный файл cookie-сессии удаляется без чтения. Отвязка удаляет локальную привязку и запрашивает отзыв разрешения Google. При отказе доступ можно отозвать в https://myaccount.google.com/connections.

## Однократная настройка владельцем

1. Открыть Google Cloud Console (https://console.cloud.google.com/), выбрать или создать проект.
2. Включить YouTube Data API v3.
3. Настроить Google Auth Platform (Branding, Audience, Data Access), указать разрешение youtube.readonly, при тестовом режиме добавить Google-аккаунт в Test users.
4. Создать OAuth Client ID типа Android: package name com.musichub, SHA-1 именно сертификата, которым подписан устанавливаемый APK. Debug и release могут требовать отдельных Android-клиентов. Не размещать секреты или ключ подписи в репозитории.
5. Для релизного сертификата получить SHA-1 командой (пароль вводится локально по запросу):

```bash
keytool -list -v -keystore "$HOME/MusicHub-release.jks" -alias musichub
```

6. Собрать make release, установить подписанный APK, проверить подключение на тестовом аккаунте, получение понравившихся, отмену согласия, повторный вход, перезапуск, отзыв доступа. Устройство должно иметь доступные Google Play Services. Без настройки OAuth подключение может возвращать ошибку конфигурации.

Публикация для внешних пользователей может потребовать проверки OAuth-приложения и соответствия политикам YouTube API Services. В частности, наличие аудиоплеера и офлайн-сохранения требует отдельной проверки условий API и прав на контент. Факт добавления OAuth-кода не означает одобрения Google.

Документация: https://developer.android.com/identity/authorization ; https://developers.google.com/youtube/v3/docs/videos/list ; https://developers.google.com/youtube/v3/docs/activities/list .


## Если привязка не работает

Кнопка «Привязать аккаунт Google» не создаёт OAuth-клиент автоматически. Один раз настройте проект в [Google Cloud](https://console.cloud.google.com/), включите [YouTube Data API v3](https://console.cloud.google.com/apis/library/youtube.googleapis.com), создайте Android OAuth client на странице [Clients](https://console.cloud.google.com/auth/clients), укажите `com.musichub` и SHA-1 сертификата **установленного APK** (не SHA-256 из assetlinks.json). Для Testing добавьте аккаунт в [Audience → Test users](https://console.cloud.google.com/auth/audience). После настройки повторите вход; для одной лишь серверной настройки пересборка APK не требуется.

Экспорт диагностики фиксирует этапы `youtube.account.*`, числовые коды Google, состояние Play Services, HTTP-статусы и только разрешённые машинные причины API. Код 10 указывает на конфигурацию приложения; HTTP 403 с SERVICE_DISABLED/accessNotConfigured — на проблему доступности API для проекта; HTTP 401 — на отказ авторизации. Не передавайте пароли, access token, cookies или закрытый ключ. Отдельные ошибки доступны в интерфейсе. Отсутствие событий в старом логе не подтверждает конкретную причину.

## Branding и публикация OAuth

После развёртывания обновлённого каталога `web/` на Cloudflare Pages укажите в Google Auth Platform → Branding:

- Application home page: https://musichub-app.pages.dev/
- Application privacy policy link: https://musichub-app.pages.dev/privacy/
- Application terms of service link: https://musichub-app.pages.dev/terms/
- Authorized domains: musichub-app.pages.dev, если Google принимает этот домен; при требовании подтверждения владения используйте Google Search Console. Если сервисный домен не принимается или не может быть подтверждён, потребуется собственный домен.

Контакт в документах взят из указанной владельцем конфигурации Branding: buildarforai@gmail.com. Владелец должен проверить текст и контакт перед публикацией. Страницы описывают текущее поведение, а не утверждают прохождение проверки. Для публичной верификации отдельно необходимы проверка соответствия YouTube API Services Developer Policies (включая использование аудио, фоновое воспроизведение и скачивание), проверка согласия с политикой и её доступности непосредственно в приложении, удаления и обновления данных API при отзыве разрешений и сроков хранения. Текущая публикация страниц не закрывает эти требования и не гарантирует одобрение.
