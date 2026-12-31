package com.abdullah.snapgrab.update

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import java.security.MessageDigest

/**
 * What [ApkInstaller.identityOf] reads out of a PackageInfo, `signingInfo` included: the
 * path every Android 9+ phone takes. Robolectric replaces SigningInfo with its own shadow
 * (even sdk 35's public constructor is ignored), so the certificates go in through it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApkIdentityTest {

    private val original = byteArrayOf(1, 2, 3, 4)
    private val rotated = byteArrayOf(5, 6, 7, 8)
    private val second = byteArrayOf(9, 10, 11, 12)

    @Suppress("DEPRECATION")
    @Test
    fun `without signingInfo the older signatures are read`() {
        val info = PackageInfo().apply {
            packageName = "com.abdullah.snapgrab"
            longVersionCode = (1L shl 33) + 5
            // As some Android versions report an archive: no SigningInfo.
            signatures = arrayOf(Signature(original))
        }

        val identity = ApkInstaller.identityOf(info)!!

        assertEquals("com.abdullah.snapgrab", identity.packageName)
        assertEquals((1L shl 33) + 5, identity.versionCode)
        assertEquals(setOf(digest(original)), identity.signers)
        assertEquals(identity.signers, identity.lineage)
        assertEquals(SignerSource.Signatures, identity.source)
    }

    @Test
    fun `a file that is not an APK has no identity`() {
        assertNull(ApkInstaller.identityOf(null))
    }

    @Test
    fun `one signer reads its current key and its rotation history`() {
        val info = packageWith(
            signingInfo(listOf(rotated), past = listOf(original, rotated)),
        )

        val identity = ApkInstaller.identityOf(info)!!

        assertEquals(SignerSource.SigningInfo, identity.source)
        assertEquals(setOf(digest(rotated)), identity.signers)
        assertEquals(setOf(digest(original), digest(rotated)), identity.lineage)
    }

    @Test
    fun `several signers are read as they are, with no history`() {
        val info = packageWith(signingInfo(listOf(original, second)))

        val identity = ApkInstaller.identityOf(info)!!

        assertEquals(setOf(digest(original), digest(second)), identity.signers)
        assertEquals(identity.signers, identity.lineage)
    }

    /** A rotated app read through `signatures` reports its original key, as an archive would. */
    @Suppress("DEPRECATION")
    @Test
    fun `the installed app can be read the way an archive without signingInfo was`() {
        val info = packageWith(
            signingInfo(listOf(rotated), past = listOf(original, rotated)),
        ).apply { signatures = arrayOf(Signature(original)) }

        val identity = ApkInstaller.identityOf(info, useSigningInfo = false)!!

        assertEquals(SignerSource.Signatures, identity.source)
        assertEquals(setOf(digest(original)), identity.signers)
    }

    private fun signingInfo(signers: List<ByteArray>, past: List<ByteArray> = emptyList()): SigningInfo =
        Shadow.newInstanceOf(SigningInfo::class.java).also { info ->
            val shadow = Shadow.extract<ShadowSigningInfo>(info)
            shadow.setSignatures(signers.map(::Signature).toTypedArray())
            if (past.isNotEmpty()) shadow.setPastSigningCertificates(past.map(::Signature).toTypedArray())
        }

    private fun packageWith(signing: SigningInfo) = PackageInfo().apply {
        packageName = "com.abdullah.snapgrab"
        longVersionCode = 5
        signingInfo = signing
    }

    private fun digest(certificate: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(certificate).joinToString("") { "%02x".format(it) }
}
