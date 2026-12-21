# Sourced by android.sh after the toolchain has been prepared.
generate_release_updates() {
    local signed="$1" staging="$2" version="$3" version_code="$4"
    command -v python3 >/dev/null || fail 'Python 3 is required to generate release update metadata.'
    python3 scripts/update_release.py generate --apk "$signed" --out "$staging" \
        --sdk-tools "$tools" --cache app/build/update-bases --version "$version" \
        --version-code "$version_code" --offline "${OFFLINE:-0}"
}

build_release() {
    local keystore alias tools version version_code unsigned out apk asset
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
    (
        set -- --ks "$keystore" --ks-key-alias "$alias"
        if [[ "${RELEASE_GENERATE_UPDATES:-1}" == 0 && -f .env ]]; then
            # Load local credentials only in the signing subshell.
            source ./.env
            if [[ -n "${RELEASE_KEYSTORE_PASSWORD:-}" ]]; then
                export RELEASE_KEYSTORE_PASSWORD
                export RELEASE_KEY_PASSWORD="${RELEASE_KEY_PASSWORD:-$RELEASE_KEYSTORE_PASSWORD}"
                set -- "$@" --ks-pass env:RELEASE_KEYSTORE_PASSWORD --key-pass env:RELEASE_KEY_PASSWORD
            fi
        fi
        "$tools/apksigner" sign "$@" --out "$work/signed.apk" "$work/aligned.apk"
    )
    [[ -s "$work/signed.apk" ]] || fail 'Signed APK missing or empty.'
    "$tools/apksigner" verify --verbose --print-certs "$work/signed.apk"
    "$tools/zipalign" -c -P 16 -v 4 "$work/signed.apk"
    version_code=$(sed -n 's/^[[:space:]]*versionCode = \([0-9][0-9]*\).*/\1/p' app/build.gradle.kts)
    [[ "$version_code" =~ ^[0-9]+$ ]] || fail 'Invalid release versionCode.'
    if [[ "${RELEASE_GENERATE_UPDATES:-1}" != 0 ]]; then
        mkdir -p "$work/update"
        generate_release_updates "$work/signed.apk" "$work/update" "$version" "$version_code"
        [[ -s "$work/update/update.json" ]] || fail 'Update metadata missing.'
        for asset in "$work/update/"*.patch; do
            [[ -f "$asset" ]] || continue
            mv -f "$asset" "$out/"
        done
    else
        # A local APK must not be published with metadata from an older build.
        rm -f "$out/update.json"
    fi
    mv -f "$work/signed.apk" "$apk"
    # Publish metadata last. make publish checks every hash before uploading.
    if [[ -f "$work/update/update.json" ]]; then
        mv -f "$work/update/update.json" "$out/update.json"
    fi
    rm -rf -- "$work"
    work=''
    printf 'Verified release APK: %s\n' "$apk"
}
