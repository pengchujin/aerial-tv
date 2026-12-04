package app.orchard.tv.wallpaper

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class LegacyAerialDataSourceTest {
    @Test fun seeksWithABoundedHttpsRange() {
        val connection = FilmConnection(206, mapOf("Content-Range" to "bytes 7-9/30"), byteArrayOf(7, 8, 9))
        val source = LegacyAerialDataSource { connection }
        val spec = DataSpec.Builder().setUri(Uri.parse(FILM)).setPosition(7).setLength(3).build()
        val buffer = ByteArray(8)

        assertEquals(3L, source.open(spec))
        assertEquals("bytes=7-9", connection.getRequestProperty("Range"))
        assertEquals("bytes 7-9/30", source.getResponseHeaders()["content-range"]?.single())
        assertEquals(3, source.read(buffer, 0, buffer.size))
        assertArrayEquals(byteArrayOf(7, 8, 9), buffer.copyOf(3))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, buffer.size))
        source.close()
        assertTrue(connection.disconnected)
    }

    @Test fun doesNotFollowRedirectsOrUseOtherHosts() {
        val connection = FilmConnection(302, mapOf("Location" to "https://example.com/film.mov"))
        val source = LegacyAerialDataSource { connection }
        assertThrows(IOException::class.java) { source.open(DataSpec(Uri.parse(FILM))) }
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(connection.disconnected)

        val scoped = LegacyAerialDataSource { error("Unexpected connection to $it") }
        for (url in listOf(FILM.replace("https:", "http:"), FILM.replace(".com/", ".com.example.org/"))) {
            assertThrows(IOException::class.java) { scoped.open(DataSpec(Uri.parse(url))) }
        }
    }

    private class FilmConnection(
        private val status: Int,
        private val responseHeaders: Map<String, String>,
        private val body: ByteArray = byteArrayOf(),
    ) : HttpsURLConnection(URL(FILM)) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String) = responseHeaders[name]
        override fun getHeaderFields() = responseHeaders.mapValues { listOf(it.value) }
        override fun getInputStream() = ByteArrayInputStream(body)
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    companion object {
        private const val FILM = "https://sylvan.apple.com/Videos/test.mov"
    }
}
