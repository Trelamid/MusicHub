[Русский](RELEASE_NOTES.md) | **English**

# MusicHub v0.2.11

**The first installable MusicHub release for Android.** Online audio search and playback, your own offline library and a compact Material 3 interface.

## What's in the release

- Music search with thumbnails, sorting and paginated results (10/20/30/50 tracks).
- Audio player with seeking, queue, repeat, shuffle and a mini player.
- Saving permitted audio and artwork for offline listening.
- Background playback, control from notifications, the lock screen and headset.
- Dark, light and system themes; a high-quality background is decoded to fit the window size.
- Optional auto-save, queue and position restore, diagnostic log export.
- Accelerated downloads with chunk reuse and statistics display.
- The buffering indicator is fully disabled for saved tracks.

## Installation

Once the release is published, download `MusicHub-v0.2.11.apk` from Assets and open it on your Android device. If the system asks, allow APK installation from the source you are using.

| Parameter | Value |
| --- | --- |
| Version | 0.2.11 |
| Version code | 16 |
| Package ID | `com.musichub` |
| Android | 8.0+ (API 26), target SDK 36 |
| APK | `MusicHub-v0.2.11.apk` |
| Size | 14,095,050 bytes (13.44 MiB) |
| ABI | arm64-v8a, armeabi-v7a, x86, x86_64 |
| Signature | RSA-2048, APK Signature Scheme v1/v2/v3 |

**SHA-256 of the installation file:**

```text
5d2a68d09b638ab21132db2a5a64381667cb25a5007852afac51e3fc5b4f1e6b
```

The checksum is also stored in [v0.2.11.sha256](releases/v0.2.11.sha256).

When installing over a previous build, Android requires a compatible signature. Uninstalling the previous version will delete saved tracks and settings.

## Verification and limitations

The provided signed APK was checked against its embedded AndroidManifest, ZIP CRC, JAR signature, RSA signatures and the v2/v3 content digests. 16 KiB alignment of all eight native libraries in the APK and of their ELF load segments was verified. This check does not replace the standard Android `apksigner verify` or running the app on a device. An exact byte-for-byte match between the APK and the source Git commit has not been established.

Availability of online audio depends on the network and on the availability of the specific stream. Distribution requires respecting content rights, dependency licenses and the applicable terms of service.

[README](../README.en.md) · [Build guide](RELEASE.en.md) · [Release readiness](../RELEASE_READINESS.md)
