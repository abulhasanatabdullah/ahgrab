package com.abdullah.snapgrab.core

import com.fasterxml.jackson.databind.node.ObjectNode
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.mapper.VideoInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The size beside each quality, and the format prediction it rests on.
 *
 * `formats/youtube.json` and `formats/facebook.json` are real `--dump-json` output from
 * yt-dlp 2026.10.26, cut down to the fields the picker reads (no URLs). The format ids
 * each rung expects are what yt-dlp itself chose for the picker's selectors, run with
 * `--load-info-json` against the untrimmed file — so a test failing here means the
 * prediction no longer matches yt-dlp, not just that a number moved.
 *
 * Plain JUnit: Jackson and the library's mapper run on the JVM without Robolectric.
 */
class SizeEstimatorTest {

    private fun fixture(name: String): String =
        javaClass.getResource("/formats/$name")!!.readText()

    private fun parse(json: String): VideoInfo = YoutubeDL.objectMapper.readValue(json, VideoInfo::class.java)

    private val youtube: VideoInfo by lazy { parse(fixture("youtube.json")) }

    /** [json] with [edit] applied to the formats named in [ids], to stage what sites leave out. */
    private fun edited(json: String, ids: Set<String>, edit: (ObjectNode) -> Unit): VideoInfo {
        val tree = YoutubeDL.objectMapper.readTree(json)
        tree["formats"].forEach { format ->
            if (format["format_id"].asText() in ids) edit(format as ObjectNode)
        }
        return YoutubeDL.objectMapper.treeToValue(tree, VideoInfo::class.java)
    }

    private fun chosenIds(info: VideoInfo, p: Int): String? =
        FormatExpression.choose(info.formats.orEmpty(), OptionBuilder.videoAlternatives(p))
            ?.joinToString("+") { it.formatId.orEmpty() }

    private fun sizeOf(info: VideoInfo, label: String): SizeEstimate? =
        OptionBuilder.build(info).first { it.label == label }.size

    /** What a JSON object for one format looks like, for the hand-made cases. */
    private fun info(duration: Int, vararg formats: String): VideoInfo =
        parse("""{"title":"t","duration":$duration,"formats":[${formats.joinToString(",")}]}""")

    // --- Which formats a rung downloads -------------------------------------------------

    @Test
    fun `each rung predicts the formats yt-dlp picked for it`() {
        val expected = mapOf(
            2160 to "401+251",
            1440 to "400+251",
            1080 to "399+251",
            720 to "398+251",
            480 to "397+251",
            360 to "396+251",
        )
        expected.forEach { (p, ids) -> assertEquals("${p}p", ids, chosenIds(youtube, p)) }
    }

    @Test
    fun `a facebook video with progressive formats only takes the best file whole`() {
        val facebook = parse(fixture("facebook.json"))

        // yt-dlp chose "hd" for every rung: no heights, no codecs, so it falls to `b`.
        assertEquals("hd", chosenIds(facebook, 720))
    }

    @Test
    fun `a video that already carries sound is not merged with another audio`() {
        val info = info(
            100,
            """{"format_id":"a","vcodec":"none","acodec":"opus","filesize":1000}""",
            """{"format_id":"18","vcodec":"avc1","acodec":"mp4a","width":640,"height":360,"filesize":5000}""",
        )

        assertEquals("18", chosenIds(info, 360))
        assertEquals(SizeEstimate(5000, approximate = false), sizeOf(info, "360p"))
    }

    @Test
    fun `an upright video is capped by its width`() {
        val info = info(
            10,
            """{"format_id":"a","vcodec":"none","acodec":"opus","filesize":100}""",
            """{"format_id":"v360","vcodec":"avc1","acodec":"none","width":360,"height":640,"filesize":1000}""",
            """{"format_id":"v720","vcodec":"avc1","acodec":"none","width":720,"height":1280,"filesize":3000}""",
        )

        assertEquals("v720+a", chosenIds(info, 720))
        assertEquals("v360+a", chosenIds(info, 480))
    }

    /** A video-only site: no separate audio, so `b` takes the video-only file. */
    @Test
    fun `with no audio anywhere the best video under the cap is taken alone`() {
        val info = info(
            10,
            """{"format_id":"v480","vcodec":"avc1","acodec":"none","width":854,"height":480,"filesize":1000}""",
            """{"format_id":"v720","vcodec":"avc1","acodec":"none","width":1280,"height":720,"filesize":3000}""",
        )

        assertEquals("v480", chosenIds(info, 480))
        assertEquals(SizeEstimate(1000, approximate = false), sizeOf(info, "480p"))
    }

    // --- Sizes --------------------------------------------------------------------------

    @Test
    fun `two streams are added up, and the sum is an estimate`() {
        // 399 (1080p AV1) + 251 (opus), both with a filesize. The merged file is not
        // byte for byte their sum, so even two reported sizes make an estimate.
        assertEquals(SizeEstimate(124_386_876L + 10_202_210L, approximate = true), sizeOf(youtube, "1080p"))
        assertEquals(SizeEstimate(712_445_280L + 10_202_210L, approximate = true), sizeOf(youtube, "2160p"))
    }

    @Test
    fun `a video quality needs twice its size while it is saved`() {
        val option = OptionBuilder.build(youtube).first { it.label == "1080p" }

        assertEquals(option.size!!.bytes * 2, option.spaceNeeded!!.bytes)
    }

    @Test
    fun `the ladder shows the top four rungs, each with a size`() {
        val video = OptionBuilder.build(youtube).filterNot { it.audioOnly }

        assertEquals(listOf("2160p", "1440p", "1080p", "720p"), video.map { it.label })
        assertTrue(video.all { it.size != null })
        // A bigger picture is a bigger file.
        assertEquals(video.map { it.size!!.bytes }.sortedDescending(), video.map { it.size!!.bytes })
    }

    @Test
    fun `yt-dlp's estimate is used when there is no reported size, and marked as one`() {
        val info = edited(fixture("youtube.json"), setOf("399")) { it.remove("filesize") }

        assertEquals(SizeEstimate(124_386_834L + 10_202_210L, approximate = true), sizeOf(info, "1080p"))
    }

    @Test
    fun `bitrate times length is the last resort`() {
        val info = edited(fixture("youtube.json"), setOf("399", "251")) {
            it.remove("filesize")
            it.remove("filesize_approx")
        }
        // tbr is read in whole kbit/s: 1568 and 128, over 635 seconds.
        val expected = (1568L + 128L) * 1000 / 8 * 635

        assertEquals(SizeEstimate(expected, approximate = true), sizeOf(info, "1080p"))
    }

    @Test
    fun `a reported video size and an estimated audio size make an estimate`() {
        val info = edited(fixture("youtube.json"), setOf("251")) {
            it.remove("filesize")
            it.remove("filesize_approx")
        }

        val size = sizeOf(info, "1080p")!!
        assertTrue(size.approximate)
        assertEquals(124_386_876L + 128L * 1000 / 8 * 635, size.bytes)
    }

    @Test
    fun `no size at all when any part of the download is unknown`() {
        val info = edited(fixture("youtube.json"), setOf("251")) {
            it.remove("filesize")
            it.remove("filesize_approx")
            it.remove("tbr")
        }

        assertNull(sizeOf(info, "1080p"))
    }

    @Test
    fun `a bitrate without a length is not a size`() {
        val format = info(
            0,
            """{"format_id":"v","vcodec":"avc1","acodec":"mp4a","width":1280,"height":720,"tbr":1000}""",
        ).formats!!.single()

        assertNull(SizeEstimator.of(format, 0))
    }

    @Test
    fun `a facebook video without sizes shows none`() {
        val facebook = parse(fixture("facebook.json"))
        val best = OptionBuilder.build(facebook).first()

        assertEquals("Best quality", best.label)
        assertNull(best.size)
    }

    // --- MP3 ----------------------------------------------------------------------------

    @Test
    fun `mp3 is sized by the mp3 bitrate over the length, as an estimate`() {
        val mp3 = OptionBuilder.build(youtube).single { it.audioOnly }

        assertEquals(SizeEstimate(120_000L / 8 * 635, approximate = true), mp3.size)
    }

    @Test
    fun `mp3 from separate audio needs room for the source and the mp3 together`() {
        val mp3 = OptionBuilder.build(youtube).single { it.audioOnly }

        // 251 (opus, 10,202,210 bytes) and the MP3 sit side by side while converting.
        assertEquals(SizeEstimate(10_202_210L + 120_000L / 8 * 635, approximate = true), mp3.spaceNeeded)
    }

    /**
     * A site with no separate audio: `ba/b` downloads the whole video and takes the sound
     * out of it. An hour of 1.5 GB video with 500 MB free must warn, and the size shown
     * must be the data it costs, not an MP3's ≈ 54 MB.
     */
    @Test
    fun `mp3 taken from a whole video shows the video and needs room for both`() {
        val video = 1_500_000_000L
        val info = info(
            3600,
            """{"format_id":"hd","vcodec":"h264","acodec":"aac","width":1280,"height":720,"filesize":$video}""",
        )
        val mp3 = OptionBuilder.build(info).single { it.audioOnly }

        assertEquals(SizeEstimate(video, approximate = false), mp3.size)
        assertEquals(SizeEstimate(video + 120_000L / 8 * 3600, approximate = true), mp3.spaceNeeded)
        assertFalse(StorageSpace.fits(mp3.spaceNeeded, 500_000_000))
    }

    @Test
    fun `mp3 taken from a video of unknown size shows nothing, and never claims to fit`() {
        val facebook = parse(fixture("facebook.json"))
        val mp3 = OptionBuilder.build(facebook).single { it.audioOnly }

        assertNull(mp3.size)
        assertNull(mp3.spaceNeeded)
    }

    @Test
    fun `a video whose sound is mp3 is still a whole video to download`() {
        val info = info(
            100,
            """{"format_id":"v","vcodec":"h264","acodec":"mp3","width":640,"height":360,"filesize":50000000}""",
        )
        val mp3 = OptionBuilder.build(info).single { it.audioOnly }

        assertEquals(SizeEstimate(50_000_000, approximate = false), mp3.size)
        assertEquals(50_000_000L + 120_000L / 8 * 100, mp3.spaceNeeded!!.bytes)
    }

    @Test
    fun `mp3 needs the length`() {
        val info = info(0, """{"format_id":"a","vcodec":"none","acodec":"opus","filesize":1000}""")

        assertNull(OptionBuilder.build(info).single { it.audioOnly }.size)
    }

    @Test
    fun `an mp3 source is kept as it is, so its own size is the answer`() {
        val info = info(60, """{"format_id":"a","vcodec":"none","acodec":"mp3","filesize":960000}""")

        val mp3 = OptionBuilder.build(info).single { it.audioOnly }

        assertEquals(SizeEstimate(960_000, approximate = false), mp3.size)
        assertEquals(SizeEstimate(1_920_000, approximate = false), mp3.spaceNeeded)
    }

    @Test
    fun `the batch ladder carries no sizes`() {
        assertTrue(OptionBuilder.generic().all { it.size == null && it.spaceNeeded == null })
    }

    // --- Free space ---------------------------------------------------------------------

    @Test
    fun `a download fits when the space it needs is free`() {
        val needed = SizeEstimate(2_000, approximate = true)

        assertTrue(StorageSpace.fits(needed, 2_000))
        assertFalse(StorageSpace.fits(needed, 1_999))
    }

    /** 2160p: 722 MB to fetch, about 1.45 GB while saving. */
    @Test
    fun `a quality bigger than half the free space is flagged`() {
        val uhd = OptionBuilder.build(youtube).first { it.label == "2160p" }

        assertTrue(StorageSpace.fits(uhd.spaceNeeded, 1_500_000_000))
        // More than the file, less than saving it takes.
        assertFalse(StorageSpace.fits(uhd.spaceNeeded, 1_000_000_000))
    }

    @Test
    fun `an unknown size or unknown free space never warns`() {
        assertTrue(StorageSpace.fits(null, 10))
        assertTrue(StorageSpace.fits(SizeEstimate(1_000_000, approximate = false), null))
    }
}
