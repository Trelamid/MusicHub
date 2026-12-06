[Русский](REQUIREMENTS.md) | **English**

# MusicHub — original specification

Android, Kotlin, Jetpack Compose. Search YouTube videos and play the audio stream only, without downloading or displaying the video stream. Save audio for offline listening.

## Navigation
- Bottom tabs: Search, Player, Saved.
- On Search and Saved, a mini player sits above the navigation bar: title, pause, next; tapping it opens the Player.

## Search
- Search bar; results with thumbnails: title, channel, duration, "saved" badge.
- Tapping a result starts the track; the queue is the current page of search results.
- States: loading, nothing found, no network.

## Player
- Title, channel, seek bar, current time, duration.
- Pause, previous, next, repeat (off/one/whole queue), shuffle.
- "Save · ~4 MB" button: estimate based on audio stream data, otherwise bitrate × duration.
- During download, progress is shown; for a saved track the button deletes the file.

## Saved
- Number of tracks and total storage used.
- Rows: thumbnail, title, channel, duration, size.
- Tapping plays from the file; the queue is the list of saved tracks.
- After a deletion the total size is recalculated immediately.
- The tab works fully offline.

## Queue
- Equals the list the track was started from (the current search page or all saved tracks).
- When the queue ends and repeat is off, playback stops.
- A saved track is always played from the file, including when started from search.

## Background and system
- Playback with the screen off and the app minimized.
- Control from the notification shade, the lock screen and headset buttons.
- Pause when headphones are disconnected and during a call; resume after the call.

## Saving
- Background downloads are not interrupted when leaving the app.
- Files are stored in the app's folder.
- On error, a message and a retry button are shown.

## Sizes
- MB with one decimal place ("4.2 MB"; "4,2 МБ" with the Russian decimal comma); the overall total switches to GB as it grows.
- Divisor 1024.
- After download, the size is taken from the file and written to the database; the total size is the sum over the database.

## State persistence
- On launch, restore the track, position, queue, repeat and shuffle modes.
- No autoplay; playback starts only after Play.

## Technologies
- Kotlin, Jetpack Compose.
- Media3: ExoPlayer and MediaSessionService.
- NewPipeExtractor on the device, in a separate module, no server.
- WorkManager for downloads.
- Room for saved tracks; DataStore for player state.

## Out of scope
Playlists, accounts, recommendations, lyrics, equalizer.

## Addendum v0.2.0 (agreed with the user)

1. Updated Material 3 interface: vector navigation, player and mini player controls, screen states, a shared color system.
2. Adaptive app icon, including monochrome for Android 13+.
3. Current track artwork in the player and mini player; local artwork cache for saved tracks, placeholder when no image is available.
4. Settings via the top bar: dark, light and system theme; auto-save when a track is actually played, off by default. Settings stored in DataStore.
5. In the saving area: stage, bytes, percentage, MB/s, ETA, time spent obtaining the link, connecting and downloading. After completion a summary is shown; on error, the last stage and the HTTP status, if available.
6. A shared OkHttp pool for extraction, playback, audio downloads and artwork. Progress updates no more than once per second, notifications no more than once every two seconds (plus stage changes); the link is requested again if the cached URL is rejected.
7. Local diagnostic logs (up to 5 MiB): HTTP statuses, durations, stages, exception stack traces and types; TXT export via the system save dialog, clearing from settings. Secrets, URLs and search queries are not stored.

## Addendum v0.2.1 (agreed with the user)

- A decorative animated five-bar indicator in the mini player and on the current track's artwork in lists. The animation runs only during actual playback while the UI is visible; pause, buffering and going to the background stop it. No audio analysis, new permissions or libraries.
- Artwork in search and saved: lazy loading while scrolling, at most four parallel network requests, an 8 MiB in-memory cache of encoded images and up to 24 MiB HTTP disk cache. Artwork for saved songs is stored permanently next to the audio and deleted together with it; if missing, limited background recovery attempts are made. If an image is unavailable, a placeholder is shown; saving audio does not depend on whether the image loads. The total library size still counts audio only.
- Paginated search via NewPipeExtractor continuation, 20 tracks by default. Settings: 10, 20, 30 or 50 tracks per page, stored in DataStore. Page numbers at the end of the scrollable list (see addendum v0.2.3), a metadata cache for previous pages, deduplication, handling of errors and of the last page. Changing the page does not interrupt the current queue; a new queue is created when a track is selected.

## Addendum v0.2.3 (agreed with the user)

- Pagination after the last row of search results, not pinned to the top. The current page is highlighted and up to two neighboring pages on each side are available (for example, 1, 2, 3, 4, 5 on page 3). When the end is unknown, the next pages are checked via continuation tokens; once the end is reached, extra numbers disappear. Navigating does not change the current queue.
- Accelerated HTTP Range downloading: 512 KiB chunks, choosing 1/2/4 parallel requests based on the speed of the first chunk, verifying the HTTP status, exact Content-Range, length and ETag consistency when present. Only the complete file is assembled and published. If ranges are not supported or the length is unknown, a verified single-stream download is used.
- Completed chunks are restored on retry for the same audio stream version; chunked mode is limited to files up to 128 MiB. Temporary parts are deleted on success and expire after 24 hours, with a 256 MiB budget; Media3 LRU cache of 96 MiB, already committed playback bytes are reused. New network artwork loads wait until the audio transfer or buffering finishes. One track is downloaded at a time, with up to four requests within it.
- Saving panel and log export: mode, number of streams, reused and network-fetched bytes, actual network speed and ETA. Limited automatic retries for transient network errors; content availability refusals are not bypassed. No new permissions.

## Addendum v0.2.4 (agreed with the user)

- Fallback local audio retrieval for public videos on a general UNPLAYABLE/ERROR failure with the category UNAVAILABLE or APP_REJECTED. The primary NewPipeExtractor remains unchanged. A single attempt to read the anonymous WEB page for the same ID; requires status OK, the video not being private/live, and a separate unprotected HTTPS audio stream. No account cookies, track substitution, server or bypassing of access restrictions. If there is no direct audio (including SABR-only), the original error is kept. Log export records the stage and result of the fallback extraction.
- Sorting of the current search page: relevance, title A–Z/Z–A, channel, duration ascending/descending. Whole library: additionally newest/oldest saved first, size ascending/descending. Separate sort settings are stored in DataStore. A new queue matches the visible list; an existing queue is not changed by sorting. Global sorting of all YouTube results is not claimed.

## Addendum v0.2.5 (agreed with the user)

- Search sorting: relevance, duration ascending/descending. In saved: newest/oldest first, duration ascending/descending. Sorting by title, channel and size has been removed from the logic and the UI. Old values of removed settings revert to the default order.
- Compact saved-tracks bar: only the number of tracks and the total size, with a sort button next to it. The large "Saved offline" heading and the separate sort row have been removed.

## Addendum v0.2.6 (agreed with the user)

- During download and on error, the statistics are expanded. After saving completes, the details collapse smoothly, leaving a compact "Saved · size" row with an arrow and a delete button. Tapping the row expands/collapses the statistics. When a saved track is opened or playback moves to another track, the details are collapsed by default. If the historical WorkManager report has been deleted, a message says the statistics are unavailable. The metrics themselves and log export are unchanged.

## Addendum v0.2.7 (agreed with the user)

- The app-wide background in the dark theme is the user-selected image "Dark waves in green haze", source WebP 941 × 1672, 5860 bytes. A bundled local resource, no network download. Search, player, library and settings share a common background layer; the light theme stays a solid color. Scaled preserving the aspect ratio and cropped to fit the window. Text colors, controls and navigation surfaces are preserved.

## Addendum v0.2.8 (agreed with the user)

- Replace the previous dark theme background with the selected maximum-quality version (WebP 2823 × 5016, 378182 bytes), without additional compression. Keep the existing background and light theme behavior.

## Addendum v0.2.9 (agreed with the user)

- Keep the original maximum-quality background. Decode it asynchronously to the window size, preserving the aspect ratio with center cropping. On Android 9+ use ImageDecoder; on Android 8/8.1 use BitmapFactory with sampling and final scaling. Do not upscale the decoded background beyond the source resolution; limit its long side to 4096 pixels. One instance per current window size, reused when switching tabs. Write the decoded background size to the diagnostic logs; on error, use the theme's solid background.

## Addendum v0.2.10 (UI fix)

- Eliminate brief flickering of the buffering bar when seeking. Show the indicator only for continuous buffering longer than 750 ms for a saved track and 350 ms for others. Cancel showing it when buffering ends, on error or on track change. Do not change the actual seek commands, Media3 buffering, local audio reading or save progress.

## Addendum v0.2.11 (user clarification)

- Completely disable the playback buffering indicator for saved tracks, regardless of buffering duration. The indicator is also hidden until the list of saved tracks has been loaded. For online tracks the 350 ms delay remains. Playback errors, download progress and the actual operation of Media3 are unchanged.

## Development rules
Compact, maintainable code; verify that APIs and dependencies are up to date. Tests run locally, not via GitHub Actions. Changes are published to the main GitHub branch. Report on the tests actually run and any blockers.
