# MusicHub — релизный APK для RuStore

[← На главную](../README.md)

Инструкция для macOS/Linux. Команда `make release` использует существующий механизм подготовки JDK/SDK/Gradle, запускает тесты и Android Lint, собирает release APK, выравнивает, подписывает и проверяет его официальными SDK Build Tools. Пароли вводятся интерактивно; ключ не создаётся и не заменяется автоматически.

Если ключ уже создан по инструкции ниже, достаточно `git pull --ff-only && make release`. Готовый файл текущей версии исходников: `app/build/outputs/signed/MusicHub-v0.2.13.apk`.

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
ALIGNED="$OUT/app-release-aligned.apk"
APK="$OUT/MusicHub-v$VERSION.apk"

mkdir -p "$OUT"
"$BT/zipalign" -P 16 -f 4 "$UNSIGNED" "$ALIGNED" &&
"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$ALIAS" \
  --out "$APK" "$ALIGNED" &&
"$BT/apksigner" verify --verbose --print-certs "$APK" &&
"$BT/zipalign" -c -P 16 -v 4 "$APK" &&
printf 'Release APK: %s\n' "$APK"
```

Пароль вводится по запросу. Результат: `app/build/outputs/signed/MusicHub-v0.2.13.apk` для текущей версии исходников. Промежуточные сборки находятся в игнорируемой Git папке `build`. Не изменяйте APK после подписания.

На macOS откройте папку: `open app/build/outputs/signed`.

## 5. Проверка на устройстве

```bash
make install APK=app/build/outputs/signed/MusicHub-v0.2.13.apk
```

Если ранее установлена debug-сборка, подписанная другим ключом, Android не разрешит обновить её этим APK. Используйте отдельное тестовое устройство либо заранее учтите потерю локальных файлов и настроек при удалении прежней сборки. Не удаляйте приложение автоматически.

Перед публикацией проверьте поиск, воспроизведение онлайн/офлайн, скачивание разрешённого аудио, перемотку, работу в фоне, обе темы, уведомления и восстановление состояния. Проверьте подписанный APK, а не только debug-сборку.

## 6. GitHub Release

Пример ниже относится к ранее предоставленному APK v0.2.11. Для новых версий используйте фактические versionName/versionCode, соответствующий APK и актуальные release notes. Перед публикацией v0.2.13 проверьте Android-сборку, экспериментальные рекомендации и обмен треками. Production-хост `musichub.6969inot69.workers.dev` задан по умолчанию; используйте прежний сертификат подписи для App Links. См. [проверку Cloudflare и App Links](SHARING.md).

Предоставленный разработчиком APK с именем `MusicHub-v0.2.10.apk` фактически имеет versionName 0.2.11 и versionCode 16. Для публикации переименуйте его в `MusicHub-v0.2.11.apk` без изменения содержимого и сверьте [SHA-256](releases/v0.2.11.sha256).

После проверки подписанного APK создайте релиз в [GitHub Releases](https://github.com/Trelamid/MusicHub/releases/new). Выберите тег `v0.2.11`, укажите commit, из которого собран APK, название `MusicHub v0.2.11`, добавьте содержимое [RELEASE_NOTES.md](RELEASE_NOTES.md) и прикрепите проверенный APK. Сначала сохраните черновик. Не считайте совпадение номера версии доказательством точного исходного commit.

Альтернативно, при наличии установленного и авторизованного GitHub CLI (`gh auth login`), из чистой рабочей копии с тем же commit, из которого собран APK:

```bash
gh release create v0.2.11 app/build/outputs/signed/MusicHub-v0.2.11.apk \
  --target "$(git rev-parse HEAD)" \
  --title "MusicHub v0.2.11" \
  --notes-file docs/RELEASE_NOTES.md --draft
```

Проверьте черновик и опубликуйте его через интерфейс GitHub. Не создавайте второй релиз с существующим тегом. Пока репозиторий закрытый, APK в GitHub Releases доступен только пользователям с доступом к нему. Для публичного распространения отдельно проверьте лицензионные условия.

## 7. RuStore

1. Откройте [RuStore Консоль](https://console.rustore.ru/), создайте или выберите приложение.
2. Загрузите подписанный `MusicHub-v…apk`, дождитесь проверки файла.
3. Заполните название, описание, иконку, актуальные скриншоты приложения, информацию о данных и разрешениях, контакты и изменения версии.
4. Проверьте соответствие требованиям магазина и отправьте версию на модерацию.

Следующий релиз должен иметь тот же package ID и совместимую подпись, а `versionCode` — больше опубликованного. Проверьте уникальность идентификатора пакета для первого релиза. Не загружайте отладочную сборку, ключ или выровненный, но неподписанный файл.

Перед коммерческим или публичным распространением необходимо проверить лицензионные обязательства NewPipeExtractor, условия использования YouTube и права на контент. Наличие функции сохранения аудио может повлиять на модерацию; одобрение магазина не гарантируется.

Официальная документация: [сборка из командной строки](https://developer.android.com/build/building-cmdline), [apksigner](https://developer.android.com/tools/apksigner), [zipalign](https://developer.android.com/tools/zipalign), [публикация в RuStore](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication), [подпись APK в RuStore](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication/apk-signature).
