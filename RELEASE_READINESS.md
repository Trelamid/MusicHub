# Release readiness — 0.2.17 (experimental branch)

## v0.2.17 acceptance pending

- Source changes: replace liked-video OAuth with isolated signed-in WEB InnerTube home browsing. The existing encrypted local session store and ordered home parser are reused. Request configuration is taken from the ordinary YouTube web bootstrap; no anonymous or liked-video fallback.
- Added Android protocol fixtures for WEB bootstrap, signed request construction, signed-out rejection and ordered home response parsing. These are authored tests; no Android SDK or authenticated YouTube session is available in this environment, so neither Android tests nor live feed have been run.
- Device acceptance: upgrade from v0.2.16 with the same signing key; verify existing library and playback; open empty search, tap the connection button, sign in on the official embedded YouTube page, verify automatic connection and temporary browser-data cleanup, compare returned regular video cards with YouTube home (feed may change between requests), refresh, restart, reject expired/signed-out sessions, replace/unlink, check diagnostic export for absence of credentials. Verify regular search and offline playback. The previous Google OAuth grant is independent and may be revoked separately in Google settings.
- WebView integration and compact UI: authored navigation allowlist and session-format instrumentation tests; Android compilation and real sign-in are unverified. Google may reject embedded sign-in. Test success, cancellation, retry, restart, and replacement/unlink on a real device. No release or merge to master.

## Previous baseline — 0.2.16

## v0.2.16 checks (pending Android acceptance)

- Implemented GitHub latest release check (24-hour persisted throttle, manual check, cached release data), update card and notification, verified delta/full download, explicit PackageInstaller session with non-exported callback, required user confirmation, and full APK fallback. No new dependencies; REQUEST_INSTALL_PACKAGES added for direct GitHub distribution.
- Implemented MHDELTA1 Python rolling-block/gzip generator, bounded streaming Kotlin decoder, metadata generation after verified signing, previous release retrieval/cache and make publish. Local exact-blob verification and tests: 5/5 Kotlin delta methods (standalone JDK 17 harness, only JUnit annotations removed); 5/5 Python delta/selection tests; 14/14 simulated release/signing/metadata shell tests. Cross-language synthetic 14 MiB fixture: patch 524894 bytes, output 14704377 bytes, SHA-256 identical (f9d107d0e0bed1807273301c73348a9b889d551a3b27e26c9e2910f2bc0a9f89). Synthetic result is not a measurement of actual release APK savings.
- Real Android SDK/Gradle build, device installation, permission/confirmation lifecycle, and new Android ReleaseCatalog instrumentation tests not run in the development environment. Actual signed APK and release patches must be generated on the owner's Mac. First installation of v0.2.16 is a full APK because v0.2.15 lacks the updater. Test delta updating on a later higher versionCode signed with the production key. No remote v0.2.16 release created.


## v0.2.15 checks (pending Android acceptance)

- Display the existing Google account email in the Settings card. Initialize from the persisted account, preserve through refresh, failures and pending unlink, clear after successful local unlink. No changes to permissions, token handling, logging or storage. Verify on device with an existing linked account, app restart, refresh failure and unlink/relink. Android build and UI acceptance pending.

- Settings presentation updated: YouTube account uses a compact link/connected row, accessible icon actions and progress/error states; link-opening group follows downloads/auto-save. OAuth controller and settings actions unchanged. Static source verification pending Android build and UI acceptance.

- Added separate unverified web intent filters for YouTube and youtu.be, official Settings entry point with API-level fallback, Music YouTube parsing and positive/negative regression tests. Existing Pages autoVerify filter, shared-track path, signing and OAuth are unchanged. No new permissions or dependencies. Standalone Kotlin/JVM 17-targeted harness: all 9 TrackLinks test methods passed. Exact Git blobs verified for TrackLinks.kt c820f7b6dedf8aeb19b9c3204cc33cbc5f3eb444, TrackLinksTest.kt 12924fb9e01ede437219e734fcc5a4ef74749d9c and Track.kt f70f2c6454cd46a7be0552e6e8b668fa3fb94de1; only test annotations were removed in the local harness. Added instrumentation test for declared manifest resolution and validated ID extraction (not executed). Actual Android build/lint, manual supported-domain selection, cold/warm starts and messenger routing still need testing. Android 8–11 may not automatically verify the Pages domain with mixed hosts; Android 12+ user selection and embedded browsers are OS-dependent.

## v0.2.14 checks (pending Android acceptance)

- Fixed the signed release output filename to `MusicHub.apk` for all versions, matching the GitHub Latest asset contract. Updated shell harness, regression test for replacement across versions, release and installation instructions. The real Android build and publishing are separate steps.

- Owner confirmed Google account linking works after Android OAuth client registration and test-user configuration. Added Russian-language public privacy and terms pages, linked from both landing pages, with data processing, revocation and contact details based on the actual implementation. Owner review, Pages deployment, domain ownership verification, in-app policy consent/access and full Google/YouTube policy compliance remain pending. No claim of production OAuth approval.

- Device export confirmed v0.2.14 runs but account linking failed. Existing log had no authorization events, so the exact cause was not established. Added structured OAuth status, consent-result and HTTP diagnostics with allowlisted error reasons only; no tokens, response messages, account identifiers or request headers. Added Android parser tests; build/lint, new tests and actual Google consent remain unverified. Google Cloud setup must be completed by the owner.

- Static site download route `/MusicHub.apk` uses a 302 redirect to the GitHub Latest Release asset `MusicHub.apk`; both landing pages and release instructions updated. The previously published latest asset is still named `MusicHub-v0.2.10.apk` (v0.2.11), so the owner must rename it or publish a newer verified APK with the canonical name. Pages Direct Upload must be redeployed once with `_redirects`. No APK uploaded or remote release edited in this source change.

- Production sharing moved to `musichub-app.pages.dev` after the owner confirmed Pages deployment. Fixed single host for both debug and release; no legacy Workers domain or host overrides. Added regression assertion rejecting the former domain. Existing landing-page URI and incoming YouTube shares remain available. Public endpoint fetch was unavailable; Android domain verification and build are pending.

- Two previous release lint errors fixed in master (LocalActivity and explicit exported flag in App Links overlay); user confirmed release compilation before this iteration.
- Streaming library ZIP export/import implemented with exact-length and CRC checks, bounds and duplicate-safe merge. Six JVM archive test methods passed in a standalone Kotlin/JDK 17-targeted harness, including byte-for-byte audio/cover round trip, metadata, skip, empty archive, malformed header/path, length mismatch and size bounds. Production/test Git blob hashes matched 19ba7a6b334507c357135e5f2820197c29d5f02e and 4625407e253832f54ecc19cbd9c658ca249a0c07 (test annotations removed only for the local harness). Added real Room instrumentation test for merge, duplicate preservation, original saved dates, cover restoration, repeated import and malformed input; Android document picker, Room integration and actual restore require on-device checks. The new Android tests were not compiled or run.
- Google system account picker + AuthorizationClient read-only scope replaces cookie import; metadata requests isolated to youtube.googleapis.com. Legacy local session retired. Official API returns liked videos, not the personal home recommendation feed. Owner must configure Google Cloud Android OAuth client and enable YouTube Data API v3. No actual OAuth exchange or Android build verified here.
- No changes to playback/download engines, signing key or database schema. Android SDK/Gradle and device unavailable in this environment. No claim of release readiness until make release and on-device acceptance.


Status: TRACK SHARING / LOCAL LINK AND LANDING TESTS PASS / ANDROID BUILD, DEVICE AND DOMAIN ACCEPTANCE PENDING.

- Standalone Kotlin execution: 7/7 TrackLinks tests passed with the existing isTrackId implementation reproduced exactly (JUnit annotations removed only in standalone harness). Tests cover custom/HTTPS links, normal YouTube shares, malicious hosts, malformed IDs, duplicate parameters, oversized inputs and host validation.
- Node.js: 9/9 landing/association scenarios passed; four vector resource XML documents parsed successfully. The public SHA-256 certificate fingerprint in the static assetlinks.json was verified using keytool against the developer-provided v0.2.11 APK (file SHA-256 5d2a68d09b638ab21132db2a5a64381667cb25a5007852afac51e3fc5b4f1e6b).
- No Gradle/Android SDK or connected device in the execution environment. Android build, instrumentation, messaging apps, domain verification and real metadata lookup not run. No signed v0.2.13 APK produced. Owner dashboard screenshot showed Ready for the former Workers deployment (superseded by Pages in v0.2.14). Public HTTP requests failed DNS resolution in the local environment and the web fetch could not access the URLs. Live site availability and domain verification remain unconfirmed. The actual GitHub v0.2.11 release is published, with an asset named MusicHub-v0.2.10.apk; remote APK bytes were not reverified.
- Acceptance and deployment instructions: [docs/SHARING.md](docs/SHARING.md). Previous v0.2.12 account acceptance remains pending. Historical checks below are not new regression results.

## Cloudflare deployment configuration (v0.2.13)

- Owner-provided production hostname configured as default, preserving explicit overrides. Verified supplied deployment ZIP CRC, contents, package and release certificate fingerprint against the signed local v0.2.11 APK with keytool. The uploaded live bytes were not independently fetched.
- Added a production-host round-trip test. Standalone Kotlin/JVM link tests: 8/8 passed, with the exact checked-in TrackLinks.kt and new test source (blob 33636681c6d5b54794a17abf46a71fb595111889; JUnit annotations removed only for local execution and existing isTrackId reproduced exactly). Node.js landing/association scenarios: 9/9 passed. No new Android build; release certificate must remain unchanged. The v0.2.13 version is retained because this is the same unreleased sharing feature.

## Historical baseline — 0.2.12

Status: EXPERIMENTAL YOUTUBE HOME RECOMMENDATIONS / CORE TESTS PASS / ANDROID BUILD AND LIVE ACCOUNT ACCEPTANCE PENDING.

## v0.2.12 checks

- Separate recommendation controller, HTTPS home-page client and Android Keystore AES-GCM session store. Explicit session import validates the authenticated response before persisting. No credential collection, automated Google sign-in, music.youtube.com requests, account credentials in the existing player, or anonymous recommendation fallback.
- Local pure Kotlin harness compiled the exact Track.kt (f70f2c6454cd46a7be0552e6e8b668fa3fb94de1), new HomeRecommendations.kt (829218fcd864c60f3787e68f15092fca0e3d48cf) and the seven new tests (source blob 3de119e2f61f457543848aea01b6ee97cd30e5ef; annotations removed only for standalone execution). 7/7 passed. Coverage: two card layouts, deduplication/order, exclusions, authentication markers, unsupported/empty feeds, cap and bounded JSON/session input. Extractor HTML fixture JSON independently validated; two adapter tests and one Android encryption/unlink test authored but not executed.
- No Android SDK, Gradle dependency cache, device, or network access in the local execution environment. No full build, Android instrumentation, real YouTube session or live personalized feed verified. No new signed APK produced. Historical test counts below are not rerun results.
- Acceptance: import an explicitly authorized test account session; compare empty search list against its ordinary YouTube home page; search normally, clear the query, refresh, reject an expired session, unlink, restart, test airplane mode. Verify no session material in exported logs and no changes to playback, download, saved-track behavior or permissions.

## Historical baseline — v0.2.11

Status: SAVED TRACK BUFFERING INDICATOR REMOVED / LOCAL REGRESSIONS VERIFIED / ANDROID UI ACCEPTANCE PENDING.

## Supplied signed APK — v0.2.11

- Received developer-supplied APK named MusicHub-v0.2.10.apk. Parsed binary AndroidManifest directly: com.musichub, versionName 0.2.11, versionCode 16, minSdk 26, targetSdk 36. Correct distribution filename: MusicHub-v0.2.11.apk. Renaming does not change contents or signatures.
- Size: 14,095,050 bytes. SHA-256: 5d2a68d09b638ab21132db2a5a64381667cb25a5007852afac51e3fc5b4f1e6b. All 291 ZIP entries passed CRC validation.
- JAR v1 verification with jarsigner returned "jar verified" (normal self-signed certificate/JAR-stream warnings). Independently verified RSA-2048 SHA-256 PKCS#1 signatures and recomputed chunked content digests for both APK Signing Block v2 and v3. Certificate/public key consistency checked. No Android apksigner available; this is a targeted offline verification, not the complete official verifier or a device test.
- All eight uncompressed native libraries across arm64-v8a, armeabi-v7a, x86 and x86_64 have 16 KiB-aligned ZIP data offsets and ELF PT_LOAD alignment of 16 KiB.
- Added three supplied RuStore promotional designs to README (web-optimized copies, 750 × 1333 each); release notes and exact APK checksum recorded. App code and version unchanged. No new APK compilation, Android acceptance or regression tests performed in this documentation update. The APK's exact source Git commit remains unverified. GitHub Release and RuStore publication pending.

## Release tooling update (v0.2.11, app version unchanged)

- Added `make release`: existing toolchain setup, JVM tests, release unit tests, release lint, assembly, alignment, signing with an existing local keystore, signature/alignment verification and verified output replacement. Passwords are interactive. No automatic key generation, installation, or publishing.
- 12/12 new simulated release helper tests executed locally with Python unittest; Bash syntax check passed. Exact tested blobs: d07d0f5b8c5340bd8137a1fe06a7f823915314f4 and e28634df26bc304226af3768ad9a24ec15c39884. Tests used fake Gradle/signing tools, not a real APK or key. The previous JVM and installer test counts below are historical; not rerun for this tooling update.
- Added release notes and GitHub draft instructions. At preparation time GitHub had no releases. No Android SDK or signing key available here; actual signed APK, release-build checks, device acceptance and publication remain pending.

## v0.2.11 checks

- Saved tracks never compose the playback-buffering indicator. The initial unknown library state is distinguished from an empty loaded library, avoiding an incorrect online indicator before Room emits its first result. Online tracks keep the cancellable 350 ms delay. Errors, playback state, seek commands and download statistics remain unchanged.
- 4/4 revised Kotlin coroutine tests passed locally: all eight saved/buffering/error combinations, transient online buffering, sustained online buffering and cancellation across tracks. Verified exact source and annotated test Git blob hashes (6b47b14bcdb1f235d764e8d6be0e3a45f3825521, fe86c3ee4ca6828928eb6d677b487c26449ab1e5). Annotations were removed only in the standalone JVM harness. Prior six independent suites rerun: 59/59. Total 63/63. Simulated installer tests 32/32 and Bash syntax PASS.
- No new dependencies, permissions, storage migrations or changes to playback and download implementation. Android SDK/Gradle and device unavailable; actual APK compilation and Compose rendering remain unverified. No GitHub Actions run. Acceptance: seek in saved tracks while offline, including during initial library loading; no buffering bar should appear. Verify sustained online buffering and visible playback errors, and confirm active download progress still appears.

## Previous baseline (0.2.10)

## v0.2.10 checks

- Root cause in source: PlayerScreen rendered a LinearProgressIndicator directly whenever PlaybackUi.buffering matched Media3 STATE_BUFFERING. This state also covers local seeking and decoder preparation; it is not proof of network traffic. PlaybackService resolves an available valid saved file before online audio resolution.
- The player now waits for continuous buffering (750 ms for saved, 350 ms for other tracks) before showing its indicator. The conditional composable is disposed when buffering ends or an error occurs; LaunchedEffect is cancelled when leaving the composition or changing track/source-saved status. Raw buffering, audio priority, seek commands, local resolution, saved/download diagnostics and playback controls are unchanged. No new dependencies.
- 4/4 new coroutine JVM tests executed with the local Kotlin compiler: short saved seek and online buffering cancellation, sustained buffering after grace period and cancellation across tracks. Production and annotated test blob hashes verified against local files (4c6e3998aec195c25b24bf117aff25f85277b9eb, 32f3d29270397332ef93aeed8ee596591ac86857; annotations removed only in standalone harness). Previous six local compiled test suites rerun: 13/13, 8/8, 5/5, 16/16, 11/11 and 6/6 methods. Total 63/63. Simulated installer tests 32/32 and Bash syntax PASS.
- Android SDK/Gradle and device unavailable: actual APK compilation and Compose rendering are not verified. Local coroutine tests do not establish seek latency or actual network use on a device. No GitHub Actions run. Acceptance: open a saved song with airplane mode enabled, seek repeatedly in both directions while playing and paused, verify no short indicator flash or layout shift, then compare an online song with prolonged buffering and verify that the indicator and errors remain visible when appropriate.

## Previous baseline (0.2.9)

## v0.2.9 checks

- 6/6 new Kotlin JVM test methods executed locally: exact phone dimensions and pixel-byte estimate, smaller windows, landscape, source/4096-pixel bounds, legacy sample selection, and 5,000 deterministic randomized image/window combinations. Exact production and annotated test source blob hashes match the locally tested files (1949fd363c6706c8630f83d16e2799d3df1c0721, 11f6922fd01dbe882ee16f71db1bb6a2a77f7761; test annotations removed only for the local standalone runner). Previous 53/53 JVM regression methods rerun; total 59/59. Simulated installer tests 32/32 and Bash syntax PASS.
- Decoded the original 2823 × 5016 RGB WebP with Pillow, verified its unchanged size (378,182 bytes) and Git blob SHA ed0a97bb5cb2ad3f48e867a676926055da2b8e35. No asset recompression or new dependency.
- Checked ImageDecoder.setTargetSize/setCrop (API 28+), WindowManager.currentWindowMetrics (API 30+) and BitmapFactory sampling against official Android documentation. The shared theme now holds a background-decoded ImageBitmap keyed by window pixel size and resources, not tab or playback state. Modern window bounds exclude IME resizing effects; older configurations use dp/density. Errors leave the theme's plain background and generate a diagnostic event.
- Added real Android instrumentation tests for bundled-image output dimensions and the legacy decoder in portrait and landscape. These are authored but not executed here. Android SDK/Gradle/device unavailable; full APK build, actual decoding, UI and resource profiling remain unverified. No GitHub Actions run.
- Calculated final bitmap at 1344 × 2992: 16,084,992 bytes (15.34 MiB), compared with 56,640,672 bytes (54.02 MiB) at full source size, about 71.6% less for 32-bit pixel storage. This is not a measurement of total process or GPU memory. Decoder intermediate allocations can exceed the final size, especially with the API 26/27 fallback and large windows; replacement bitmaps may briefly overlap during resizing. Final longest side capped at 4096 and never upscaled past source. The chosen source and normal phone visual resolution are retained.
- Device acceptance: switch tabs, type a search, rotate/resize, change light/dark theme, inspect wallpaper.decoded events (windowWidth/windowHeight/width/height/pixelBytes) in exported logs; compare rendered crop and measure actual memory with Android tooling.

## Previous baseline (0.2.8)

## v0.2.8 checks

- Decoded the exact selected WebP successfully with Pillow: RGB, 2823 × 5016, 378,182 bytes. Original SHA-256: 7e420176a33f55cd4acbef801fca34fbd2690f0aa214483a03e9db782ee85875. Git blob SHA ed0a97bb5cb2ad3f48e867a676926055da2b8e35 matches the local file; no recompression.
- Reran all five existing compiled local JVM harnesses: 13/13, 8/8, 5/5, 16/16 and 11/11 methods (53/53 total). Simulated installer tests 32/32 and Bash syntax PASS. Core and installer source unchanged.
- Replaced the existing drawable-nodpi/hub_background.webp in place. Theme code, light mode, offline behavior and resource identifier unchanged; versionCode incremented to 13.
- Full-size RGBA decode can occupy approximately 54.02 MiB before renderer overhead; older devices may have texture-size constraints. This is a calculated memory estimate, not measured Android memory usage. Actual APK compilation, on-device rendering and memory profiling remain pending; no Android SDK or phone available here. No GitHub Actions run.

## Previous baseline (0.2.7)

## v0.2.7 checks

- The original uploaded 941 × 1672 RGB WebP was decoded locally without error. The exact 5,860-byte asset was transferred without recompression; its Git blob SHA matches the local file (3bd956d4c9caa1167e771ea138afc06c52cb69c0).
- Local sRGB pixel checks against the brightest source pixel gave minimum text/background contrast ratios of 10.21:1 for onBackground, 6.87:1 for onSurfaceVariant and 7.82:1 for primary. These are source-image checks, not Android-rendered accessibility measurements.
- Reran 53/53 existing JVM methods and 32/32 simulated installer tests successfully; installer shell syntax passes. Production core and installer scripts unchanged.
- Single drawable-nodpi image at the theme root, dark theme only; scaffold and top header are transparent with explicit foreground colors. ContentScale.Crop preserves aspect ratio, existing navigation and panel surfaces remain opaque. Light theme and system theme behavior preserved. No new dependencies, permissions, network access or changes to playback and storage.
- Android SDK/device unavailable: actual APK compilation, system bars, Compose rendering, memory profiling and appearance on both themes and across screen sizes remain unverified. No GitHub Actions run. On-device acceptance: switch all tabs and settings in dark/light/system modes, rotate, scroll, and verify background and readable controls.

## Previous baseline (0.2.6)

## v0.2.6 checks

- Reran 53/53 current JVM regression methods using the existing local compiled harnesses (13 basic core, 8 metrics/logs, 5 access errors, 16 range/pagination, 11 sorting/WEB fallback). The 32/32 simulated installer tests passed; shell syntax checked. Production core and installer files were not changed.
- Source review: active and failed downloads retain visible diagnostics; completed saves start collapsed; track identity, saved-copy timestamp and active-job identity reset expansion. The saved row contains status, exact file size, an animated chevron and an independent delete action. Height/fade transition collapses diagnostics after completion. The player keys the panel by track ID to prevent stale WorkManager observations and expansion state crossing tracks.
- Historical reports remain in existing WorkManager storage; if a report was pruned or unavailable, expanding displays an explicit unavailable message. No new dependencies, permissions, storage schema changes or download implementation changes.
- Actual Android compilation, animation/rendering and touch interaction have not been tested here (SDK/device unavailable). On-device acceptance: start a download, verify live diagnostics, wait for smooth collapse, expand/collapse, switch tracks, reopen a saved track, and confirm delete works independently. No GitHub Actions run.

## Previous baseline (0.2.5)

## v0.2.5 checks

- 4/4 updated sorting JVM methods passed (relevance, both duration orders, stable ties, saved newest/oldest, queue index, exact allowed modes and compatibility with removed preferences). Exact production and test blobs checked against local hashes. Seven public WEB fallback tests and 42 previous independent JVM tests also passed: total 53/53. The unchanged simulated installer suite passed 32/32.
- Removed sorting code for title, channel and file size; original preference keys and remaining enum names retained. Unsupported old values return to ORIGINAL. Instrumentation test updated for allowed settings and normalization; not executed here.
- Saved header now contains one compact count/storage chip and adjacent sort icon; the separate library sort row and large offline heading were removed. The audio library size calculation, saved files, search paging, playback, download and extraction are unchanged. Both themes use existing theme colors.
- Full Android compilation, actual header rendering and live YouTube remain unverified in this environment. No GitHub Actions run. On-device acceptance: verify count/size after saving and removing a track; verify remaining sort choices and preserved queues, including an upgrade from removed sort preferences.

## Previous baseline (0.2.4)

## v0.2.4 checks

- 10/10 new local Kotlin JVM methods passed with the exact production and test blobs: eligible fallback, original source preservation, restricted-content exclusion, cancellation, same-ID public response guard, bounded embedded-JSON extraction, audio URL/MIME validation, sorting stability, duration/size/date ordering and preference validation.
- 42/42 prior independent JVM methods rerun using the existing local compiled harnesses (13 basic core, 8 metrics/log, 5 access errors, 16 range/pagination). Total 52/52. Simulated installer regressions 32/32 and Bash syntax PASS.
- Verified the pinned NewPipeExtractor v0.27.1 public JavaScript player-manager signatures, search factory (sortFilter is unused), nanojson revision e9d656ddb49a412a5a0a5d5ef20ca7ef09549996 and JsonObject accessors in their upstream sources. Same existing JSON dependency now explicitly on the compile classpath; no additional library artifacts intended.
- Added four extractor JSON-fixture tests covering audio-only candidate selection, DRM/host filtering, public playability and same-video guard, missing direct audio, and recovery from an unusable format; added opt-in exact-video live test and extended Android DataStore persistence assertions. These tests are authored but not executed here: Android SDK/Gradle and the pinned dependency artifacts are unavailable, and DNS resolution for YouTube fails. No GitHub Actions run.
- Decisions: one bounded anonymous watch-page fallback (6 MiB decompressed response cap, 15 s HTTP call timeout; existing upstream signature handling may make additional requests). Uses only permitted same-ID, direct audio candidates; no authenticated session, DRM, restriction bypass, third-party proxy, alternate ID, or video download. The WEB client may expose only SABR or no usable audio URL, so this is not a guaranteed repair of the user-reported video. The diagnostic RESOLVED event only reports obtaining a URL.
- Search sorting is local to the current page to retain lazy pagination; saved sorting covers the entire offline library. Defaults preserve old behavior. No Room changes. Existing queues remain unchanged until the user selects a track.
- Device acceptance: run make check / make run / make device-test. Verify all sort modes, persistence after restart, queue index for reordered results and uninterrupted playing track during sorting. Test the incident video in the app, compare with a known-working track and an offline file, and inspect audio.webFallback events in exported logs. The exact-video test is available using make live-test MUSICHUB_LIVE_QUERY="music" MUSICHUB_LIVE_VIDEO_ID=y_WxfQFc414. The real Android APK and live extraction remain unverified.

## Previous baseline (0.2.3)

## v0.2.3 checks

- 8/8 new range transfer Kotlin tests and 8/8 pagination Kotlin tests passed with the local JVM compiler. Exact checked-in production/test blob hashes match the tested files. The range suite includes an actual loopback HTTP server, byte-for-byte reconstruction under concurrent requests, 1/2/4 selection, strict range headers, signed URL identity, persisted completed chunks, cache prefix reuse, ordinary-download fallback, retry of a truncated block, unknown length and invalid content/encoding rejection. Pagination tests include a two-page jump and known final-page clamping.
- 26/26 previous independent Kotlin tests rerun successfully (existing local compiled harnesses): 13 core track/audio tests, 8 metrics/log tests, 5 access failure tests. Total 42/42 JVM test methods. 32/32 simulated installer tests passed; shell syntax checked.
- DownloadReport exact production blob 0840129eb0e519ac0e488da57b2bc66749f64a1a: 14 local assertions against minimal Android/WorkManager API stubs, including new strategy, network and reused byte metrics. AudioPriority exact production blob 1bed30c8e378ba6c3cfc7235992fe104d7fab3de: 6 assertions, blocking new artwork while either audio activity flag is active and releasing afterward. These are not Android integration runs.
- Reviewed Media3 1.9.4 SimpleCache, CacheDataSource, CacheDataSink, DataSpec, StandaloneDatabaseProvider and ByteArrayDataSource APIs and dependency graph upstream. Added real Android instrumentation coverage for copying committed playback cache bytes without opening an upstream source and DownloadReport Data round-trip; tests authored, not compiled/run here.
- Implementation decisions: range mode for known-size files up to 128 MiB, 512 KiB blocks, initial measured rate selects up to four requests, one track transfer at a time. Unknown/larger files and unsupported/malformed ranges use the single-stream fallback. Completed blocks persist best-effort across retry; representation must match; partially written blocks are never reused. 96 MiB playback cache and 256 MiB partial-file budget (cleanup on new range jobs, 24-hour age). Network byte counts describe body bytes, not TCP/TLS overhead. Transfer time includes local assembly. No server checksum is available, so verification is range/length/optional ETag consistency rather than an upstream cryptographic hash.
- No new third-party artifacts, permissions, Room schema changes or deletion of saved audio. The existing pinned coroutine dependency is now used by core production code.
- Android SDK/Gradle and a physical device are unavailable here. No APK, Compose rendering, real Android cache/WorkManager instrumentation, or live YouTube speed benchmark has been run. The separate upstream playability refusal from v0.2.2 is still unresolved; transfer optimization starts only after a valid audio URL is obtained. No GitHub Actions run.

## Device acceptance for v0.2.3

Run make check, make run, make device-test. Check the footer on pages 1/3/last and direct jumps to already fetched and unfetched results; music queue must not change. On an available audio stream compare baseline and new time on the same connection, inspect mode/streams/networkBytes/reusedBytes in exported logs, play first then save, interrupt the transfer and retry, verify cached/saved playback offline, compare downloaded file length and playback. Confirm that downloads still work when the server ignores Range and that artwork requests resume after buffering or download.



## v0.2.2 incident diagnostics

- User device log (Pixel 8 Pro, Android 36, app 0.2.1): search returned 20 results, all 44 HTTP requests returned 200, but 16 stream resolution failures, four terminal playback failures and one download failure occurred before bytes were transferred. NewPipeExtractor v0.27.1 raised ContentNotAvailableException in VISIONOS playability checking. The original error message was intentionally omitted from the exported log.
- Upstream stable v0.27.1 is still current; source and Media3 1.9.4 retry policy API were reviewed. No unverified extractor replacement or bypass of content restrictions.
- Hotfix wraps availability failures into a typed IOException, records allowlisted status/reason and track hash, disables automatic Media3 retry for that error only, shows download refusal and mini-player error state. Manual retry remains possible; normal transient I/O policy unchanged.
- 5/5 new JVM tests passed for classification, nested errors and diagnostic privacy; production and test blobs matched local hashes. Actual Android build and live YouTube playback are not verified here. This is a diagnostic/retry hotfix; root cause of the upstream refusal remains unresolved.
- No changes to saved audio, Room schema or dependency versions. No GitHub Actions run.

## v0.2.1 checks

- 7/7 new SearchPager Kotlin test methods executed in the available local JVM environment, with exact production/test blob hashes verified: page slicing, lazy continuation fetch, deduplication, filtered/empty batches, page-size validation, cache reuse, terminal/repeated cursor, retry after failure, request cap and cancellation.
- 21/21 prior JVM test methods rerun with existing compiled local harnesses; 32/32 bootstrap/deployment Python tests rerun with unchanged Makefile and scripts. Bash syntax passes.
- Verified the pinned NewPipeExtractor v0.27.1 ListExtractor.InfoItemsPage, Page.isValid/getId/getUrl and YoutubeSearchExtractor continuation API in upstream source. The extractor's internal NewPipe Page type is not exposed to the app module.
- 13/13 local filesystem assertions passed against the exact Library.kt production blob (8393337e3d84c4a5609e5d026580821df5962b3c) with minimal Android/Room type stubs and an in-memory DAO: saved cover persistence and reopening, missing/empty/oversized cover handling, preserving/replacing existing cover, concurrent save/delete, reconciliation and temporary-file cleanup. This is not a real Room instrumentation run.
- Added Android instrumentation assertions for page size persistence and invalid-setting fallback, permanent cover replacement, missing-cover detection and removal. Added opt-in live pagination test. These are authored but not executed here.
- Static review: animation uses actual MediaController.isPlaying and visible lifecycle state; previous/next navigation retains a playing queue; new searches cancel pending loads; failed continuation retains the last page; image loads use bounded concurrency/caches and never request network while offline; permanent files remain outside the HTTP cache. Old saved audio is preserved and missing covers retry independently.
- No new dependencies, permissions or destructive Room changes. Search page options 10/20/30/50 and current-page queue are UX decisions; default remains 20.
- Android SDK, Gradle and physical device unavailable in this environment, and network DNS fails. Actual APK compilation, Compose rendering, WorkManager backfill, offline cover display, live YouTube pagination and device resource usage remain pending. No GitHub Actions run.

## Acceptance checks for v0.2.1

Run make check, make run and make device-test on a development phone. Verify both themes, animated bars while playing and static bars when paused/buffering/backgrounded; search 20/10/30/50 results with previous/next, failed page retry, end of results and preserved playback queue; thumbnail loading on scroll, cache reuse, saved covers after restarting offline, old missing covers after reconnecting, removal of audio and cover together. Opt-in live extraction/pagination: make live-test MUSICHUB_LIVE_QUERY="your query".

## Previous baseline (0.2.0)

## v0.2.0 checks

- 8/8 new Kotlin test methods executed with the local Kotlin compiler: transfer rate, ETA, throttling, unknown length/zero speed, monotonic samples, autosave gate, cover URL validation, bounded log rotation, privacy and concurrent writers. New production/test source blob hashes match the tested files.
- 13/13 existing core Kotlin tests rerun successfully (local compiled harness); combined 21/21 core methods.
- 32/32 Makefile/bootstrap/deployment unittest cases rerun successfully using isolated simulated SDK/ADB/Gradle tools; unchanged scripts match repository hashes.
- DownloadReport phase timing, percentages and field round-trip checked by compiling the exact production source with minimal Android/WorkManager API stubs (10 assertions). This is not a real WorkManager integration test.
- Static resource graph: all 15 referenced drawable IDs resolve; 20 new resource XML files passed a basic opening/closing tag structure check (not AAPT2 validation).
- Media3 1.9.4 OkHttpDataSource Factory constructor, setUserAgent method and upstream OkHttp 4.12.0 pin verified in upstream source. No major library upgrades.
- Added real Android instrumentation tests for SettingsStore defaults/persistence, DownloadReport WorkManager Data round-trip, and Library cover persistence/removal/reconciliation. These have not been compiled or run here.
- No database schema change or destructive migration. Existing saved audio stays intact. Only artwork for the current track is fetched; saved artwork is stored alongside audio, with a bounded in-memory cache and placeholder.
- Default dark theme retains existing behavior; system theme is optional. Autosave starts on actual playback, defaults off, uses unique WorkManager jobs. Download rate/ETA are estimates; a faster server response cannot be guaranteed.
- Network probe still fails DNS resolution for Maven Central; Android SDK, Gradle and ADB unavailable. Actual APK compilation, Android lint, device UI/launcher rendering, live YouTube downloads and device profiling remain pending. No GitHub Actions used.

## Previous baseline (0.1.3)

## Verified in the local execution environment

- 13/13 core Kotlin test methods passed, comprising 43 assertions: track IDs, duration and byte formatting, size estimates and overflow, playback-state normalization, byte-for-byte transfer, progress, invalid lengths, cancellation, direct HTTPS source validation and size metadata priority. Executed with the available Kotlin 1.9.0 compiler targeting JVM 17 on JDK 21, invoking the checked-in test methods with a small local runner because Gradle/JUnit dependencies could not be fetched.
- 32/32 Python unittest cases passed against the actual Makefile and shell script using isolated fake SDK, JDK, Gradle and ADB commands. The 14 new cases cover read-only planning, Unity SDK and JDK discovery, Android Studio JBR discovery, local copying of missing SDK packages, reuse of cached Gradle bin/all or explicitly installed Gradle, offline fail-fast without downloads, and installing an existing APK with only ADB. The original SDK-install test now verifies only the missing package is requested. Covers existing and missing toolchains, verified JDK installation/reuse, SHA-256 rejection, license/package failure, device selection, unauthorized devices, build/install/start failures and explicit live test invocation.
- Shell syntax checked with `bash -n`. Gradle 8.13 wrapper distribution checksum matches the published checksum.
- Read NewPipeExtractor v0.27.1 source and Media3 1.9.4 source to verify relevant API signatures. Fixed the search initialization defect: call `fetchPage()` before `initialPage.items`. Extract audio size from ItagItem metadata first, then URL, then bitrate/duration; reject inconsistent transfer lengths.
- Reviewed dependency compatibility against official Android/Kotlin/KSP release documentation. KGP 2.2.21 is outside the fully supported AGP 8.13.2 range; replaced with Kotlin 2.3.21 and KSP 2.3.15. Upgraded WorkManager to 2.11.2 and Compose Foundation to 1.10.6 (patch releases). Kept AGP 8.13.2, Gradle 8.13, compile SDK 36.1, target SDK 36, JDK 17, minSdk 26 and NewPipeExtractor 0.27.1. Other stable pins retained to avoid unrelated major SDK migration.
- Static lifecycle review: bounded audio URL cache, conflated state writes, bounded 64 KiB download buffer, listener removal, controller/session/player release and service-scope cancellation. Restrict external trusted media controllers to transport controls; queue changes remain app-owned. No measured Android memory, energy or device concurrency results.

The 13 core Kotlin test methods were rerun successfully (existing local compiled harness; no Kotlin source changes in this iteration). Bash syntax and Python compilation checked. Android SDK and actual macOS/phone integration remain unavailable here. The discovery script targets macOS/Linux; test fixtures simulate macOS Unity directory layout under Linux. No Android build or APK generated in this iteration.

## Pending

Run `make check`, `make run`, and `make device-test` on the Mac/phone. Verify light/dark theme, app icon, player cover online/offline, default-off autosave across foreground/background track transitions, successful and failed downloads with metrics, TXT export/clear, and upgrading an existing library without loss. Real download speeds and rendering are not yet measured.

| Area | Test |
| --- | --- |
| Gradle dependency resolution, Android compilation, lint | `make check` |
| NewPipe audio selection with actual dependency | Extractor fixture tests via `make test` |
| Live YouTube search and audio metadata | `make live-test MUSICHUB_LIVE_QUERY="your query"` |
| Room publish, exact file size, duplicate handling, delete, reconciliation | `make device-test` (isolated in-memory database) |
| Real Media3 local audio, paused prepare, seek, next/previous, repeat one/all, shuffle, end of queue | `make device-test` (generated WAV fixtures) |
| Background/lockscreen/notification/headset/call recovery, WorkManager real download/network loss, process death restore, UI/manual acceptance | Physical device; original acceptance checklist |
| Memory leaks, CPU, battery, prolonged background playback | Device profiling; no measurements available here |

A real `make setup` invocation failed at the initial JDK download: curl error 6, DNS could not resolve api.adoptium.net. Google Maven, Gradle distribution, JitPack and YouTube hosts also could not be resolved; Android SDK, ADB and a physical device are absent. No APK build, Android instrumentation run, or actual live extraction has been completed. No GitHub Actions were run. The checked-in Android tests are authored but uncompiled in this environment.

Scope decisions: direct progressive HTTPS audio only, no video fallback; live/unknown-duration videos excluded; Android audio focus handles interruptions subject to device verification; Android force-stop can suspend WorkManager. The initial bootstrap supports macOS Intel/ARM and Linux x86-64; Android SDK license acceptance remains a user decision.

Official references:
- https://developer.android.com/build/releases/agp-8-13-0-release-notes
- https://kotlinlang.org/docs/gradle-configure-project.html
- https://github.com/google/ksp/releases/tag/2.3.15
- https://developer.android.com/jetpack/androidx/releases/work
- https://developer.android.com/jetpack/androidx/releases/compose-foundation
- https://github.com/TeamNewPipe/NewPipeExtractor/releases/tag/v0.27.1
- https://gradle.org/release-checksums/
