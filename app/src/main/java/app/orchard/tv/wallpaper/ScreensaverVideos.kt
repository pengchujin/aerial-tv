package app.orchard.tv.wallpaper

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

data class ScreensaverVideo(val id: String, val name: String, val file: File)

/** The owner's local films. No videos are bundled with Aerial or fetched from a third-party host. */
object ScreensaverVideos {
    /** Under 2^31, so a film never reaches a path that counts bytes in an int. */
    const val MAX_FILE_BYTES = 2_000_000_000L
    /** Always left free on the TV, whatever the films' share allows. */
    private const val KEEP_FREE_BYTES = 1024L * 1024 * 1024
    private const val MIN_KEEP_FREE_BYTES = 256L * 1024 * 1024
    private const val MAX_VIDEOS = 64
    private val idPattern = Regex("[a-f0-9]{32}")

    private fun directory(context: Context) = File(context.filesDir, "screensaver-videos").apply { mkdirs() }

    /** Call off the main thread, including when assembling the phone page's state. */
    @Synchronized
    fun all(context: Context): List<ScreensaverVideo> = directory(context).listFiles().orEmpty()
        .filter { it.isDirectory && idPattern.matches(it.name) }
        .mapNotNull { dir ->
            runCatching {
                val file = File(dir, "video.mp4").takeIf { it.isFile && it.length() > 0 } ?: return@runCatching null
                val name = JSONObject(File(dir, "info.json").readText()).getString("name")
                ScreensaverVideo(dir.name, name, file)
            }.getOrNull()
        }.sortedBy { it.id }

    /**
     * How large one more film may be (issue #1164; 512 MB in all before). The films may take half of
     * the room they and the free space make together, never the last [KEEP_FREE_BYTES]: the owner
     * chose them, unlike the aerial cache, which takes a quarter and evicts itself. [pending] is an
     * upload already written to the same storage, so its bytes count as free.
     */
    /** Bytes reserved by uploads currently streaming, so parallel requests cannot overcommit storage. */
    private var inFlightBytes = 0L

    fun room(context: Context, pending: Long = 0): Long {
        val films = all(context)
        if (films.size >= MAX_VIDEOS) return 0
        val stored = films.sumOf { it.file.length() }
        val reserved = synchronized(this) { inFlightBytes }
        val dir = directory(context)
        val free = (dir.usableSpace + pending - reserved).coerceAtLeast(0L)
        return minOf((free + stored) / 2 - stored, free - keepFree(dir.totalSpace), MAX_FILE_BYTES).coerceAtLeast(0)
    }

    /**
     * What is always left free: [KEEP_FREE_BYTES], or an eighth of a smaller data partition, at
     * least [MIN_KEEP_FREE_BYTES]. Sony BRAVIA VH1 (Android 10, issue #1975) has about 4 GB of
     * data with 970 MB free: the whole free space was under the reserve and no video could be sent.
     */
    internal fun keepFree(totalBytes: Long): Long =
        if (totalBytes <= 0) KEEP_FREE_BYTES else minOf(KEEP_FREE_BYTES, totalBytes / 8).coerceAtLeast(MIN_KEEP_FREE_BYTES)

    /**
     * A film sent as the request body, [length] bytes, written straight into the library's directory:
     * no copy in the cache, so a 2 GB film needs 2 GB free, not 4 (#1164). Returns null, having read
     * nothing, when it cannot fit. The lock is not held while the bytes arrive.
     */
    fun receive(context: Context, input: InputStream, length: Long, name: String): ScreensaverVideo? {
        if (length <= 0 || titleOf(name) == null) return null
        var reserved = synchronized(this) {
            if (length > room(context)) return null
            inFlightBytes += length
            true
        }
        val part = File(directory(context), "import-${UUID.randomUUID().toString().replace("-", "")}.part")
        return try {
            part.outputStream().use { out ->
                val buffer = ByteArray(256 * 1024)
                var left = length
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) return null
                    out.write(buffer, 0, n)
                    left -= n
                }
            }
            // The bytes are now accounted for in usableSpace; release the streaming reservation before add().
            synchronized(this) {
                inFlightBytes = (inFlightBytes - length).coerceAtLeast(0L)
                reserved = false
            }
            add(context, part, name)
        } catch (e: IOException) {
            Log.w("AerialVideos", "screensaver video upload broke off", e)
            null
        } finally {
            if (reserved) synchronized(this) { inFlightBytes = (inFlightBytes - length).coerceAtLeast(0L) }
            part.delete()
        }
    }

    /** The upload is already on disk and is taken over. Validate it first, and publish a complete directory. */
    @Synchronized
    fun add(context: Context, upload: File, name: String): ScreensaverVideo? {
        val root = directory(context)
        // Only abandoned imports, never a film that has been published or one being copied now.
        root.listFiles()?.filter { it.name.startsWith("import-") && it.lastModified() < System.currentTimeMillis() - 3_600_000 }
            ?.forEach { it.deleteRecursively() }
        val size = upload.length()
        if (size <= 0 || size > room(context, pending = size)) return null
        val title = titleOf(name) ?: return null
        val metadata = MediaMetadataRetriever()
        val valid = try {
            metadata.setDataSource(upload.absolutePath)
            metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes" &&
                (metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) > 0
        } catch (_: Exception) { false } finally { runCatching { metadata.release() } } || hasVideoTrack(upload)
        if (!valid) {
            Log.w("AerialVideos", "screensaver video refused: no video track found in $size bytes")
            return null
        }

        val id = UUID.randomUUID().toString().replace("-", "")
        val staging = File(root, "import-$id")
        val target = File(root, id)
        return try {
            check(staging.mkdir())
            // The upload is already on the same volume: moving it saves writing up to 2 GB again on
            // a TV's slow storage. Copy where it cannot move.
            val film = File(staging, "video.mp4")
            if (!upload.renameTo(film)) upload.copyTo(film)
            File(staging, "info.json").writeText(JSONObject().put("name", title).toString())
            check(staging.renameTo(target))
            ScreensaverVideo(id, title, File(target, "video.mp4"))
        } catch (e: Exception) {
            Log.w("AerialVideos", "could not store a screensaver video", e)
            null
        } finally { staging.deleteRecursively() }
    }

    /**
     * The container's own reading, for TVs whose MediaMetadataRetriever reads nothing: Skyworth
     * 8H93 G720S (HiSilicon V600, Android 5.0) refused every film, even a 2 s baseline H.264
     * MP4, while its player plays them (issue #1558, the reporter's logcat).
     */
    private fun hasVideoTrack(file: File): Boolean {
        // Shared with Lite, which runs from Android 4.0; MediaExtractor came in 4.1.
        if (android.os.Build.VERSION.SDK_INT < 16) return false
        val extractor = android.media.MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).any {
                extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
        } catch (_: Exception) { false } finally { runCatching { extractor.release() } }
    }

    @Synchronized
    fun delete(context: Context, id: String): Boolean {
        if (!idPattern.matches(id)) return false
        val dir = File(directory(context), id)
        return dir.isDirectory && dir.deleteRecursively()
    }

    private const val MAX_TITLE_LENGTH = 120

    /**
     * The film's title from the uploaded file's [name], or null if it is no MP4 or MOV. The
     * extension is read before the title is cut to [MAX_TITLE_LENGTH]: cut first, a long name lost
     * its .mp4 and the film was refused (found by geitezhang, PR #1033).
     */
    internal fun titleOf(name: String): String? {
        val fileName = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0) return null
        val extension = fileName.substring(dot)
        if (extension.lowercase() !in setOf(".mp4", ".mov")) return null
        var end = minOf(dot, MAX_TITLE_LENGTH - extension.length)
        // Never through a surrogate pair: half a character cannot be stored.
        if (end in 1 until dot && Character.isHighSurrogate(fileName[end - 1])) end--
        return fileName.substring(0, end) + extension
    }
}
