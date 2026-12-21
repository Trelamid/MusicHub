# MusicHub — релизный APK для RuStore

[← На главную](../README.md)

Инструкция для macOS/Linux. Команда `make release` использует существующий механизм подготовки JDK/SDK/Gradle, запускает тесты и Android Lint, собирает release APK, выравнивает, подписывает и проверяет его официальными SDK Build Tools. Пароли вводятся интерактивно; ключ не создаётся и не заменяется автоматически.

Если ключ уже создан по инструкции ниже, достаточно `git pull --ff-only && make release`. Готовый файл всегда имеет одинаковое имя: `app/build/outputs/signed/MusicHub.apk`.

## 1. Подготовка окружения

В корне MusicHub:

```bash
git pull --ff-only
make setup
make plan
```

В выводе `make plan` найдите JDK 17, Android SDK и Gradle. Подставьте фактические пути (они могут вести в Unity, Android Studio или локальный кэш):

```bash
export JAVA_HOME="/path/to/jdk17"
export ANDROID_HOME="/path/to/android/sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
BT="$ANDROID_HOME/build-tools/35.0.0"
GRADLE="./gradlew"
```

Если установленный Gradle 8.13 найден в другом месте, вместо `./gradlew` можно присвоить `GRADLE` абсолютный путь к исполняемому файлу из `make plan`. `local.properties` не должен указывать на конфликтующий SDK.

## 2. Создание ключа — только для первого релиза

Если ключ уже существует, используйте его и пропустите генерацию. Не заменяйте существующий ключ.

```bash
KEYSTORE="$HOME/MusicHub-release.jks"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storetype JKS \
    -alias musichub \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000
fi
```

Введите пароли интерактивно. Храните файл ключа и резервную копию вне репозитория. Не помещайте пароли в командную строку, историю терминала или Git. Если ранее использовали другой alias/путь, примените именно его при подписи.

## 3. Автоматическая сборка

```bash
make release
```

Для полностью подготовленного окружения: `make release OFFLINE=1`. Для существующего ключа по другому пути:

```bash
make release RELEASE_KEYSTORE="$HOME/path/to/key.jks" RELEASE_KEY_ALIAS=my-alias
```

Команда останавливается при ошибке тестов, сборки, подписи или проверки; предыдущий проверенный APK не заменяется при неуспешной подписи. Проверяйте успешный код завершения текущего запуска перед публикацией. Она не устанавливает APK и не публикует его автоматически.

### Локальная сборка и установка без ввода пароля

Создайте файл `.env` в корне проекта (он исключён из Git):

```bash
RELEASE_KEYSTORE_PASSWORD='your-keystore-password'
# Только если пароль ключа отличается от пароля хранилища:
# RELEASE_KEY_PASSWORD='your-key-password'
```

Используйте синтаксис Bash для значений с кавычками и специальными символами. Ограничьте доступ командой `chmod 600 .env`. Пароли передаются `apksigner` через переменные окружения только при подписи.

```bash
make release install
```

При отсутствии пароля в `.env` сохраняется интерактивный ввод. Этот режим не создаёт патчи или `update.json` и не публикует релиз. Обычный `make release` по-прежнему запрашивает пароль вручную.

Если команда успешно завершилась, переходите к проверке на устройстве (шаг 5). Ниже сохранён ручной вариант сборки и подписи.

### Ручная сборка

Версии задаются в [app/build.gradle.kts](../app/build.gradle.kts): `versionName`, `versionCode`, `applicationId`. Увеличивайте код версии при каждой новой публикации.

```bash
make check && "$GRADLE" :app:assembleRelease
```

При полностью подготовленном окружении можно вызвать `make check OFFLINE=1`, а Gradle — с `--offline -Pandroid.builder.sdkDownload=false -Porg.gradle.java.installations.auto-download=false`.

Неподписанный APK: `app/build/outputs/apk/release/app-release-unsigned.apk`.

## 4. Выравнивание, подпись и проверка

В том же терминале с установленными переменными:

```bash
KEYSTORE="$HOME/MusicHub-release.jks"
ALIAS="musichub"
VERSION=$(sed -n 's/^[[:space:]]*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts)
OUT="app/build/outputs/signed"
UNSIGNED="app/build/outputs/apk/release/app-release-unsigned.apk"
APK="$OUT/MusicHub.apk"

(
  set -e
  mkdir -p "$OUT"
  WORK=$(mktemp -d "$OUT/.sign.XXXXXX")
  trap 'rm -rf -- "$WORK"' EXIT
  "$BT/zipalign" -P 16 -f 4 "$UNSIGNED" "$WORK/aligned.apk"
  "$BT/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$ALIAS" \
    --out "$WORK/signed.apk" "$WORK/aligned.apk"
  test -s "$WORK/signed.apk"
  "$BT/apksigner" verify --verbose --print-certs "$WORK/signed.apk"
  "$BT/zipalign" -c -P 16 -v 4 "$WORK/signed.apk"
  mv -f "$WORK/signed.apk" "$APK"
  printf 'Release APK: %s\n' "$APK"
)
```

Пароль вводится по запросу. Результат: `app/build/outputs/signed/MusicHub.apk` для текущей версии исходников. Промежуточные сборки находятся в игнорируемой Git папке `build`. Не изменяйте APK после подписания.

На macOS откройте папку: `open app/build/outputs/signed`.

## 5. Проверка на устройстве

```bash
make install APK=app/build/outputs/signed/MusicHub.apk
```

Если ранее установлена debug-сборка, подписанная другим ключом, Android не разрешит обновить её этим APK. Используйте отдельное тестовое устройство либо заранее учтите потерю локальных файлов и настроек при удалении прежней сборки. Не удаляйте приложение автоматически.

Перед публикацией проверьте поиск, воспроизведение онлайн/офлайн, скачивание разрешённого аудио, перемотку, работу в фоне, обе темы, уведомления и восстановление состояния. Проверьте подписанный APK, а не только debug-сборку.

## 6. GitHub Release

Начиная с v0.2.16 `make release` формирует подписанный APK, `update.json` и до трёх подходящих патчей. Требуется Python 3.9+. После проверки APK на устройстве выполните `make publish` (GitHub CLI должен быть установлен и авторизован). Команда проверяет метаданные, хеши файлов, чистоту исходников, commit и отпечаток сертификата перед загрузкой. Подробнее: [система обновлений](UPDATES.md).

После проверки подписанного APK создайте черновик в [GitHub Releases](https://github.com/Trelamid/MusicHub/releases/new). Укажите тег фактической версии, точный commit, из которого собран APK, название и актуальные release notes. Перед публикацией v0.2.17 проверьте Android-сборку, авторизованную ленту InnerTube, резервное копирование, обмен треками, прямое открытие ссылок YouTube и встроенную проверку обновлений. Используйте прежний релизный сертификат.

**Обязательное имя прикреплённого файла каждого публичного стабильного релиза: `MusicHub.apk`.** Команда `make release` сразу создаёт `app/build/outputs/signed/MusicHub.apk`; переименование и отдельная копия не нужны. Номер версии остаётся внутри APK и в теге GitHub. Следующая успешная сборка заменяет предыдущий файл, неуспешная оставляет его без изменений.

```bash
VERSION=$(sed -n 's/^[[:space:]]*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts)
OUT=app/build/outputs/signed
test -s "$OUT/MusicHub.apk"
```

При ручной публикации прикрепите `MusicHub.apk`, `update.json` и только патчи, перечисленные в метаданных. Проверьте файлы и только затем опубликуйте релиз как Latest. Не создавайте второй релиз с тем же тегом. Рекомендованный автоматический способ:

```bash
make publish
```

Команда берёт описание из CHANGELOG.md и публикует стабильный релиз как Latest. При ручной публикации укажите актуальные release notes и не помечайте стабильный релиз как prerelease.

Постоянные адреса скачивания:

- https://musichub-app.pages.dev/MusicHub.apk — Cloudflare Pages, HTTP 302 на GitHub.
- https://github.com/Trelamid/MusicHub/releases/latest/download/MusicHub.apk — GitHub Latest Release.

При публикации нового Latest с файлом того же имени сайт автоматически начнёт выдавать новую версию. Не требуется хранить APK в Cloudflare, менять сайт или повторно развёртывать его. Если в Latest отсутствует `MusicHub.apk`, скачивание вернёт 404.

При переходе на это соглашение ранее опубликованный v0.2.11 имел asset `MusicHub-v0.2.10.apk` (внутренняя версия 0.2.11, versionCode 16, [SHA-256](releases/v0.2.11.sha256)). Владелец может один раз переименовать этот asset через GitHub Releases или GitHub CLI (`gh api -X PATCH repos/Trelamid/MusicHub/releases/assets/838888140 -f name=MusicHub.apk`), если он всё ещё Latest. Переименование не изменяет подписанные байты, но старый прямой URL перестанет работать.

## 7. RuStore

1. Откройте [RuStore Консоль](https://console.rustore.ru/), создайте или выберите приложение.
2. Загрузите подписанный `MusicHub.apk`, дождитесь проверки файла.
3. Заполните название, описание, иконку, актуальные скриншоты приложения, информацию о данных и разрешениях, контакты и изменения версии.
4. Проверьте соответствие требованиям магазина и отправьте версию на модерацию.

Следующий релиз должен иметь тот же package ID и совместимую подпись, а `versionCode` — больше опубликованного. Проверьте уникальность идентификатора пакета для первого релиза. Не загружайте отладочную сборку, ключ или выровненный, но неподписанный файл.

Перед коммерческим или публичным распространением необходимо проверить лицензионные обязательства NewPipeExtractor, условия использования YouTube и права на контент. Наличие функции сохранения аудио может повлиять на модерацию; одобрение магазина не гарантируется.

Официальная документация: [сборка из командной строки](https://developer.android.com/build/building-cmdline), [apksigner](https://developer.android.com/tools/apksigner), [zipalign](https://developer.android.com/tools/zipalign), [публикация в RuStore](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication), [подпись APK в RuStore](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication/apk-signature).
