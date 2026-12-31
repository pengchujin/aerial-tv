package app.orchard.tv.wallpaper

import org.json.JSONArray
import java.io.File

/** The current feed also needs refreshing when an older cached photo is missing or incomplete. */
internal fun hasCompleteDailyPhotos(dailyDir: File, index: JSONArray): Boolean =
    (0 until index.length()).all { i ->
        isCompleteDailyJpeg(File(dailyDir, index.getJSONObject(i).getString("date") + ".jpg"))
    }

/**
 * The feed stays newest first for daily:latest. Keep one extra entry for a photo selected by
 * date on the phone page (#1653), until the selection changes. Pass null when changing markets:
 * the same date can stand for a different picture there. Returns whether the list changed.
 */
internal fun writeDailyIndex(dailyDir: File, index: JSONArray, selectedId: String?): Boolean {
    val file = File(dailyDir, "index.json")
    val previous = runCatching { file.readText() }.getOrNull()
    val keep = (0 until index.length()).map { index.getJSONObject(it).getString("date") + ".jpg" }.toMutableSet()
    val date = selectedId?.takeIf { it.matches(Regex("daily:[0-9]{8}")) }?.removePrefix("daily:")
    if (date != null && "$date.jpg" !in keep && isCompleteDailyJpeg(File(dailyDir, "$date.jpg")) && previous != null) {
        val old = runCatching { JSONArray(previous) }.getOrNull()
        if (old != null) for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("date") != date || !item.has("title") || !item.has("caption")) continue
            index.put(item)
            keep.add("$date.jpg")
            break
        }
    }

    val text = index.toString()
    replaceDailyFile(file) { it.writeText(text) }
    dailyDir.listFiles { f -> (f.name.endsWith(".jpg") && f.name !in keep) || f.name.endsWith(DAILY_PART) }?.forEach { it.delete() }
    return previous != text
}
