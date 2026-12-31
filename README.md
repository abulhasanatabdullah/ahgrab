# AHGrab

ভিডিও আর অডিও ডাউনলোডের Android অ্যাপ — YouTube, Facebook, Instagram, TikTok আর X থেকে।
বিজ্ঞাপন নেই, অ্যাকাউন্ট লাগে না।

## 👉 [ডাউনলোড করুন](https://abulhasanatabdullah.github.io/ahgrab-releases/)

Video and audio downloader for Android. No ads, no account.

**Share-sheet downloading** is the main flow:

Press **Share** inside YouTube / Facebook / Instagram / TikTok / X, pick **AHGrab**,
choose a quality, and the file lands in your gallery. Downloading continues in the
background, so you go straight back to the app you came from.

## How it works

```
YouTube "Share"  ──ACTION_SEND──▶  ShareActivity   (pulls the URL out of the shared text)
                                        │
                                        ▼
                                   YtDlp.fetchInfo  (on-device yt-dlp resolves formats)
                                        │
                                        ▼
                                   ShareSheet       (quality picker)
                                        │
                                        ▼
                                   DownloadService  (foreground service + notification)
                                        │
                                        ▼
                                   MediaExporter    (publishes to Movies/ or Music/)
```

The extraction engine is [`youtubedl-android`](https://github.com/JunkFood02/youtubedl-android),
which bundles Python + yt-dlp + ffmpeg and runs them **on the device**. No server to
host, no backend cost, ~1800 supported sites.

## Key files

| File | Role |
|---|---|
| `app/src/main/AndroidManifest.xml` | The `ACTION_SEND` intent-filter that puts the app in the share sheet |
| `ui/ShareActivity.kt` | Share entry point; extracts the URL from the shared text |
| `ui/ShareSheet.kt` | Quality picker dialog |
| `core/YtDlp.kt` | Engine bootstrap, info fetch, engine self-update |
| `core/DownloadOption.kt` | Builds the quality ladder from yt-dlp's format list |
| `download/DownloadService.kt` | Foreground service, progress notification, cancel |
| `core/MediaExporter.kt` | Publishes the finished file via MediaStore |
| `core/SaveFolder.kt` | The user's chosen save folder (SAF), and the fallback to the default |
| `ui/DownloadsScreen.kt` | Downloads list: live progress, cancel, retry, open, remove |
| `data/` | Room database, DAO and repository backing the downloads list |
| `ui/BrowserScreen.kt` | In-app browser: WebView, site shortcuts, floating Download button |
| `browser/MediaDetector.kt` | Decides what on the current page is downloadable |
| `browser/CookieJar.kt` | Hands the browser's login session to yt-dlp |
| `ui/PlaylistSheet.kt` | Playlist/channel picker: per-video checkboxes, one quality for all |
| `core/PlaylistSupport.kt` | Recognises collection URLs and parses flat playlist JSON |
| `clipboard/ClipboardWatcher.kt` | Spots a video link copied in another app |
| `tile/SnapGrabTileService.kt` | Quick Settings tile that opens the copied link |
| `browser/SiteStore.kt` | The user's own browser shortcuts, saved as JSON |
| `player/PlayerActivity.kt` | Full-screen player, floating-window support |
| `player/PlaybackService.kt` | Owns the player so audio survives the screen closing |
| `update/UpdateChecker.kt` | Reads the published update manifest |
| `update/ApkInstaller.kt` | Downloads, verifies and hands the APK to the installer |
| `night/NightAlarms.kt` | The night pack's start and end alarms, exact when allowed |
| `night/NightWindow.kt` | When the night is, and when it next starts and ends |

## Build

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

ABI splits are on, so you get one APK per architecture (~61–71 MB each). A universal
APK would be ~170 MB because every ABI carries its own ffmpeg build.

## Releasing

Release APKs are signed with one key, for good: Android installs an update only over an
app signed by the same key, so **losing it means every user has to uninstall and
reinstall**. Keep a backup of the keystore and its password somewhere other than this
machine (a password manager, an encrypted drive).

The key never enters the repo (`*.jks` and `keystore.properties` are git-ignored).
`app/build.gradle.kts` reads it from either:

- `keystore.properties` in the repo root, on a developer machine:
  ```properties
  storeFile=C:/Users/<you>/.snapgrab/release.jks
  storePassword=...
  keyAlias=snapgrab
  keyPassword=...
  ```
- or the `SNAPGRAB_KEYSTORE_FILE`, `SNAPGRAB_KEYSTORE_PASSWORD`, `SNAPGRAB_KEY_ALIAS` and
  `SNAPGRAB_KEY_PASSWORD` environment variables (CI).

With neither, `assembleRelease` builds unsigned APKs that no phone will install; a
half-filled setup fails the build.

To publish a version:

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`, and merge to main.
2. Tag it with the version name and push the tag: `git tag v0.1.0 && git push origin v0.1.0`.
3. `.github/workflows/release.yml` runs the tests, builds and verifies the signed APKs,
   and creates a **draft** release in this repo with the three APKs and
   `update-json-apks.json` (each APK's URL, SHA-256 and size, already pointing at the
   public repo below).
4. This repo is private, so users cannot download from it. Releases go out through the
   public [`ahgrab-releases`](https://github.com/abulhasanatabdullah/ahgrab-releases)
   repo, which holds only the APKs and `update.json`. Copy the draft's APKs there as a
   release of the same tag:
   ```bash
   gh release download v0.1.0 -D out
   git archive --format=zip --prefix=ahgrab-0.1.0/ -o out/ahgrab-0.1.0-source.zip v0.1.0
   gh release create v0.1.0 -R abulhasanatabdullah/ahgrab-releases --latest \
     --title "AHGrab 0.1.0" --notes "..." out/AHGrab*.apk out/ahgrab-0.1.0-source.zip
   ```
   The APKs keep the same plain names every release (`AHGrab.apk` for nearly every
   phone, `AHGrab-purono-phone-32bit.apk`, `AHGrab-emulator-x86_64.apk`), so the
   download page (https://abulhasanatabdullah.github.io/ahgrab-releases/, `index.html`
   in that repo) and `releases/latest/download/AHGrab.apk` always give the newest
   build. The source zip is there for the GPL.
5. Only once that release is published, put the `apks` block and the new
   `versionCode`/`versionName`/`notes` into `update.json` in `ahgrab-releases`:
   installed apps read it from there (`UPDATE_MANIFEST_URL` in `app/build.gradle.kts`),
   and offering an update whose files are not downloadable yet would fail every check.

The workflow needs four repository secrets: `SNAPGRAB_KEYSTORE_BASE64` (the keystore,
base64-encoded), `SNAPGRAB_KEYSTORE_PASSWORD`, `SNAPGRAB_KEY_ALIAS` and
`SNAPGRAB_KEY_PASSWORD`.

## Tests

```bash
./gradlew :app:testDebugUnitTest
```

JVM tests, no device needed. They cover the logic that fails *silently* — the parts where
a wrong answer looks like a working app rather than a crash:

| Under test | What breaking it would do |
|---|---|
| `MediaDetector` | A site quietly stops offering a Download button, or the picker fills with stream chunks again |
| `DownloadError` | A failure goes back to showing raw Python stderr instead of a fix |
| `PlaylistSupport` | Sharing one video queues a whole channel, or a channel lists nothing |
| `HttpHeaders` | Sniffed streams stop downloading, or a session cookie leaks into the database |
| `OptionBuilder` | The quality ladder offers the wrong thing |

Robolectric runs the Android framework on the JVM, which is what makes this possible:
`MediaDetector` parses with `Uri`, `DownloadError` resolves strings through a `Context`,
and both `HttpHeaders` and `PlaylistSupport` use `org.json` — under plain JUnit that is a
stub that throws.

These replace device round trips, not device testing. The error-mapping suite exists
because a marker gap shipped once and took an install-tap-inspect cycle to find: yt-dlp
writes both "Video unavailable" and "This video **is** unavailable", and only the first was
matched. That case is now a test. Anything involving a real download, the foreground
service, the database or the UI is still verified by hand — see **Verified working**.

## Keeping downloads working (automatic)

Sites change their players constantly, and a stale yt-dlp is the number one cause of
`HTTP 403` / "download failed". The engine keeps itself current with no user action —
but only with releases yt-dlp's maintainers signed:

| Piece | Behaviour |
|---|---|
| `work/EngineUpdateScheduler.kt` | Enqueues a **daily** `PeriodicWorkRequest`, plus a one-off **catch-up** run if the engine hasn't been checked in 24h |
| `work/EngineUpdateWorker.kt` | `CoroutineWorker` that calls `EngineUpdater.update()` |
| `core/EngineUpdater.kt` | Fetches, verifies and installs a release (below) |
| `core/OpenPgpSignature.kt` | Verifies yt-dlp's detached OpenPGP signature against the pinned key |
| `core/YtDlpRelease.kt` | Release JSON, checksum file and version parsing |
| `core/EnginePrefs.kt` | Stores the last successful check and the version it found |

### Why not the library's own updater

`youtubedl-android`'s `updateYoutubeDL()` downloads whatever asset the GitHub API names
and runs it, with no signature or checksum check — a compromised or spoofed release
response becomes code execution inside the app. AHGrab never calls it. Instead an
update is installed only when **every** check passes:

1. `SHA2-256SUMS.sig` is a valid signature over `SHA2-256SUMS` by yt-dlp's signing key
   (RSA-4096, fingerprint `AC0C BBE6 848D 6A87 3464 AF4E 57CF 6593 3B5A 7581`, from
   [`public.key`](https://github.com/yt-dlp/yt-dlp/blob/master/public.key)). The key is
   pinned in `EngineUpdater`, and the fingerprint is re-derived from it at runtime.
2. The downloaded `yt-dlp` hashes to exactly the value that signed file lists.
3. The archive's own `__version__` matches the release tag and is **strictly newer**
   than what is installed, so an old (genuinely signed) release cannot be replayed to
   roll the engine back.
4. Every asset URL sits under that release's own download path, and every hop is HTTPS
   (`SecureUpdateConnection`).

The signature check uses the platform's `SHA512withRSA`, so there is no OpenPGP library
in the APK. It is deliberately narrow — v4 binary signatures by one RSA key — and
anything else is refused. Refusal is always the safe outcome: the installed engine is
left exactly as it was. If yt-dlp rotates its key, updates stop until an app release
pins the new one.

Details that matter:

- **Constraints**: requires network; the daily job also waits for the battery not to be
  low, the catch-up run below does not.
- **Catch-up run**: the yt-dlp baked into the APK is already stale on release day (the
  bundled one in youtubedl-android 0.18.1 is 2025.11.12), and the periodic job's first
  fire can be a day out. So a fresh or dormant install gets one immediate run as soon as
  there's network.
- **Updated before first use** (`core/EngineFreshness`): the catch-up run alone was not
  enough. A new user pastes a link within seconds, the resolve runs on the 2025 engine,
  YouTube answers HTTP 403, and the catch-up cannot swap the file while that resolve or
  download holds the engine. So a link resolve or a download first checks the engine:
  if it has not been brought up to date for 7 days (never, on a fresh install), it waits
  for one update, at most 45 seconds. It queues behind a catch-up already running
  (`EngineUpdater.update` is one at a time), whose swap then goes through because nothing
  holds the engine yet. On timeout the update carries on in the background and the link
  goes ahead on the engine it has; a failed or offline try is not repeated for 10
  minutes, so a phone without network does not wait on every link. Verified on the API 30
  emulator from a clean install: the first YouTube link waited about 7 s, the engine moved
  to 2026.10.26, and the MP3 downloaded with no 403.
- **Never under a running process**: every yt-dlp call (downloads, link resolves,
  playlist listing) runs inside `YtDlp.usingEngine`, a shared read lock. The swap is an
  atomic rename taken under the write side with `tryLock`. A plain rename is not enough
  on its own: Python's zipimport re-opens the archive by path whenever it loads a module,
  so a running process would read the new file at the old file's offsets. If anything is
  running, the worker returns `Result.retry()` and nothing is touched.
- **Backoff**: exponential, max 3 attempts on failure, then it waits for the next daily
  run rather than hammering the network. A failed update is not an emergency — the
  previously working yt-dlp is still installed.
- **Idempotent scheduling**: both requests use unique names with `KEEP`, so calling
  `schedule()` on every app start never rebuilds or restarts anything.

The home screen shows `yt-dlp <version> · checked <when>` — the version is read from the
installed file itself — and an **Update now** button that enqueues the same worker, so
manual and automatic paths share one code path.

## Verified working

Tested on a physical device (Android 14, arm64):

- App appears in the system share sheet for `text/plain`
- Shared YouTube link resolved to title, uploader and a 2160p/1440p/1080p/720p + MP3 ladder
- 720p download completed and was published to `Movies/AHGrab/`
- MediaStore reports `1280x720`, `video/mp4`, 10:34 — video and audio correctly muxed by ffmpeg
- A Facebook video shared from the FB app downloaded correctly
- 4K download (722 MB) completed, muxed and exported

Auto-update, verified on a fresh install:

- Both jobs registered with the system `JobScheduler` on first launch
- Catch-up run fired with **no user interaction** and moved yt-dlp to `2026.08.19`
- Triggering an update during an active download logged
  `downloads in progress, deferring engine update` and retried
- The deferred run completed on its own once the download finished

Downloads screen, verified on device:

- Live progress, speed and ETA update in the list while downloading
- Cancel → row reads "Cancelled", work dir cleaned, no partial file in the gallery
- Retry → re-enqueued at the same quality
- Remove → prompt honoured; "Delete file" removed both the row and the gallery file
- Clear finished → list returned to the empty state
- `am force-stop` mid-download → row read "Interrupted when the app closed" on relaunch,
  and the orphaned 10 MB partial was cleared at startup

The last two describe the behaviour *before* pause/resume landed and are kept as the
record of what was actually run. Both are deliberately different now: Retry resumes the
existing row, and a force-stop leaves a **Paused** row with its partial file intact.

Pause and resume, verified on device (Android 14, arm64, upgraded over an existing
install so the database already held rows written by the previous build):

- 1080p run completed and exported normally — 1920x1080, 134.7 MB
- 2160p paused at 17.9% → row read "Paused at 24% · resumes from here", buttons became
  **Resume**/**Remove**, and the `.part` file was kept at 176,036,262 bytes
- Resume continued from that file — 10 s later it was 186,276,632 bytes and 26.4%. A
  from-scratch restart at the observed 4.5 MiB/s would have been ~27 MB, not 186 MB
- The Downloads tab label dropped back to "Downloads" while paused, confirming `PAUSED`
  is excluded from the active count
- `am force-stop` at 36% → the 263,794,508-byte partial survived both the kill **and the
  startup sweep**, and the row came back as "Paused at 36% · resumes from here"
- Resuming that row ran to completion: 3840x2160, 722,715,393 bytes, 10:34. The merged
  file is ~10 MiB larger than the 679.44 MiB video stream alone, so ffmpeg muxed the
  audio in rather than the exporter picking up a stale video-only stream
- Cancel emptied the work directory and the row read "Cancelled"
- Retry on that cancelled row re-ran `job_178` — the same id, so the row was reused
  rather than a duplicate being enqueued
- No crash anywhere in the session

Not verified: tapping **Pause** or **Cancel** on a notification that has outlived its
job. The guard for it is a status check in `onStartCommand`, but the window is a fraction
of a second and was never hit by hand.

Browser, verified on device:

- m.youtube.com loaded and rendered inside the app
- Opening a Short (a pushState navigation) updated the address bar to `/shorts/<id>`
  and raised the Download button
- Download button → quality sheet resolved the *correct* Short, with title, uploader
  and a 1080p/720p/480p/360p + MP3 ladder
- Picking 1080p saved a 15 MB MP4 to `Movies/AHGrab/`
- No Download button on the YouTube feed itself, which is the correct behaviour

Not yet verified: the cookie bridge against a genuinely logged-in private video —
that needs real account credentials. The code path runs on every page load.

Playlists and batching, verified on device:

- Sharing `youtube.com/@BlenderOfficial/videos` listed 200 entries with real titles and
  durations, plus the "Showing the first 200 only" notice
- Select none / select all, per-video checkboxes and the quality chips all behaved
- A 6-video MP3 batch showed 3 downloading and 3 "Waiting…" — the semaphore holding
- Cancelling a queued job moved it straight to "Cancelled" without ever starting
- All 9 batch downloads across two runs completed and landed in `Music/AHGrab/`
- A wrong channel handle surfaced yt-dlp's real 404 in the sheet rather than hanging

Clipboard detection, verified on device:

- Copied a `/shorts/<id>` link, backgrounded the app, reopened → "Link copied —
  download it?" appeared with the URL
- Download → format sheet resolved the copied video (title, uploader, quality ladder)
- Reopening again after dismissing did **not** prompt a second time for the same copy
- Copying `https://m.youtube.com/` (the feed, not a video) produced no prompt

Custom sites, verified on device:

- **Add site** tile opened the dialog; the Add button stayed disabled until a URL was entered
- Added "Bilibili" / `bilibili.com`, stored as `https://bilibili.com`
- The tile survived a force-stop and relaunch
- Long-pressing it offered "Remove Bilibili?"; removing it emptied the saved list
- Long-pressing a built-in offered nothing

Player, verified on device:

- Open played a downloaded video full-screen on black
- Pressing home mid-playback shrank it into a floating picture-in-picture window
- Closing the player screen with Back left audio playing —
  `dumpsys media_session` reported `state=PLAYING(3)` with the position still advancing
- Media3 posted its transport notification (`category=transport`, 2 actions)
- Pressing home *after* playback had ended did not enter picture-in-picture, which is
  the intended guard

App updater, verified on device against a temporary test manifest:

- "Check for updates" fetched the manifest and offered "AHGrab 0.2.0 is available"
  with size and release notes
- With install permission off, it stopped at the permission prompt *before* downloading
- With permission granted, the APK downloaded, passed its SHA-256 check and opened the
  system installer
- With a deliberately wrong SHA-256 in the manifest, the download was **rejected and
  deleted** — "Downloaded file does not match the published checksum" — and the
  installer was never launched

Not verified: installing a genuine signed release over an existing install. That needs
two real signed builds sharing a key.

## Why resolving a link is slow, and what was done about it

Measured on a physical device, cold process, a YouTube watch URL:

| Step | Time |
|---|---|
| `YoutubeDL.init` + `FFmpeg.init` | **~110 ms** |
| Python interpreter boot + `import yt_dlp` (measured with `--version`, no network) | **~2.7 s** |
| YouTube extraction on top of that | **~5–6 s** |
| **Total `getInfo`** | **~7–9 s** |

So engine startup is not the problem. Every yt-dlp call spawns a fresh Python process
and re-imports yt-dlp — about 2.7 s before any network work begins — and YouTube's own
extraction (player JS, several client round trips, signature challenges) accounts for
the rest. There is no way to make that fast from inside the app: the library has no
long-lived Python daemon, so the cost is paid per invocation.

What was changed instead, so the user does not sit and wait:

- **The picker no longer blocks on resolution.** It opens immediately with a standard
  quality ladder that is tappable straight away, showing "Checking available
  qualities…" while the resolve runs. Title, real sizes and the true available heights
  fill in when it finishes. yt-dlp picks the best matching format at download time
  anyway, so tapping early loses nothing.
- **Resolved links are cached for five minutes.** Reopening the same link — extremely
  common, since people pick a quality, close, and come back — is then instant. The
  window is short because format URLs expire.
- **The row title self-corrects.** Tapping before the title is known would leave the
  download listed under its raw URL, so the service renames the row from the file
  yt-dlp produced.

Not attempted: pinning YouTube player clients via `--extractor-args` to cut round
trips. It does help, but the working client list changes whenever YouTube changes, and
hardcoding one trades a few seconds for a class of breakage that is hard to diagnose.

## Sizes in the quality picker

Once a link has resolved, each quality shows how big the download will be ("≈ 245 MB"),
and the sheet shows how much space the phone has free. Most users pay for data by the
megabyte and have little storage, so this is often what decides the quality. It is
worked out entirely from the resolve's own JSON: no extra request, no extra yt-dlp
process, and the picker stays tappable before the resolve finishes as before.

- **The size is of the formats yt-dlp will actually fetch.** `FormatExpression` holds the
  picker's selectors as data; the same value writes the `-f` argument and predicts the
  pick with yt-dlp's rules (formats sorted worst to best, `bv*` may carry audio, `ba` is
  audio only, a filter on a missing field fails, `X+ba` where X already has sound
  downloads X alone). The prediction was checked against `yt-dlp --load-info-json -f …`
  on real YouTube and Facebook resolves, and those ids are pinned in `SizeEstimatorTest`.
- **Per format:** `filesize`, else `filesize_approx`, else `tbr` × `duration`. Video and
  audio are added when they are two streams. Anything but a single reported size is
  marked "≈" — a merged file is never exactly the sum of its streams.
- **No number rather than a wrong one.** If any part's size is unknown the rung shows
  "MP4" as before. Facebook's older progressive `sd`/`hd` formats carry no size and no
  bitrate, so those show none.
- **MP3** depends on what `ba/b` downloads. Separate audio (YouTube) is re-encoded (LAME
  `-V5`, yt-dlp's default `--audio-quality 5`), so it is sized as ~120 kbit/s × length,
  always "≈"; an audio-only MP3 source keeps its own size. LAME's nominal -V5 average is
  130 kbit/s, but real files came out lower: Big Buck Bunny (635 s, PC) 9.3 MB, i.e.
  117 kbit/s; a 74 s Facebook talk (emulator) 1.05 MB, i.e. 113 kbit/s. On sites with
  no separate audio (many Facebook, TikTok and Instagram posts) `b` downloads **the whole
  video** and the sound is taken out of it: the MP3 row then shows the video's size,
  because that is the data it costs, and needs room for the video plus the MP3. If the
  video's size is unknown, the MP3 row shows none — an MP3-sized number would understate
  both the data and the space by the whole video.
- **Units are decimal** (1 MB = 10⁶ bytes), as Android's storage settings count, so "free
  on phone" matches what Settings says. Bengali writes them কেবি / এমবি / জিবি, in Bengali
  digits.
- **Free space is measured where downloads land by default**: the volume of the app's
  external files directory (the `work/` folder), which is the shared storage MediaStore
  saves Movies and Music to. `StorageManager.getAllocatableBytes` is used: it adds cache
  the system would clear to make room and leaves out the reserve Android keeps for itself,
  so it can differ from Settings (on the emulator it read 1.9 GB where `df` showed
  2.1 GiB, about 2.25 GB). `StatFs` is the fallback.
- **The warning uses the peak, not the file.** Saving briefly holds two copies: the
  separate streams until ffmpeg has written the merged file, then the finished file while
  it is copied into the gallery — twice the size for a video; source plus MP3 for an MP3.
  `DownloadOption.spaceNeeded` carries that peak. A quality that will not fit is shown in the error
  colour with "Not enough space"; tapping it explains and offers **Download anyway**
  (space may be freed meanwhile, and the size is an estimate). The duplicate question
  still follows if the video was saved before.
- **Playlists show free space but no total.** The batch list is resolved flat, without
  formats per entry; sizing every video would mean one resolve per video.

Verified on the Pixel_10_Pro emulator (API 37, x86_64), 2026-11-15:

- **YouTube** (Big Buck Bunny 4K): 2160p 743 MB, 1440p 343 MB, 1080p 155 MB, 720p 102 MB,
  MP3 ≈ 9.5 MB. The `main` build showed "~1.3 GB" for 2160p on the same resolve: it took
  the single biggest format under the cap (a VP9 stream), not what the selector downloads,
  and left the audio out.
- **Facebook** (an older video with progressive `sd`/`hd` only): "Best quality" shows MP4
  and no size, as intended. Its MP3 is taken from that whole video, so after review it
  shows no size either; the MP3 downloaded there was 1.05 MB against the ≈ 1.2 MB the
  first version guessed from the length alone.
- **Video size against the real file**, on the PC with the same selector: 720p predicted
  `398+251` = 81,486,037 bytes, the merged MP4 was 81,554,104 (+0.08 %). On the emulator
  every YouTube video download failed with `HTTP Error 403`, on `main` too, so a video
  could not be compared there.
- **Free space and the warning, in Bengali:** with 1.1 GB free, "ফোনে খালি আছে: ১.১ জিবি";
  2160p (৭৪৩ এমবি) is flagged "জায়গা যথেষ্ট নয়" and tapping it opens the warning with
  "তবুও ডাউনলোড"; 1440p (৩৪৩ এমবি, needs ~686 MB) is not.
- **After review**, on a fresh build: every YouTube size reads "≈" (two streams merged),
  and Facebook's MP3 shows "Audio only" with no size, since it would download the whole
  video of unknown size.
- **Resolve time** is unchanged: three cold resolves each, 11.0–11.4 s on this branch and
  10.3–11.2 s on `main`. The work is a pass over the format list after the process exits.


## Downloads screen

Bottom-nav tab showing every download, backed by Room so history survives process death.

- Live progress straight from yt-dlp (`1080p · 13.8% of 118.62MiB at 2.41MiB/s ETA 00:42`)
- **Pause** a running job and **Resume** it later, carrying on from the bytes already on disk
- **Cancel** a running job; the partial file is deleted, nothing leaks to the gallery
- **Retry** a failed or cancelled job, reusing the original format selector
- **Open** a finished file, or **Remove** it — with a prompt to delete the saved file or keep it
- **Clear finished** to empty out completed/failed/cancelled rows
- Tab label shows an active count, e.g. `Downloads (1)`

### Pausing and resuming

A 700 MB download that stops at 95% must not start again from zero, so the partial file
is the thing the whole design protects.

- **Pause kills the yt-dlp process but keeps the work directory.** Resume re-runs the
  same row with `--continue`, and yt-dlp picks the `.part` file back up. Cancel is the
  only stop that deletes it.
- **Retry is Resume.** A failed job re-runs its *existing* row rather than enqueueing a
  new one, which is what lets a dropped connection at 90% cost nothing. Failure therefore
  keeps both the partial file and the progress percentage.
- **Process death is a pause, not a failure.** Rows stranded in `QUEUED`/`RUNNING` settle
  to `PAUSED` on next launch, so the user gets a Resume button instead of a lost download.
- **Only genuine orphans are swept.** `clearOrphanedWork()` runs at startup *after* that
  reconciliation and deletes job directories with no resumable row behind them —
  a removed row, or one already exported. Everything else is left alone.
- **`PAUSED` is neither active nor finished.** It is excluded from the tab's active count,
  since nothing is working on it, and from **Clear finished**, since it is not done.

One subtlety this introduced: the produced file used to be "the biggest file in the
directory", which was safe only because the directory was wiped before every run. With
resume, a stale video-only stream from an earlier attempt can easily be the largest thing
present, so the service now skips `.part`/`.ytdl` scratch files and takes the most
recently written one instead. `--no-mtime` is what makes that timestamp trustworthy.

## Downloading the same thing twice

Forgetting you already saved something is easy, and the cost is a repeat of a download
that can run to hundreds of megabytes. Picking a quality for a video that has been
completed before now asks first, naming *when* and *at what quality* it was saved — the
same quality again is almost always a mistake, while a better one is often the whole point
of coming back.

The interesting part is deciding what "the same video" means. Comparing raw URLs does not
work: sharing a YouTube video appends a `?si=` token that is **different on every share**,
so two shares of one video never match as strings — which is exactly the situation someone
is in when they have forgotten. `DownloadKey.normalize` reduces a link to an identity
instead:

- every YouTube address for one video collapses to one key — `youtu.be/ID`, `/shorts/ID`,
  `/live/ID` and `watch?v=ID` are the same file wearing four addresses
- share tokens, campaign tags and a playback position (`si`, `utm_*`, `fbclid`, `t`) are
  dropped, since they identify the visit rather than the video
- host case, `www.`/`m.` prefixes, `http` vs `https`, trailing slashes and query order are
  all normalised away
- video ids stay case-sensitive, and a lookalike host is not treated as YouTube

Only a **completed** download counts. A paused or failed attempt means the file is not
there yet, so warning about it would be wrong.

Not covered: the playlist picker still queues a batch without checking, and the warning
does not offer to open the existing file — both are follow-ups rather than parts of this.

Verified on device (Android 14, arm64):

- A stream downloaded once, then shared again with `?si=TOTALLY_DIFFERENT` appended — a
  completely different URL string, so only normalisation could match it — raised
  "You saved this 3 minutes ago at 360p. Download it again?"
- **Cancel** started nothing: the set of job directories was identical before and after,
  and the quality picker stayed open so another choice was still possible
- **Download again** enqueued a new job, as it should
- Removing the rows left one orphaned work directory, which the startup sweep collected on
  the next launch while leaving the unrelated paused downloads alone

**Open earlier file.** The warning offers the saved file itself. `ui/MediaOpener` checks
the stored uri can still be opened before handing it over; a file that was moved or
deleted gets "The earlier file was moved or deleted" and the dialog stays, since
downloading again is then the likely answer. A `file://` uri from older Android 8–9
builds is converted to a FileProvider uri, and a MediaStore entry the app can no longer
read (after a reinstall) goes to the system player without a permission grant. The
Downloads list's Open uses the same check.

**Playlists.** A batch cannot stop and ask per video, so it skips instead
(`core/PlaylistDedup`, same `DownloadKey` rule): anything already saved, anything queued,
downloading or paused (resume that row rather than start a copy), and the same video
listed twice in the selection. One line says what happened: "Queued 7. Skipped 3: already
saved 2, repeated in this playlist 1."

## Why downloads are not multi-connection, and the aria2c dead end

The obvious way to make downloads faster is to stop pulling the file down one stream at a
time. That was attempted and **does not work with the library as it ships**, so this is
written down to save the next attempt.

**aria2c has been removed from the app** (after 0.2.1). It never ran, so nothing about
downloading changed; the APK got smaller and the unpacked copy older versions left in app
storage is deleted on the next start. What follows is why, and what a second attempt
would need.

`youtubedl-android` bundles aria2c, `Aria2c.init()` reports success, and the package
directory appears on device. None of that means it runs. The binary dies immediately:

```
CANNOT LINK EXECUTABLE ".../lib/arm64/libaria2c.so":
library "libz.so.1" not found: needed by main executable
```

`libz.so.1` is not in the artifact, and Android's own zlib is `libz.so` with no `.1`
SONAME, so no `LD_LIBRARY_PATH` rescues it. Verified against youtubedl-android 0.18.1 on
arm64. With the downloader wired up, **every download fails**.

Two things conspire to hide the problem:

- The executable ships as `libaria2c.so` in the APK's native library directory — the only
  place Android both extracts and marks executable — so it is never on `PATH`.
  `--downloader aria2c` therefore matches nothing and yt-dlp quietly uses its own
  downloader. It looks like it worked.
- `--no-warnings` swallows the message yt-dlp would print about that, so a broken
  external downloader is indistinguishable from an ordinary failed download.

The check that actually settles it is whether an `aria2c` process exists while a download
runs — not whether the download got faster.

### Removed, and what coming back would take

The `youtubedl-android` `aria2c` artifact was dead weight in every APK (`libaria2c.so` plus
`libaria2c.zip.so`: 5.2 MB of the arm64 and x86_64 APKs, 4.7 MB of armeabi-v7a, and
about 6.8 MB more once installed, since those libraries are extracted) for a binary that could not execute, so the
dependency is gone. Older versions called `Aria2c.init()`, which unzipped the package into
`no_backup/youtubedl-android/packages/aria2c` and recorded its size under
`aria2cLibVersion` in the library's `youtubedl-android` preferences. The update removes the
native libraries but not that unpacked copy, so `core/LegacyAria2c` deletes it (and the
record) from `StartupTasks` on every start — one `exists()` once it is gone. It never
throws: a copy that cannot be deleted only wastes space, so it is logged and tried again
next start. It deletes symlinks as links, never by following them, because the package
contains some. `.aria2` stays in `DownloadService`'s scratch-file list; it costs nothing.

To try again, all of these have to hold — any one missing and every download fails or
silently falls back:

1. **A binary that links.** Either an upstream release that ships `libz.so.1` (or links
   zlib statically), or our own aria2c built with the NDK, statically against zlib,
   OpenSSL/c-ares as needed, for every ABI in the split, and 16 KB-aligned on the 64-bit
   ones (see the ffmpeg section below for how that is checked at build time).
2. **A full path.** Pass `--downloader aria2c:<nativeLibraryDir>/libaria2c.so` (or put
   that directory on `PATH` for the yt-dlp process). The bare name matches nothing.
3. **Proof it ran.** Watch for a live `aria2c` process during a download (`adb shell ps
   -A | grep aria2c`), and test with `--no-warnings` off once, so yt-dlp's complaint is
   visible. Throughput alone proves nothing (next section).
4. **No failed downloads because of it.** Per ARCHITECTURE.md, an optional accelerator must
   never be able to fail a job: if aria2c cannot start, the download has to fall back to
   yt-dlp's own downloader, not fail. Then drop the `no external downloader is ever asked
   for` test in `DownloadRequestTest` and replace it with tests for the fallback.
5. **Remove `LegacyAria2c`** first, or it deletes the package the new code just unpacked.

### On measuring any of this

Repeat runs of the same 4K download on one device came out at 4.5–4.7, 5.36, 2.56 and
1.44 MiB/s. Network variance is several times larger than anything these flags do, so a
single before/after pair proves nothing — the 5.36 reading looked like a win and was not.

What is set, and what it is actually for:

- `--concurrent-fragments 8` — helps fragmented HLS/DASH. It does **nothing** for
  YouTube, which serves contiguous files over range requests.
- `--retries 10`, `--fragment-retries 10`, `--socket-timeout 30` — robustness, not speed.
  A dropped fragment retries instead of failing a download that is nearly done.

## The app's own ffmpeg (and 16 KB page-size devices)

The app does not ship youtubedl-android's ffmpeg package. That package is Termux's
complete ffmpeg with every library it links (35 MB of the 68 MB arm64 APK), and in 0.18.1
five of its libwebp libraries were linked for 4 KB pages, so on a 16 KB page-size device
(new phones, the `Pixel_10_Pro` emulator image) ffmpeg and ffprobe could not start at all:

```
CANNOT LINK EXECUTABLE ".../lib/x86_64/libffmpeg.so":
".../packages/ffmpeg/usr/lib/libsharpyuv.so" program alignment (4096) cannot be smaller
than system page size (16384)
```

and yt-dlp reported `ffmpeg not found` (yausername/youtubedl-android#365).
`android:pageSizeCompat="enabled"` does not help: ffmpeg runs as its own executable, not in
the app process.

Instead, `app/ffmpeg/` holds a minimal ffmpeg 7.1 built from source with only what yt-dlp's
postprocessors and "Make MP3" use (stream-copy merging, LAME for MP3, a JPEG cover,
subtitles, HLS over HTTPS), linked for 16 KB pages. The `packageFfmpeg` Gradle task turns it
into the `libffmpeg.so` / `libffprobe.so` / `libffmpeg.zip.so` the library's `FFmpeg.init()`
expects, and fails the build if any library is aligned below 16 KB, needs a library the
package does not carry, or a required component is missing. `FFmpeg.init` re-extracts the
package whenever the zip's size changes, so an update replaces the old package on the next
download. What is in it, how to rebuild it, and why the binaries are committed:
`app/ffmpeg/README.md`.

## Metadata, cover art, and the subtitle trap

Downloads carry their own description now: `--embed-metadata` writes title, uploader and
date into the container, `--embed-chapters` keeps chapter markers on video, and audio gets
`--embed-thumbnail` so a track looks at home in a music library instead of appearing as a
filename.

Two things about this were only learned by checking the file afterwards rather than
trusting the flag.

**Cover art needs `--convert-thumbnails jpg`.** YouTube serves thumbnails as webp, and an
ID3 tag cannot carry webp. Without the conversion `--embed-thumbnail` silently does
nothing: the MP3 came out with perfect title and artist tags and no art at all. The check
that caught it was looking for an `APIC` frame in the file, not reading the log.

**Subtitles are not fetched, and that is deliberate.** They were, briefly, and they broke
downloads. Fetching a subtitle is a *separate network request* to YouTube's timedtext
endpoint, and when it answered

```
Unable to download video subtitles for 'en': HTTP Error 429: Too Many Requests
```

yt-dlp failed the entire job — a fully downloaded video thrown away over a caption file.
Confirmed by controlled test on device: the same row, retried with only the subtitle flags
removed, went straight from that error to `360p · Saved`.

**They are back as an opt-in (Settings → Subtitles, off by default), and they can no
longer fail the video.** With it on, a video job adds `--write-subs --sub-langs
all,-live_chat --embed-subs --ignore-errors` (manual subtitles only; auto-generated
translations would multiply the requests). `--ignore-errors` is what turns a subtitle
failure into a warning — but it is broad, so the job no longer trusts a zero exit on its own:

- a real download failure still exits non-zero and is reported as before;
- an exit with no finished file falls back to yt-dlp's own `ERROR` text for the message,
  not a bare "produced no file";
- a merge that failed (video and audio streams left side by side as `Title.f137.mp4` and
  `Title.f140.m4a`) is a failure, not "success" with one stream saved as the video
  (`JobOptions.hasUnmergedStreams`). Subtitle files such as `Title.fr.vtt` are not mistaken
  for streams, even though a language code like `fr` or `fa` looks like a format id.

Warnings stay on for these jobs (`--no-warnings` is dropped) so the outcome can be read
back from yt-dlp's output (`JobOptions.subtitleOutcome`): embedded, none available, or
failed. The last two leave the video saved and add a short note to the row and the
notification ("no subtitles available" / "subtitles could not be downloaded"). Everything
else embedded above is local post-processing with no extra request.

The general lesson, and it is the second time this repo has learned it: an optional
enhancement must never be able to fail the download it is decorating.

## Making an MP3 from a saved video

A video already in the Downloads list does not need downloading again to get its sound:
the **⋮** button on a saved video offers **Make MP3**, which runs the app's own ffmpeg on
the file already on the phone and saves the result where MP3 downloads go: `Music/AHGrab/`,
or the folder picked under Settings → Save to, with the same fallback (see "Choosing where
downloads are saved"). It is a new row in the list, so the video stays where it was. A video
saved in a picked folder is read through its document uri, which the converter copies in.

- **It is an ordinary download row** (`core/AudioExtraction`, `download/AudioConverter`).
  `DownloadService` queues and runs it like any other job, so it gets the same progress
  bar, notification, Cancel and Retry, and the same three slots. What marks it is the
  selector, `snapgrab:mp3-from:<the video's gallery uri>`, which is also how Retry finds
  its source with no new database column.
- **ffmpeg is the one yt-dlp uses**, started directly with the environment
  youtubedl-android gives it, so the 16 KB page-size fix above applies to it too. ffmpeg
  cannot open a content uri: it reads the video by path where the app may (its own files,
  Android 11 and later) and from a copy in the work directory otherwise.
- **Tags**: the title is the video's name in the app; the video's own tags (artist from
  the uploader, date) are kept. The cover is the video's embedded picture when it has
  one; video downloads carry none, so it is usually a frame a tenth of the way in.
- **Same video twice**: the duplicate rule (`DownloadKey`, completed rows only) asks
  "You saved this as an MP3 … Make another one?", with the earlier file one tap away.
  The video itself always matches, so only an MP3 counts.
- **Nothing half-made is kept.** ffmpeg writes `Title.mp3.part` and it is renamed only when
  done; the work directory is emptied before a run and deleted however it ends, and the
  startup sweep does not keep it. There is nothing to resume, so there is no Pause button;
  a pause by the system (or the app closing) leaves a Paused row whose Resume starts over.
- **Wi-Fi only does not apply**: no network is used.
- **Failures say what happened**, in English and Bengali: the video has no sound, the
  video file was moved or deleted, or there is not enough space (checked before starting,
  and recognised in ffmpeg's own "No space left on device"). Anything else keeps ffmpeg's
  last line, as `DownloadError` keeps yt-dlp's.

Verified on the `AHGrab_API30` emulator (Android 11, x86_64): a 19 s YouTube video and a
10:34 one (720p) each became a playable MP3 in `Music/AHGrab/` with title, artist and
date tags and an `APIC` front cover (checked with ffprobe); making it again asked first
and saved `… (1).mp3`; Cancel mid-run killed ffmpeg within half a second and left no
`.part` and nothing in Music; a force-stop mid-run left a "Paused when the app closed"
row whose leftovers the next start swept, and Resume made the MP3 from scratch; a
deleted video gave "The video file was moved or deleted…". Two things were only found
there: the platform could not decode the AV1 video frame for a cover (ffmpeg now takes
it), and `Process.destroy()`/`destroyForcibly()` did not stop ffmpeg (it is now sent
SIGKILL by pid). On the `Pixel_10_Pro` emulator (Android 17, 16 KB pages, Bengali UI) a
generated video with no audio track, downloaded through the app, gave "এই ভিডিওতে কোনো শব্দ
নেই…": ffmpeg's last line there is only "Error opening output files", and the "matches no
streams" line before it is what identifies the case. A full storage was not tried on a
device (unit tested only).

## Error messages that say what to do

yt-dlp writes for a terminal, so a failure used to arrive in the downloads list verbatim:
`ERROR: unable to download video data: HTTP Error 403: Forbidden`. That says what broke
and nothing about what to do.

`DownloadError` maps the common failures onto an action instead:

| What yt-dlp says | What the user sees |
|---|---|
| `unable to extract`, `nsig` | The site changed how it serves video. Tap Update now on the Home tab, then retry. |
| `HTTP Error 403`, engine not checked in the last day | The site refused the download. Tap Update now, then retry; if it still fails, sign in via the Browse tab. |
| `HTTP Error 403`, engine checked in the last day | The site refused the download, and the engine is already up to date. Sign in via the Browse tab; if already signed in, try again later. |
| `Sign in to confirm your age`, `Private video`, members-only | This video needs a signed-in account. Open it in the Browse tab, sign in there, then download it again. |
| `Video unavailable`, `has been removed` | This video is private, removed, or no longer available. |
| `HTTP Error 429`, `Too Many Requests` | The site is limiting requests right now. Wait a few minutes, then retry. |
| `not available in your country` | This video is blocked in your region. |
| `Unsupported URL`, `no video formats found` | No downloadable video found at that link. |
| `No space left on device` | Not enough storage left on this device. |
| connection refused / reset / timed out | Could not reach the site. Check your connection, then retry. |

Two decisions worth keeping:

- **Unrecognised failures keep yt-dlp's own words.** Replacing an unknown error with
  "something went wrong" would throw away the only clue in a bug report, so the fallback
  still shows the real `ERROR:` line. The raw text also goes to logcat either way.
- **The sign-in message names the fix the app already has.** `CookieJar` hands the
  browser's session to yt-dlp, so "sign in on the Browse tab" is a real instruction rather
  than a shrug.

The same mapping runs for the quality picker and the playlist picker, since a resolve
fails for exactly the same reasons a download does.

Verified on device: an unsupported link now reads "No downloadable video found at that
link", and a non-existent video reads "This video is private, removed, or no longer
available". The second one only worked after testing caught a gap — yt-dlp writes both
"Video unavailable" as a heading and "This video **is** unavailable" as a sentence, and
matching only the first let the most common phrasing fall through to raw text.

## In-app browser

A **Browse** tab with site shortcuts (YouTube, Facebook, Instagram, TikTok, X,
Dailymotion, Vimeo, Reddit), an address/search bar, and a floating **Download** button
that appears whenever the current page has something downloadable.

Three things make it work:

**1. Page URL beats sniffed media.** For YouTube, Facebook, Instagram and TikTok the
thing to hand yt-dlp is the *page URL*, not the media the player is streaming. Those
players use MSE and give the `<video>` tag a `blob:` URL that is meaningless outside
that tab. `MediaDetector.isVideoPage()` recognises known video-page URL shapes; request
sniffing (`shouldInterceptRequest`) and a DOM scan for `<video>`/`og:video` are the
fallback for plain sites that serve a real file.

**2. Single-page apps need `doUpdateVisitedHistory`.** Tapping a video on YouTube calls
`history.pushState` — no document load, so `onPageStarted`/`onPageFinished` never fire.
Without this override the tracked URL stays stuck on the feed and the Download button
never appears. This was a real bug found on device, not a theoretical one.

**Custom sites.** The shortcut grid ends with an **Add site** tile: enter a name and a
web address and it joins the grid. Long-pressing a site you added offers to remove it;
built-ins ignore the long-press. Addresses are normalised (`bilibili.com` becomes
`https://bilibili.com`), anything without a dotted host is rejected, and duplicates are
refused. These live in their own preferences file as JSON — a handful of name/url pairs
does not justify a Room table and the schema migration that would come with it.

**3. Cookies bridge the login.** yt-dlp runs as a separate process with no session, so a
video that needs you signed in renders fine in the WebView and then fails to download.
`CookieJar` snapshots each host's cookies into yt-dlp's Netscape format on page load, and
the downloader picks them up again by host. Files live in app-private storage since they
hold live session tokens.

**4. Headers travel with the URL.** A stream URL lifted out of a page is usually worthless
on its own — CDNs check `Referer` and `Origin` precisely to stop that, and some answer
differently to a client whose `User-Agent` is not the one that was handed the manifest.
`shouldInterceptRequest` captures the headers the browser was about to send, and they ride
along with the candidate through to yt-dlp as `--referer` / `--user-agent` / `--add-header`.
They are applied to the *resolve* as well, not only the download: resolving without them
fails the quality picker before a download is ever attempted, and stored on the row, so
Retry and Resume rebuild an identical request rather than a broken one.

Only `Referer`, `User-Agent` and `Origin` are kept. `Cookie` is deliberately excluded —
`CookieJar` already does that job properly, and copying live session tokens into the
downloads database would put them somewhere they do not belong.

### Segments, and why the old list drowned

The sniffer used to accept anything whose last path segment ended in a media extension.
An HLS or DASH player fetches hundreds of two-second chunks that all pass that test, so
the thirty-entry buffer filled with chunk URLs and pushed out the one URL actually worth
having — and downloading a chunk gets you two seconds of video.

- `.ts` and `.m4s` are never a whole video and are now rejected outright. `.mp4` needs an
  explicit marker (`init.mp4`, `/seg-`, `/chunk`, …) before being dismissed, so an
  ordinary `movie-2.mp4` is not mistaken for a numbered segment and silently dropped.
- Manifests are matched **anywhere in the URL** rather than as a file extension, which is
  what catches `/hls/master?type=m3u8` and token-suffixed links that the old
  last-path-segment check missed entirely.
- Candidates are ordered page, then manifest, then plain file. On a site serving both, a
  loose `.mp4` is usually a preview or one rendition while the manifest carries every
  quality. Download starts on the first of them without asking (`MediaDetector.best`):
  the old list of raw names — "master.m3u8", "clip.mp4", the page — asked the user to
  pick the real video out of labels that all mean nothing. The quality sheet is the only
  choice shown, the same one a shared or pasted link gets.
- Except on a page with several videos, outside the known sites: there Download lists
  the videos themselves (`PageVideos`), one row each, by the words the page puts beside
  each `<video>` — its title, caption or heading — and its length, or "<page> – video 2"
  when it has none. A row starts from a video element and a sniffed stream only fills one
  in (by its address, or for a lone `blob:` player, the stream nothing else claimed), so a
  manifest's renditions, its separate sound and a stray preview never become rows. Videos
  inside another site's frame cannot be read from the page, and are not listed.
- If media was seen but the page matches no known pattern, the page itself is offered as a
  last resort: yt-dlp's generic extractor handles a great many sites unaided. It is gated
  on having sniffed something, or every ordinary web page would sprout a Download button.

Content-type is **not** used, despite being the obvious signal. `shouldInterceptRequest`
only ever sees the request; reading a response would mean fetching the URL ourselves and
handing the body back to the page, which risks breaking the playback being watched.

Verified on device (Android 14, arm64), upgraded over an install holding real rows:

- The Room 1→2 migration ran clean — every existing download still listed afterwards, and
  the new column present. There is no `fallbackToDestructiveMigration` anywhere: that
  trades a crash for silently wiping someone's history, which is worse.
- On a live HLS page the picker listed the master playlist and its four variant
  playlists, all labelled *Stream*, with the page last. **Not one segment appeared**,
  after minutes of continuous `.ts` fetching.
- Picking a variant resolved through yt-dlp's `Generic` extractor and downloaded to
  `Movies/AHGrab/` — 20,049,872 bytes, no errors.
- A site feed with no video still showed no Download button, so the generic page fallback
  does not misfire.

## Playlists and batch downloads

Sharing a playlist or channel link opens a picker instead of a format ladder: every
video listed with a checkbox, select all/none, and one quality applied to the batch.
The branch lives in `ShareSheet`, so the share sheet, the browser and a pasted link all
get it without extra wiring.

Decisions worth knowing:

- **`watch?v=…&list=…` is treated as a single video, on purpose.** The user tapped share
  on one video that happens to sit in a playlist; silently queueing the other 200 would
  be hostile. Only pure collection URLs (`/playlist?`, `/@handle`, `/channel/…`) open
  the batch picker.
- **Enumeration is flat.** `yt-dlp -J --flat-playlist` lists entries without resolving
  each one's formats, which would otherwise be one network round trip per video.
  Formats are resolved per download instead, so the batch picker offers a generic
  quality ladder rather than sizes.
- **Capped at 200 entries, and it says so.** Channels can hold thousands. The sheet
  shows "Showing the first 200 only" rather than silently truncating.
- **At most 3 downloads run at once** (`DownloadService.MAX_CONCURRENT`). Each job is a
  real yt-dlp process with its own ffmpeg; without the semaphore a 200-video selection
  would try to start 200 of them. The rest sit in `QUEUED` showing "Waiting…".
- **Cancelling a queued job works too.** There is no process to kill yet, so the cancel
  is caught when the job reaches the front of the queue and never starts.

## Clipboard detection

Copy a video link in any app, open AHGrab, and a prompt offers to download it.

Three Android details drive the implementation:

- **Only the focused app can read the clipboard** since Android 10, so the check runs
  from `Activity.onWindowFocusChanged`, not `onResume` (which can fire before the
  window actually has focus) and not from a background service.
- **Reading clipboard *contents* raises a system toast** since Android 12
  ("AHGrab pasted from your clipboard"). Reading the *description* does not. So
  `ClipDescription.timestamp` is compared first and the real data is only touched when
  something new was copied — one toast per copy instead of one per app open.
- **Not every copied URL deserves a popup.** Only links matching a known video page,
  a playlist/channel, or a direct media file are offered. Copying a news article or a
  shopping link stays silent.

Seen links are recorded, so dismissing the prompt does not make it reappear on the
next launch.

## Quick Settings tile

A **AHGrab** tile in the notification shade: copy a video link in any app, pull
down the shade, tap the tile, and AHGrab opens on the quality picker for that link.
With no link copied, it just opens the app on Home — no message, nothing to dismiss.

- **The tile never reads the clipboard.** It is a background service, and Android 10+
  only lets the focused app read it. The tile only opens `MainActivity` (marked with
  `QuickTile.ACTION_OPEN_FROM_TILE`); the activity reads the clipboard once its window
  has focus, through `ClipboardWatcher` like the copied-link prompt.
- **A tap is a request, so there is no "download it?" prompt** — the link goes straight
  to the sheet, even if the prompt offered that copy before (`currentLink` rather than
  `peekNewLink`). The copy is then marked as seen, so the prompt does not ask about it
  afterwards either.
- **Android 14+ only accepts a `PendingIntent`** from `startActivityAndCollapse`; the
  `Intent` form throws there for apps targeting 14, and is the only form before it.
- **An app that is already open** gets the tap as a new intent (`CLEAR_TOP` +
  `SINGLE_TOP`) instead of a second copy stacked on top.
- **Adding it:** on Android 13+ *Settings → Add to Quick Settings* shows the system's
  own "Add tile?" dialog, only when tapped. Older phones have no such dialog, so the row
  is hidden there and the tile is dragged in from the shade's edit screen.

For testing, adb can add it without the dialog:

```bash
adb shell cmd statusbar add-tile com.abdullah.snapgrab/.tile.SnapGrabTileService
```

Verified on emulators (Android 11 / API 30, and API 37):

- Link copied in another app, app not open → the tile opened AHGrab straight on
  the quality sheet for that link, with no "download it?" prompt
- App left open on Browse or Downloads → the tile brought it back on Home with the sheet
- A link the prompt had already offered and was ignored → the tile still opened it
- Plain text or nothing on the clipboard → Home only, no message
- Settings → Add to Quick Settings (API 37) showed Android's own "Add tile" dialog, and
  "already in Quick Settings" when it was; the row is absent on API 30
- The large tile reads "AHGrab / Download copied link", and the subtitle in Bengali
  with the app in Bengali

On API 30 a tile added with adb right after uninstalling and reinstalling the app did
not show until the emulator restarted, although the system setting listed it. Whether
that happens on a real Android 11 phone is not known.

## Built-in player

Tapping **Open** on a finished download plays it inside the app (Media3 / ExoPlayer)
rather than handing it to whatever else is installed.

The key structural decision: **the player lives in a service, not the Activity.**
`PlaybackService` (a `MediaSessionService`) owns the ExoPlayer instance; the player
screen only borrows it through a `MediaController`. That is what makes audio keep
playing after the screen is closed — if the Activity owned the player, closing it would
kill playback.

What follows from that:

- **Background audio** with a media notification carrying transport controls, because
  Media3 promotes the service to the foreground while something is playing.
- **Floating window**: pressing home during video playback enters picture-in-picture.
  Controls are hidden there, since transport buttons do not fit a thumbnail.
- **Audio focus** is handled, so playback ducks or pauses for calls and other apps
  instead of talking over them, and pauses when headphones are unplugged.
- Swiping the app away stops the service **only** if nothing is playing — deliberately
  listening to something is not the same as dismissing the app.
- Reopening the same file resumes rather than restarting; the Activity only loads a
  media item when the requested URI differs from what is already loaded.

If our player somehow fails to start, Open falls back to the system's media handler.

## Updating the app itself

There is no store to deliver updates, so the app ships its own updater. It reads a
small JSON manifest, compares `versionCode` against the running build, and offers the
new APK.

### Publishing a release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Build a **signed release** APK with the *same signing key as every previous release*
   — Android refuses to install an update signed with a different key, and there is no
   way to recover from that except uninstalling (which loses the user's history).
3. Upload the APK for every ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`) somewhere
   reachable over HTTPS.
4. Update `update.json` (in the public `ahgrab-releases` repo) with the new `versionCode`, `versionName` and `notes`, and under
   `apks` each ABI's own `url`, `sizeBytes` and SHA-256 (see "Cutting a release" in
   `ARCHITECTURE.md`):

   ```bash
   sha256sum app-*-release.apk
   ```

`BuildConfig.UPDATE_MANIFEST_URL` in `app/build.gradle.kts` points at that manifest:
`update.json` in the public `ahgrab-releases` repo. This repo stays private; a private
raw URL would need a token the app does not have.

### What protects the user

- **HTTPS is required** for both the manifest and the APK; anything else is rejected
  outright, because a manifest tells the app what to install.
- **SHA-256 is verified** before the file is offered to the installer. A mismatch
  deletes the download and shows an error rather than installing it.
- **The APK must be this app** before the installer opens: the same package name, a
  higher version code, and signed with the key the installed app has (or one rotated
  from it). The manifest and the APK come from the same place, so a matching checksum
  only says the file arrived as published; without this, whoever could change what is
  published could ship an APK with another package name, which Android would offer to
  install as a *new* app. Anything else is deleted and the download reported as failed.
- **Android's signature check** is the final guarantee: an APK signed with a different
  key cannot replace the installed app.
- The background check **only notifies**. Downloading hundreds of megabytes and opening
  a package installer unprompted is not something to do behind someone's back, so the
  daily worker posts a notification and the install stays an explicit choice.
- Android 8+ needs per-app permission to install packages. The app checks first and
  sends the user to the right settings screen rather than failing after the download.

Note the two independent updaters: this one replaces the **app**, while
`EngineUpdateScheduler` replaces **yt-dlp** inside it. The engine one matters far more
day to day — sites break extractors weekly.

## Download settings

Home → **Download settings**, stored in SharedPreferences (`core/DownloadPrefs`) and read
when a job starts or resumes; a running download keeps the options it started with.

- **Wi-Fi only.** A job that would start on anything but Wi-Fi/Ethernet is parked as
  PAUSED with "Waiting for Wi-Fi", and remembered as waiting. While the service runs it
  watches the default network (debounced 3 s, so a handover blip does nothing): leaving
  Wi-Fi pauses running jobs the same way, partial files kept; Wi-Fi back resumes the
  waiting ones. Jobs the user paused are never touched. When the service is not running,
  Android 12+ forbids starting it from the background, so waiting jobs resume when the app
  comes to the foreground on Wi-Fi, or when Wi-Fi only is switched off.
- **Speed limit.** Unlimited, 256 KB/s, 512 KB/s, 1, 2 or 5 MB/s (1024-based, like
  yt-dlp's `K`). It is the *total*: `--limit-rate` with fragments fetched one at a time,
  and limited jobs run one after another.
- **Subtitles.** See "the subtitle trap" above.
- **Night pack.** Start and end times for downloads picked for the night; see
  "Night-pack downloads" below. Wi-Fi only does not hold those back.
- **Save to.** The default (videos in `Movies/AHGrab`, MP3 in `Music/AHGrab`), or a
  folder the user picks — on the phone or on an SD card — described below.

### Choosing where downloads are saved

Phones here are often short on internal storage while an SD card sits half empty, so
**Settings → Downloads → Save to** lets the user pick a folder (`core/SaveFolder`).

- **The system folder picker, no storage permission.** `ACTION_OPEN_DOCUMENT_TREE`
  (Storage Access Framework) grants access to that one folder, and the grant is kept with
  `takePersistableUriPermission`. The app asks for no new permission, and on Android 8–9 a
  picked folder does not even need the storage permission the default folders do.
- **Videos and MP3 both go there**, in the same folder. Someone who picks the SD card
  does so for space, and an MP3 split off to internal storage would defeat that; one place
  is also the easier answer to "where did my download go?". The default stays split
  between Movies and Music, as before.
- **Only the finished file moves.** yt-dlp still downloads into app-private
  `work/job_<id>/`, so pause, resume, Retry and the partial-file rules are unchanged;
  `GalleryPublisher` copies the finished file into the folder and the work directory goes
  only after that worked.
- **Never a cut-off file under the real name.** The copy is written as a hidden
  `.Clip.mp4.snapgrab-part` and renamed to `Clip.mp4` only when complete (the provider
  adds " (1)" to a taken name). A failed copy deletes its temporary file; one killed with
  the process, or one that could not be deleted because the card was pulled out, is swept
  at the next startup, before any job may save (`FolderWriter`, `SaveFolder.sweepPartials`).
  A provider that cannot rename (some cloud folders) gets a plain copy under the real name.
- **A folder that cannot be used never loses a download.** Each save checks first that the
  grant is still held and the folder is there (`SaveRouter`). If the grant is gone, the SD
  card is out, the folder was deleted, or the copy fails partway (a full card), the file is
  saved to the default folder instead and the row says so and why, e.g. "Saved to
  Movies/AHGrab instead: SD card › Movies was not found. Is the SD card in?". A
  `SecurityException` while writing counts as a lost grant, and a file over 4 GB that
  fails on an SD card is blamed on the card's FAT32 limit, the likely cause (SAF cannot
  say how a card is formatted). On Android 8–9 without storage access the default folder
  would fail as well, so it is not tried: the row says that the folder failed and why,
  and that saving to the default folder needs storage access. The file is kept for Retry
  either way. The choice
  itself is kept, so a card put back in is used again; Settings shows the folder in red
  as unavailable while it is not, with **Change folder** and **Use default**.
- **The Downloads list works on those files too.** The row stores the document uri; Open
  and the built-in player read it through the same grant, the completion notification
  passes it on with a read grant, and Remove deletes it with `DocumentsContract.deleteDocument`
  (a DocumentsProvider refuses `ContentResolver.delete`). If the grant is gone, Open says
  to choose the folder again instead of "moved or deleted"; if the folder is not there
  (card out), Open asks whether the SD card is in, and Remove → Delete file keeps the row
  and says so rather than dropping the only pointer to a file it could not delete (Keep
  file still removes the row). The duplicate warning's "Open earlier file" goes through
  the same `MediaOpener`. (The list has no Share action.)
- **Changing folder keeps old files reachable.** An old folder's grant is released only
  when no saved download is inside it and no file is being copied into it; otherwise Open
  and Remove would stop working for everything already saved there. The check runs when
  the setting changes, after Remove and Clear finished, and at startup.

The default gallery export got the same care. Clearing a MediaStore entry's pending flag
can fail on its own: after a reinstall, a stale row for the same path makes it throw
`UNIQUE constraint failed: files._data`, which used to crash the app. `MediaExporter`
now deletes that pending entry and saves again as `name (1).ext` (up to four names);
anything else it throws ends as a failed save with the file kept for Retry.

Not covered: a folder picked on a cloud provider (Drive and the like) is written through
the same SAF calls but has not been tried, and is likely slow for large files.

## Night-pack downloads

Bangladeshi operators sell cheap night data packs (typically 1 AM to 7 AM), so a big
download is worth parking until then. The quality picker (one video or a playlist) has
**When: Now | Night pack · 1:00 AM**. A night download waits on the Downloads page as
"Starts at 1:00 AM · night pack" with **Start now** and **Cancel**, starts by itself at
the start time with the app closed and the screen off, and, if an end time is set, pauses
at the end with its partial file and carries on the next night.

Home → Settings → **Night pack**: the start time (default 1:00 AM), **Stop at an end
time** (on by default, 7:00 AM), and a row for each thing still to allow (below).

How it fits together (`night/`):

- **A night row is an ordinary PAUSED row listed in `NightPrefs`.** Nothing new in the
  database, so no migration, and the startup reconciliation and sweep already treat it
  right (it is paused, its partial file is kept). It stays listed while it runs at night,
  which is how the end of the night tells it from a download started by hand, and leaves
  the list when it is saved, fails, is cancelled, is paused by the user, or is started now.
- **Two alarms** (`NightAlarms`): one at the start, which starts `DownloadService` with
  `NIGHT_START` (every listed PAUSED row is resumed under its own id), and one at the end,
  which sends a running service `NIGHT_END` (every listed running row is paused through
  the normal unwind, `StopReason.Night`). Both are set again after every alarm, and
  cleared when nothing is listed.
- **The service also times the end itself** while night downloads run, and the end
  alarm is only the backup: an alarm that is not exact can be up to an hour late, and
  that hour would be spent on the user's normal data. The timer looks at the clock (and
  the settings) at least once a minute; the wake lock keeps it running on time.
- **No end time means nothing is ever stopped**, a row still waiting for a slot after the
  night's first six hours included. (Those six hours only decide whether a download picked
  just after the start runs at once.) An end equal to the start counts as no end.
- **The time is checked again when the service acts**, not trusted from the alarm: an
  inexact alarm can be late, and a start after the end leaves the rows for the next
  night. A night row that was still waiting for a slot when the night ended waits too.
- **Wi-Fi only does not apply to night downloads.** The night pack is mobile data, so
  holding them for Wi-Fi would defeat the point. A download started by hand at night still
  follows Wi-Fi only.
- **A partial wake lock** is held while any night download runs (`download/NightRun`),
  until the end time plus ten minutes at most. A foreground service keeps the process
  and, in Doze, its network, but not the CPU; with the screen off and nothing holding it
  awake the phone suspends between packets.
- **Notifications are quiet.** One notice on the "Night downloads" channel (low
  importance, silent) says the night started and is replaced by what it did ("2 saved ·
  1 carries on at 1:00 AM"); a night download's own "saved" notice is silent too.

### What starts it, on which Android

The download service is a foreground service, and from Android 12 an app in the
background may not start one, except in a few listed cases. The choice follows from that:

| Android | What fires at the start time | Permission | Without the permission |
|---|---|---|---|
| 8 – 11 (API 26–30) | `setExactAndAllowWhileIdle` alarm → `startForegroundService` | none | — |
| 12 (31–32) | the same; an exact alarm the user asked for is an exemption from the background-start ban | "Alarms & reminders" (`SCHEDULE_EXACT_ALARM`), granted by default, can be taken away | inexact alarm, can be late; the service may be refused |
| 13 – 16 (33–36) | the same | `USE_EXACT_ALARM`, granted at install, cannot be taken away | — |

`SCHEDULE_EXACT_ALARM` alone would not do on 14+: it is not granted to new installs
there, so nearly every user would land on the fallback below. `USE_EXACT_ALARM` is the
permission Play reserves for alarm and calendar apps; AHGrab is not on Play (and cannot
be), and a scheduled start is exactly what it is for here. On 12, the permission is
granted by default; the app explains it, and offers Android's page, only if it was taken
away.

When the service is refused (no exact alarm and battery optimisation on), the alarm posts
"Night downloads are waiting — tap to start" instead; a tap on a notification may start a
foreground service. Turning battery optimisation off for AHGrab is another listed
exemption, so with it the inexact alarm starts the downloads by itself, just possibly late.
Both are offered in Settings → Night pack, and choosing **Night pack** in the picker
without the permission explains it first ("Allow" opens Android's page; "Not now" keeps
the night choice).

Why not the other two candidates:

- **User-initiated data transfer job (Android 14+).** Made for long downloads, but it
  can only be *scheduled* while the app is visible (or could start an activity), and it
  takes no time delay, so it cannot be set for 1 AM. It could only run a download the user
  starts now, which is what the foreground service already does.
- **WorkManager.** A delayed worker runs, but a long download needs `setForeground`,
  which is the same foreground-service start and is refused from the background on 12+.
  It would also defer to Doze maintenance windows, so "1 AM" could mean 3 AM.

What survives what:

- **Reboot, app update, clock or time-zone change, permission change**:
  `NightRescheduleReceiver` sets the alarms again (an alarm is a fixed instant, so after
  a time-zone change 1 AM has moved). If the night is already under way the waiting rows
  start ten seconds later, through the alarm, not from the receiver: Android 15 forbids a
  `dataSync` foreground service started from `BOOT_COMPLETED`. The app's own startup,
  which runs in the same process on another thread, also sets the alarms as a catch-up
  (`NightAlarms.onProcessStart`); a plain reschedule there moved the receiver's
  ten-second start to tomorrow whenever it ran second.
- **The app being closed or killed in the background**: alarms belong to the system and
  are kept.
- **Force stop** (Settings → Force stop, `am force-stop`, and some phone makers' "clear
  all"): Android deletes the app's alarms and delivers nothing to it until it is opened
  again. No app can schedule past that. Opening AHGrab sets the alarms again, and
  during the night starts the rows that were missed.
- **Android 15+ `dataSync` time limit** (about six hours a day, and the default night
  is exactly six hours): the existing time-limit path pauses the rows, which stay listed,
  and the night notice says the daily allowance is used up and that opening AHGrab (which
  resets it) starts them again. A night start refused for the same reason posts that notice
  too, and the waiting rows read "Did not start at 1:00 AM · tap Start now" instead of
  promising 1:00 AM again. So does a start Android refused for any other reason.
- **"Alarms & reminders" taken away** (Android 12 only; from 13 the app holds
  `USE_EXACT_ALARM`): Android deletes the app's exact alarms and sends nothing, so none
  is set until the app next runs (opening it, or any other start of its process, sets
  them again, inexact). Granting it back sends a broadcast, and the alarms are set exact.

Phone makers' own battery managers (Realme/ColorOS, Xiaomi/MIUI, Oppo, Vivo) can still
hold alarms back or kill the service in ways stock Android does not; that is why the
battery row exists. Real-phone behaviour has to be checked on each.

### Verified on emulators

On Android 11 (`AHGrab_API30`) and on the newest image (`Pixel_10_Pro`, API 37), each
with a night two or three minutes away, the app sent Home and its process killed, the
screen off and the device forced into deep Doze (`dumpsys battery unplug`,
`dumpsys deviceidle force-idle`), with a 256 KB/s limit so a 30 MB file outlasts the
night:

- The alarms were exact (`window=0`; on API 37 `exactAllowReason=policy_permission`,
  from `USE_EXACT_ALARM`). The start alarm started the service from the background within
  a second of the start time on both, and a 1 MB and a 30 MB download began.
- At the end time the one still running paused ("Waiting for the night pack"), its
  partial file kept, and the night notice read "1 saved · 1 carries on at 11:43 PM".
- After a reboot, without opening the app, both alarms were back; the next night
  started on time in deep Doze, and the 30 MB file was saved 18 seconds in, which at
  256 KB/s means it carried on from the partial file. The notice read "2 saved" (silent,
  low importance), and the alarms were cleared once nothing was waiting.
- Force stop deleted both alarms; opening the app set them again.
- Start now downloaded a waiting row at once; Cancel cancelled one.

Not checked on an emulator: Android 12, where "Alarms & reminders" can be taken away, and
so the inexact fallback and its "tap to start" notice (unit-tested); the Android 15+
daily time limit (unit-tested through `onTimeout`); a real night of several hours; and
any phone maker's battery manager.

## What the app sends the developer

Everything goes to the developer's Google Forms over plain HTTPS (`core/GoogleForm`); no
analytics or crash SDK, which GPL-3 would not allow (see the licensing note).

- **Feedback, star ratings, crash reports, "Report problem".** Only when the user presses
  Send. The app adds the app version, Android version and phone model; an error or stack
  trace goes through `SensitiveDataRedactor` first, and a failed download names the site's
  host, never the link (`core/Feedback`).
- **Usage count.** On a day the app is opened, or a link is shared to it, one row with a
  random id made on the phone (a UUID, kept in `usage_prefs`), the app version and the
  Android version (`core/UsageCount`). Counting distinct ids per day or month gives the
  number of people. On by default, off with Settings → Feedback → **Send usage count**,
  which also drops a row still waiting for a network. Debug builds never send it, so
  development does not count. App backup is off, so the id never moves to another phone;
  clearing the app's data or reinstalling makes a new one, which counts as a new person.

Video links, titles and files are never sent.

## Back

Back works from the inside out: the browser's page history first, then a screen inside
a tab (Settings) back to that tab's main screen, then any other tab back to Home, and on
Home's main screen a confirmation before leaving ("Exit AHGrab?"; downloads carry on).
Dialogs close themselves first. The decision is `backStep()` in `MainActivity`.

## Not built yet (next phases)

- A library screen covering media downloaded outside the app
- Subtitles per download (the setting is global) and a choice of languages
- Resuming Wi-Fi-waiting downloads while the app is closed (needs a user-initiated
  data-transfer job; a background start of the foreground service is not allowed)

## Licensing note

yt-dlp is Unlicense; `youtubedl-android` is GPL-3.0. **Linking against it makes this
app GPL-3.0**, so if you distribute the APK you must offer the source. Also note that
downloading from YouTube violates its Terms of Service and Google Play policy bans
such apps — which is why Snaptube distributes its own APK rather than shipping on Play.
