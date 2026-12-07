# Sourced by android.sh after the toolchain has been prepared.
build_release() {
    local keystore alias tools version unsigned out apk
    keystore="${RELEASE_KEYSTORE:-$HOME/MusicHub-release.jks}"
    alias="${RELEASE_KEY_ALIAS:-musichub}"
    tools="$sdk/build-tools/35.0.0"
    [[ -f "$keystore" && -r "$keystore" && -s "$keystore" ]] || fail "Release keystore missing or unreadable: $keystore. See docs/RELEASE.md."
    [[ -x "$tools/zipalign" && -x "$tools/apksigner" ]] || fail "Release signing tools missing in $tools."
    version=$(sed -n 's/^[[:space:]]*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts)
    [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.-][A-Za-z0-9]+)*$ ]] || fail 'Invalid release versionName.'

    run_gradle :core:test :extractor:test :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
    unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
    [[ -s "$unsigned" ]] || fail "Unsigned release APK not found: $unsigned"
    out=app/build/outputs/signed
    apk="$out/MusicHub.apk"
    mkdir -p "$out"
    work=$(mktemp -d "$out/.sign.XXXXXX")
    "$tools/zipalign" -P 16 -f 4 "$unsigned" "$work/aligned.apk"
    "$tools/apksigner" sign --ks "$keystore" --ks-key-alias "$alias" \
        --out "$work/signed.apk" "$work/aligned.apk"
    [[ -s "$work/signed.apk" ]] || fail 'Signed APK missing or empty.'
    "$tools/apksigner" verify --verbose --print-certs "$work/signed.apk"
    "$tools/zipalign" -c -P 16 -v 4 "$work/signed.apk"
    mv -f "$work/signed.apk" "$apk"
    rm -rf -- "$work"
    work=''
    printf 'Verified release APK: %s\n' "$apk"
}
