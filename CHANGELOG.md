# MusicHub — история изменений

## Version 0.2.17 (experimental branch)

- Replace liked-video OAuth feed with the signed-in ordinary YouTube WEB InnerTube browse endpoint, FEwhat_to_watch. Preserve YouTube order, skip unsupported entries and automatically append further recommendations near the end of the list, using the original feed continuations and excluding duplicates across pages. No YouTube Music, local recommendation ranking or liked-video fallback.
- Connect recommendations in an embedded official YouTube page, without a session file. Validate the signed-in InnerTube response before encrypted Android Keystore storage; clear temporary WebView data on exit. Compact single-button entry points, status and reconnect/unlink actions. Google may deny embedded sign-in; no user-agent spoofing or workaround.
- Horizontal swipe on the mini-player dismisses it, stops playback, and clears the queue and persisted current track. Search, saving, library and updater remain unchanged. Real Android build and authenticated live acceptance pending.

## Version 0.2.16

- Built-in GitHub Releases updater: automatic startup check once per 24 hours, manual check, cached result, version and release notes, transfer size and savings, progress and cancellation.
- Byte-exact differential updates (MHDELTA1, gzip-compressed rolling-block COPY/LITERAL format) from up to three preceding stable releases. Exact source SHA-256 required; only smaller verified patches are included. Full APK available if the patch is absent, incompatible or fails.
- Verify asset SHA-256 and reconstructed APK size, package, newer versionCode, exact versionName and matching installed signer; Android PackageInstaller with explicit installation permission and system confirmation. No changes to library, playback, settings storage or Google OAuth.
- `make release` generates `MusicHub.apk`, `update.json` and eligible patches; `make publish` validates artifact hashes, source commit and production signer metadata, then publishes all listed assets via GitHub CLI.

## Version 0.2.15

- Show the linked Google account email in the compact Settings account card using the existing persisted account name. Keep the identity through refresh/error states and clear it when local unlink completes. No additional OAuth scopes or storage.

- Compact YouTube account settings with a link button, connected-state check icon, icon-only unlink/retry actions and conditional diagnostics. Moved link-opening settings below automatic track saving.

- Android VIEW filters for public YouTube, YouTube Music and youtu.be video URLs, with exact watch paths and fixed-length short/Shorts/live paths. User-initiated Settings action opens Android's supported-link settings (app details fallback on older devices). No automatic claim of third-party domain ownership.
- Reuse the existing validated shared-track pipeline; YouTube Music links now supported. No account or playback-engine changes. Manifest resolution and end-to-end routing need on-device verification.

## Version 0.2.14

- `make release` now writes the verified signed APK directly to `app/build/outputs/signed/MusicHub.apk`, matching the stable GitHub Latest download URL. No manual rename required; versionName/versionCode and verification-before-replacement remain unchanged.

- Added redacted Google authorization diagnostics, consent-result status and YouTube API error reasons to distinguish OAuth configuration, permission and network failures.

- Library export/import via Android document picker. Streamed ZIP, bounded entries, duplicate-safe merge, saved dates and covers, progress, partial-import reporting. No account data or logs.
- Empty search now offers direct Google account connection.
- Cloudflare Pages download buttons use a permanent /MusicHub.apk redirect to the latest published GitHub Release; release assets must use the fixed MusicHub.apk filename.
- Migrated all MusicHub HTTPS sharing and App Links to the sole fixed Cloudflare Pages host `musichub-app.pages.dev`; no legacy Workers host or configurable host override. The landing-page custom URI and incoming YouTube shares remain supported.
- Replaced manual cookie import with Google Play Services AuthorizationClient, read-only YouTube Data API for up to 50 public liked videos, explicit unlink/revoke and local legacy-session cleanup. The actual personal home feed is not available via the official API. OAuth client setup and Android acceptance are pending.

## Version 0.2.13

- Player share button and bottom sheet: Telegram, WhatsApp, copy link and Android Sharesheet. Shares only public track identifiers and metadata, never a signed media URL or session.
- Cold/warm incoming MusicHub deep links and YouTube text shares. Local saved track first, separate metadata lookup otherwise; reuse the existing playback queue. Strict URL/ID validation, cancellation and one-time request consumption.
- HTTPS App Links and a static Cloudflare landing site were introduced; the original Workers configuration was superseded in v0.2.14.
- No changes to playback service, download engine, search resolver or account session storage.

## Version 0.2.12

- Experimental, opt-in ordinary YouTube home recommendations in the empty search screen. Explicit import of a user-provided session, encrypted app-private storage, refresh and unlink. Metadata-only HTTPS client, separate from existing anonymous search/playback/download requests.
- Up to 50 regular video cards in original recommendation order; skips unsupported cards, live streams, Shorts, playlists and duplicates. Existing track rows and queue handling reused. No YouTube Music or new dependencies.
- Session-based import is not a Google OAuth sign-in; live account compatibility and Android acceptance remain unverified.

## Version 0.2.11

- Removes the playback-buffering progress bar entirely for saved tracks. Until the saved library has loaded, the indicator also remains hidden. Online tracks retain the 350 ms grace period. Playback errors, real decoder buffering, seeking and download progress are unchanged.

## Version 0.2.10

- Suppresses brief playback-buffering indicator flashes after a seek: the progress bar appears only after continuous buffering for 750 ms for a saved track or 350 ms for an online track. It disappears when buffering ends, is cancelled on track changes, and remains available for prolonged buffering. The grace period is presentation-only; playback, seek commands, actual buffer state, download progress and errors are unchanged.

## Version 0.2.9

- Retains the exact 2823 × 5016 maximum-quality WebP. The dark-theme wallpaper is decoded on a background dispatcher to the current window's pixel dimensions, using center-crop at decode time on Android 9+ and sampled decoding plus a final crop on Android 8/8.1. The output is never enlarged beyond the source and is limited to 4096 pixels per side. One Compose state reuses the result across tabs; a keyboard does not change modern window bounds.
- At a 1344 × 2992 window the final bitmap is approximately 15.34 MiB for 32-bit pixels instead of 54.02 MiB. This excludes temporary codec allocations and graphics overhead. Actual bitmap dimensions and byte count are recorded as wallpaper.decoded in local diagnostic logs. The original file, light theme and offline behavior are unchanged.

## Version 0.2.8

- Replaced the previous dark-theme wallpaper with the user-selected maximum-quality 2823 × 5016 WebP (378,182 bytes), preserving the exact file and existing theme behavior. The single bundled resource remains offline and is reused across all screens. A full-size 32-bit decoded bitmap can occupy approximately 54 MiB; device memory and rendering limits still require verification.

## Version 0.2.7

- The user-selected dark green/purple wave background is bundled as the original 941 × 1672 WebP (5,860 bytes), with no network request or additional dependency. One shared theme layer covers search, player, saved tracks and settings; the image fills the available window while preserving its aspect ratio.
- The dark theme uses transparent scaffold and header layers, preserving readable foreground colors and existing navigation/panel surfaces. Light mode remains plain. System mode follows the system theme.

## Version 0.2.6

- The completed download panel collapses with a height/fade animation, showing only "Saved · size", an expand chevron and delete action. Tap the saved header to expand or collapse available diagnostics; a different track or opening the player anew starts collapsed.
- Active downloads and failed saves still show details automatically. Historical statistics are available while their WorkManager result exists; if it has been pruned, the expanded panel reports that statistics are unavailable. Audio files and diagnostic logs are unchanged.

## Version 0.2.5

- Simplified sorting: search relevance and duration ascending/descending; saved library newest/oldest and duration ascending/descending. Removed title, channel and file-size sort modes from the implementation. Removed preferences fall back to the original order; supported preferences remain unchanged.
- Compact one-row saved-library header containing only track count and total storage, with an adjacent sort icon. Existing playback and download behavior is unchanged.

## Version 0.2.4

- The pinned NewPipeExtractor remains the primary audio resolver. Generic unavailable/client-rejected responses may trigger one local anonymous WEB watch-page resolution. The fallback requires an explicit OK response for the exact video ID and a non-DRM, non-live, separate HTTPS audio format. It never uses account cookies, replaces the selected track, or attempts to bypass private, login, paid, premium, geographic, age or bot restrictions. Public pages without compatible direct audio (including SABR-only responses) still fail gracefully. Uses the JSON parser already required by NewPipe and its existing signature utilities.
- Exported diagnostics include `audio.webFallback` with an anonymous track hash and outcome: ATTEMPT, RESOLVED, NO_RESPONSE, NOT_PUBLIC, NO_DIRECT_AUDIO or FAILED. RESOLVED means a URL was obtained, not that playback was verified.
- Search sorting applies within the current page: relevance (default), title ascending/descending, channel, duration ascending/descending. The pinned extractor does not implement a global YouTube sort parameter.
- Saved library sorting applies to all saved tracks: newest (default), oldest, title, channel, duration and file size. Each list's order is persisted independently. Selecting a track uses the displayed order for its new queue; sorting does not modify an existing playback queue.
- No new third-party artifacts or Android permissions. The same nanojson revision already used by NewPipe is explicitly added to the extractor's compile classpath. No Room schema changes or deletion of saved audio.

The specific incident video ID `y_WxfQFc414` played in an anonymous browser but was refused by the primary extractor. The fallback is implemented; its live availability for that video has not been verified. Reproduce on a device and export the log if the track still fails.

## Version 0.2.3

- Search page controls are a footer after the last result, with the current page and up to two neighbors in each direction. Direct jumps request missing continuation pages only as needed and stop at the actual last page.
- Audio saving uses verified 512 KiB HTTP ranges when the stream length is known and at most 128 MiB. The initial block measures throughput and selects 1, 2 or up to 4 concurrent requests. Unsupported or malformed range responses fall back to a checked single-stream transfer.
- Completed range blocks survive interrupted transfers and retries for the same representation. Cache/parts identity uses a SHA-256 digest; refreshed URLs can reuse data only if the stable media ID, format, revision and length match (otherwise the exact URL identity is used). Temporary parts are evicted after 24 hours or under a 256 MiB budget.
- Shared Media3 playback disk cache (96 MiB LRU); reuse committed cached byte prefixes without fetching them again. Temporary cache is best-effort and can be evicted by Android. Saved audio remains in the existing permanent library.
- One active track download at a time; new image requests wait for audio transfer or playback buffering. Cached images remain available. Transient transport failures have bounded retries; HTTP/access refusals retain their explicit diagnostics.
- Save panel reports mode, parallelism, reused bytes, network bytes, rate and ETA. Network payload rate excludes reused bytes. No new dependency artifacts or permissions.

Actual server throughput and Android cache integration are not yet measured on a phone. An upstream YouTube playability refusal still prevents retrieving an audio URL; faster transfer does not fix that refusal.

## Version 0.2.1

- Five-bar animated playback indicator in the mini-player and on the active track in search/saved lists. Animates only during actual playback while the UI is visible.
- Covers in both lists, lazy loading, up to four concurrent image requests, 8 MiB encoded-memory cache and 24 MiB HTTP disk cache; saved artwork is stored permanently alongside audio. Missing saved covers are backfilled with bounded WorkManager retries when connected.
- Search pagination via NewPipe continuation pages, 20 results by default; change to 10/20/30/50 in Settings → Search. Previously fetched metadata is reused. Selecting a result starts the current page as a queue; browsing does not modify an existing queue.
- No new third-party dependencies, permissions or Room schema changes.

## Version 0.2.0

- Updated Material 3 UI, vector controls, adaptive launcher icon and artwork for the current song.
- Settings (top-right): dark/light/system theme, optional autosave when playback actually starts (off by default), export and clear diagnostic logs.
- Download panel: phase, bytes, speed, remaining time, URL resolution, connection and transfer duration; last error diagnostics and completed totals.
- Shared OkHttp connection pool, throttled progress/notification writes, cached audio URL refresh on rejection. No major dependency upgrades; Media3 OkHttp data-source adapter uses the existing OkHttp 4.12.0 version.
- Existing Room schema and saved audio remain compatible. Offline artwork is stored separately alongside saved audio; library byte totals continue to count audio files only.

Подробные результаты проверок: [RELEASE_READINESS.md](RELEASE_READINESS.md).
