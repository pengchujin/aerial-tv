package app.orchard.tv.wallpaper

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** A cheap check for interrupted writes and non-JPEG responses, without decoding on the UI thread. */
internal fun isCompleteDailyJpeg(file: File): Boolean = runCatching {
    RandomAccessFile(file, "r").use { input ->
        if (input.length() < 6 || input.readUnsignedShort() != 0xffd8 || input.readUnsignedByte() != 0xff) {
            return@use false
        }
        // The end marker, or a few bytes before the end: a server may pad the file. A picture cut
        // short cannot have it there, since picture data never holds FF D9.
        val tail = ByteArray(minOf(input.length(), END_WITHIN).toInt())
        input.seek(input.length() - tail.size)
        input.readFully(tail)
        (0 until tail.size - 1).any { tail[it] == 0xff.toByte() && tail[it + 1] == 0xd9.toByte() }
    }
}.getOrDefault(false)

private const val END_WITHIN = 64L

/** What a write cut short leaves behind; the next one of the same file overwrites it, writeDailyIndex deletes the rest. */
internal const val DAILY_PART = ".part"

/** Publish only after a complete write, on the same filesystem as the destination. */
internal fun replaceDailyFile(file: File, write: (File) -> Unit) {
    val tmp = File(file.path + DAILY_PART)
    try {
        write(tmp)
        if (!tmp.renameTo(file)) throw IOException("Could not replace ${file.name}")
    } finally {
        tmp.delete()
    }
}

internal fun cacheDailyJpeg(file: File, download: (File) -> Unit): Boolean {
    if (isCompleteDailyJpeg(file)) return false
    replaceDailyFile(file) { tmp ->
        download(tmp)
        if (!isCompleteDailyJpeg(tmp)) throw IOException("Incomplete daily JPEG")
    }
    return true
}
