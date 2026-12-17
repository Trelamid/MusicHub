import gzip
import random
import struct
import unittest
from unittest.mock import patch

from update_release import BLOCK, MAGIC, apply_delta, make_delta, previous_releases, release_notes, version_key


class UpdateReleaseTest(unittest.TestCase):
    def test_relocated_blocks_and_exact_round_trip(self):
        old = random.Random(42).randbytes(512 * 1024)
        new = b"changed-prefix" + old[2 * BLOCK:] + b"tail"
        delta = make_delta(old, new)
        self.assertEqual(apply_delta(old, delta, len(new)), new)
        self.assertLess(len(delta), len(new) // 10)

    def test_small_and_unrelated_files(self):
        for old, new in [(b"abc", b"12345"), (b"abc" * 5000, b"xyz" * 2000),
                         (random.Random(1).randbytes(16000), random.Random(2).randbytes(8000))]:
            with self.subTest(size=len(new)):
                self.assertEqual(apply_delta(old, make_delta(old, new), len(new)), new)

    def test_same_file(self):
        old = random.Random(0).randbytes(128 * 1024)
        delta = make_delta(old, old)
        self.assertEqual(apply_delta(old, delta, len(old)), old)
        self.assertLess(len(delta), 100)

    def test_malformed_operations(self):
        for operation in (b"\x01" + struct.pack(">II", 2, 9), b"\x02" + struct.pack(">I", 8) + b"a",
                          b"\x00", b"\x07", b"\x02" + struct.pack(">I", 3) + b"abc\x00junk"):
            with self.subTest(operation=operation):
                delta = gzip.compress(MAGIC + struct.pack(">I", 3) + operation)
                with self.assertRaises((ValueError, EOFError, struct.error)):
                    apply_delta(b"abc", delta, 3)

    def test_release_notes_accept_version_qualifier(self):
        changelog = "# Changelog\n\n## Version 0.2.17 (experimental branch)\n\n- New feature\n\n## Version 0.2.16\n\n- Older feature\n"
        self.assertEqual(release_notes(changelog, "0.2.17"), "- New feature")
        self.assertEqual(release_notes(changelog, "0.2.16"), "- Older feature")

    def test_release_notes_require_exact_nonempty_version(self):
        with self.assertRaisesRegex(ValueError, "no section for version 0.2.1"):
            release_notes("## Version 0.2.17\n- Feature\n", "0.2.1")
        with self.assertRaisesRegex(ValueError, "empty release notes"):
            release_notes("## Version 0.2.17 (experimental branch)\n\n## Version 0.2.16\n- Feature\n", "0.2.17")

    def test_version_order_and_stable_bases(self):
        self.assertGreater(version_key("0.10.0"), version_key("0.2.99"))
        import json
        releases = [{"tag_name": "v" + version, "draft": False, "prerelease": False, "assets": [{"name": "MusicHub.apk"}]}
                    for version in ("0.2.11", "0.2.16", "0.2.15", "0.2.14", "0.2.13", "0.2.10")]
        releases[2]["prerelease"] = True
        with patch("update_release.fetch", return_value=json.dumps(releases).encode()):
            self.assertEqual(list(previous_releases("0.2.16")), ["0.2.14", "0.2.13", "0.2.11"])


if __name__ == "__main__":
    unittest.main()
