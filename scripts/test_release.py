import os
import subprocess
import tempfile
import unittest
from pathlib import Path


class ReleaseScriptTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="musichub release ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.sdk = self.root / "fake sdk"
        self.home = self.root / "home"
        self.log = self.root / "calls"
        self.key = self.home / "MusicHub-release.jks"
        self.out = self.root / "app/build/outputs/signed"
        self.apk = self.out / "MusicHub.apk"
        self.env = dict(os.environ, HOME=str(self.home), SDK=str(self.sdk), CALLS=str(self.log),
                        GRADLE_EXIT="0", ALIGN_EXIT="0", SIGN_EXIT="0", VERIFY_EXIT="0", CHECK_EXIT="0",
                        NO_APK="0", NO_SIGNED="0", UPDATE_EXIT="0", RELEASE_SCRIPT=str(Path(__file__).with_name("release.sh").resolve()))
        for key in ("RELEASE_KEYSTORE", "RELEASE_KEY_ALIAS"):
            self.env.pop(key, None)
        self.write(self.key, "fake key")
        self.write(self.root / "app/build.gradle.kts", '        versionName = "0.2.11"\n        versionCode = 16\n')
        self.write(self.root / "harness.sh", '''#!/usr/bin/env bash
set -euo pipefail
sdk="$SDK"
work=''
trap 'if [[ -n "$work" ]]; then rm -rf -- "$work"; fi' EXIT
fail() { printf '%s\\n' "$*" >&2; exit 1; }
run_gradle() {
    printf 'gradle %s\\n' "$*" >> "$CALLS"
    [[ "$GRADLE_EXIT" == 0 ]] || return "$GRADLE_EXIT"
    if [[ "$NO_APK" == 0 ]]; then
        mkdir -p app/build/outputs/apk/release
        printf unsigned > app/build/outputs/apk/release/app-release-unsigned.apk
    fi
}
source "$RELEASE_SCRIPT"
generate_release_updates() {
    [[ "$UPDATE_EXIT" == 0 ]] || return "$UPDATE_EXIT"
    printf '{"test":true}' > "$2/update.json"
}
build_release
''')
        self.write(self.sdk / "build-tools/35.0.0/zipalign", '''#!/bin/sh
printf 'zipalign %s\\n' "$*" >> "$CALLS"
if [ "$1" = -c ]; then exit "$CHECK_EXIT"; fi
[ "$ALIGN_EXIT" = 0 ] || exit "$ALIGN_EXIT"
cp "$5" "$6"
''', True)
        self.write(self.sdk / "build-tools/35.0.0/apksigner", '''#!/bin/sh
printf 'apksigner %s\\n' "$*" >> "$CALLS"
if [ "$1" = verify ]; then exit "$VERIFY_EXIT"; fi
[ "$SIGN_EXIT" = 0 ] || exit "$SIGN_EXIT"
[ "$NO_SIGNED" = 0 ] || exit 0
printf signed > "$7"
''', True)

    def write(self, path, text, executable=False):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        if executable:
            path.chmod(0o755)

    def run_release(self, success=True, **env):
        result = subprocess.run(["bash", "harness.sh"], cwd=self.root, env=dict(self.env, **env),
                                text=True, capture_output=True, timeout=10)
        self.assertEqual(result.returncode == 0, success, result.stdout + result.stderr)
        self.assertFalse(list(self.out.glob(".sign.*")))
        return result.stdout + result.stderr, self.log.read_text() if self.log.exists() else ""

    def test_build_sign_verify_order(self):
        message, log = self.run_release()
        self.assertEqual(self.apk.read_text(), "signed")
        self.assertTrue((self.out / "update.json").is_file())
        self.assertIn("Verified release APK:", message)
        self.assertEqual([line.split()[0:2] for line in log.splitlines()], [
            ["gradle", ":core:test"], ["zipalign", "-P"], ["apksigner", "sign"],
            ["apksigner", "verify"], ["zipalign", "-c"]])
        self.assertIn(":app:testReleaseUnitTest :app:lintRelease :app:assembleRelease", log)
        self.assertIn("--ks-key-alias musichub", log)
        self.assertNotIn("--ks-pass", log)

    def test_same_filename_across_versions(self):
        message, _ = self.run_release()
        self.assertIn("app/build/outputs/signed/MusicHub.apk", message)
        self.assertEqual(list(self.out.glob("*.apk")), [self.apk])
        self.apk.write_text("old verified")
        self.write(self.root / "app/build.gradle.kts", '        versionName = "0.2.15"\n        versionCode = 20\n')
        message, _ = self.run_release()
        self.assertEqual(self.apk.read_text(), "signed")
        self.assertIn("app/build/outputs/signed/MusicHub.apk", message)
        self.assertEqual(list(self.out.glob("*.apk")), [self.apk])

    def test_missing_key_does_not_build_or_create_key(self):
        self.key.unlink()
        message, log = self.run_release(False)
        self.assertIn("Release keystore missing", message)
        self.assertFalse(self.key.exists())
        self.assertEqual(log, "")
        self.assertFalse(self.apk.exists())

    def test_custom_key_and_alias(self):
        key = self.root / "custom signing key.jks"
        self.write(key, "other key")
        _, log = self.run_release(RELEASE_KEYSTORE=str(key), RELEASE_KEY_ALIAS="my-alias")
        self.assertIn(f"--ks {key} --ks-key-alias my-alias", log)
        self.assertEqual(self.apk.read_text(), "signed")

    def test_missing_signer_does_not_build(self):
        (self.sdk / "build-tools/35.0.0/apksigner").unlink()
        message, log = self.run_release(False)
        self.assertIn("Release signing tools missing", message)
        self.assertEqual(log, "")

    def test_invalid_version_does_not_build(self):
        self.write(self.root / "app/build.gradle.kts", 'versionName = "../bad"\n')
        message, log = self.run_release(False)
        self.assertIn("Invalid release versionName", message)
        self.assertEqual(log, "")

    def test_failed_gradle_does_not_sign(self):
        _, log = self.run_release(False, GRADLE_EXIT="1")
        self.assertNotIn("zipalign", log)
        self.assertFalse(self.apk.exists())

    def test_missing_unsigned_does_not_sign(self):
        message, log = self.run_release(False, NO_APK="1")
        self.assertIn("Unsigned release APK not found", message)
        self.assertNotIn("apksigner", log)

    def test_alignment_failure_does_not_sign(self):
        _, log = self.run_release(False, ALIGN_EXIT="1")
        self.assertNotIn("apksigner", log)
        self.assertFalse(self.apk.exists())

    def test_sign_failure_does_not_replace_previous_release(self):
        self.write(self.apk, "old verified")
        _, log = self.run_release(False, SIGN_EXIT="1")
        self.assertNotIn("apksigner verify", log)
        self.assertEqual(self.apk.read_text(), "old verified")

    def test_missing_signed_artifact_is_rejected(self):
        message, log = self.run_release(False, NO_SIGNED="1")
        self.assertIn("Signed APK missing or empty", message)
        self.assertNotIn("apksigner verify", log)
        self.assertFalse(self.apk.exists())

    def test_verification_failure_does_not_publish_apk(self):
        _, log = self.run_release(False, VERIFY_EXIT="1")
        self.assertNotIn("zipalign -c", log)
        self.assertFalse(self.apk.exists())

    def test_metadata_failure_preserves_previous_release(self):
        self.write(self.apk, "old verified")
        self.write(self.out / "update.json", "old metadata")
        self.run_release(False, UPDATE_EXIT="1")
        self.assertEqual(self.apk.read_text(), "old verified")
        self.assertEqual((self.out / "update.json").read_text(), "old metadata")

    def test_final_alignment_failure_does_not_publish_apk(self):
        self.write(self.apk, "old verified")
        self.run_release(False, CHECK_EXIT="1")
        self.assertEqual(self.apk.read_text(), "old verified")


if __name__ == "__main__":
    unittest.main()
