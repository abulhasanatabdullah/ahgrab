# ARCHITECTURE.md

Architecture notes and build commands for this repository.

## What this is

A single-module Android app (`:app`, package `com.abdullah.snapgrab`) that downloads video
via an **on-device yt-dlp**: `youtubedl-android` bundles a Python runtime, yt-dlp and ffmpeg
inside the APK and runs them as real subprocesses. There is no backend.

`README.md` is the design document and is unusually detailed — it records *why* most of the
non-obvious decisions were made, plus device-verification notes for every feature. Read the
relevant section before changing behaviour in that area.

## Commands

```bash
./gradlew :app:assembleDebug          # PowerShell: .\gradlew.bat :app:assembleDebug
./gradlew :app:lint
./gradlew :app:assembleRelease        # needs a signing config that is NOT in the repo
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

ABI splits are on (`armeabi-v7a`, `arm64-v8a`, `x86_64`, no universal APK), so `assembleDebug`
produces one APK per ABI at ~62–72 MB. Pick the one matching the device.

```bash
./gradlew :app:testDebugUnitTest                                  # the whole suite
./gradlew :app:testDebugUnitTest --tests '*DownloadErrorTest'     # one class
./gradlew :app:testDebugUnitTest --tests '*.MediaDetectorTest.*segments*'   # one test
```

JVM unit tests only (`app/src/test`); there is still no `androidTest` and no instrumented
suite. Robolectric runs the Android framework on the JVM, which is what lets the tests
cover code touching `Uri`, a `Context` for `getString`, and `org.json` — none of which work
under plain JUnit, where `org.json` is a stub that throws. Tests pin `@Config(sdk = [34])`
rather than tracking `compileSdk`, since none of the logic under test is SDK-dependent and
Robolectric lags new API levels.

What is covered is the pure logic that fails silently: `MediaDetector` (what counts as
downloadable), `DownloadError` (failure-message mapping), `PlaylistSupport`, `HttpHeaders`
and `OptionBuilder`. The engine updater's checks are covered too: `OpenPgpSignature` against
a real yt-dlp release's `SHA2-256SUMS`/`.sig` (in `src/test/resources/ytdlp/`, kept byte
exact by `.gitattributes`), and `YtDlpRelease` for tag, checksum and version handling.

`DownloadService` is covered through Robolectric's `ServiceController`
(`download/ServiceHarness`): yt-dlp is replaced by `FakeEngine` behind `DownloadEngine`, the
gallery by `FakePublisher` behind `MediaPublisher`, and the database by an in-memory Room
whose writes can be held, which is how a test catches the service stopping before a write
has landed. An exception nothing catches in the service's coroutines fails the test (it
would crash the app on a phone), and `FakeMediaProvider` answers `getType` for the fake
gallery entries so a saved job runs all the way to its notification. These are characterization tests: they pin what the service did before it was
split up, odd corners included, so a change to any of them is a change in behaviour. See
"Which test guards which invariant" below. A real yt-dlp process, MediaStore and the rest of
the UI are still verified by hand on a device — the README records those runs.

`SmokeTest` exists to isolate harness breakage from logic breakage: if it fails, Robolectric
itself is wrong, not the code under test.

Gradle configuration cache and parallel builds are enabled in `gradle.properties`. Room uses
KSP. `local.properties` (SDK path) and signing material are gitignored.

CI (`.github/workflows/ci.yml`) runs the unit tests, lint and the debug build on every pull
request and on pushes to `main`. Lint fails only on issues that are not already in
`app/lint-baseline.xml`, which holds the ones that predate CI. Fixing one of those? Run
`:app:updateLintBaseline` so the baseline shrinks; never regenerate it to hide a new issue.
The workflow's actions are pinned to commit SHAs; bump them deliberately, not by tag.

The app ships in English (`values/`) and Bengali (`values-bn/`), listed in
`res/xml/locales_config.xml` so Android 13+ offers a per-app language. Every new string
needs both: lint's `MissingTranslation` fails CI if `values-bn` lacks one. Mark brand
names and examples `translatable="false"` instead of copying them. Messages that name a
button must use that button's exact label in the same language; `LocalizationTest`
checks the ones that exist. User-facing words that logic code produces (option labels,
fallback titles) go through string resources too, never literals.
`TranslationCompletenessTest` backs this up in the unit tests: both languages have the
same strings with the same placeholders, no Bengali string is English left as it was, and
no screen writes words into `Text(...)` or a `contentDescription` directly. yt-dlp's
progress line is rewritten in the app's language and digits by `ProgressText` before it
reaches the list or the notification. Strings written with no screen in front (the
download service, workers) come from `AppLocale.resources`, which reads the per-app
language from `LocaleManager`: on an Android 14 phone the service's own resources fell
back to the phone's language mid-job. `DownloadService` does this by overriding
`getResources()`, so its `getString` calls need nothing special.

## Architecture

### The pipeline

```
ShareActivity / BrowserScreen / ClipboardWatcher   →  a URL
        ↓
ShareSheet          (single video → quality ladder)
PlaylistSheet       (pure collection URL → per-video checkboxes, one quality for all)
        ↓
DownloadService.enqueue()   → Room row created, id returned
        ↓
yt-dlp subprocess → app-private work/job_<rowId>/ → MediaExporter → MediaStore
```

`ShareSheet` is the single funnel: it decides playlist-vs-single itself, so every entry point
(share intent, in-app browser, clipboard prompt) gets identical behaviour with no extra wiring.
Add new entry points by handing a URL to `ShareSheet`, not by re-implementing the branch.

### Wiring conventions

No DI framework. Shared state is process-wide singletons reached through a `get(context)`
or an `object`: `YtDlp`, `DownloadRepository.get()`, `SnapGrabDatabase.get()`, `EnginePrefs`,
`CookieJar`, `SiteStore`. UI is Compose + Material3 only — no XML layouts, no fragments.

`DownloadService` keeps the Android lifecycle, the intents and the order of a job's steps,
and hands the rest to plain classes in `download/`: `JobRegistry` (every job's state — see
the invariant on Pause and Cancel), `JobGate` (slots and the speed-limited lane),
`DownloadRequest` (the yt-dlp command line, pure), `DownloadNotifications`, and the two
seams tests replace, `DownloadEngine` (`YtDlpEngine`) and `MediaPublisher`
(`GalleryPublisher`).

The look lives in `ui/Theme.kt`: a fixed teal palette (light and dark), not the wallpaper's
Material You colours, so the app looks the same on every phone. Coral (`tertiary`) is kept
for the action that starts a download — use it nowhere else, or it stops meaning "go".
Shared pieces (`SectionCard`, `MediaTile`, `statusColors`, `AppMark`) are in
`ui/Components.kt`; a new screen should be built from them, so status colours and card
shapes stay the same everywhere. Icons are Material vector drawables in `res/drawable`
(`ic_*.xml`), no icon library.

`SnapGrabApp.onCreate` creates the three notification channels and starts `StartupTasks`
on `Dispatchers.IO`: settling stranded rows to `PAUSED`, sweeping orphaned work
directories, opening the startup gate, then scheduling both updaters. That order matters —
the sweep asks the database which partial files are still worth keeping, so it has to run
*after* the reconciliation, and the updaters come last so a waiting download does not sit
through WorkManager.

### Invariants that will bite you

- **Every yt-dlp call spawns a fresh Python process** (~2.7 s of interpreter boot before any
  network work). It is never fast, cannot be made fast from inside the app, and must never
  touch the main thread — everything in `YtDlp` is `suspend` + `Dispatchers.IO`. The picker
  is deliberately built to be usable *before* the resolve finishes; don't "fix" it by making
  the UI await `fetchInfo`.
- **Qualities are yt-dlp format *expressions*, not format ids** (`bv*[height<=720]+ba/b[...]`).
  Ids differ per site and per video; the expression is what makes one picker work everywhere.
  `DownloadEntity.selector` stores it so Retry re-runs the identical request.
  The expressions are built as data (`FormatExpression`), not typed as strings: the same
  value writes the `-f` argument and predicts which formats yt-dlp will take, which is
  what the picker's sizes are added up from. Change a selector there and both follow;
  writing one by hand next to it would let the shown size describe another download.
- **The Room row id is the job id, the work-dir name, and the yt-dlp process id.**
  `YoutubeDL.execute(request, id.toString())` is what makes `YtDlp.cancel(id)` able to kill it,
  and `work/job_<id>` is what lets the service find the produced file without predicting
  yt-dlp's sanitised filename. Keep the three in sync if you touch any of them.
- **A picker's resolve runs under `resolve-<uuid>`, never a number.** `fetchInfo` and
  `fetchPlaylist` call `YoutubeDL.execute` with that id (not `getInfo`, which takes none and so
  cannot be killed), so `YtDlp.cancel` on a resolve can never hit a download's row id or the
  other way round. `runKillable` kills the process when its coroutine is cancelled — the
  sheet's ViewModel being cleared because the sheet closed — and waits for it to exit, so
  the engine lock is released too. The ViewModels live in a per-sheet store
  (`SheetStores`): kept across activity recreation, cleared when the sheet leaves the
  screen. Scoping them to the activity instead would leave a closed sheet's resolve running.
- **The partial file is load-bearing — do not "tidy up" the work directory.** Pause, failure
  and process death all keep `work/job_<id>` so `--continue` can resume it; only Cancel,
  Remove and a successful export delete it. `clearOrphanedWork()` deletes solely what has no
  resumable row behind it. Reintroducing a blanket startup wipe silently turns every
  interruption back into a from-scratch re-download.
- **Pause and Cancel unwind through the same process kill** and are told apart only by
  the job's `StopReason` in `JobRegistry` (cancel outranks any pause). A stop that lands
  before the job starts is caught inside `withPermit`; one that lands when nothing is
  running is a `JobState.Settling` while `onStartCommand` writes the row, then `settled()`
  takes it back — a stale stop would kill the row's next resume on sight. Every per-job
  state change goes through `JobRegistry`; do not add a side set next to it.
- **Resume and Retry are one call** (`DownloadService.resume`), re-running the *existing*
  row. Never go back to enqueueing a second row for a retry: a new id means a new work
  directory, which means the partial file is stranded and the resume silently starts over.
- **Pick the produced file by mtime, not size.** Resume leaves earlier attempts' streams in
  the directory, and a stale video-only file is often the largest thing there.
  `producedFile()` skips scratch files and takes the newest; `--no-mtime` is what keeps
  that timestamp meaningful. Anything yt-dlp can write *after* the video — subtitle and
  thumbnail sidecars especially, which linger when an embed fails — must be added to
  `INTERMEDIATE_EXTENSIONS`, or the gallery gets a `.vtt` where the film should be.
- **An optional enhancement must never be able to fail the download.** Learned twice here:
  aria2c failed every job outright, and subtitle fetching failed whole downloads on an
  HTTP 429 from YouTube's timedtext endpoint — a finished video discarded over a caption
  file. Anything that adds a *network request* to a job (subtitles, sponsor data, extra
  thumbnails) carries this risk; local post-processing (`--embed-metadata`,
  `--embed-chapters`, `--embed-thumbnail`) does not. yt-dlp offers no per-feature "ignore
  errors" flag, and `--ignore-errors` is not the answer: it also swallows genuine download
  failures and reduces every real error to "produced no file".
- **Two links to one video are rarely the same string.** `DownloadKey.normalize` is the
  only thing that should ever decide whether two URLs mean the same video — never compare
  `DownloadEntity.url` directly. Sharing a YouTube video appends a `?si=` token that
  differs every time, and `youtu.be/ID`, `/shorts/ID`, `/live/ID` and `watch?v=ID` are all
  one file. The key exists only for comparison and is never fetched, so it does not have
  to be a valid URL. Matching runs in memory over completed rows rather than in SQL,
  because a normalised key is not what the column stores; if history ever grows enough for
  that scan to matter, the fix is a stored key column plus a migration, not string SQL.
- **Failure messages are mapped in `DownloadError`, and match on yt-dlp's exact wording.**
  The markers are substrings of real stderr, so they break on phrasing, not on meaning:
  "Video unavailable" and "This video *is* unavailable" are both emitted by yt-dlp and
  needed separate entries. Add a marker only after seeing the real text — and keep the
  fallback that passes an unrecognised error through verbatim, because replacing it with
  a generic apology destroys the only clue a bug report would carry. Order matters too:
  `403` is tested before the network rules, since it is a stale-extractor problem with a
  completely different fix.
- **Check the artifact, not the flag.** `--embed-thumbnail` reported nothing wrong while
  embedding no art at all, because YouTube serves webp and ID3 cannot carry it;
  `--convert-thumbnails jpg` is required. It was caught by looking for an `APIC` frame in
  the finished file. `--no-warnings` is on, so yt-dlp's own complaints are invisible —
  verify features by inspecting output, and by checking a process actually ran.
- **`PAUSED` is neither `isActive` nor `isFinished`.** Both flags exist for that reason —
  `isActive` drives the tab badge, `isFinished` drives Clear finished, and a paused row
  belongs in neither. Reaching for `!isFinished` to mean "in progress" is the easy mistake.
- **aria2c is not in the app, and the library's build of it does not work — do not add it
  back as it ships.** The dependency was removed after 0.2.1; `core/LegacyAria2c` deletes
  the copy older versions unpacked, and must go before aria2c ever returns (the README's
  aria2c section lists what a second attempt needs). Up to 0.2.1 the APK carried
  aria2c and `Aria2c.init()` reported success, but the binary cannot start: it needs
  `libz.so.1`, which the artifact does not ship and Android does not provide (the system
  copy has no `.1` SONAME), so it dies with `CANNOT LINK EXECUTABLE` and fails the whole
  download. Verified on device against youtubedl-android 0.18.1, arm64. Two things hide
  this: the executable ships as `libaria2c.so` in the APK's native library directory and
  is never on `PATH`, so `--downloader aria2c` resolves to nothing and falls back
  silently; and `--no-warnings` swallows yt-dlp's complaint, so a broken external
  downloader is indistinguishable from an ordinary download failure. Check for a live
  `aria2c` process, not just throughput, before believing it is engaged.
- **Do not trust a single throughput measurement.** Repeat runs of the same 4K download on
  one device ranged from 1.44 to 5.36 MiB/s, so network variance swamps anything these
  flags do. `--concurrent-fragments` in particular does nothing for YouTube, which serves
  contiguous files over range requests rather than fragments; it only pays off on
  fragmented HLS/DASH.
- **Every yt-dlp call goes through `YtDlp.usingEngine`.** It is the read side of the lock
  the engine updater takes (with `tryLock`) to swap the file. Python's zipimport re-opens
  the archive by path on each import, so a process left running across a swap would read
  the new file at the old one's offsets. Any new code that calls `YoutubeDL.execute` or
  `getInfo` must wrap it the same way, or an update can corrupt that call.
- **Every `YoutubeDLRequest` is made by `YtDlp.requestFor`.** youtubedl-android appends
  the URLs straight after the options, so a "URL" starting with `-` is read by yt-dlp as
  another option — and some of its options write files, fetch code or run commands.
  Links reach yt-dlp from places the app does not control (a page's `og:video` text, a
  share from another app, a playlist's JSON), so `requestFor` adds yt-dlp's `--`
  end-of-options marker, which `buildCommand` always places after every option, the
  library's own included, and before the URL. Never construct `YoutubeDLRequest(url)`
  directly, and never `addCommands` anything that must be read as an option. What a
  page's script hands back is also filtered to real http(s) addresses in `parseJsUrls`,
  and `MediaDetector.isDirectMedia` / `isDownloadableLink` accept nothing else, so such
  text is never offered in the first place. (`isVideoPage` and `isPostPage` match the
  shape only; they see page text only after those filters.) `DOM_SCAN` resolves an
  `og:video` value against the page with `new URL`, so relative values still count.
- **The app updater installs only this app.** `ApkInstaller.requireSameApp` checks the
  downloaded APK's package name, a higher version code, and that it is signed with the
  installed app's key (or one rotated from it), and deletes it otherwise, before the
  installer opens. The checksum alone cannot do this: it comes from the same manifest.
- **Never call `YoutubeDL.updateYoutubeDL`.** It installs an unverified executable.
  `EngineUpdater` is the only path that replaces the engine, and it requires yt-dlp's
  signature over `SHA2-256SUMS`, a matching hash, and a strictly newer version.
- **One engine update at a time, each with its own staging file.** A fresh install
  enqueues the periodic job (no initial delay) and the catch-up job together, so two
  updates start at once. When they shared `yt-dlp.staged`, one could move it into place
  while the other was still writing it — installing bytes nobody had verified.
  `EngineUpdater.update` holds a process-wide `Mutex`, stages into a per-run temp file,
  and re-hashes that file from disk before the move. Keep all three.
- **`jackson-databind` is declared only to compile against the library's mapper.**
  youtubedl-android brings it in at runtime scope only, and `fetchInfo` parses
  `--dump-json` with `YoutubeDL.objectMapper`. The version in `libs.versions.toml` must be
  exactly the one the library's POM asks for (2.11.1 for 0.18.1); upgrading the library
  means checking its POM and moving this with it, never bumping it on its own.
- **`--ignore-errors` is only ever added with subtitles, and its success is checked.**
  It is what keeps a subtitle failure from failing the video, but it also lets a failed
  merge exit 0. `transfer()` therefore rejects leftover `.f<id>.` stream pairs and takes
  the message from yt-dlp's stderr when no file came out. Do not add it elsewhere.
- **Download settings are read when a job starts** (`DownloadPrefs`), never mid-job.
  A Wi-Fi-only pause goes through the normal pause unwind (`StopReason.Network` is the
  flavour), and the row id is recorded in `DownloadPrefs.waitingForWifi`; only those rows
  are resumed automatically, and only while still PAUSED. Resume paths go through
  `resumeRow()`, which clears that record.
- **A night row is a PAUSED row listed in `NightPrefs`, and the list is the only marker.**
  Every exit from the night goes through the service and takes the row off the list:
  saved or failed (`finish`), Cancel, the user's Pause, and any resume that is not the
  night's own (`resumeRow(forNight = false)`, which is what "Start now" and Retry are).
  The end of the night pauses with `StopReason.Night` through `pauseForNight`, which, like
  `pauseForNetwork`, leaves a job that is already stopping alone. Night rows are exempt
  from Wi-Fi only. Only an exact alarm (or a tap) may start the service from the
  background on Android 12+, so the start goes through `NightAlarmReceiver`, never a
  worker or the boot receiver; the service checks the time again itself, and times the
  end itself too (the end alarm is the backup). Every reschedule outside an alarm's own
  receiver is a catch-up (`NightAlarms.onProcessStart`), or it can undo the boot
  receiver's. See README, "Night-pack downloads".
- **One `BackHandler` in `RootScreen` decides Back via `backStep()`.** It is registered
  before any screen's own handler, so the browser's (back through history) wins while
  it is enabled. Add a new sub-screen as a `HomePage`-style state plus a `BackStep`, not
  as another always-enabled handler. A page's fullscreen video is `BackStep.ExitFullscreen`;
  the browser's history handler is disabled while it shows, so Back reaches that step.
- **The in-app browser's WebView belongs to `RootScreen`, not `BrowserScreen`.**
  `BrowserSessionHolder` creates it on the first visit to Browse and destroys it with the
  activity, and `MainActivity` handles rotation itself (`configChanges`) instead of being
  recreated. Moving the WebView back into `BrowserScreen`, or dropping `configChanges`,
  brings back losing the page, its history and any sign-in on every tab switch or turn.
  Switching tabs keeps the page; **Back** out of Browse closes it
  (`BrowserSession.closePage`): the WebView loads `about:blank`, which the client never
  reports as a page, and the next real page wipes the back stack in `onPageFinished`, so
  returning starts from the site list and Back from the new page cannot reach the old one.
  Cookies, and so sign-ins, survive both.
  Handling the renderer's death is mandatory: without `onRenderProcessGone` returning
  true, a crashed or memory-killed renderer makes the system kill the whole app process,
  `DownloadService` and every running download included. The handler discards the dead
  WebView and `BrowserSessionHolder` builds a fresh session; a dead WebView is never reused.
- **No job touches a row before `StartupTasks.await()` returns.** The reconciliation and
  the sweep assume nothing is running, but the UI shares the process, and the share sheet
  can be tapped before a cold start's chores are done. A row created in that window was
  settled to `PAUSED` while its download ran; `updateProgress`'s status guard then dropped
  every update and Resume did nothing, because the id was already active. Every
  path in `DownloadService` that creates, requeues or runs a row awaits the gate first.
  Pause and Cancel do not, on purpose (the reasoning is at the top of `onStartCommand`'s
  `when`). Never call `reconcileStranded` or `clearOrphanedWork` from anywhere else.
- **`stopIfIdle` checks and stops on the main thread, with `stopSelfResult(lastStartId)`.**
  `onStartCommand` runs on the main thread, so that is the only place an idle check cannot
  be overtaken by a new start; the startId covers a start the system has accepted but not
  delivered yet. A bare `stopSelf()` from a worker thread destroyed the service under a
  fresh download, `onDestroy`'s `scope.cancel()` killed its coroutine, and the row stayed
  `QUEUED`. When the stop is refused the service re-promotes itself, since
  `stopForeground` has already run. `JobRegistry` (and its busy count) is per instance for the same reason the
  scope is: a cancelled coroutine never decrements it, and a static count would leave the
  next instance unable to stop.
- **At most 3 concurrent jobs** (`MAX_CONCURRENT` semaphore); a queued job can be cancelled
  before it ever starts, so the cancel check happens *inside* `withPermit`, not only around
  the subprocess. `JobGate` holds both the semaphore and the speed-limited lane; a limited
  job waits for the lane *without* a slot and checks again when it gets one back, or
  waiting limited jobs would hold every slot and starve the unlimited ones.
- **Room is at version 2 with `exportSchema = false`, one real migration and no fallback.**
  Changing `DownloadEntity` without adding a migration crashes existing installs on upgrade.
  `MIGRATION_1_2` in `SnapGrabDatabase` is the worked example. Never reach for
  `fallbackToDestructiveMigration` to make a schema error go away — it trades a crash for
  silently wiping the user's entire download history, which is strictly worse.
  Adding a `DownloadStatus` value is the exception and needs no migration — the converter
  stores it as its `name`, so the column is already a plain string. Reading is still the
  risk in the other direction: `valueOf` throws on a value it does not know, so never
  remove or rename one while old rows may still hold it.
- **Files are downloaded into app-private storage and published afterwards** via
  `MediaExporter` (MediaStore on Q+, direct file + media scan below). yt-dlp writes plain
  paths; the public Movies/Music folders are not writable that way on modern Android.
  A folder the user picked (`SaveFolder`, a SAF tree uri) gets the finished file instead,
  through `SaveRouter`, which falls back to `MediaExporter` whenever the folder cannot be
  used. A row's `mediaUri` can therefore be a MediaStore, FileProvider or document uri:
  delete a document with `DocumentsContract.deleteDocument`, never `ContentResolver.delete`.
  The copy goes through a hidden `.<name>.snapgrab-part` renamed when complete
  (`FolderWriter`); `StartupTasks`' sweep deletes leftovers before the gate opens, so it
  never races a running copy. A picked folder's grant is held while a copy runs
  (`SaveFolder.holding`) and released only when no row points into it.
- **Cookies are how logged-in downloads work.** `CookieJar` snapshots the WebView session per
  host on page load; `YtDlp.applyCookies` is an extension on `YoutubeDLRequest` declared inside
  the `YtDlp` object, so call sites outside it need `with(YtDlp) { applyCookies(...) }`.
  Any new code path that builds a `YoutubeDLRequest` should apply it too.
- **Except a Facebook page link, which is resolved without them first.** A share link
  (`/share/v/…`) or a group post, resolved logged in, took formats from the feed's other
  videos: every quality was a different wrong video. `FacebookLinks` recognises those links;
  `YtDlp.findPublicVideo` resolves them anonymously to the video id, and both the picker and
  the download then run against `watch/?v=<id>` with the login. The row keeps the user's
  link; the page's title is passed with `--parse-metadata`, since the video's own address is
  titled "Facebook". If even that drifts to another id, it falls back to no login at all.
- **The in-app browser tracks URLs via `doUpdateVisitedHistory`**, not just
  `onPageStarted`/`onPageFinished` — SPA navigations (YouTube video taps) are `pushState` and
  fire neither. Removing that override silently breaks the Download button.
- **Segments are rejected when sniffed, not when displayed.** `isDirectMedia` keeps `.ts`,
  `.m4s` and marked `.mp4` chunks out of `BrowserState` entirely, because a player emits
  them faster than anything can use them and thirty chunk URLs would push the real manifest
  out of the buffer. Filtering at render time would be too late — the manifest is already gone.
- **A sniffed URL is worthless without its headers.** `shouldInterceptRequest` captures
  them, and they must reach *both* `YtDlp.fetchInfo` and the download — resolving without
  them fails the picker before a download is ever attempted. They live on the row
  (`DownloadEntity.httpHeaders`) so Retry and Resume rebuild the identical request; taking
  them from the intent instead would make a retried stream fail where the first attempt
  worked. `HttpHeaders` keeps a deliberate allowlist and excludes `Cookie`, which is
  `CookieJar`'s job.
- **Content-type is not available in the browser.** `shouldInterceptRequest` only ever sees
  the *request*; getting a response type would mean fetching the URL ourselves and handing
  the body back to the page, risking the playback being watched. URL shape decides instead —
  which is why manifest markers are matched anywhere in the URL, not just as an extension.
- **"Make MP3" is a download row whose selector is `snapgrab:mp3-from:<video uri>`.**
  `DownloadService.extractAudio` queues it like any download, so it shares the slots,
  the notification, Cancel, Retry and the duplicate check; `runJob` sees the prefix
  (`AudioExtraction.sourceOf`) and runs `extract()` with an `AudioConverter`
  (`FfmpegConverter`) instead of yt-dlp. The row keeps the video's `url`, which is what
  lets the duplicate check (`findCompletedMatching(url, audioOnly = true)`) find an MP3
  made earlier. Never let that prefix reach yt-dlp, and never change it: existing rows
  carry it. An extraction needs no network (Wi-Fi-only and the speed lane skip it) and
  cannot resume, so nothing half-made is kept: the work directory is emptied before
  ffmpeg starts, deleted however the job ends, and `idsWithPartialFiles` leaves these
  rows out so the startup sweep takes what a killed run left. Pause is therefore not
  offered (Cancel only, in the list and the notification); a system pause or process
  death still leaves a PAUSED row, and Resume starts over. Every kill goes through
  `kill(id)`, which reaches both yt-dlp and ffmpeg.
- **ffmpeg is run directly, with the library's own environment.** `FfmpegConverter`
  starts `nativeLibraryDir/libffmpeg.so` with `LD_LIBRARY_PATH` pointing into the
  packages `YoutubeDL.init`/`FFmpeg.init` unpack (after `YtDlp.ensureReady`), exactly as
  `YoutubeDL.executeImpl` sets it up for yt-dlp — so the 16 KB page-size patch covers it
  too. It cannot read a content uri, so it gets the video's own path when this app may
  read it (its own MediaStore files, from Android 11) and a copy in the work directory
  otherwise. Paths go in as `file:` urls, or a colon in a title is read as a protocol.
- **Clipboard detection runs from `onWindowFocusChanged`**, and compares
  `ClipDescription.timestamp` before reading contents (reading contents raises a system toast
  on Android 12+, reading the description does not).

### Which test guards which invariant

Test names are given as `Class › name`; all of them are under `app/src/test`. Service tests
are `DownloadService*Test` in `download/`.

| Invariant | Guarded by |
|---|---|
| Row id = job id = work dir = process id | `DownloadServicePauseCancelTest › retry runs the same row under its own id, in its own work directory` |
| The partial file is load-bearing | `DownloadServiceOutcomeTest › a failing process fails the row and keeps the partial file`, `› a failed export keeps the finished file for Retry`, `› missing storage permission fails before saving and keeps the file`, `› a finished download is published and its work directory goes`; `DownloadServicePauseCancelTest › pausing a running job keeps its partial file`, `› cancelling a running job deletes its work directory` |
| Cancel throws the partial file away even before the job started | `DownloadServicePauseCancelTest › a job cancelled while waiting for a slot never runs and loses its partial file`, `› … for the speed-limited lane …`; `DownloadServiceStopTest › a job cancelled before it started loses its partial file` |
| Pause and Cancel unwind through the same kill; cancel outranks a pause | `JobRegistryTest › cancel outranks a pause whichever came first`, `› the time limit unwinds as a pause`; `DownloadServicePauseCancelTest › a job paused while waiting for a slot …`, `› … for the speed-limited lane …` |
| A stop on an idle row is written, then dropped — no stale flag | `DownloadServicePauseCancelTest › resume after a cancel on a row with nothing running is not cancelled by a stale flag`, `› resume after a pause …`; `JobRegistryTest › a claim starts clean, dropping every earlier stop`, `› settling takes back only its own stop`, `› an accepted download keeps a stop that arrived while its row was created` |
| A stop on an idle row keeps the service up until it is written | `DownloadServicePauseCancelTest › cancelling a paused row deletes its partial file before the service stops`, `› pausing a paused row …`, `› cancelling a failed row changes nothing`, `› pausing a failed row changes nothing` (each holds the database write) |
| A late tap never reopens a saved row | `DownloadServicePauseCancelTest › a late cancel or pause on a saved row changes nothing`; `DownloadDaoTest › pausing never pulls back a completed download` |
| Resume and Retry are one call on the existing row | `DownloadServicePauseCancelTest › retry runs the same row …` (one row afterwards), `› a job paused while running resumes under the same id and finishes`, `› a resume for a row that is already running is ignored` |
| Pick the produced file by mtime; sidecars are not the download | `DownloadServiceOutcomeTest › the newest real file is published, not a leftover stream or a sidecar` |
| `--ignore-errors` only with subtitles, and its success is checked | `DownloadServiceOutcomeTest › with --ignore-errors a failed merge is still a failure`, `› with --ignore-errors yt-dlp's own error is reported when no file came out`, `› subtitles that could not be fetched are noted on the saved row`, `› audio-only extracts mp3 and never asks for subtitles`; `DownloadRequestTest › without subtitles warnings are off and errors are not ignored`, `› subtitles are fetched, embedded and kept from failing the video`, `› audio never gets subtitle options`; `JobOptionsTest` |
| Settings are read when a job starts | `JobGateTest › settings are read again after the lane wait`; `DownloadServicePauseCancelTest › a job cancelled while waiting for the speed-limited lane …` (the limit reaches the command line) |
| Wi-Fi-only pauses running jobs; only those resume by themselves | `DownloadServiceSystemTest › losing Wi-Fi pauses running jobs, and only those start again when it is back`, `› a job the user paused is left alone when Wi-Fi goes`, `› a job that would start off Wi-Fi waits for it instead`, `› a resume or a cancel clears the waiting-for-Wi-Fi record`; `JobRegistryTest › Wi-Fi pauses only a job nothing else has stopped` |
| No job touches a row before `StartupTasks.await()` | `DownloadServiceSystemTest › no job creates, requeues or runs a row before the startup chores are done`; `DownloadServiceStopTest › a resume waits for the startup chores, and a pause meanwhile still lands`; `StartupTasksTest` |
| `stopIfIdle` decides on the main thread, with `stopSelfResult(lastStartId)` | `DownloadServiceStopTest › a start that lands before the idle check keeps the service`, `› a stop check that runs after onDestroy does nothing`; `DownloadServiceSystemTest › after the last job the stop names the newest start`, `› an intent with nothing to do stops the service` |
| The busy count is per instance | `JobRegistryTest › work in hand keeps the registry busy` (the registry is a field of each service instance; no test runs two instances against one count) |
| At most 3 jobs; the stop check is inside `withPermit`; the lane holds no slot | `JobGateTest` (all); `DownloadServicePauseCancelTest › a job … while waiting for a slot …` (a fourth job does not start) |
| The foreground time limit: pause, park, stop within the bound | `DownloadServiceSystemTest › the time limit pauses the running job, parks new requests, and stops`, `› the time limit lets a request in hand finish, then stops`, `› the time limit stops the service within its bound even if work never finishes`, `› a service refused the foreground parks a download instead of running it`, `› cancel still works while the foreground is refused`, `› pause still works while the foreground is refused` |
| Headers live on the row and are replayed; cookies go on every request | `DownloadRequestTest › captured headers are replayed`, `› no headers adds no header options`, `› the browser's cookie snapshot is handed over when there is one`; `HttpHeadersTest`, `CookieJarTest` |
| A Facebook page link downloads the video it points at, keeping the user's link and the page's title | `FacebookLinksTest` (all); `DownloadServiceTargetTest` (all); `DownloadRequestTest › a given title is set before the file is named`, `› colons and percent signs in a title are escaped for yt-dlp` |
| A rung's size is the size of what yt-dlp will fetch for it | `SizeEstimatorTest › each rung predicts the formats yt-dlp picked for it` (ids from yt-dlp itself, on a real resolve) |
| aria2c is never wired up | `DownloadRequestTest › no external downloader is ever asked for` |
| Older versions' unpacked aria2c is deleted, and a failed delete never breaks startup | `LegacyAria2cTest` (all) |
| A link is never read as a yt-dlp option | `DownloadRequestTest › the link comes after an end-of-options marker, last`, `› a link that looks like an option is still only a link`, `› every request ends its options before the link`; `MediaDetectorTest › text that is not a web address is never media or a video link`; `PlayingVideoLinkTest › a page's text that is not a web address is dropped whatever it looks like` |
| The app updater installs only this app, newer, same key | `ApkInstallerTest` (the `requireSameApp` cases); `ApkIdentityTest` |
| A speed limit is the total | `DownloadRequestTest › a speed limit is the total`; `JobGateTest › limited jobs never run at the same time` |
| Notifications are keyed by (tag, row id) and work without the permission | `DownloadServiceNotificationTest` (all) |
| Once yt-dlp has named the file, the row and its notification carry that name (a quality tapped before the resolve queues the link as the title) | `DownloadServiceNotificationTest › a job queued with its link as the title finishes under the name the row shows`, `› a file that could not be saved is reported under the name the row shows` |
| A night row waits, starts at the start, pauses at the end with its partial file, and leaves the list on every exit | `DownloadServiceNightTest` (all); `JobRegistryTest › the night's end pauses only a job nothing else has stopped` |
| When the night is, across midnight, zones and DST | `NightWindowTest` |
| The alarms: exact when allowed, rebuilt after a reboot, an update, a clock or zone change; startup keeps a catch-up | `NightAlarmsTest`, `NightAlarmsLegacyTest` (API 26 and 30) |
| A picked folder that cannot be used falls back to the default and says why | `SaveFolderTest` (the `SaveRouter` cases); `DownloadServiceSaveFolderTest` (all) |
| An old folder's grant is kept while saved files are in it, or a copy runs | `SaveFolderTest › an old folder keeps its grant while saved downloads are in it`, `› an old folder loses its grant once nothing in the list points into it`, `› a folder being saved into keeps its grant even after the setting moved on` |
| A copy into a picked folder never leaves a cut-off file under the real name | `FolderWriterTest` (all) |
| A save never throws out of the service; a stale MediaStore row costs a name, not the app | `MediaExporterPendingTest` (all); `DownloadServiceOutcomeTest › a save that throws fails the row and keeps the file, without crashing` |
| Android 8–9 without storage access: a failed folder is not followed by a doomed save | `GalleryPublisherTest` (sdk 28); `SaveFolderTest › without storage access …`; `DownloadServiceSaveFolderTest › a failed folder with no storage access …` |
| "Make MP3" runs as a row of its own, needs no network, and keeps nothing half-made | `DownloadServiceExtractionTest` (all); `AudioExtractionTest` (the selector, the file name, the ffmpeg command, progress, failures) |

Behaviour pinned as it is, though it looks wrong, and left for a separate change: Cancel or
Pause on a FAILED row does nothing (`› cancelling a failed row changes nothing`); after the
time limit, Retry on a FAILED row leaves it FAILED (inside `› the time limit pauses the
running job …`); and a Resume in the moment after a pause is written, before the job has
let go of its id, is ignored (`› a job paused while running resumes …` waits that moment
out).

Not covered by any test, and why:

- **A refused `stopSelfResult` and the re-promotion after it.** Robolectric has no
  ActivityManager: `stopSelfResult` always succeeds, so a start that is accepted but not yet
  delivered cannot be staged. Verify on a device.
- **Every yt-dlp call goes through `YtDlp.usingEngine`, and a kill reaches the process.**
  `FakeEngine` stands in for `YtDlpEngine`, which is where both live; there is no real
  process on the JVM.
- **The five seconds to call `startForeground`**, and the network settle delay itself
  (tests set `networkSettleMs` to 0).
- **`FfmpegConverter` itself**: the real ffmpeg process, reading the video by path or
  copy, the cover frame from `MediaMetadataRetriever`, and the space check. The service
  tests use `FakeConverter`; the command line it builds is `AudioExtractionTest`'s.
- **`GalleryPublisher`/`MediaExporter`'s MediaStore export, and the copy into a picked
  folder.** Only `uniqueTarget` and `SaveRouter`'s decision are unit tested; Robolectric
  has no ExternalStorageProvider, and the service tests use `FakePublisher`.
- **Races inside a single write**, such as a second tap landing while an idle row's stop
  is still being written. `JobRegistry` keeps the exact bit semantics of the sets it
  replaced, and `JobRegistryTest` pins each transition, but the interleavings themselves
  are not staged.

### Two independent updaters

`work/EngineUpdateScheduler` + `EngineUpdateWorker` + `core/EngineUpdater` replace **yt-dlp
inside the app** (daily, plus a catch-up run when `EnginePrefs.isStale`), and only with a
release signed by yt-dlp's pinned key. This is the one that matters day to day —
extractors break weekly, and a stale engine is the top cause of "download failed".

`update/AppUpdateWorker` + `UpdateChecker` + `ApkInstaller` replace **the app itself**, since
it cannot ship on Play. Manifest URL is `BuildConfig.UPDATE_MANIFEST_URL` in
`app/build.gradle.kts`, pointing at `update.json` in the public `snapgrab-releases` repo
(this repo is private, and its raw URLs need a token the app does not have). HTTPS is mandatory and the SHA-256 is verified before the installer
is launched — do not relax either.

Cutting a release means:

1. Bump `versionCode`/`versionName` in `app/build.gradle.kts`.
2. Build signed **with the same key as every previous release**. ABI splits give one APK per
   ABI (`app-arm64-v8a-release.apk`, `app-armeabi-v7a-release.apk`, `app-x86_64-release.apk`);
   upload all three.
3. For **each** APK, take its SHA-256 and exact size in bytes:

   ```bash
   cd app/build/outputs/apk/release
   sha256sum app-*-release.apk                 # PowerShell: Get-FileHash app-*-release.apk
   stat -c '%s %n' app-*-release.apk           # PowerShell: (Get-Item <apk>).Length
   ```

4. In `update.json` (in `snapgrab-releases`), set the top-level `versionCode`, `versionName` and `notes`, and under
   `apks` give every ABI its own `url`, `sha256` and `sizeBytes`. Each entry must describe
   *that* ABI's APK: a mismatched hash or size fails the download, and a missing ABI means
   devices of that ABI are not offered the update at all.

`UpdateChecker` picks the first of `Build.SUPPORTED_ABIS` that `apks` lists; an APK for
another ABI would download and then fail with `INSTALL_FAILED_NO_MATCHING_ABIS`. It reads
`versionCode` before anything else and ignores a build that is not newer, so the artifact
fields of the release already installed are never re-validated. The old single-`apkUrl`
format is still read, as an `arm64-v8a` build only.

## Licensing constraint

`youtubedl-android` is GPL-3.0, so linking against it makes this app GPL-3.0 — distributing
the APK obliges offering the source. The app also cannot ship on Google Play by policy.
