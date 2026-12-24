package app.orchard.tv.channels

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Channel rows from the system TvProvider preview programs. Apps publish program
 * cards (title, poster art, deep link) into
 * content://android.media.tv/preview_program; the launcher only reads them.
 * Apps with no rows simply get no row and the wallpaper stays.
 *
 * Memory discipline:
 * - metadata only in RAM, capped per package; no bitmap per card up front
 * - card thumbnails 320x180 in an LRU of [THUMB_CAP] (~230 KB each, ~3.7 MB worst)
 * - no full-screen poster backdrop: no resident backdrop bitmap, no backdrop
 *   download; the wallpaper stays behind the row
 * - downloaded art lands in a capped disk cache, so reopening does not re-download
 */
object ChannelPrograms {
    private const val TAG = "ChannelPrograms"
    private const val PERMISSION = "android.permission.READ_TV_LISTINGS"
    private const val MAX_PER_PACKAGE = 10
    private const val THUMB_W = 320
    private const val THUMB_H = 180
    private const val THUMB_CAP = 6 // one full row at the widest home setting (6 columns)
    private const val DISK_CAP_BYTES = 12L * 1024 * 1024

    data class Card(
        val id: Long,
        val packageName: String,
        val title: String,
        val description: String?,
        val posterUri: String,
        val intentUri: String?,
    )

    /** Cards per package, newest provider order kept; empty until loaded or without permission. */
    var byPackage by mutableStateOf<Map<String, List<Card>>>(emptyMap()); private set
    /** True once a load finished (granted or not), so the UI can stop waiting. */
    var loaded by mutableStateOf(false); private set
    var permitted by mutableStateOf(false); private set

    private var app: Context? = null
    private var started = false
    @Volatile private var background = false
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)
    private var observer: android.database.ContentObserver? = null
    private var lastLoadMs = 0L
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "channel-programs") }
    private val main = Handler(Looper.getMainLooper())

    // Access-ordered LRU; evicted thumbnails are dropped for GC, not recycled while drawn.
    private val thumbs = object : LinkedHashMap<String, ImageBitmap>(THUMB_CAP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > THUMB_CAP
    }
    private val thumbWanted = HashSet<String>()
    var thumbTick by mutableStateOf(0); private set
    /** Art that failed to load; those cards are hidden instead of showing a black box. */
    var failedArt by mutableStateOf<Set<String>>(emptySet()); private set
    // Thumbnails fetch in parallel (the single io thread left black boxes for seconds);
    // metadata stays on io.
    private val thumbPool = Executors.newFixedThreadPool(4) { r -> Thread(r, "channel-thumbs") }

    fun start(context: Context) {
        if (started) return
        started = true
        background = false
        val ctx = context.applicationContext
        app = ctx
        io.execute { load(ctx) }
        // Incremental: provider changes reload metadata in the background; the row
        // keeps showing cached cards/art meanwhile (no re-download: disk cache hits).
        if (observer == null && Build.VERSION.SDK_INT >= 26) {
            observer = object : android.database.ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    val now = System.currentTimeMillis()
                    if (now - lastLoadMs < 5_000) return
                    lastLoadMs = now
                    io.execute { load(ctx, keepOld = true) }
                }
            }.also {
                runCatching {
                    ctx.contentResolver.registerContentObserver(
                        Uri.parse("content://android.media.tv/preview_program"), true, it,
                    )
                }.onFailure { e -> Log.w(TAG, "observer register failed", e) }
            }
        }
    }

    /** Home back in front: the background flag must clear or art never loads again. */
    fun onHomeStarted() {
        background = false
        failedArt = emptySet() // retry art that failed last time, once per return
        val ctx = app ?: return
        if (started && System.currentTimeMillis() - lastLoadMs > 60_000) {
            lastLoadMs = System.currentTimeMillis()
            io.execute { load(ctx, keepOld = true) }
        }
    }

    fun stop() {
        started = false
        failedArt = emptySet()
        generation.incrementAndGet()
        synchronized(thumbs) { thumbs.clear(); thumbWanted.clear() }
    }

    /** Row opened: fetch its thumbnails now (never while hidden: zero cost at rest). */
    fun prefetch(cards: List<Card>) {
        cards.forEach { thumb(it) } // caller passes exactly the visible row
    }

    /** Home left for an app: drop thumbnails, keep card metadata only. */
    fun onHomeStopped() {
        background = true
        generation.incrementAndGet()
        synchronized(thumbs) { thumbs.clear(); thumbWanted.clear() }
        main.post { thumbTick++ } // drop remember-held thumbnails too
        Log.i(TAG, "home stopped: thumbnails released")
    }

    fun cardsFor(packageName: String?): List<Card> =
        if (packageName == null) emptyList() else byPackage[packageName].orEmpty()

    private fun load(ctx: Context, keepOld: Boolean = false) {
        if (Build.VERSION.SDK_INT < 26) {
            Log.i(TAG, "preview programs need API 26+, SDK=${Build.VERSION.SDK_INT}")
            main.post { loaded = true }
            return
        }
        val granted = ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
        main.post { permitted = granted }
        if (!granted) {
            // Graceful: no rows. Grant over ADB: pm grant app.orchard.tv
            // android.permission.READ_TV_LISTINGS (install step, like the other ADB grants).
            Log.w(TAG, "READ_TV_LISTINGS not granted; channel rows off")
            main.post { loaded = true }
            return
        }
        val rows = runCatching { query(ctx) }
            .getOrElse { Log.w(TAG, "preview program query failed", it); null }
        if (rows == null || (keepOld && rows.isEmpty() && byPackage.isNotEmpty())) {
            Log.w(TAG, "reload kept previous cards (${byPackage.values.sumOf { it.size }})")
            main.post { loaded = true }
            return
        }
        lastLoadMs = System.currentTimeMillis()
        val grouped = rows.groupBy { it.packageName }
            .mapValues { (_, cards) -> cards.distinctBy { it.posterUri }.take(MAX_PER_PACKAGE) }
            .filterValues { it.isNotEmpty() }
        Log.i(TAG, "preview programs=${rows.size} packages=${grouped.mapValues { it.value.size }}")
        main.post {
            byPackage = grouped
            loaded = true
        }
    }

    private fun query(ctx: Context): List<Card> {
        val uri = Uri.parse("content://android.media.tv/preview_program")
        // No selection: without ACCESS_ALL_EPG_DATA the provider rejects selections;
        // read the table and filter in memory.
        val projection = arrayOf(
            "_id", "package_name", "title", "short_description",
            "poster_art_uri", "intent_uri", "browsable",
        )
        val out = ArrayList<Card>()
        ctx.contentResolver.query(uri, projection, null, null, null)?.use { c ->
            val idI = c.getColumnIndex("_id")
            val pkgI = c.getColumnIndex("package_name")
            val titleI = c.getColumnIndex("title")
            val descI = c.getColumnIndex("short_description")
            val posterI = c.getColumnIndex("poster_art_uri")
            val intentI = c.getColumnIndex("intent_uri")
            val browsableI = c.getColumnIndex("browsable")
            while (c.moveToNext()) {
                if (browsableI >= 0 && !c.isNull(browsableI) && c.getInt(browsableI) == 0) continue
                val pkg = if (pkgI >= 0) c.getString(pkgI) else null
                val poster = if (posterI >= 0) c.getString(posterI) else null
                val title = if (titleI >= 0) c.getString(titleI) else null
                if (pkg.isNullOrBlank() || poster.isNullOrBlank() || title.isNullOrBlank()) continue
                out += Card(
                    id = if (idI >= 0) c.getLong(idI) else out.size.toLong(),
                    packageName = pkg,
                    title = title,
                    description = if (descI >= 0) c.getString(descI)?.takeIf { it.isNotBlank() } else null,
                    posterUri = poster,
                    intentUri = if (intentI >= 0) c.getString(intentI)?.takeIf { it.isNotBlank() } else null,
                )
            }
        }
        return out
    }

    /** Thumbnail for a card, loading on first ask; null while it loads (tile shows its title). */
    fun thumb(card: Card): ImageBitmap? {
        synchronized(thumbs) {
            thumbs[card.posterUri]?.let { return it }
            if (!thumbWanted.add(card.posterUri)) return null
        }
        val gen = generation.get()
        thumbPool.execute {
            if (background || gen != generation.get()) {
                synchronized(thumbs) { thumbWanted.remove(card.posterUri) }
                return@execute
            }
            val bmp = loadArt(card.posterUri, THUMB_W, THUMB_H)
            if (background || gen != generation.get()) {
                synchronized(thumbs) { thumbWanted.remove(card.posterUri) }
                return@execute
            }
            synchronized(thumbs) { thumbWanted.remove(card.posterUri) }
            if (bmp != null) {
                synchronized(thumbs) { thumbs[card.posterUri] = bmp.asImageBitmap() }
                main.post { thumbTick++ }
            } else {
                Log.w(TAG, "thumb failed ${card.title} ${card.posterUri}; card hidden")
                main.post { failedArt = failedArt + card.posterUri }
            }
        }
        return null
    }

    /**
     * The row closed: no card art stays resident. Thumbnails are dropped (the disk
     * cache keeps the bytes, so reopening is still fast) and any in-flight thumbnail
     * load is generation-cancelled instead of refilling the LRU.
     */
    fun releaseRowArt() {
        generation.incrementAndGet()
        synchronized(thumbs) { thumbs.clear(); thumbWanted.clear() }
        main.post { thumbTick++ }
        Log.i(TAG, "channel row closed: card art released")
    }

    /** Art bytes via the capped disk cache first, network/content only on a miss. */
    private fun loadArt(uriString: String, maxW: Int, maxH: Int): Bitmap? {
        val ctx = app ?: return null
        val cacheFile = File(File(ctx.cacheDir, "channel-art").apply { mkdirs() }, sha1(uriString))
        val bytes = runCatching {
            if (cacheFile.isFile && cacheFile.length() > 0 &&
                System.currentTimeMillis() - cacheFile.lastModified() < 30L * 24 * 3600 * 1000
            ) {
                cacheFile.setLastModified(System.currentTimeMillis()) // LRU touch
                readLimited(cacheFile.inputStream()) ?: throw IllegalStateException("art too large")
            }
            else fetch(ctx, uriString)?.also { fresh ->
                runCatching {
                    val tmp = File(cacheFile.parentFile, cacheFile.name + "." + Thread.currentThread().id + ".tmp")
                    tmp.writeBytes(fresh)
                    if (!tmp.renameTo(cacheFile)) tmp.delete()
                    trimDisk(cacheFile.parentFile)
                }.onFailure { Log.w(TAG, "art cache write failed", it) }
            }
        }.getOrElse { Log.w(TAG, "art load $uriString failed", it); null } ?: return null
        val decoded = decodeCapped(bytes, maxW, maxH)
        if (decoded == null && cacheFile.isFile) {
            Log.w(TAG, "cached art undecodable, refetching $uriString")
            cacheFile.delete()
            val fresh = fetch(ctx, uriString) ?: return null
            runCatching { cacheFile.writeBytes(fresh) }
            return decodeCapped(fresh, maxW, maxH)
        }
        return decoded
    }

    private fun fetch(ctx: Context, uriString: String): ByteArray? = runCatching {
        when {
            uriString.startsWith("http://") || uriString.startsWith("https://") -> {
                val c = URL(uriString).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 15000
                c.setRequestProperty("User-Agent", "Aerial/2.35")
                c.inputStream.use { readLimited(it) }
            }
            uriString.startsWith("file://") -> File(Uri.parse(uriString).path ?: return null).inputStream().use { readLimited(it) }
            uriString.startsWith("/") -> File(uriString).inputStream().use { readLimited(it) }
            else -> ctx.contentResolver.openInputStream(Uri.parse(uriString))?.use { readLimited(it) }
        }
    }.getOrElse { Log.w(TAG, "fetch $uriString failed", it); null }

    private fun decodeCapped(bytes: ByteArray, maxW: Int, maxH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxW && bounds.outHeight / (sample * 2) >= maxH) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        if (decoded.width <= maxW && decoded.height <= maxH) return decoded
        val scale = minOf(maxW.toFloat() / decoded.width, maxH.toFloat() / decoded.height)
        val scaled = Bitmap.createScaledBitmap(
            decoded, (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1), true,
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /** Disk art cache: 12 MB cap, LRU (oldest access first), 30-day expiry, 8 MB per image. */
    fun diskCacheBytes(): Long {
        val dir = app?.let { File(it.cacheDir, "channel-art") } ?: return 0
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0
    }

    fun clearDiskCache() {
        val dir = app?.let { File(it.cacheDir, "channel-art") } ?: return
        dir.listFiles()?.forEach { it.delete() }
        synchronized(thumbs) { thumbs.clear(); thumbWanted.clear() }
        failedArt = emptySet()
        main.post { thumbTick++ }
        Log.i(TAG, "channel art cache cleared")
    }

    private fun trimDisk(dir: File?) {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        dir?.listFiles()?.filter { it.isFile && (it.lastModified() < cutoff || it.length() > 8L * 1024 * 1024) }
            ?.forEach { it.delete() }
        val files = dir?.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_CAP_BYTES) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= DISK_CAP_BYTES) break
            total -= f.length()
            f.delete()
        }
    }

    /** At most 8 MB of art bytes; a hostile or broken source cannot OOM Home. */
    private fun readLimited(input: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > 8 * 1024 * 1024) {
                Log.w(TAG, "art over 8 MB, dropped")
                return null
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
