package app.orchard.tv.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

class TlsFailureTest {
    @Test fun handshakeAndCertificateFailuresCount() {
        assertTrue(tlsFailure(IOException(SSLHandshakeException("handshake"))))
        assertTrue(tlsFailure(RuntimeException(IOException(CertificateException("not yet valid")))))
    }

    // Issue #2003: a 302 or a dropped connection is no reason to leave HTTPS.
    @Test fun otherFailuresDoNot() {
        assertFalse(tlsFailure(IOException("Response code: 302")))
        assertFalse(tlsFailure(RuntimeException("decoder")))
    }
}
