# R8 rules for the release build.
#
# Most libraries the app uses ship their own consumer rules inside their AARs (Room,
# WorkManager, Media3, Compose, Coil, coroutines, OkHttp), and every component in
# AndroidManifest.xml (activities, services, receivers, the tile, the FileProvider) is
# kept by the rules AAPT generates. What is below is what neither covers.

# --- youtubedl-android and Jackson ---------------------------------------------------------
# yt-dlp's --dump-json output is read into VideoInfo / VideoFormat by Jackson, which finds
# the fields, setters and @JsonProperty names by reflection. The library ships no rules of
# its own, so its whole API is kept as it is.
-keep class com.yausername.** { *; }
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod
# Jackson loads parts of itself by name (the java.beans / java.sql / DOM "ext" handlers,
# its deserializers' default constructors) and reads its own annotations at run time.
# Kept whole: it is small next to everything else, and a missing piece shows up only as a
# resolve that fails on the phone.
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
# Classes Jackson's optional handlers refer to, which do not exist on Android.
-dontwarn java.beans.**
-dontwarn org.w3c.dom.bootstrap.**

# The library unzips its python/ffmpeg packages with Apache Commons Compress, which
# builds its zip extra-field handlers by reflection. Renamed or merged by R8, the first
# unzip (a fresh install, or a package whose size changed) fails with "class ... is not
# a concrete class" and the download engine never starts. Seen on the emulator.
-keep class org.apache.commons.compress.archivers.zip.** { *; }
# Its optional formats refer to codecs the app does not carry.
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**

# --- The app's own classes read by name ----------------------------------------------------
# WorkManager rebuilds a worker from the class name it stored in its database, so a
# worker renamed by R8 between two versions would fail to start after an update. The
# library's rules keep the constructor; this keeps the name stable too.
-keepnames class * extends androidx.work.ListenableWorker

# Room entities and DAOs: Room's own rules keep the generated _Impl classes; the entity
# field names are column names only at compile time, so nothing more is needed. Enums
# stored by name round-trip through Enum.name()/valueOf(), which R8 keeps intact.

# Crash reports and log lines stay readable: keep file names and line numbers, and upload
# mapping.txt with each release if a stack trace ever needs decoding.
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
