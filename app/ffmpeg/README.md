# The app's own ffmpeg

AHGrab ships its own minimal ffmpeg and ffprobe instead of the one in youtubedl-android's
`ffmpeg` artifact. That artifact is Termux's complete ffmpeg with every library it links
(AV1/HEVC/VP9 encoders, GLib, HarfBuzz, GnuTLS, libxml2, ...): 35 MB of the 68 MB arm64 APK.
The app uses a small part of it, so it builds only that part, and the package shrinks to
about 3.6-3.8 MB per ABI in the APK (8-10 MB unpacked).

The library's `FFmpeg` class still sets it up, so nothing in the app's code changes: it
runs `lib/<abi>/libffmpeg.so` / `libffprobe.so` (the executables) with the shared libraries
`FFmpeg.init()` unzips from `libffmpeg.zip.so` into
`no_backup/youtubedl-android/packages/ffmpeg/usr/lib`. The `packageFfmpeg` task in
`app/build.gradle.kts` builds those three files from `prebuilt/` and puts them in the app's
own jniLibs, which take precedence over the artifact's.

## Layout

```
build.sh                    builds everything below from source
prebuilt/SHA256SUMS         checked by the build; a stray edit fails it
prebuilt/<abi>/ffmpeg       -> lib/<abi>/libffmpeg.so
prebuilt/<abi>/ffprobe      -> lib/<abi>/libffprobe.so
prebuilt/<abi>/lib/*.so.N   -> usr/lib/ inside libffmpeg.zip.so
prebuilt/<abi>/components.txt   every decoder/encoder/muxer/... in that build
```

## What is in it

| Need | Components |
| --- | --- |
| Merging YouTube's video and audio (`--merge-output-format mp4`), fix-ups after HLS/DASH | demuxers mov, matroska, hls, mpegts, aac, mp3, ogg, flv; muxers mp4, mov, ipod, matroska, webm, mpegts; parsers; all bitstream filters (aac_adtstoasc, the mp4toannexb ones, vp9_superframe, setts, ...) |
| MP3 (`-x --audio-format mp3`, and "Make MP3" on the Downloads screen) | libmp3lame (LAME 3.100, static); decoders aac, opus, vorbis, mp3, flac, ac3/eac3, pcm; filters aresample, aformat, atrim |
| Cover art (`--convert-thumbnails jpg`, `--embed-thumbnail`, "Make MP3") | decoders webp (with vp8), mjpeg, png; encoders mjpeg, png; bsf mjpeg2jpeg; image2 demuxer/muxer; filters scale, format, crop, transpose/hflip/vflip/rotate (autorotate), trim |
| Cover frame when the phone cannot decode the video itself (`AudioConverter.ffmpegFrame`) | decoders h264, hevc, vp9, vp8 |
| Subtitles (`--embed-subs`, `--convert-subs`) | demuxers/muxers webvtt, srt, ass; decoders and encoders webvtt, subrip, ass, ssa, text, movtext (mov_text) |
| Chapters (`--embed-chapters`), FFmpegConcatPP | ffmetadata demuxer/muxer, concat demuxer |
| m3u8 streams yt-dlp hands to ffmpeg (protocol `m3u8`, and the native HLS downloader's fallback) | protocols http, https, tcp, tls, hls, crypto, httpproxy, data; mbedTLS 3.6 (static) |
| Probing (`ffprobe -show_format -show_streams`) | everything above |

No video encoders, no avdevice/postproc, no hardware acceleration. AV1 video is merged and
copied like anything else; only the fallback cover frame cannot be taken from AV1 (the phone's
own decoder does that, and the MP3 then simply goes without a cover if it cannot either).

`packageFfmpeg` fails the build if any of the components it lists as required is missing
from an ABI's `components.txt`, if any library or executable is aligned below 16 KB, or if
one of them needs a library that is neither in the package nor part of Android (libc, libm,
libdl, libz, liblog).

License: ffmpeg is built `--enable-version3` (LGPL v3) with LAME (LGPL) and mbedTLS
(Apache 2.0); together that is compatible with the app's GPL v3.

## Rebuilding

Only needed for a new ffmpeg/LAME/mbedTLS version or a change in the component list.
Needs NDK 28.2.13676358 and a POSIX shell; on Windows Git Bash works (the NDK's own `make`
is used when there is none). The versions and SHA-256 sums of the source tarballs are pinned
at the top of `build.sh`, and the sources are checked against them before anything is built.

```bash
ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/28.2.13676358 \
WORK=/tmp/sg-ffmpeg \
  app/ffmpeg/build.sh            # all three ABIs, or name some: build.sh arm64-v8a
```

`WORK` must have no spaces in it (ffmpeg's configure cannot cope). It takes a few minutes per
ABI. The script rewrites `prebuilt/` and `prebuilt/SHA256SUMS`; then build the app and test on
a phone and on a 16 KB emulator image (`*_ps16k`): a YouTube download at 1080p (merge), an
MP3 with its cover, "Make MP3", a download with subtitles, an HLS stream.

## Why the binaries are in the repo

The libraries are 8-10 MB per ABI unpacked. Building them on every app build would make the
NDK, a POSIX shell and several minutes a requirement for every build, CI included; fetching them
from somewhere else at build time would add a download the build has to trust. Committed,
with `build.sh` to reproduce them and `SHA256SUMS` checked on every build, the app builds as
before and a rebuild shows up as a reviewable diff. They change only when ffmpeg is updated,
so the repository grows by roughly 11 MB (compressed) per ffmpeg update, not per release.
