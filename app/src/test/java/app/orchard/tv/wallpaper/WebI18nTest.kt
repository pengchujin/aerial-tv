package app.orchard.tv.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WebI18nTest {

    @Test
    fun allLanguagesMatchKeysAndPlaceholders() {
        val html = File("src/main/assets/web/index.html").readText()
        val keys = parseStringArray(html, "const KEYS = [")
        assertTrue("Expected KEYS array in web/index.html", keys.size > 100)

        val langs = listOf("zh", "en", "ru", "uk", "kk")
        val tables = langs.associateWith { lang -> parseStringArray(html, " \"$lang\": [") }

        for (lang in langs) {
            assertEquals("TEXTS.$lang length must match KEYS length", keys.size, tables.getValue(lang).size)
        }

        val placeholderRegex = Regex("\\{([a-zA-Z0-9_]+)\\}")
        val en = tables.getValue("en")
        for (i in keys.indices) {
            val expected = placeholderRegex.findAll(en[i]).map { it.groupValues[1] }.toSet()
            for (lang in langs) {
                val actual = placeholderRegex.findAll(tables.getValue(lang)[i]).map { it.groupValues[1] }.toSet()
                assertEquals("Placeholder mismatch for key '${keys[i]}' in '$lang'", expected, actual)
            }
        }

        val keySet = keys.toSet()
        val missing = Regex("""\bt\(\s*'([a-zA-Z0-9_]+)'""")
            .findAll(html)
            .map { it.groupValues[1] }
            .filterNot { it in keySet }
            .toSet()
        assertEquals("Every t('...') call in index.html must exist in KEYS", emptySet<String>(), missing)
    }

    private fun parseStringArray(source: String, marker: String): List<String> {
        val start = source.indexOf(marker)
        require(start >= 0) { "Marker not found: $marker" }
        var i = start + marker.length
        val out = mutableListOf<String>()
        while (i < source.length) {
            when (val ch = source[i]) {
                ']' -> return out
                '\'', '"' -> {
                    val quote = ch
                    i++
                    val sb = StringBuilder()
                    while (i < source.length) {
                        val c = source[i++]
                        if (c == '\\' && i < source.length) {
                            sb.append(source[i++])
                        } else if (c == quote) {
                            break
                        } else {
                            sb.append(c)
                        }
                    }
                    out += sb.toString()
                }
                '/' -> {
                    if (i + 1 < source.length && source[i + 1] == '/') {
                        val nl = source.indexOf('\n', i)
                        i = if (nl == -1) source.length else nl + 1
                    } else {
                        i++
                    }
                }
                else -> i++
            }
        }
        error("Unterminated array for marker: $marker")
    }
}
