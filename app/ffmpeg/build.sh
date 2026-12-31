#!/usr/bin/env bash
# Builds the app's own minimal ffmpeg and ffprobe for Android, into app/ffmpeg/prebuilt.
# What goes in and why is in README.md next to this file. The Gradle task
# packageFfmpeg turns the result into the libffmpeg.so / libffprobe.so /
# libffmpeg.zip.so that youtubedl-android's FFmpeg.init() expects.
#
# Usage:
#   ANDROID_NDK_HOME=/path/to/ndk/28.2.13676358 app/ffmpeg/build.sh [abi...]
#
# Runs on Linux, macOS, and on Windows in Git Bash (the NDK's own make is used when no
# make is installed). WORK must be a path without spaces: ffmpeg's configure cannot
# handle them. Sources are downloaded once into $WORK/src and checked against the
# SHA-256 sums below before anything is built.
set -euo pipefail

FFMPEG_VERSION=7.1.5
FFMPEG_SHA256=de668509caf9e35e3cd162473441fdb29538c6d96ed080292b3cf9e6fc5d558f
LAME_VERSION=3.100
LAME_SHA256=ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e
MBEDTLS_VERSION=3.6.8
MBEDTLS_SHA256=bc54b818e87f49c0b3281dd85d24adaede0e63b4e822e3fbd49c005a38b9595b
API=26 # the app's minSdk

HERE=$(cd "$(dirname "$0")" && pwd)
NDK=${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to an NDK r28 directory}
WORK=${WORK:-$HOME/snapgrab-ffmpeg-build}

ABIS=("$@")
[ ${#ABIS[@]} -gt 0 ] || ABIS=(arm64-v8a armeabi-v7a x86_64)

case "$(uname -s)" in
    Linux*) HOST=linux-x86_64 ;;
    Darwin*) HOST=darwin-x86_64 ;;
    MINGW* | MSYS* | CYGWIN*) HOST=windows-x86_64 ;;
    *) echo "unsupported build host $(uname -s)" >&2; exit 1 ;;
esac
# On Windows every path handed to the NDK's (native) tools is written C:/like/this.
# GNU tar reads "C:" as a host name, so archives go in through stdin.
mixed() { if [ "$HOST" = windows-x86_64 ]; then cygpath -m "$1"; else echo "$1"; fi; }
NDK=$(mixed "$NDK")
WORK=$(mixed "$WORK")
OUT=$(mixed "${OUT:-$HERE/prebuilt}")
case "$WORK" in *' '*) echo "WORK ($WORK) must not contain spaces" >&2; exit 1 ;; esac
TC=$NDK/toolchains/llvm/prebuilt/$HOST
SYSROOT=$TC/sysroot
if ! command -v make >/dev/null; then
    # Recursive makes call plain "make", so the NDK's goes on PATH, not just in $MAKE.
    if [ "$HOST" = windows-x86_64 ]; then PATH="$(cygpath -u "$NDK")/prebuilt/$HOST/bin:$PATH"
    else PATH="$NDK/prebuilt/$HOST/bin:$PATH"; fi
fi
MAKE=make
JOBS=$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)

fetch() { # url sha256 file
    local file=$WORK/src/$3
    [ -f "$file" ] || curl -fL --retry 3 -o "$file" "$1"
    echo "$2  $file" | sha256sum -c - >/dev/null || { echo "checksum mismatch: $file" >&2; exit 1; }
}

mkdir -p "$WORK/src"
fetch "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" $FFMPEG_SHA256 "ffmpeg-$FFMPEG_VERSION.tar.xz"
fetch "https://downloads.sourceforge.net/project/lame/lame/$LAME_VERSION/lame-$LAME_VERSION.tar.gz" $LAME_SHA256 "lame-$LAME_VERSION.tar.gz"
fetch "https://github.com/Mbed-TLS/mbedtls/releases/download/mbedtls-$MBEDTLS_VERSION/mbedtls-$MBEDTLS_VERSION.tar.bz2" $MBEDTLS_SHA256 "mbedtls-$MBEDTLS_VERSION.tar.bz2"

# Every component the app or yt-dlp's postprocessors use, and nothing else. README.md
# says which feature needs which line; the Gradle task fails the build if any of the
# REQUIRED ones listed there is missing from a build's components.txt.
COMPONENTS=(
    # Containers yt-dlp downloads, merges into, or fixes up (FixupM3u8, FixupM4a,
    # FixupDuplicateMoov), and the ones "Make MP3" reads from the Downloads screen.
    --enable-demuxer=mov,matroska,mp3,aac,ogg,flac,wav,hls,mpegts,flv,ac3,eac3
    --enable-muxer=mp4,mov,ipod,matroska,webm,mp3,adts,ogg,opus,mpegts
    # Thumbnails (--convert-thumbnails jpg, the cover in "Make MP3") and subtitles.
    --enable-demuxer=image2,image_jpeg_pipe,image_png_pipe,image_webp_pipe,mjpeg
    --enable-muxer=image2
    --enable-demuxer=webvtt,srt,ass --enable-muxer=webvtt,srt,ass
    # --embed-chapters writes the chapters as an ffmetadata file; FFmpegConcatPP.
    --enable-demuxer=ffmetadata,concat --enable-muxer=ffmetadata
    # Audio decoders: the input of every MP3, from YouTube (opus, aac), Facebook and
    # Instagram (aac), older uploads (vorbis, mp3), and the odd ac3 track.
    --enable-decoder=aac,aac_latm,opus,vorbis,mp3,mp3float,flac,ac3,eac3
    --enable-decoder=pcm_s16le,pcm_s24le,pcm_f32le
    # Video decoders: only for the cover frame "Make MP3" takes when the phone itself
    # cannot (AudioConverter.ffmpegFrame); webp needs vp8.
    --enable-decoder=h264,hevc,vp8,vp9,mjpeg,png,webp
    --enable-decoder=webvtt,subrip,ass,ssa,movtext,text
    # The only encoders: MP3, the JPEG/PNG cover, and subtitle conversion (mov_text is
    # what --embed-subs writes into an mp4; ffmpeg calls it movtext).
    --enable-libmp3lame --enable-encoder=libmp3lame
    --enable-encoder=mjpeg,png
    --enable-encoder=webvtt,subrip,ass,ssa,movtext,text
    --enable-parser=aac,aac_latm,ac3,flac,h264,hevc,mjpeg,mpegaudio,opus,png,vorbis,vp8,vp9,webp,av1
    # Muxers insert bitstream filters on their own (vp9_superframe, h264_mp4toannexb,
    # aac_adtstoasc, ...), and yt-dlp names more (mjpeg2jpeg, setts). They are small, so
    # all of them.
    --enable-bsfs
    # What the ffmpeg tool inserts by itself (format and sample-rate conversion,
    # -ss/-t trimming, autorotate) plus the -vf of yt-dlp and "Make MP3".
    --enable-filter=format,aformat,null,anull
    --enable-filter=scale,aresample,trim,atrim,crop,transpose,hflip,vflip,rotate
    --enable-filter=setpts,asetpts,fps,setsar,setdar,pad,copy,acopy
    # Local files, plus HLS over HTTPS for the m3u8 streams yt-dlp hands to ffmpeg
    # (protocol "m3u8", and the native HLS downloader's fallback).
    --enable-protocol=file,pipe,http,https,httpproxy,tcp,tls,hls,crypto,data
    --enable-mbedtls
    --enable-zlib
)

build_abi() {
    local abi=$1 arch triple cpu extra_cflags=""
    case $abi in
        arm64-v8a) arch=aarch64; triple=aarch64-linux-android; cpu=armv8-a ;;
        armeabi-v7a) arch=arm; triple=armv7a-linux-androideabi; cpu=armv7-a
            extra_cflags="-mfpu=neon -mfloat-abi=softfp" ;;
        x86_64) arch=x86_64; triple=x86_64-linux-android; cpu=x86-64 ;;
        *) echo "unknown ABI $abi" >&2; exit 1 ;;
    esac
    local target="--target=$triple$API"
    local cc="$TC/bin/clang" ar="$TC/bin/llvm-ar" ranlib="$TC/bin/llvm-ranlib"
    local nm="$TC/bin/llvm-nm" strip="$TC/bin/llvm-strip"
    local cflags="$target --sysroot=$SYSROOT -fPIC -O2 -ffunction-sections -fdata-sections $extra_cflags"
    # 16 KB pages: every library and both executables load on 16 KB devices.
    local ldflags="$target --sysroot=$SYSROOT -Wl,-z,max-page-size=16384 -Wl,--gc-sections"
    local b=$WORK/$abi prefix=$WORK/$abi/prefix
    rm -rf "$b"; mkdir -p "$b" "$prefix"

    echo "== $abi: lame"
    tar -xz -C "$b" <"$WORK/src/lame-$LAME_VERSION.tar.gz"
    # lame's 2017 configure misses STDC_HEADERS with a current clang, and without it
    # machine.h leaves out <stdlib.h> and <string.h>.
    (cd "$b/lame-$LAME_VERSION" &&
        CC="$cc" AR="$ar" RANLIB="$ranlib" NM="$nm" CFLAGS="$cflags -DSTDC_HEADERS=1" LDFLAGS="$ldflags" \
        ./configure --host=$triple --prefix="$prefix" --disable-shared --enable-static \
            --disable-frontend --disable-decoder --disable-gtktest --disable-analyzer-hooks \
            --with-pic >"$b/lame-configure.log" 2>&1 &&
        "$MAKE" -j"$JOBS" -C libmp3lame >"$b/lame-make.log" 2>&1 &&
        mkdir -p "$prefix/lib" "$prefix/include/lame" &&
        cp libmp3lame/.libs/libmp3lame.a "$prefix/lib/" &&
        cp include/lame.h "$prefix/include/lame/")

    echo "== $abi: mbedtls"
    tar -xj -C "$b" <"$WORK/src/mbedtls-$MBEDTLS_VERSION.tar.bz2"
    # OS=Linux keeps mbedtls' Makefile off its Windows branch when built from Git Bash.
    (cd "$b/mbedtls-$MBEDTLS_VERSION" &&
        "$MAKE" -j"$JOBS" -C library OS=Linux CC="$cc" AR="$ar" CFLAGS="$cflags" \
            libmbedcrypto.a libmbedx509.a libmbedtls.a >"$b/mbedtls-make.log" 2>&1 &&
        mkdir -p "$prefix/lib" "$prefix/include" &&
        cp library/libmbed*.a "$prefix/lib/" && cp -r include/mbedtls include/psa "$prefix/include/")

    echo "== $abi: ffmpeg"
    tar -xJ -C "$b" <"$WORK/src/ffmpeg-$FFMPEG_VERSION.tar.xz"
    local f=$b/ffmpeg-$FFMPEG_VERSION
    local x86asm=""
    if [ "$arch" = x86_64 ]; then x86asm=--disable-x86asm; fi # emulator only; needs no nasm
    # libavcodec's object list is longer than a Windows command line may be, so the
    # shared libraries are linked from a response file (GNU make 4's $(file)). The same
    # objects either way, so it is done on every host.
    sed -i 's/\$\$(LD_O) \$\$(filter %\.o,\$\$^) \$(FFEXTRALIBS)$/$$(LD_O) $$(file >$$@.rsp,$$(filter %.o,$$^)) @$$@.rsp $(FFEXTRALIBS)/' \
        "$f/ffbuild/library.mak"
    grep -q '@\$\$@.rsp' "$f/ffbuild/library.mak" || { echo "library.mak changed; update build.sh" >&2; exit 1; }
    # configure writes its test scripts to $TMPDIR, which Git Bash otherwise inherits as
    # a C:\ path with backslashes that the shell cannot run.
    # There may be no host C compiler at all (Windows); with hardcoded tables off, ffmpeg
    # only compiles feature checks with it, so the NDK's clang stands in.
    mkdir -p "$b/tmp"
    (cd "$f" && export TMPDIR="$b/tmp" &&
        ./configure \
            --prefix="$prefix" --target-os=android --arch=$arch --cpu=$cpu \
            --enable-cross-compile --sysroot="$SYSROOT" \
            --cc="$cc" --ld="$cc" --ar="$ar" --ranlib="$ranlib" --nm="$nm" --strip="$strip" \
            --pkg-config=false \
            --host-cc="$cc" --host-ld="$cc" \
            --host-cflags="$target --sysroot=$SYSROOT" --host-ldflags="$target --sysroot=$SYSROOT" \
            --extra-cflags="$cflags -I$prefix/include" \
            --extra-ldflags="$ldflags -L$prefix/lib" \
            --extra-libs="-lmbedtls -lmbedx509 -lmbedcrypto" \
            --enable-version3 --enable-shared --disable-static --enable-pic \
            --disable-autodetect --disable-everything --disable-doc --disable-debug \
            --disable-avdevice --disable-postproc --disable-programs \
            --enable-ffmpeg --enable-ffprobe --enable-swscale --enable-swresample \
            --enable-avfilter --enable-network --enable-pthreads \
            $x86asm "${COMPONENTS[@]}" >"$b/ffmpeg-configure.log" 2>&1 ||
            { tail -30 ffbuild/config.log; exit 1; }
        "$MAKE" -j"$JOBS" >"$b/ffmpeg-make.log" 2>&1 || { tail -40 "$b/ffmpeg-make.log"; exit 1; })

    local o=$OUT/$abi
    rm -rf "$o"; mkdir -p "$o/lib"
    "$strip" --strip-unneeded -o "$o/ffmpeg" "$f/ffmpeg_g"
    "$strip" --strip-unneeded -o "$o/ffprobe" "$f/ffprobe_g"
    # On Android ffmpeg's SONAMEs carry no version (libavcodec.so), and that is the name
    # the executables look for, so that is the name each library is shipped under.
    for lib in avutil swresample swscale avcodec avformat avfilter; do
        "$strip" --strip-unneeded -o "$o/lib/lib$lib.so" "$f/lib$lib/lib$lib.so"
    done
    # What the build contains, for the Gradle check and for anyone reading the diff.
    {
        echo "# ffmpeg $FFMPEG_VERSION, lame $LAME_VERSION, mbedtls $MBEDTLS_VERSION, NDK $(basename "$NDK"), $abi, android-$API"
        grep -E '^#define CONFIG_[A-Z0-9_]+_(DECODER|ENCODER|DEMUXER|MUXER|PARSER|BSF|PROTOCOL|FILTER) 1' \
            "$f/config_components.h" | awk '{print $2}' | sed 's/^CONFIG_//' | tr 'A-Z' 'a-z' | sort
        grep -E '^#define CONFIG_(LIBMP3LAME|MBEDTLS|ZLIB) 1' "$f/config.h" | awk '{print $2}' |
            sed 's/^CONFIG_//' | tr 'A-Z' 'a-z'
    } >"$o/components.txt"
    # configure ignores a component name it does not know (mov_text is "movtext"), so
    # every name asked for above has to show up in what was built.
    local spec kind name
    for spec in "${COMPONENTS[@]}"; do
        case $spec in --enable-*=*) ;; *) continue ;; esac
        kind=${spec%%=*}; kind=${kind#--enable-}
        for name in $(echo "${spec#*=}" | tr ',' ' '); do
            grep -qx "${name}_$kind" "$o/components.txt" ||
                { echo "$abi: ${name}_$kind was asked for but not built (misspelt?)" >&2; exit 1; }
        done
    done
    echo "== $abi: done"
}

for abi in "${ABIS[@]}"; do build_abi "$abi"; done
(cd "$OUT" && find . -type f ! -name SHA256SUMS | LC_ALL=C sort | xargs sha256sum >SHA256SUMS)
echo "Built into $OUT"
