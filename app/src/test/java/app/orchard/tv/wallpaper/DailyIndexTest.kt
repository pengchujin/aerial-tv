package app.orchard.tv.wallpaper

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DailyIndexTest {
    @get:Rule val temp = TemporaryFolder()
    private val root get() = temp.root
    private val index get() = File(root, "index.json")
    private fun photo(day: String) = File(root, "$day.jpg")

    private fun refresh(selected: String?, vararg days: String): JSONArray {
        val recent = JSONArray()
        for (day in days) {
            photo(day).writeText(day)
            recent.put(JSONObject().put("date", day).put("title", "Title $day")
                .put("caption", "Caption $day").put("start", day + "1600"))
        }
        writeDailyIndex(root, recent, selected)
        return JSONArray(index.readText())
    }

    @Test fun selectedPhotoOutlivesTheFeedUntilAnotherIsChosen() {
        val first = refresh(null, "20261102", "20261101")
        val second = refresh("daily:20261101", "20261110", "20261109")
        assertEquals(3, second.length())
        assertEquals("20261110", second.getJSONObject(0).getString("date"))
        assertEquals(first.getJSONObject(1).toString(), second.getJSONObject(2).toString())
        assertEquals("20261101", photo("20261101").readText())
        assertFalse(photo("20261102").exists())

        val third = refresh("daily:20261101", "20261111", "20261110")
        assertEquals("20261101", third.getJSONObject(2).getString("date"))
        val fourth = refresh("daily:20261110", "20261120")
        assertEquals(2, fourth.length())
        assertFalse(photo("20261101").exists())
        assertTrue(photo("20261110").exists())
    }

    @Test fun latestAndUnrelatedSelectionsKeepOnlyTheFeed() {
        for (selected in listOf("daily:latest", "photo:20261101", null)) {
            refresh(null, "20261101")
            assertEquals(1, refresh(selected, "20261110").length())
            assertFalse(photo("20261101").exists())
        }
    }

    @Test fun noDuplicatesOrMissingFiles() {
        refresh(null, "20261101")
        assertEquals(2, refresh("daily:20261101", "20261102", "20261101").length())
        assertTrue(photo("20261101").delete())
        assertEquals(1, refresh("daily:20261101", "20261110").length())
    }

    @Test fun liteCanDropTheSelectionWithoutDownloadingANewPhoto() {
        refresh(null, "20261101")
        refresh("daily:20261101", "20261110")
        val sameFeed = JSONArray().put(JSONArray(index.readText()).getJSONObject(0))
        assertTrue(writeDailyIndex(root, sameFeed, "daily:latest"))
        assertFalse(photo("20261101").exists())
        assertFalse(writeDailyIndex(root, sameFeed, "daily:latest"))
    }

    @Test fun staleIndexCannotBreakANewRefresh() {
        photo("20261101").writeText("old")
        index.writeText("broken")
        assertEquals(1, refresh("daily:20261101", "20261110").length())
        assertTrue(photo("20261110").exists())
    }
}
