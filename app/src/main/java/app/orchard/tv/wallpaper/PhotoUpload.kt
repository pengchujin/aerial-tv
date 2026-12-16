package app.orchard.tv.wallpaper

import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * The input has been decoded. Reuse its cache file for the JPEG so a failed or interrupted
 * write never shows up in the photo list. The caller deletes the temporary file on failure.
 */
internal fun storePhoto(photoDir: File, tmp: File, now: Long = System.currentTimeMillis(), encode: (OutputStream) -> Boolean): String? {
    try {
        if (!tmp.outputStream().use(encode) || tmp.length() == 0L) return null
        return publishPhoto(photoDir, tmp, now)
    } catch (_: IOException) {
        return null
    }
}

// Lite can receive several uploads at once. Serialize only the choice of name and the move:
// renameTo can replace an older photo if the clock repeats a millisecond.
@Synchronized
private fun publishPhoto(photoDir: File, tmp: File, now: Long): String? {
    var stamp = now
    while (true) {
        val name = (stamp++).toString(36)
        val target = File(photoDir, "$name.jpg")
        if (!target.exists()) return if (tmp.renameTo(target)) "photo:$name" else null
    }
}
