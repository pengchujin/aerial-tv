package app.orchard.tv.weather

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlin.math.roundToInt

enum class WeatherKind { Clear, PartlyCloudy, Cloudy, Fog, Rain, Snow, Thunder }

/** [high] and [low] are today's, shown under the large clock; null in a reading saved by an older version. */
data class WeatherNow(
    val celsius: Int, val kind: WeatherKind, val day: Boolean, val high: Int? = null, val low: Int? = null,
    /** When it was read, in wall-clock millis. */
    val readAt: Long = 0L,
)

/**
 * The weather beside the home clock, from Open-Meteo: no key, reachable from China. The place is
 * the one the owner names on the phone page, or else a guess from the network's public address.
 * The guess is often wrong behind a proxy (a whole home behind one shows another country), which
 * is why the phone page shows it and lets the owner correct it.
 *
 * Fetched when Home comes to the front, at most once an hour, and on the same terms while Home stays
 * in front ([whileShown]); nothing runs while Aerial is in the back. Compose state, written on the
 * main thread only.
 */
object Weather {
    private const val TAG = "AerialWeather"
    private const val PREFS = "weather"
    private const val REFRESH_MS = 60 * 60 * 1000L
    /**
     * After a failed reading, doubled after each further failure up to [REFRESH_MS] (issue #1576:
     * a line that blocks Open-Meteo's address for a while, then lets it through).
     */
    private const val RETRY_MS = 3 * 60 * 1000L
    private const val RELOCATE_MS = 24 * 60 * 60 * 1000L
    /** A reading older than this is shown with its age ([hoursOld]). */
    private const val STALE_MS = 3 * 60 * 60 * 1000L
    /** A reading older than this is not shown at all. */
    private const val SHOWN_MS = 12 * 60 * 60 * 1000L
    /** The clock moving less than this leaves a reading's time alone; see [clockSet]. */
    private const val CLOCK_SLACK_MS = 60_000L
    /** Stands for "no high or low" in the prefs. */
    private const val NONE = Int.MIN_VALUE

    var now by mutableStateOf<WeatherNow?>(null); private set

    /** Where the weather is for, as a name to show; null until known. */
    var place by mutableStateOf<String?>(null); private set

    /** True when the owner named the place; false while it is guessed from the network. */
    var chosen by mutableStateOf(false); private set

    private lateinit var prefs: SharedPreferences
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private var lastAttemptElapsed = Long.MIN_VALUE / 2
    private var job: Job? = null

    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        place = prefs.getString("place", null)
        chosen = prefs.getBoolean("chosen", false)
        val readAt = prefs.getLong("fetched_at", 0)
        if (System.currentTimeMillis() - readAt < SHOWN_MS) {
            val kind = runCatching { WeatherKind.valueOf(prefs.getString("kind", null) ?: "") }.getOrNull()
            if (kind != null) now = WeatherNow(
                prefs.getInt("celsius", 0), kind, prefs.getBoolean("day", true),
                high = prefs.getInt("high", NONE).takeIf { it != NONE },
                low = prefs.getInt("low", NONE).takeIf { it != NONE },
                readAt = readAt,
            )
        }
    }

    /** When [now] was read, in time since boot; null for one from an earlier process. */
    private var readElapsed: Long? = null

    /**
     * The TV's clock was set: the reading keeps its true age. A TV without a battery clock boots at
     * the time it was switched off, and the weather was read before the network gave it the right
     * one: it then counted as 17 hours old and stayed off the screen until the next reading, an hour
     * after the boot (MiTV-MFTP0, Android 9, issue #2153).
     */
    fun clockSet() {
        val w = now ?: return
        val at = readAtAfterClockSet(w.readAt, readElapsed ?: return, System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime()) ?: return
        Log.i(TAG, "clock set; the reading is ${(System.currentTimeMillis() - at) / 60_000} min old")
        now = w.copy(readAt = at)
        prefs.edit { putLong("fetched_at", at) }
    }

    /** The wall-clock time of a reading made at [readElapsed] since boot, or null when [readAt] is right already. */
    internal fun readAtAfterClockSet(readAt: Long, readElapsed: Long, wall: Long, elapsed: Long): Long? =
        (wall - (elapsed - readElapsed)).takeIf { kotlin.math.abs(it - readAt) > CLOCK_SLACK_MS }

    /**
     * The reading to show at [atMs], or null once it is over [SHOWN_MS] old. Up to that it stays,
     * with its age beside it past [STALE_MS] ([hoursOld]): a line that blocks Open-Meteo for a few
     * hours left the row blank, and a blank row read as broken (issue #1576, two reporters).
     */
    fun shown(atMs: Long): WeatherNow? = now?.takeIf { atMs - it.readAt < SHOWN_MS }

    /** Whole hours since [w] was read, once that is over [STALE_MS]; else null. */
    fun hoursOld(w: WeatherNow, atMs: Long): Int? =
        (atMs - w.readAt).takeIf { it >= STALE_MS }?.let { (it / (60 * 60 * 1000L)).toInt() }

    private var failed = false

    /** Failed readings in a row, for the retry's back-off. */
    private var failures = 0

    private fun retryMs(): Long = (RETRY_MS shl (failures - 1).coerceIn(0, 5)).coerceAtMost(REFRESH_MS)

    /** How long until [refreshIfStale] would fetch, at the earliest. */
    private fun dueInMs(): Long {
        if (lastAttemptElapsed < 0L) return 0L
        val since = android.os.SystemClock.elapsedRealtime() - lastAttemptElapsed
        return ((if (failed) retryMs() else REFRESH_MS) - since).coerceAtLeast(0L)
    }

    /** Like the daily photos: a failed reading is retried when the network connects (issue #129). */
    fun refreshIfStale(networkCameUp: Boolean = false) {
        if (!started) return
        if (job?.isActive == true) return
        val since = if (lastAttemptElapsed < 0L) REFRESH_MS else android.os.SystemClock.elapsedRealtime() - lastAttemptElapsed
        if (since >= REFRESH_MS || (failed && (networkCameUp || since >= retryMs()))) refresh()
    }

    private var ticker: Job? = null

    /**
     * Checks again whenever a reading falls due while Home stays in front. Home was only looked at as
     * it came to the front: left on Home or its screensaver, a TV whose reading had failed tried once
     * in 13 hours, and the old reading went off the screen after [STALE_MS] (issue #1576, TCL 65T8E
     * and MiTV-MFTR0, both on lines that blocked Open-Meteo for a while).
     */
    fun whileShown(shown: Boolean) {
        ticker?.cancel()
        ticker = null
        if (!shown || !started) return
        ticker = scope.launch {
            while (isActive) {
                delay(dueInMs() + 1_000L)
                job?.join()
                refreshIfStale()
            }
        }
    }

    private var lastResult = "none"

    /**
     * For the diagnostics report: weather gone after an update and back only once Aerial was
     * restarted, with nothing in the log (MiTV-MFTR0 1.86 -> 1.96 and Xiaomi TV 2, issue #1506).
     * No place name or coordinates: the report is posted in public.
     */
    fun diagnostics(): String {
        if (!started) return "not started in this process"
        fun ago(at: Long) = if (at == 0L) "never" else "${(System.currentTimeMillis() - at) / 60_000} min ago"
        // By time since boot: the clock may have been set since (issue #2153).
        val attempt = if (lastAttemptElapsed < 0L) "never" else "${(android.os.SystemClock.elapsedRealtime() - lastAttemptElapsed) / 60_000} min ago"
        return "shown=${shown(System.currentTimeMillis()) != null} chosen=$chosen located=${!prefs.getFloat("lat", Float.NaN).isNaN()}; " +
            "read ${ago(prefs.getLong("fetched_at", 0))}; attempt $attempt, result=$lastResult, " +
            "inFlight=${job?.isActive == true}"
    }

    private fun refresh() {
        lastAttemptElapsed = android.os.SystemClock.elapsedRealtime()
        lastResult = "pending"
        job?.cancel()
        job = scope.launch {
            var why: String? = null
            val reading = withContext(Dispatchers.IO) {
                runCatching { fetch() }.onFailure { Log.w(TAG, "weather unavailable", it); why = reasonOf(it) }.getOrNull()
            }
            prefs.getString("place", null)?.let { place = it }
            failed = reading == null
            failures = if (reading == null) failures + 1 else 0
            lastResult = if (reading != null) "success" else "failed ($why)"
            if (reading != null) {
                Log.i(TAG, "weather read")
                val at = System.currentTimeMillis()
                now = reading.copy(readAt = at)
                readElapsed = android.os.SystemClock.elapsedRealtime()
                prefs.edit {
                    putLong("fetched_at", at)
                    putInt("celsius", reading.celsius)
                    putString("kind", reading.kind.name)
                    putBoolean("day", reading.day)
                    putInt("high", reading.high ?: NONE)
                    putInt("low", reading.low ?: NONE)
                }
            }
        }
    }

    /**
     * Why a reading failed, for the diagnostics: the HTTP status or the exception's kind, never its
     * message, which can hold the URL and so the coordinates. Two 1.97 reports showed only
     * "failed" for hours while our TVs read the weather (issues #1538 #1548).
     */
    private fun reasonOf(e: Throwable): String = (e as? HttpStatus)?.message ?: e.javaClass.simpleName

    private class HttpStatus(code: Int) : java.io.IOException("HTTP $code")

    /** Off the main thread. */
    private fun fetch(): WeatherNow {
        var lat = prefs.getFloat("lat", Float.NaN)
        var lon = prefs.getFloat("lon", Float.NaN)
        val guessedLongAgo = System.currentTimeMillis() - prefs.getLong("located_at", 0) > RELOCATE_MS
        if (prefs.getBoolean("chosen", false) && !lat.isNaN() && !prefs.getBoolean("checked_against_cities", false)) {
            correctChosenPlace(lat, lon)?.let { lat = it.lat.toFloat(); lon = it.lon.toFloat() }
        }
        if (!prefs.getBoolean("chosen", false) && (lat.isNaN() || guessedLongAgo)) {
            val guess = locate()
            if (guess != null) {
                lat = guess.lat
                lon = guess.lon
                val city = guess.city
                // The services name the city in English ("Foshan"); in China, say it as the owner would.
                // A name the table spells otherwise, or a district's, stayed in pinyin among Chinese
                // text (Hisense 43E3G, issue #1195): then the main listed place at that point names it.
                val zh = city?.takeIf { guess.cn && Locale.getDefault().language == "zh" }
                    ?.let {
                        (Cities.near(app, it, lat.toDouble(), lon.toDouble(), km = 80.0, ascii = true)
                            ?: Cities.mainNear(app, lat.toDouble(), lon.toDouble(), km = 20.0))?.name
                    }
                prefs.edit {
                    putFloat("lat", lat); putFloat("lon", lon)
                    putString("place", zh ?: city)
                    putLong("located_at", System.currentTimeMillis())
                }
            }
        }
        val json = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto"))
        val current = json.getJSONObject("current")
        val daily = json.optJSONObject("daily")
        fun today(key: String) = daily?.optJSONArray(key)?.optDouble(0)?.takeIf { !it.isNaN() }?.roundToInt()
        return WeatherNow(
            celsius = current.getDouble("temperature_2m").roundToInt(),
            kind = kindOf(current.getInt("weather_code")),
            day = current.optInt("is_day", 1) == 1,
            high = today("temperature_2m_max"),
            low = today("temperature_2m_min"),
        )
    }

    /**
     * Where the connection is: ipwho.is first, ipinfo.io after it. ipinfo.io puts China Mobile's
     * pooled addresses in the wrong province (a Foshan, Guangdong line came out as Jiaxing,
     * Zhejiang), where ipwho.is names the city; both are keyless and answer over HTTPS.
     */
    private class Guess(val lat: Float, val lon: Float, val city: String?, val cn: Boolean)

    /** Strips 省/市/区县 from a name: the city list spells places without those. */
    private fun bare(name: String): String = name.trim()
        .removeSuffix("特别行政区").removeSuffix("自治区").removeSuffix("自治州")
        .removeSuffix("省").removeSuffix("市").removeSuffix("区").removeSuffix("县")

    /**
     * A Chinese address database names the country, province, city and sometimes district instead
     * of giving coordinates. The district is the more precise point, so it is looked up first, then
     * the city, and with only a province, that province's capital (the one entry of rank 0 in
     * Aerial's own list). Names are tried with the province in front as well: alone, a name like
     * 通州 belongs to several provinces.
     */
    private fun named(prov: String, city: String, district: String, source: String): Guess? {
        val hit = listOf(district, city).filter { it.isNotBlank() }
            .flatMap { listOf(prov + it, it) }
            .firstNotNullOfOrNull { runCatching { Cities.find(app, it) }.getOrNull() }
            ?: Cities.load(app).firstOrNull { it.province == prov && it.rank == 0 }
            ?: return null
        Log.i(TAG, "$source named $prov/$city/$district; using ${hit.name}")
        return Guess(hit.lat.toFloat(), hit.lon.toFloat(), hit.name, true)
    }

    private fun locate(): Guess? {
        // A Chinese address database, ipip.net: it answers only for the address this request is
        // made from, and names the place in Chinese (country, province, city, sometimes district)
        // rather than giving coordinates. Whatever it cannot name falls through to the databases
        // below, which are left as they were.
        runCatching {
            val loc = JSONObject(get("https://myip.ipip.net/json"))
                .optJSONObject("data")?.optJSONArray("location") ?: return@runCatching
            if (loc.optString(0) != "中国") return@runCatching
            named(bare(loc.optString(1)), bare(loc.optString(2)), bare(loc.optString(3)), "ipip")
                ?.let { return it }
        }.onFailure { Log.w(TAG, "ipip", it) }
        // A second Chinese database for when ipip.net cannot be reached: ip.zxinc.org names the
        // country, province, district and city separated by tabs, and still answers where only
        // IPv6 works (whois.pconline.com.cn returns nothing there). HTTPS first; get() falls back
        // to HTTP for TVs whose trust store predates its certificate.
        runCatching {
            val data = JSONObject(get("https://ip.zxinc.org/api.php?type=json")).optJSONObject("data")
                ?: return@runCatching
            val parts = data.optString("country").split('\t')
            if (parts.size < 4 || parts[0] != "中国") return@runCatching
            named(bare(parts[1]), bare(parts[3]), bare(parts[2]), "ip.zxinc.org")?.let { return it }
        }.onFailure { Log.w(TAG, "ip.zxinc.org", it) }
        // Over IPv6 the databases place China Mobile's prefixes in another city of the province
        // (a Foshan line came out as Jiangmen), so the IPv4 address is asked for and looked up.
        // Asked twice: where it fails, both lookups go by the connection, which on an IPv6-first
        // network is the IPv6 one (a Changde, Hunan line came out as Beijing, issue #1990).
        fun ipv4() = runCatching { get("https://ipv4.icanhazip.com").trim() }.getOrNull()
            ?.takeIf { Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(it) }
        val v4 = ipv4() ?: run { Thread.sleep(1_500); ipv4() }
        runCatching {
            val ip = JSONObject(get(if (v4 != null) "https://ipwho.is/$v4" else "https://ipwho.is/"))
            if (ip.optBoolean("success", true)) {
                return Guess(
                    ip.getDouble("latitude").toFloat(),
                    ip.getDouble("longitude").toFloat(),
                    ip.optString("city").ifBlank { null },
                    ip.optString("country_code").equals("CN", ignoreCase = true),
                )
            }
        }.onFailure { Log.w(TAG, "ipwho.is", it) }
        runCatching {
            // ipinfo.io: no key, and its "loc" is "lat,lon".
            val ip = JSONObject(get(if (v4 != null) "https://ipinfo.io/$v4/json" else "https://ipinfo.io/json"))
            val loc = ip.getString("loc").split(',')
            return Guess(
                loc[0].toFloat(),
                loc[1].toFloat(),
                ip.optString("city").ifBlank { null },
                ip.optString("country") == "CN",
            )
        }.onFailure { Log.w(TAG, "ipinfo.io", it) }
        return null
    }

    /**
     * A place chosen before 1.29 came from Open-Meteo's geocoder, which took 安庆 for a village in
     * Jiangsu. If a listed city of that name is not where the chosen point is, the city is meant.
     * Checked once.
     */
    private fun correctChosenPlace(lat: Float, lon: Float): Cities.City? {
        val name = prefs.getString("place", null)
        val city = name?.let { runCatching { Cities.find(app, it) }.getOrNull() }
            ?.takeIf { Cities.near(app, it.name, lat.toDouble(), lon.toDouble(), km = 30.0) == null }
        prefs.edit {
            putBoolean("checked_against_cities", true)
            if (city != null) {
                Log.i(TAG, "chosen place $name moved to the city of that name")
                putFloat("lat", city.lat.toFloat()); putFloat("lon", city.lon.toFloat())
            }
        }
        return city
    }

    /**
     * Names the place (from the phone page) and fetches its weather at once. Chinese names are
     * looked up in Aerial's own list first, others (pinyin, places abroad) in Open-Meteo's geocoder.
     * False when there is no such place.
     */
    suspend fun choose(name: String): Boolean {
        val hit = withContext(Dispatchers.IO) {
            runCatching { Cities.find(app, name) }.onFailure { Log.w(TAG, "could not read the city list", it) }.getOrNull()
                ?.let { Triple(it.lat, it.lon, it.name) }
                ?: runCatching {
                    val q = URLEncoder.encode(name.trim(), "UTF-8")
                    // The place is named in the language asked for; a Chinese name is only found under zh.
                    val results = sequenceOf(Locale.getDefault().language, "zh").distinct()
                        .mapNotNull { lang -> JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=10&language=$lang&format=json")).optJSONArray("results") }
                        .firstOrNull()
                    val all = (0 until (results?.length() ?: 0)).map { results!!.getJSONObject(it) }
                    // The most populous of the name, a seat before a village where neither says: GeoNames
                    // codes some cities as plain places, so "jinzhou" took 晋州, a county seat in Hebei
                    // (PPLA3, no population), over 锦州 in Liaoning (PPL, 1.5 million; issue #1367).
                    fun seat(it: JSONObject) = it.optString("feature_code").let { c -> c.startsWith("PPLA") || c == "PPLC" }
                    val best = all.maxWithOrNull(compareBy<JSONObject>({ it.optLong("population") }, { seat(it) }, { -all.indexOf(it) }))
                    best?.let { Triple(it.getDouble("latitude"), it.getDouble("longitude"), it.optString("name").ifBlank { name.trim() }) }
                }.onFailure { Log.w(TAG, "could not look up $name", it) }.getOrNull()
        } ?: return false
        prefs.edit {
            putFloat("lat", hit.first.toFloat())
            putFloat("lon", hit.second.toFloat())
            putString("place", hit.third)
            putBoolean("chosen", true)
            putBoolean("checked_against_cities", true)
        }
        chosen = true
        place = prefs.getString("place", null)
        refresh()
        return true
    }

    /** Back to guessing the place from the network. */
    fun useNetworkLocation() {
        prefs.edit { putBoolean("chosen", false); remove("lat"); remove("lon"); remove("located_at") }
        chosen = false
        refresh()
    }

    /** WMO weather interpretation codes, as Open-Meteo reports them. */
    private fun kindOf(code: Int): WeatherKind = when (code) {
        0 -> WeatherKind.Clear
        1, 2 -> WeatherKind.PartlyCloudy
        3 -> WeatherKind.Cloudy
        45, 48 -> WeatherKind.Fog
        in 71..77, 85, 86 -> WeatherKind.Snow
        in 95..99 -> WeatherKind.Thunder
        else -> WeatherKind.Rain // drizzle, rain and showers: 51..67, 80..82
    }

    /**
     * Android before 7.1 does not trust the Let's Encrypt root these hosts use; they answer the
     * same over plain HTTP (allowed for them in network_security_config.xml). A handshake that
     * never answers goes the same way: MiTV-MFTR0 on 1.98 timed out in the TLS handshake to
     * open-meteo for hours, while a PC on the same network read it in a second (issue #1576, also
     * #1555 #1487 #1538).
     */
    private fun get(url: String): String = try {
        read(url)
    } catch (e: IOException) {
        if (e !is SSLException && e !is SocketTimeoutException) throw e
        read(url.replaceFirst("https://", "http://"))
    }

    private fun read(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        return try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpStatus(code)
            c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_WEATHER_BYTES) error("weather response too large")
                    out.write(buf, 0, n)
                }
                out.toByteArray().decodeToString()
            }
        } finally {
            c.disconnect()
        }
    }

    private const val MAX_WEATHER_BYTES = 1024 * 1024
}
