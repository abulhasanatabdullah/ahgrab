import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipEntry
import org.apache.commons.compress.archivers.zip.ZipFile as UnixZipFile
import java.util.zip.ZipFile as PlainZipFile

buildscript {
    dependencies {
        // Only for PackageFfmpeg and TrimPythonPackage below; never reaches the APK.
        classpath(libs.commons.compress)
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.abdullah.snapgrab"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.abdullah.snapgrab"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "0.4.6"

        // Where the app looks for a newer build of itself: update.json in the public
        // ahgrab-releases repo, which holds only the release APKs and this manifest.
        // This repo stays private, and a private raw URL would need a token the app
        // does not have.
        buildConfigField(
            "String",
            "UPDATE_MANIFEST_URL",
            "\"https://raw.githubusercontent.com/abulhasanatabdullah/ahgrab-releases/main/update.json\"",
        )
    }

    // Each ABI carries its own ffmpeg and python, so a universal APK would carry three
    // copies; one APK per ABI keeps each install to the code its phone can run.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    // The release key. Every release must be signed with this same key forever: Android
    // installs an update only over an app signed by the same key, so a lost key means
    // users have to uninstall and reinstall. It never enters the repo. Read from
    // keystore.properties (git-ignored; storeFile, storePassword, keyAlias, keyPassword)
    // on a developer machine, or from SNAPGRAB_* environment variables in CI. Without
    // either, release builds stay unsigned and cannot be installed — debug is unaffected.
    val releaseSigning = releaseSigningProperties(rootProject.file("keystore.properties"))
    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = file(releaseSigning.getValue("storeFile"))
                storePassword = releaseSigning.getValue("storePassword")
                keyAlias = releaseSigning.getValue("keyAlias")
                keyPassword = releaseSigning.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigning != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // Robolectric needs the merged resources to resolve R.string values, which is
            // exactly what the error-message tests assert on.
            isIncludeAndroidResources = true
        }
    }

    lint {
        // The issues that predate CI live here, so lint can fail the build on anything
        // *new* without first fixing everything old. Shrink it, never grow it: after
        // fixing one, regenerate with `:app:updateLintBaseline`.
        baseline = file("lint-baseline.xml")
    }

    packaging {
        // The library unpacks its python/ffmpeg binaries from the APK at runtime,
        // so the native libs must stay uncompressed on disk (extractNativeLibs=true).
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)

    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)
    implementation(libs.jackson.databind)
}

// ---------------------------------------------------------------------------------------
// The app's own ffmpeg
//
// youtubedl-android's ffmpeg artifact is Termux's full ffmpeg with every library it links:
// AV1/HEVC/VP9 encoders, GLib, HarfBuzz, GnuTLS, libxml2 and more, 35 MB per ABI, about
// half of the APK. yt-dlp and "Make MP3" use a small part of it: stream-copy merging,
// MP3 encoding, a JPEG cover, subtitles. So the app builds its own ffmpeg 7.1 with only
// those parts (app/ffmpeg/build.sh, README.md there) and ships that instead.
//
// The library's FFmpeg class still sets it up: it expects lib/<abi>/libffmpeg.so and
// libffprobe.so (the executables) and libffmpeg.zip.so, which FFmpeg.init() unzips into
// no_backup/youtubedl-android/packages/ffmpeg with the shared libraries in usr/lib. This
// task builds those three files from app/ffmpeg/prebuilt. Files in the app's own jniLibs
// take precedence over a dependency's, so the artifact's copies never reach the APK, and
// FFmpeg.init() re-extracts whenever the zip's size changes, so an update replaces the
// old package on its first start.
//
// The task refuses to build when:
// - a file in prebuilt/ no longer matches prebuilt/SHA256SUMS (edited by hand, or a
//   partial rebuild);
// - any ELF file is aligned below 16 KB, so it would not start on a 16 KB page-size
//   device (ffmpeg runs as its own process, so android:pageSizeCompat cannot help);
// - a library or executable needs a library that is neither in the package nor part of
//   Android, which would only show up as "CANNOT LINK EXECUTABLE" on a phone;
// - a component the app relies on (README.md, "What is in it") is missing from an ABI.
// ---------------------------------------------------------------------------------------

abstract class PackageFfmpeg : DefaultTask() {
    /** app/ffmpeg/prebuilt: one directory per ABI, plus SHA256SUMS. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val prebuilt: DirectoryProperty

    /** Components every ABI's components.txt must list. */
    @get:Input
    abstract val requiredComponents: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun packageFfmpeg() {
        val root = prebuilt.get().asFile
        verifyChecksums(root)
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val abiDirs = root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }
        if (abiDirs.isEmpty()) throw GradleException("No ABI directories in $root")
        for (abiDir in abiDirs) {
            val abi = abiDir.name
            val libs = File(abiDir, "lib").listFiles { f -> f.isFile }.orEmpty().sortedBy { it.name }
            val executables = listOf(File(abiDir, "ffmpeg"), File(abiDir, "ffprobe"))
            checkComponents(abiDir)
            val provided = libs.map { it.name }.toSet()
            for (file in executables + libs) {
                val elf = Elf.parse(file.readBytes())
                    ?: throw GradleException("$abi/${file.name} is not an ELF file")
                if (elf.minLoadAlign < 16384) {
                    throw GradleException(
                        "$abi/${file.name} is aligned to ${elf.minLoadAlign} and cannot load on " +
                            "16 KB page-size devices. Rebuild with app/ffmpeg/build.sh."
                    )
                }
                val missing = elf.needed.filter { it !in provided && it !in ANDROID_LIBS }
                if (missing.isNotEmpty()) {
                    throw GradleException("$abi/${file.name} needs $missing, which the ffmpeg package does not carry")
                }
            }
            val target = File(out, abi).apply { mkdirs() }
            File(abiDir, "ffmpeg").copyTo(File(target, "libffmpeg.so"))
            File(abiDir, "ffprobe").copyTo(File(target, "libffprobe.so"))
            writeZip(File(target, "libffmpeg.zip.so"), libs)
        }
    }

    private fun verifyChecksums(root: File) {
        val sums = File(root, "SHA256SUMS")
        if (!sums.isFile) throw GradleException("$sums is missing")
        val listed = sums.readLines().filter { it.isNotBlank() }.associate { line ->
            val hash = line.substringBefore(' ')
            val name = line.substringAfter(' ').trimStart(' ', '*').removePrefix("./")
            name to hash.lowercase()
        }
        val present = root.walkTopDown().filter { it.isFile && it.name != "SHA256SUMS" }
            .associateBy { it.relativeTo(root).invariantSeparatorsPath }
        val unlisted = present.keys - listed.keys
        val absent = listed.keys - present.keys
        if (unlisted.isNotEmpty() || absent.isNotEmpty()) {
            throw GradleException(
                "app/ffmpeg/prebuilt does not match its SHA256SUMS: not listed $unlisted, missing $absent"
            )
        }
        for ((name, file) in present) {
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            if (digest != listed[name]) throw GradleException("app/ffmpeg/prebuilt/$name does not match SHA256SUMS")
        }
    }

    private fun checkComponents(abiDir: File) {
        val listed = File(abiDir, "components.txt").readLines().map { it.trim() }.toSet()
        val missing = requiredComponents.get().filter { it !in listed }
        if (missing.isNotEmpty()) {
            throw GradleException("ffmpeg for ${abiDir.name} was built without $missing. See app/ffmpeg/README.md.")
        }
    }

    /** The package FFmpeg.init() unzips: usr/lib/<library>, byte-for-byte reproducible. */
    private fun writeZip(target: File, libs: List<File>) {
        ZipArchiveOutputStream(target).use { zos ->
            for (dir in listOf("usr/", "usr/lib/")) {
                zos.putArchiveEntry(ZipArchiveEntry(dir).apply { time = FIXED_TIME; unixMode = DIR_MODE })
                zos.closeArchiveEntry()
            }
            for (lib in libs) {
                val entry = ZipArchiveEntry("usr/lib/${lib.name}").apply {
                    method = ZipEntry.DEFLATED
                    time = FIXED_TIME
                    unixMode = FILE_MODE
                }
                zos.putArchiveEntry(entry)
                lib.inputStream().use { it.copyTo(zos) }
                zos.closeArchiveEntry()
            }
        }
    }

    private companion object {
        /** 2000-01-01, so the zip (and the size FFmpeg.init() compares) depends on content only. */
        const val FIXED_TIME = 946684800000L
        const val DIR_MODE = 0x41ed // directory, 0755
        const val FILE_MODE = 0x81a4 // regular file, 0644

        /** Libraries every Android version gives an app's own executables. */
        val ANDROID_LIBS = setOf("libc.so", "libm.so", "libdl.so", "libz.so", "liblog.so")
    }
}

/** The two things the build checks in an ELF file: its page alignment and DT_NEEDED. */
class Elf(val minLoadAlign: Long, val needed: List<String>) {
    companion object {
        /** Null if [bytes] is not ELF. */
        fun parse(bytes: ByteArray): Elf? {
            if (bytes.size < 64 || bytes[0] != 0x7f.toByte() || bytes[1] != 'E'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()
            ) return null
            val is64 = bytes[4].toInt() == 2
            val buf = ByteBuffer.wrap(bytes)
                .order(if (bytes[5].toInt() == 1) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
            fun word(off: Long): Long =
                if (is64) buf.getLong(off.toInt()) else buf.getInt(off.toInt()).toLong() and 0xffffffffL
            val wordSize = if (is64) 8 else 4
            val phOff = word(if (is64) 0x20L else 0x1cL)
            val phEntSize = buf.getShort(if (is64) 0x36 else 0x2a).toInt() and 0xffff
            val phNum = buf.getShort(if (is64) 0x38 else 0x2c).toInt() and 0xffff

            class Segment(val vaddr: Long, val offset: Long, val size: Long)
            val loads = mutableListOf<Segment>()
            var minAlign = Long.MAX_VALUE
            var dynamic: Segment? = null
            for (i in 0 until phNum) {
                val p = phOff + i.toLong() * phEntSize
                // 64-bit: type, flags, offset, vaddr, paddr, filesz, memsz, align
                // 32-bit: type, offset, vaddr, paddr, filesz, memsz, flags, align
                val type = buf.getInt(p.toInt())
                val segment = if (is64) {
                    Segment(word(p + 16), word(p + 8), word(p + 32))
                } else {
                    Segment(word(p + 8), word(p + 4), word(p + 16))
                }
                when (type) {
                    1 -> { // PT_LOAD
                        loads += segment
                        minAlign = minOf(minAlign, if (is64) word(p + 48) else word(p + 28))
                    }
                    2 -> dynamic = segment // PT_DYNAMIC
                }
            }
            fun fileOffset(vaddr: Long): Long =
                loads.first { vaddr >= it.vaddr && vaddr < it.vaddr + it.size }.let { vaddr - it.vaddr + it.offset }

            val neededOffsets = mutableListOf<Long>()
            var strtab = -1L
            dynamic?.let { dyn ->
                var d = dyn.offset
                while (d < dyn.offset + dyn.size) {
                    val tag = word(d)
                    val value = word(d + wordSize)
                    if (tag == 0L) break // DT_NULL
                    if (tag == 1L) neededOffsets += value // DT_NEEDED
                    if (tag == 5L) strtab = fileOffset(value) // DT_STRTAB
                    d += 2L * wordSize
                }
            }
            val needed = neededOffsets.map { off ->
                val start = (strtab + off).toInt()
                var end = start
                while (bytes[end] != 0.toByte()) end++
                String(bytes, start, end - start, Charsets.US_ASCII)
            }
            return Elf(if (loads.isEmpty()) 0 else minAlign, needed)
        }
    }
}

val packageFfmpeg = tasks.register<PackageFfmpeg>("packageFfmpeg") {
    prebuilt.set(layout.projectDirectory.dir("ffmpeg/prebuilt"))
    // What the app and yt-dlp's postprocessors cannot do without (app/ffmpeg/README.md).
    requiredComponents.set(
        listOf(
            "libmp3lame", "libmp3lame_encoder", "mjpeg_encoder", "movtext_encoder",
            "mov_demuxer", "mp4_muxer", "ipod_muxer", "matroska_demuxer", "mp3_muxer",
            "hls_demuxer", "mpegts_demuxer", "image2_demuxer", "image2_muxer",
            "ffmetadata_demuxer", "webvtt_demuxer", "webp_decoder", "mjpeg_decoder",
            "aac_decoder", "opus_decoder", "vorbis_decoder", "mp3float_decoder",
            "h264_decoder", "aac_adtstoasc_bsf", "mjpeg2jpeg_bsf", "setts_bsf",
            "scale_filter", "aresample_filter", "file_protocol", "https_protocol", "mbedtls",
        )
    )
    outputDir.set(layout.buildDirectory.dir("generated/ffmpeg/jniLibs"))
}

// ---------------------------------------------------------------------------------------
// The python package, minus a file nothing can use
//
// youtubedl-android's libpython.zip.so carries usr/lib/quickjs/libquickjs.a, a 6 MB
// static archive (1.6 MB in the APK): input for a C linker, nothing else. yt-dlp runs
// QuickJS through the separate libqjs.so executable, and a .a file cannot be loaded at
// run time, so the app ships the same zip without it. Every other entry is copied raw
// (symlinks included), and the library re-extracts python when the zip's size changes.
// ---------------------------------------------------------------------------------------

abstract class TrimPythonPackage : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val libraryAar: ConfigurableFileCollection

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val dropped: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun trim() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        PlainZipFile(libraryAar.singleFile).use { aar ->
            for (abi in abis.get()) {
                val entry = aar.getEntry("jni/$abi/libpython.zip.so")
                    ?: throw GradleException("The youtubedl-android AAR has no jni/$abi/libpython.zip.so")
                val original = File(temporaryDir, "$abi-libpython.zip.so")
                aar.getInputStream(entry).use { input -> original.outputStream().use { input.copyTo(it) } }
                val target = File(out, "$abi/libpython.zip.so").apply { parentFile.mkdirs() }
                val removed = mutableSetOf<String>()
                UnixZipFile.builder().setFile(original).get().use { zip ->
                    ZipArchiveOutputStream(target).use { zos ->
                        for (e in zip.entriesInPhysicalOrder) {
                            if (e.name in dropped.get()) {
                                removed += e.name
                                continue
                            }
                            zos.addRawArchiveEntry(e, zip.getRawInputStream(e))
                        }
                    }
                }
                val stillThere = dropped.get() - removed
                if (stillThere.isNotEmpty()) {
                    throw GradleException(
                        "libpython.zip.so ($abi) no longer contains $stillThere; re-check TrimPythonPackage."
                    )
                }
            }
        }
    }
}

val youtubedlLibraryAar: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

dependencies {
    // Same catalog entry as the implementation dependency, so the two can't drift apart.
    youtubedlLibraryAar(libs.youtubedl.library) { artifact { type = "aar" } }
}

val trimPythonPackage = tasks.register<TrimPythonPackage>("trimPythonPackage") {
    libraryAar.from(youtubedlLibraryAar)
    abis.set(listOf("armeabi-v7a", "arm64-v8a", "x86_64"))
    dropped.set(listOf("usr/lib/quickjs/libquickjs.a"))
    outputDir.set(layout.buildDirectory.dir("generated/python/jniLibs"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(packageFfmpeg, PackageFfmpeg::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(trimPythonPackage, TrimPythonPackage::outputDir)
    }
}

/**
 * The release key's settings (storeFile, storePassword, keyAlias, keyPassword), from
 * [file] when it exists, otherwise from the SNAPGRAB_KEYSTORE_FILE,
 * SNAPGRAB_KEYSTORE_PASSWORD, SNAPGRAB_KEY_ALIAS and SNAPGRAB_KEY_PASSWORD environment
 * variables (CI). Null when neither is set up at all; a half-filled setup fails the build,
 * rather than quietly producing an unsigned release.
 */
fun releaseSigningProperties(file: File): Map<String, String>? {
    val keys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    val values: Map<String, String?> = if (file.isFile) {
        val properties = Properties().apply { file.inputStream().use { load(it) } }
        keys.associateWith { properties.getProperty(it) }
    } else {
        mapOf(
            "storeFile" to System.getenv("SNAPGRAB_KEYSTORE_FILE"),
            "storePassword" to System.getenv("SNAPGRAB_KEYSTORE_PASSWORD"),
            "keyAlias" to System.getenv("SNAPGRAB_KEY_ALIAS"),
            "keyPassword" to System.getenv("SNAPGRAB_KEY_PASSWORD"),
        )
    }
    if (values.values.all { it.isNullOrBlank() }) return null
    val missing = values.filterValues { it.isNullOrBlank() }.keys
    if (missing.isNotEmpty()) {
        throw GradleException("Release signing is only half set up; missing: ${missing.joinToString()}")
    }
    return values.mapValues { it.value!! }
}
