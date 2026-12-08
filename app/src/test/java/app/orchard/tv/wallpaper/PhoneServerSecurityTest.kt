package app.orchard.tv.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneServerSecurityTest {

    @Test
    fun escapeHtmlNeutralizesSpecialCharacters() {
        assertEquals(
            "&lt;script&gt;&quot;a&quot; &amp; &#39;b&#39;&lt;/script&gt;",
            PhoneServer.escapeHtml("<script>\"a\" & 'b'</script>"),
        )
        assertEquals("MiTV-MFTR0", PhoneServer.escapeHtml("MiTV-MFTR0"))
    }

    @Test
    fun sameOriginHostValidatesHostAndPort() {
        assertTrue(PhoneServer.sameOriginHost("http://192.168.1.73:8790", "192.168.1.73:8790"))
        assertTrue(PhoneServer.sameOriginHost("http://tv.local", "TV.LOCAL"))
        assertFalse(PhoneServer.sameOriginHost("http://evil.example", "192.168.1.73:8790"))
        assertFalse(PhoneServer.sameOriginHost("http://192.168.1.73:8080", "192.168.1.73:8790"))
        assertFalse(PhoneServer.sameOriginHost("https://192.168.1.73", "192.168.1.73"))
        assertFalse(PhoneServer.sameOriginHost("null", "192.168.1.73:8790"))
        assertFalse(PhoneServer.sameOriginHost("not a uri", "192.168.1.73:8790"))
    }

    @Test
    fun isBodyTooLargeRejectsChunkedNegativeMalformedAndOversized() {
        assertTrue(PhoneServer.isBodyTooLarge(mapOf("transfer-encoding" to "chunked"), limit = 1024))
        assertTrue(PhoneServer.isBodyTooLarge(mapOf("transfer-encoding" to "gzip, Chunked"), limit = 1024))
        assertTrue(PhoneServer.isBodyTooLarge(mapOf("content-length" to "-1"), limit = 1024))
        assertTrue(PhoneServer.isBodyTooLarge(mapOf("content-length" to "abc"), limit = 1024))
        assertTrue(PhoneServer.isBodyTooLarge(mapOf("content-length" to "2048"), limit = 1024))
        assertFalse(PhoneServer.isBodyTooLarge(mapOf("content-length" to "1024"), limit = 1024))
        assertFalse(PhoneServer.isBodyTooLarge(emptyMap(), limit = 1024))
    }
}
