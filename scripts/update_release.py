"""Build and publish bounded, byte-exact MusicHub APK updates. Python standard library only."""
import argparse
import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import urllib.request
import zlib

REPO = "Trelamid/MusicHub"
PACKAGE = "com.musichub"
APK = "MusicHub.apk"
LIMIT = 256 * 1024 * 1024
META_LIMIT = 256 * 1024
BLOCK = 4096
MOD = 65521
MAGIC = b"MHDELTA1"
VERSION = re.compile(r"(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})")
HASH = re.compile(r"[0-9a-f]{64}")


def version_key(value):
    if not isinstance(value, str) or not VERSION.fullmatch(value):
        raise ValueError("Invalid stable version")
    return tuple(map(int, value.split(".")))


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_apk(path):
    if not 0 < path.stat().st_size <= LIMIT:
        raise ValueError("APK size is outside update limits")
    return path.read_bytes()


def make_delta(old, new):
    """Rolling Adler32 finds relocated blocks. Byte comparison resolves checksum collisions."""
    if not 0 < len(old) <= LIMIT or not 0 < len(new) <= LIMIT:
        raise ValueError("Invalid input size")
    index = {}
    for offset in range(0, len(old) - BLOCK + 1, BLOCK):
        key = zlib.adler32(old[offset:offset + BLOCK])
        offsets = index.setdefault(key, [])
        if len(offsets) < 8:
            offsets.append(offset)
    raw = io.BytesIO()
    raw.write(MAGIC + struct.pack(">I", len(new)))
    literal = 0
    pos = 0
    last = len(new) - BLOCK
    key = zlib.adler32(new[:BLOCK]) if last >= 0 else 0

    def insert(start, end):
        if end > start:
            raw.write(b"\x02" + struct.pack(">I", end - start))
            raw.write(new[start:end])

    while pos <= last:
        match = next((offset for offset in index.get(key, ())
                      if old[offset:offset + BLOCK] == new[pos:pos + BLOCK]), None)
        if match is not None:
            insert(literal, pos)
            count = BLOCK
            max_count = min(len(old) - match, len(new) - pos)
            while count + 65536 <= max_count and old[match + count:match + count + 65536] == new[pos + count:pos + count + 65536]:
                count += 65536
            while count + BLOCK <= max_count and old[match + count:match + count + BLOCK] == new[pos + count:pos + count + BLOCK]:
                count += BLOCK
            while count < max_count and old[match + count] == new[pos + count]:
                count += 1
            raw.write(b"\x01" + struct.pack(">II", match, count))
            pos += count
            literal = pos
            if pos <= last:
                key = zlib.adler32(new[pos:pos + BLOCK])
        else:
            if pos < last:
                a = ((key & 65535) - new[pos] + new[pos + BLOCK]) % MOD
                b = ((key >> 16) - BLOCK * new[pos] + a - 1) % MOD
                key = (b << 16) | a
            pos += 1
    insert(literal, len(new))
    raw.write(b"\x00")
    return gzip.compress(raw.getvalue(), compresslevel=6, mtime=0)


def apply_delta(old, patch, expected):
    """Independent bounded validation before including a patch in a release."""
    if not 0 < expected <= LIMIT or not 0 < len(old) <= LIMIT or not 0 < len(patch) <= LIMIT:
        raise ValueError("Invalid delta sizes")
    with gzip.GzipFile(fileobj=io.BytesIO(patch)) as source:
        if source.read(8) != MAGIC or source.read(4) != struct.pack(">I", expected):
            raise ValueError("Invalid patch header")
        out = bytearray()
        operations = 0
        while True:
            op = source.read(1)
            if op == b"\x00":
                if len(out) != expected or source.read(1):
                    raise ValueError("Invalid patch ending")
                return bytes(out)
            operations += 1
            if operations > 1_000_000 or op not in (b"\x01", b"\x02"):
                raise ValueError("Invalid patch operation")
            offset = struct.unpack(">I", source.read(4))[0] if op == b"\x01" else 0
            count = struct.unpack(">I", source.read(4))[0]
            if not 0 < count <= expected - len(out):
                raise ValueError("Patch exceeds output size")
            chunk = old[offset:offset + count] if op == b"\x01" else source.read(count)
            if len(chunk) != count:
                raise ValueError("Truncated patch or out-of-range COPY")
            out.extend(chunk)


def command(*args):
    return subprocess.check_output([str(arg) for arg in args], text=True, stderr=subprocess.STDOUT)


def apk_info(path, tools):
    badging = command(tools / "aapt", "dump", "badging", path)
    match = re.search(r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", badging, re.M)
    if not match or match[1] != PACKAGE:
        raise ValueError("Unexpected APK package")
    version_key(match[3])
    verified = command(tools / "apksigner", "verify", "--print-certs", path)
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})\s*$", verified, re.M)
    if len(certs) != 1:
        raise ValueError("Expected one verified APK signer")
    return match[3], int(match[2]), certs[0].lower()


def fetch(url, limit):
    request = urllib.request.Request(url, headers={"User-Agent": "MusicHub-release", "Accept": "application/json" if "api.github.com" in url else "*/*"})
    with urllib.request.urlopen(request, timeout=30) as response:
        from urllib.parse import urlparse
        target = urlparse(response.geturl())
        if target.scheme != "https" or not (target.hostname in ("api.github.com", "github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com", "github-releases.githubusercontent.com")):
            raise ValueError("Unexpected release download host")
        if int(response.headers.get("Content-Length", "0")) > limit:
            raise ValueError("Release download too large")
        data = response.read(limit + 1)
        if len(data) > limit:
            raise ValueError("Release download too large")
        return data


def previous_releases(version):
    releases = json.loads(fetch("https://api.github.com/repos/" + REPO + "/releases?per_page=30", 2 * 1024 * 1024))
    result = {}
    for release in releases:
        tag = release.get("tag_name", "")
        if release.get("draft") or release.get("prerelease") or not tag.startswith("v"):
            continue
        previous = tag[1:]
        if not VERSION.fullmatch(previous) or version_key(previous) >= version_key(version):
            continue
        assets = release.get("assets", [])
        asset = next((a for a in assets if a.get("name") == APK), None)
        if asset is None:
            asset = next((a for a in assets if re.fullmatch(r"MusicHub-v[0-9.]+\.apk", a.get("name", ""))), None)
        if asset is not None:
            result[previous] = asset
    return dict(sorted(result.items(), key=lambda entry: version_key(entry[0]), reverse=True)[:3])


def asset_info(name, data):
    return {"name": name, "size": len(data), "sha256": sha(data)}


def generate(args):
    apk, out, tools, cache = args.apk, args.out, args.sdk_tools, args.cache
    version, code, cert = apk_info(apk, tools)
    if version != args.version or code != args.version_code:
        raise ValueError("APK version does not match Gradle")
    new = read_apk(apk)
    out.mkdir(parents=True, exist_ok=True)
    cache.mkdir(parents=True, exist_ok=True)
    remote = None
    if not args.offline:
        try:
            remote = previous_releases(version)
        except Exception as error:
            print("Update bases: GitHub unavailable, using verified local cache (" + type(error).__name__ + ")", file=sys.stderr)
    if remote is None:
        remote = dict.fromkeys(sorted((p.stem for p in cache.glob("*.apk")
            if VERSION.fullmatch(p.stem) and version_key(p.stem) < version_key(version)), key=version_key, reverse=True)[:3])
    patches = []
    for previous, asset in remote.items():
        path = cache / (previous + ".apk")
        try:
            expected = None
            if asset:
                digest = asset.get("digest") or ""
                if digest.startswith("sha256:") and HASH.fullmatch(digest[7:]):
                    expected = digest[7:]
                size = asset["size"]
                if not isinstance(size, int) or not 0 < size <= LIMIT:
                    raise ValueError("Invalid base asset size")
                if not path.is_file() or path.stat().st_size != size or (expected and sha(read_apk(path)) != expected):
                    if args.offline:
                        continue
                    data = fetch("https://github.com/" + REPO + "/releases/download/v" + previous + "/" + asset["name"], LIMIT)
                    if len(data) != size or (expected and sha(data) != expected):
                        raise ValueError("Base asset digest mismatch")
                    with tempfile.NamedTemporaryFile(dir=cache, suffix=".apk", delete=False) as temp:
                        temp.write(data)
                        temp_path = Path(temp.name)
                    try:
                        downloaded_version, downloaded_code, downloaded_cert = apk_info(temp_path, tools)
                        if downloaded_version != previous or downloaded_code >= code or downloaded_cert != cert:
                            raise ValueError("Unexpected base APK identity")
                        os.replace(temp_path, path)
                    finally:
                        temp_path.unlink(missing_ok=True)
            if not path.is_file():
                continue
            base_version, base_code, base_cert = apk_info(path, tools)
            if base_version != previous or base_code >= code or base_cert != cert:
                raise ValueError("Base APK identity or signer mismatch")
            old = read_apk(path)
            patch = make_delta(old, new)
            if len(patch) >= len(new):
                print("Skipping non-smaller patch from " + previous)
                continue
            if apply_delta(old, patch, len(new)) != new:
                raise ValueError("Delta round-trip mismatch")
            name = previous + "-to-" + version + ".patch"
            (out / name).write_bytes(patch)
            patches.append(dict(asset_info(name, patch), format="mhdelta1", fromVersion=previous,
                                fromSize=len(old), fromSha256=sha(old)))
            print("Verified patch " + name + ": " + str(len(patch)) + " / " + str(len(new)) + " bytes")
        except Exception as error:
            print("Skipping base " + previous + " (" + type(error).__name__ + ")", file=sys.stderr)
    metadata = {"schema": 1, "version": version, "versionCode": code, "package": PACKAGE,
                "commit": command("git", "rev-parse", "HEAD").strip(),
                "dirty": bool(command("git", "status", "--porcelain").strip()),
                "signerSha256": cert, "apk": asset_info(APK, new), "patches": patches}
    (out / "update.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print("Generated update.json and " + str(len(patches)) + " smaller patch(es).")


def release_notes(changelog, version):
    """Read the exact version section, including headings with a qualifier."""
    version_key(version)
    lines = changelog.splitlines()
    heading = re.compile(r"^##[ \t]+Version[ \t]+(\S+)(?:[ \t]+.*)?$")
    start = None
    for i, line in enumerate(lines):
        match = heading.fullmatch(line)
        if match is None:
            continue
        if start is not None:
            end = i
            break
        if match[1] == version:
            start = i + 1
    else:
        end = len(lines)
    if start is None:
        raise ValueError("CHANGELOG.md has no section for version " + version)
    notes = "\n".join(lines[start:end]).strip()
    if not notes:
        raise ValueError("CHANGELOG.md has empty release notes for version " + version)
    return notes


def publish(args):
    out = args.out
    meta_path = out / "update.json"
    if meta_path.stat().st_size > META_LIMIT:
        raise ValueError("Update metadata too large")
    meta = json.loads(meta_path.read_text(encoding="utf-8"))
    version = meta["version"]
    version_key(version)
    head = command("git", "rev-parse", "HEAD").strip()
    if command("git", "status", "--porcelain").strip() or meta["commit"] != head or meta.get("dirty", True):
        raise ValueError("Commit changes and rebuild before publishing")
    gradle = Path("app/build.gradle.kts").read_text(encoding="utf-8")
    if not re.search(r'^\s*versionName\s*=\s*"' + re.escape(version) + r'"\s*$', gradle, re.M) or not re.search(r"^\s*versionCode\s*=\s*" + str(meta["versionCode"]) + r"\s*$", gradle, re.M):
        raise ValueError("Version metadata does not match source")
    if meta["schema"] != 1 or meta["package"] != PACKAGE or meta["apk"]["name"] != APK or len(meta["patches"]) > 3:
        raise ValueError("Invalid release metadata")
    associations = json.loads(Path("web/.well-known/assetlinks.json").read_text(encoding="utf-8"))
    certs = {fingerprint.replace(":", "").lower() for association in associations
             if association["target"]["package_name"] == PACKAGE
             for fingerprint in association["target"]["sha256_cert_fingerprints"]}
    if meta["signerSha256"] not in certs:
        raise ValueError("APK signer differs from production App Links certificate")
    paths = [meta_path]
    for asset in [meta["apk"]] + meta["patches"]:
        name = asset["name"]
        if name != APK:
            if asset["format"] != "mhdelta1" or version_key(asset["fromVersion"]) >= version_key(version) or name != asset["fromVersion"] + "-to-" + version + ".patch":
                raise ValueError("Invalid patch name")
        path = out / name
        data = read_apk(path)
        if len(data) != asset["size"] or sha(data) != asset["sha256"]:
            raise ValueError("Release asset mismatch: " + name)
        paths.append(path)
    notes = release_notes(Path("CHANGELOG.md").read_text(encoding="utf-8"), version)
    subprocess.run(["gh", "release", "create", "v" + version, *map(str, paths), "--repo", REPO,
                    "--target", head, "--title", "MusicHub v" + version, "--latest", "--notes", notes], check=True)
    print("Published https://github.com/" + REPO + "/releases/tag/v" + version)


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="action", required=True)
    gen = commands.add_parser("generate")
    gen.add_argument("--apk", type=Path, required=True)
    gen.add_argument("--out", type=Path, required=True)
    gen.add_argument("--sdk-tools", type=Path, required=True)
    gen.add_argument("--cache", type=Path, required=True)
    gen.add_argument("--version", required=True)
    gen.add_argument("--version-code", type=int, required=True)
    gen.add_argument("--offline", type=int, choices=(0, 1), default=0)
    pub = commands.add_parser("publish")
    pub.add_argument("--out", type=Path, default=Path("app/build/outputs/signed"))
    args = parser.parse_args()
    if args.action == "generate":
        generate(args)
    else:
        publish(args)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("MusicHub update: " + str(error), file=sys.stderr)
        sys.exit(1)
