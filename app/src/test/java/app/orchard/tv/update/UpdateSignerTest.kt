package app.orchard.tv.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.security.cert.CertificateFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28, 31, 34])
class UpdateSignerTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val certA by lazy { certFromResource("update-tls/system-leaf.pem") }
    private val certB by lazy { certFromResource("update-tls/additional-leaf.pem") }

    @Test
    fun failsClosedWhenApkHasNoSignatures() {
        installSelfSigners(app, certA)
        val apk = PackageInfo().apply { packageName = app.packageName }
        assertFalse(Updates.sameSigner(app, apk))
    }

    @Test
    fun failsClosedWhenInstalledAppHasNoSignatures() {
        val apk = signedPackageInfo(app.packageName, certA)
        assertFalse(Updates.sameSigner(app, apk))
    }

    @Test
    fun rejectsMismatchedSigner() {
        installSelfSigners(app, certA)
        val apk = signedPackageInfo(app.packageName, certB)
        assertFalse(Updates.sameSigner(app, apk))
    }

    @Test
    fun acceptsMatchingSigner() {
        installSelfSigners(app, certA)
        val apk = signedPackageInfo(app.packageName, certA)
        assertTrue(Updates.sameSigner(app, apk))
    }

    @Test
    @Config(sdk = [28])
    fun acceptsMatchingLegacySignaturesWhenSigningInfoIsUnavailable() {
        installSelfSigners(app, certA)
        val apk = PackageInfo().apply {
            packageName = app.packageName
            signatures = arrayOf(certA)
        }
        assertTrue(Updates.sameSigner(app, apk))
    }

    @Test
    @Config(sdk = [28])
    fun rejectsMismatchedLegacySignaturesWhenSigningInfoIsUnavailable() {
        installSelfSigners(app, certA)
        val apk = PackageInfo().apply {
            packageName = app.packageName
            signatures = arrayOf(certB)
        }
        assertFalse(Updates.sameSigner(app, apk))
    }

    companion object {
        fun certFromResource(path: String): Signature {
            val stream = checkNotNull(UpdateSignerTest::class.java.classLoader?.getResourceAsStream(path)) {
                "Missing test cert resource: $path"
            }
            val cert = stream.use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
            return Signature(cert.encoded)
        }

        fun installSelfSigners(app: Context, vararg sigs: Signature) {
            applySigners(shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName), *sigs)
        }

        fun signedPackageInfo(pkg: String, vararg sigs: Signature): PackageInfo =
            PackageInfo().apply { packageName = pkg }.also { applySigners(it, *sigs) }

        @Suppress("DEPRECATION")
        private fun applySigners(info: PackageInfo, vararg sigs: Signature) {
            info.signatures = arrayOf(*sigs)
            if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(*sigs)) }
            }
        }
    }
}
