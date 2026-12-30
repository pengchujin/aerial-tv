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
        input.seek(input.length() - 2)
        input.readUnsignedShort() == 0xffd9
    }
}.getOrDefault(false)

/** Publish only after a complete write, on the same filesystem as the destination. */
internal fun replaceDailyFile(file: File, write: (File) -> Unit) {
    val tmp = File.createTempFile(file.name, ".part", file.parentFile)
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
