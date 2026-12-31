package com.abdullah.snapgrab.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** `parse` reads org.json, which is a throwing stub under plain JUnit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCheckerTest {
    private val hash = "a".repeat(64)
    private val v7Hash = "b".repeat(64)
    private val x86Hash = "c".repeat(64)

    private val perAbi = """
        {"versionCode":2,"versionName":"0.2.0","notes":" Fixes ","apks":{
          "arm64-v8a":{"url":"https://x.test/arm64.apk","sha256":"$hash","sizeBytes":4},
          "armeabi-v7a":{"url":"https://x.test/v7.apk","sha256":"$v7Hash","sizeBytes":5},
          "x86_64":{"url":"https://x.test/x86_64.apk","sha256":"$x86Hash","sizeBytes":6}}}
    """.trimIndent()

    private val legacy =
        """{"versionCode":2,"versionName":"0.2.0","apkUrl":"https://x.test/app.apk","sha256":"$hash","sizeBytes":4}"""

    @Test fun `rejects missing checksum`() {
        assertThrows(Exception::class.java) { UpdateChecker.parse("""{"versionCode":2,"apkUrl":"https://x.test/app.apk","sizeBytes":1}""") }
    }

    @Test fun `rejects malformed checksum and size`() {
        assertThrows(IllegalArgumentException::class.java) { UpdateChecker.parse("""{"versionCode":2,"apkUrl":"https://x.test/app.apk","sha256":"abc","sizeBytes":1}""") }
        assertThrows(IllegalArgumentException::class.java) { UpdateChecker.parse("""{"versionCode":2,"apkUrl":"https://x.test/app.apk","sha256":"$hash","sizeBytes":0}""") }
    }

    @Test fun `rejects insecure artifact URL`() {
        assertThrows(IllegalArgumentException::class.java) { UpdateChecker.parse("""{"versionCode":2,"apkUrl":"http://x.test/app.apk","sha256":"$hash","sizeBytes":1}""") }
    }

    @Test fun `per-ABI format gives each ABI its own artifact`() {
        val release = UpdateChecker.parse(perAbi)
        assertEquals(setOf("arm64-v8a", "armeabi-v7a", "x86_64"), release.apks.keys)
        assertEquals(ApkArtifact("https://x.test/v7.apk", v7Hash, 5), release.apks["armeabi-v7a"])
        assertEquals("Fixes", release.notes)
    }

    @Test fun `per-ABI format resolves the device's preferred ABI`() {
        val arm64 = UpdateChecker.evaluate(perAbi, 1, listOf("arm64-v8a", "armeabi-v7a", "armeabi"))!!
        assertEquals("arm64-v8a", arm64.abi)
        assertEquals("https://x.test/arm64.apk", arm64.apkUrl)
        assertEquals(hash, arm64.sha256)
        assertEquals(4, arm64.sizeBytes)

        val v7 = UpdateChecker.evaluate(perAbi, 1, listOf("armeabi-v7a", "armeabi"))!!
        assertEquals("armeabi-v7a", v7.abi)
        assertEquals("https://x.test/v7.apk", v7.apkUrl)
        assertEquals(v7Hash, v7.sha256)
        assertEquals(5, v7.sizeBytes)
    }

    @Test fun `per-ABI format still rejects any insecure or unverifiable artifact`() {
        val insecure = perAbi.replace("https://x.test/v7.apk", "http://x.test/v7.apk")
        assertThrows(IllegalArgumentException::class.java) { UpdateChecker.evaluate(insecure, 1, listOf("arm64-v8a")) }
        val noHash = perAbi.replace(x86Hash, "")
        assertThrows(IllegalArgumentException::class.java) { UpdateChecker.evaluate(noHash, 1, listOf("arm64-v8a")) }
        val noSize = perAbi.replace("\"sizeBytes\":5", "\"sizeBytes\":0")
        assertThrows(IllegalArgumentException::class.java) { UpdateChecker.evaluate(noSize, 1, listOf("arm64-v8a")) }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateChecker.evaluate("""{"versionCode":2,"apks":{}}""", 1, listOf("arm64-v8a"))
        }
    }

    @Test fun `legacy apkUrl format is taken as an arm64 build only`() {
        val release = UpdateChecker.parse(legacy)
        assertEquals(mapOf("arm64-v8a" to ApkArtifact("https://x.test/app.apk", hash, 4)), release.apks)

        val arm64 = UpdateChecker.evaluate(legacy, 1, listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals("https://x.test/app.apk", arm64.apkUrl)
        assertNull(UpdateChecker.evaluate(legacy, 1, listOf("armeabi-v7a", "armeabi")))
    }

    @Test fun `no update is offered when no published ABI matches the device`() {
        assertNull(UpdateChecker.evaluate(perAbi, 1, listOf("x86", "mips")))
        assertNull(UpdateChecker.evaluate(perAbi, 1, emptyList()))
    }

    @Test fun `a build that is not newer is ignored without validating its artifacts`() {
        val placeholder =
            """{"versionCode":1,"versionName":"0.1.0","apks":{"arm64-v8a":{"url":"","sha256":"","sizeBytes":0}}}"""
        assertNull(UpdateChecker.evaluate(placeholder, 1, listOf("arm64-v8a")))
        assertNull(UpdateChecker.evaluate(placeholder, 5, listOf("arm64-v8a")))
        val legacyPlaceholder = """{"versionCode":1,"apkUrl":"http://x.test/app.apk","sha256":"","sizeBytes":0}"""
        assertNull(UpdateChecker.evaluate(legacyPlaceholder, 1, listOf("arm64-v8a")))

        // The same placeholders on a newer build are still a hard failure.
        assertThrows(Exception::class.java) { UpdateChecker.evaluate(placeholder, 0, listOf("arm64-v8a")) }
    }
}
