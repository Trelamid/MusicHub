[Русский](RELEASE.md) | **English**

# MusicHub — release APK for RuStore

[← Back to main page](../README.en.md)

Instructions for macOS/Linux. The `make release` command uses the existing JDK/SDK/Gradle setup mechanism, runs the tests and Android Lint, builds the release APK, then aligns, signs and verifies it with the official SDK Build Tools. Passwords are entered interactively; the key is never created or replaced automatically.

If the key has already been created following the instructions below, `git pull --ff-only && make release` is all you need. Output file: `app/build/outputs/signed/MusicHub-v0.2.11.apk`.

## 1. Setting up the environment

In the MusicHub root:

```bash
git pull --ff-only
make setup
make plan
```

In the `make plan` output, find JDK 17, the Android SDK and Gradle. Substitute the actual paths (they may point into Unity, Android Studio or a local cache):

```bash
export JAVA_HOME="/path/to/jdk17"
export ANDROID_HOME="/path/to/android/sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
BT="$ANDROID_HOME/build-tools/35.0.0"
GRADLE="./gradlew"
```

If an installed Gradle 8.13 is found elsewhere, you can set `GRADLE` to the absolute path of the executable from `make plan` instead of `./gradlew`. `local.properties` must not point to a conflicting SDK.

## 2. Creating the key — first release only

If the key already exists, use it and skip generation. Do not replace an existing key.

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

Enter the passwords interactively. Keep the key file and its backup outside the repository. Do not put passwords on the command line, in the terminal history or in Git. If you previously used a different alias/path, use exactly that one when signing.

## 3. Automated build

```bash
make release
```

For a fully prepared environment: `make release OFFLINE=1`. For an existing key at a different path:

```bash
make release RELEASE_KEYSTORE="$HOME/path/to/key.jks" RELEASE_KEY_ALIAS=my-alias
```

The command stops if tests, the build, signing or verification fail; the previously verified APK is not replaced if signing fails. Check that the current run exited successfully before publishing. The command does not install or publish the APK automatically.

If the command completed successfully, go on to testing on a device (step 5). The manual build and signing procedure is kept below.

### Manual build

Versions are set in [app/build.gradle.kts](../app/build.gradle.kts): `versionName`, `versionCode`, `applicationId`. Increase the version code for every new release.

```bash
make check && "$GRADLE" :app:assembleRelease
```

With a fully prepared environment you can run `make check OFFLINE=1`, and Gradle with `--offline -Pandroid.builder.sdkDownload=false -Porg.gradle.java.installations.auto-download=false`.

Unsigned APK: `app/build/outputs/apk/release/app-release-unsigned.apk`.

## 4. Alignment, signing and verification

In the same terminal with the variables set:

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

The password is entered when prompted. Result: `app/build/outputs/signed/MusicHub-v0.2.11.apk` for the current version. Intermediate builds are in the Git-ignored `build` folder. Do not modify the APK after signing.

On macOS, open the folder: `open app/build/outputs/signed`.

## 5. Testing on a device

```bash
make install APK=app/build/outputs/signed/MusicHub-v0.2.11.apk
```

If a debug build signed with a different key is already installed, Android will not allow it to be updated with this APK. Use a separate test device, or be aware beforehand that uninstalling the previous build will lose local files and settings. Do not uninstall the app automatically.

Before publishing, test search, online/offline playback, downloading permitted audio, seeking, background playback, both themes, notifications and state restoration. Test the signed APK, not just the debug build.

## 6. GitHub Release

The developer-provided APK named `MusicHub-v0.2.10.apk` actually has versionName 0.2.11 and versionCode 16. For publishing, rename it to `MusicHub-v0.2.11.apk` without changing its contents and verify the [SHA-256](releases/v0.2.11.sha256).

After verifying the signed APK, create a release on [GitHub Releases](https://github.com/Trelamid/MusicHub/releases/new). Select the tag `v0.2.11`, specify the commit the APK was built from, set the title `MusicHub v0.2.11`, add the contents of [RELEASE_NOTES.md](RELEASE_NOTES.md) (English translation: [RELEASE_NOTES.en.md](RELEASE_NOTES.en.md)) and attach the verified APK. Save it as a draft first. Do not treat a matching version number as proof of the exact source commit.

Alternatively, if the GitHub CLI is installed and authenticated (`gh auth login`), from a clean working copy at the same commit the APK was built from:

```bash
gh release create v0.2.11 app/build/outputs/signed/MusicHub-v0.2.11.apk \
  --target "$(git rev-parse HEAD)" \
  --title "MusicHub v0.2.11" \
  --notes-file docs/RELEASE_NOTES.md --draft
```

Review the draft and publish it via the GitHub web interface. Do not create a second release with an existing tag. While the repository is private, the APK in GitHub Releases is available only to users with access to it. For public distribution, check the license terms separately.

## 7. RuStore

1. Open the [RuStore Console](https://console.rustore.ru/), create or select the app.
2. Upload the signed `MusicHub-v…apk` and wait for the file check to complete.
3. Fill in the name, description, icon, up-to-date app screenshots, data and permissions information, contacts and version changes.
4. Check compliance with the store's requirements and submit the version for moderation.

The next release must have the same package ID and a compatible signature, and a `versionCode` greater than the published one. For the first release, make sure the package ID is unique. Do not upload a debug build, the key, or an aligned but unsigned file.

Before commercial or public distribution, you must review NewPipeExtractor's license obligations, YouTube's terms of service and content rights. The audio saving feature may affect moderation; store approval is not guaranteed.

Official documentation: [building from the command line](https://developer.android.com/build/building-cmdline), [apksigner](https://developer.android.com/tools/apksigner), [zipalign](https://developer.android.com/tools/zipalign), [publishing in RuStore](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication), [APK signing in RuStore](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication/apk-signature).
