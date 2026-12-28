package app.orchard.tv.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import app.orchard.tv.R
import app.orchard.tv.guard.HomeGuardService
import app.orchard.tv.system.CoocaaHome
import app.orchard.tv.system.TvSource
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** What the phone page can do to Home's arrangement; the same steps as the tile menu on the TV. */
interface LayoutOps {
    /** Onto [target]'s slot among Home's tiles. */
    fun move(key: String, target: String)
    /** Onto [target]'s slot inside their folder. */
    fun moveInFolder(key: String, target: String)
    fun hide(key: String)
    fun unhide(key: String)
    /** Into folder [id], or a new one in the app's place when [id] is null. */
    fun toFolder(key: String, id: String?)
    fun outOfFolder(key: String)
    fun ungroup(id: String)
}

data class AppEntry(
    val packageName: String,
    val label: String,
    val component: ComponentName,
    /** Launched with CATEGORY_LEANBACK_LAUNCHER when the app has a TV entry, else CATEGORY_LAUNCHER. */
    val leanback: Boolean,
    /** False for apps on the system image, which can be disabled but not uninstalled. */
    val removable: Boolean,
    val art: TileArt,
    /** Set for a TV input pinned to Home (HDMI, tuner...) rather than an app. */
    val source: TvSource? = null,
    /** Set for a folder's tile; [packageName] is then the folder's key. */
    val folder: Folder? = null,
    /** Set for a place inside a firmware app (AppCatalog.shortcuts); [packageName] is then its key. */
    val shortcut: Intent? = null,
) {
    val key: String get() = packageName

    fun launchIntent(): Intent {
        val carried = source?.let { Intent(it.intent) } ?: shortcut?.let { Intent(it) }
        if (carried != null) return carried
        // TCL's AMS on MStar m7221 (75V2, Android 8) names Aerial, the current default home, as the
        // launcher of every start it makes; the app then dies in Activity.attach with
        // `Package app.orchard.tv does not belong to <uid>` (#590). That crash is in the launched
        // process, so nothing here can catch it, and Aerial's options fix does not reach it: on such
        // a firmware the bare component is sent, which the rewrite leaves alone. Property empty (the
        // firmware does not rewrite) keeps the launcher category.
        return if (rewritesLauncher) Intent().setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        else Intent(Intent.ACTION_MAIN)
            .addCategory(if (leanback) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
            .setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }
}

/**
 * True when the firmware keeps a boot launcher in `persist.sys.launcher.component`, the same firmware
 * that rewrites the launcher of every start (see [AppEntry.launchIntent]). Read once: it changes only
 * with a setprop, and never by Aerial.
 */
internal val rewritesLauncher: Boolean by lazy {
    runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "persist.sys.launcher.component") as? String
    }.getOrNull().orEmpty().isNotEmpty()
}

/**
 * A Home tile for a TV input. Its key never collides with a package name. A device or name chosen
 * for the input titles its caption; a device gives the tile its mark alone, a typed name titles the
 * tile with the port underneath. A picture from the phone page covers it.
 */
fun sourceEntry(context: Context, source: TvSource): AppEntry {
    val key = SOURCE_KEY_PREFIX + source.id
    val look = SourceLooks.of(source.id)
    val name = look?.name ?: look?.device?.let { context.getString(it.label) }
    // Home arranges its tiles on every move and hide; the art is made again only when it changes.
    val made = SourceArt(look, source.label, source.deviceName, CustomIcons.stamp(key), TileArtFactory.W)
    val art = synchronized(sourceArt) { sourceArt[key]?.takeIf { it.first == made }?.second } ?: run {
        val custom = CustomIcons.load(key)
        (if (custom != null) TileArtFactory.fromBanner(android.graphics.drawable.BitmapDrawable(android.content.res.Resources.getSystem(), custom))
        // A chosen device's mark goes on alone, its name on the caption; a typed name still shows.
        else if (look?.device != null && look.name == null) TileArtFactory.forSource(source.kind, null, null, look.device)
        else if (name != null) TileArtFactory.forSource(source.kind, name, source.label, look?.device)
        else TileArtFactory.forSource(source.kind, source.label, source.deviceName))
            .also { synchronized(sourceArt) { sourceArt[key] = made to it } }
    }
    return AppEntry(
        packageName = key,
        label = name ?: source.label,
        component = ComponentName("input", source.id),
        leanback = false,
        removable = false,
        art = art,
        source = source,
    )
}

private data class SourceArt(val look: SourceLook?, val label: String, val device: String?, val stamp: Long, val width: Int)
private val sourceArt = HashMap<String, Pair<SourceArt, TileArt>>()

const val SOURCE_KEY_PREFIX = "input:"

/** A Home tile for [folder], with [art] made from the apps in it. */
fun folderEntry(folder: Folder, art: TileArt): AppEntry = AppEntry(
    packageName = folder.key,
    label = folder.name,
    component = ComponentName("folder", folder.id),
    leanback = false,
    removable = false,
    art = art,
    folder = folder,
)

object AppCatalog {
    private const val TAG = "AerialTiles"
    /** Xiaomi's app store declares only this category, not CATEGORY_LAUNCHER (MiTV-MFTR0). */
    private const val CATEGORY_APPSTORE_LAUNCHER = "android.intent.category.APPSTORE_LAUNCHER"

    /**
     * Apps with no intent filter a launcher-category query can match — the action is not
     * ACTION_MAIN, or there is no launcher category at all — so no query finds them; most are
     * firmware apps the maker's own launcher shows. Each entry names the TV it was found on.
     */
    private val UNLISTED_ENTRIES = listOf(
        // Xiaomi MiTV-MFTR0
        ComponentName("com.xiaomi.mitv.mediaexplorer", "com.xiaomi.mitv.mediaexplorer.NewScraperMainEntryActivity"), // 高清播放器
        ComponentName("com.xiaomi.smarthome.tv", "com.xiaomi.smarthome.tv.ui.MainActivity"), // 米家
        // 电视商城 on MiTV-MFFU0 (Android 14, OS4.0.18), from a dumpsys package on the TV: its entry
        // is xiaomi.mitv.shop.action.SHOP_HOME_ACTIVITY + CATEGORY_LAUNCHER, with a second filter of
        // ACTION_MAIN + CATEGORY_MONKEY, so no launcher-category query matches it. Listed in Home
        // and opens on that TV. The same missing-app shape as issue #1800 (whose MiTV-1.3.125 shows
        // a different behaviour — appearing after being opened from the stock launcher — and needs
        // its own dump before its entries can be added).
        ComponentName("com.xiaomi.mitv.shop", "com.xiaomi.mitv.shop.ShopHomeActivity"),
        // 小微畅聊, Tencent's video calls inside Sony's search app; MAIN only, no category
        // (BRAVIA XR-75X91L, Android 12, issue #1074, found by the reporter).
        ComponentName("com.sony.dtv.searchapp", "com.ktcp.aiagent.xwability.activity.VoipHomeActivity"),
        // 宽带电视, GITV's live TV; MAIN only, no category, not on PatchWall either
        // (MiTV4-ANSM0, Android 6.0.1, issue #1378, found by the reporter).
        ComponentName("com.gitv.dvb.live", "com.gitv.dvb.live.activity.PlayActivity"),
        // 应用商店 on older Xiaomi firmware: MAIN plus its own mitv.appstore.action.LAUNCHER, no
        // category; MFTR0's declares APPSTORE_LAUNCHER and is found above (MiTV4C, Android 6.0.1,
        // issue #1568, the reporter's pm dump).
        ComponentName("com.xiaomi.mitv.appstore", "com.xiaomi.mitv.appstore.MainActivity"),
        // Baofeng BAOFENG_TV AML_T962 (Android 5.1, Funshion firmware): its live TV player and its
        // own inputs bar, both MAIN only with no category, started by explicit name from an app
        // (issue #1378, the reporter's dumpsys and logcat). The TV registers no TvInputManager
        // inputs, so the bar is the one way to its HDMI ports from Home.
        ComponentName("com.baofengtv.tvplayer", "com.baofengtv.tvplayer.MainActivity"),
        ComponentName("com.bftv.fui.biu", "com.bftv.fui.biu.views.activity.FRowActivity"),
        // Skyworth/Coocaa 5S21 family (50K2, 7626K2; this one a Coocaa_Android_TV "sky638_5s21",
        // Android 5.1.1). TvInputManager reports no inputs on this chipset (matches the README's
        // "信号源列不出来" note for 5S21/5S05/8H66 H7), and the vendor's own input-source screen,
        // com.tianci.tv/.SkyLauncher, has no launcher category -- only an implicit
        // coocaa.intent.action.TV + CATEGORY_DEFAULT filter -- so it never appears via the normal
        // queries either. Confirmed exported (targetSdk 17, filtered, no exported=false) and
        // startable with `am start -n com.tianci.tv/.SkyLauncher` on the test unit; its own label
        // is the generic "电视服务" (TVService), kept as-is rather than overridden.
        ComponentName("com.tianci.tv", "com.tianci.tv.SkyLauncher"),
    )

    /**
     * Names for [UNLISTED_ENTRIES] whose activity has no label of its own, so the host app's name
     * would show: 小微畅聊 came up as 搜索应用 (issue #1074, the reporter on 1.77). A name set on
     * the phone page still wins.
     */
    private val UNLISTED_NAMES = mapOf(
        ComponentName("com.sony.dtv.searchapp", "com.ktcp.aiagent.xwability.activity.VoipHomeActivity") to R.string.tile_xiaowei_call,
    )

    /**
     * Firmware apps drawn as Aerial's own tiles (see [TileArtFactory.forSystem]). None of them
     * declares a standard app category, so they are listed by package, each checked on its TV.
     */
    private val SYSTEM_TILES = mapOf(
        // Xiaomi MiTV-MFTR0
        "com.xiaomi.mitv.settings" to SystemTile.Settings,
        "com.mitv.gallery" to SystemTile.Photos,
        "com.xiaomi.mitv.calendar" to SystemTile.Calendar,
        "com.xiaomi.tweather" to SystemTile.Weather,
        "com.xiaomi.mitv.smartshare" to SystemTile.Cast,
        "com.xiaomi.mitv.tvmanager" to SystemTile.Security,
        "com.xiaomi.mitv.appstore" to SystemTile.Store,
        "com.xiaomi.mitv.mediaexplorer" to SystemTile.Media,
        // TCL MT5879 (China)
        "com.tcl.settings" to SystemTile.Settings,
        "com.tcl.tvsmartalbum" to SystemTile.Photos,
        "com.tcl.common.weather" to SystemTile.Weather,
        "com.tcl.MultiScreenInteraction_TV" to SystemTile.Cast,
        "com.tcl.guard" to SystemTile.Security,
        "com.tcl.appmarket2" to SystemTile.Store,
        "com.tcl.ui_mediaCenter" to SystemTile.Media,
        "com.tcl.browser" to SystemTile.Browser,
    )

    /**
     * Firmwares that do declare the standard categories. Only for system apps without a TV
     * banner: a banner is artwork made for the TV (Google TV's own apps have them) and wins.
     */
    private val SYSTEM_CATEGORIES = listOf(
        Intent.CATEGORY_APP_GALLERY to SystemTile.Photos,
        Intent.CATEGORY_APP_CALENDAR to SystemTile.Calendar,
        Intent.CATEGORY_APP_BROWSER to SystemTile.Browser,
        Intent.CATEGORY_APP_MARKET to SystemTile.Store,
        CATEGORY_APPSTORE_LAUNCHER to SystemTile.Store,
    )

    private class Cached(val stamp: Long, val width: Int, val label: String, val art: TileArt)
    private val cache = HashMap<String, Cached>()

    /**
     * Apps whose tile is Aerial's own (firmware apps, the stock launcher): the icon library's
     * picture replaces it only when the phone page picked it, so the phone page shows what is in
     * use. Without the banner check of [entry], so a firmware app that also has a banner may be
     * counted; such apps are not in the library.
     */
    private val drawnByAerial = java.util.concurrent.ConcurrentHashMap<String, SystemTile>()

    /** Whether [pkg]'s tile shows the icon library's picture (when it has one). */
    fun usesLibrary(pkg: String): Boolean =
        IconLibrary.uses(pkg) && (!drawnByAerial.containsKey(pkg) || IconLibrary.pick(pkg) == IconLibrary.Pick.Library)

    /** The apps of the last load, for the phone page. */
    @Volatile var loaded: List<AppEntry> = emptyList(); private set

    /** The TV inputs pinned to Home as Home last arranged them, for the phone page. */
    @Volatile var pinnedSources: List<AppEntry> = emptyList()

    /** The folder tiles on Home as Home last arranged them, for the phone page. */
    @Volatile var folders: List<AppEntry> = emptyList()

    /** Renames a folder by id, on the main thread; set while Home is alive (the phone page names folders). */
    @Volatile var renameFolder: ((id: String, name: String) -> Unit)? = null

    /** Home as it last arranged itself (tiles in order, each folder's apps, the hidden apps), for the phone page. */
    @Volatile var home: List<AppEntry> = emptyList()
    @Volatile var folderApps: Map<String, List<AppEntry>> = emptyMap()
    @Volatile var hiddenApps: List<AppEntry> = emptyList()
    /** What Kids and Elders mode can show (HomeViewModel.kidsCandidates), for the phone page. */
    @Volatile var kidsCandidates: List<AppEntry> = emptyList()

    /** Arranges Home from the phone page, on the main thread; set while Home is alive. */
    @Volatile var layout: LayoutOps? = null

    /** Every TV input Home knows of, pinned or not, for the phone page to offer. */
    @Volatile var sources: List<TvSource> = emptyList()

    /** Pins an input to Home or takes it off, on the main thread; set while Home is alive. */
    @Volatile var pinSource: ((id: String, pinned: Boolean) -> Unit)? = null

    /**
     * Every app with a TV entry, plus apps that only have a phone-style entry. China-market firmwares
     * (Xiaomi's settings, gallery, weather...) expose many of their own apps with CATEGORY_LAUNCHER only,
     * and a few with no launcher category at all (see [UNLISTED_ENTRIES]).
     * One tile per package; the TV entry wins.
     */
    /** When the last load ran (uptime ms): from, after the package queries, done. For DiagLog. */
    @Volatile var lastTiming: LongArray = LongArray(3); private set

    /**
     * With [first], only the tiles of the apps it picks (from the installed packages) are read
     * whole; the others, if kept on disk, come as a placeholder in their color with their name
     * (TileArt.placeholder), and a later load without [first] reads them. Reading all 52 tiles took a cold start 500-680 ms on
     * TCL MT5879 (23 MB of pixels), while only the first rows show.
     */
    suspend fun load(context: Context, first: ((installed: Set<String>) -> Set<String>)? = null): List<AppEntry> = withContext(Dispatchers.Default) {
        val started = android.os.SystemClock.uptimeMillis()
        TileDiskCache.init(context)
        val pm = context.packageManager
        // Its own label names the firmware rather than what it is ("T-UI" on TCL MT5879).
        val homeLabel = context.getString(R.string.tile_stock_home)
        val found = LinkedHashMap<String, Pair<ActivityInfo, Boolean>>()
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
            .forEach { found.putIfAbsent(it.activityInfo.packageName, it.activityInfo to true) }
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .forEach { found.putIfAbsent(it.activityInfo.packageName, it.activityInfo to false) }
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(CATEGORY_APPSTORE_LAUNCHER), 0)
            .forEach { found.putIfAbsent(it.activityInfo.packageName, it.activityInfo to false) }
        for (component in UNLISTED_ENTRIES) {
            val info = runCatching { pm.getActivityInfo(component, 0) }.getOrNull() ?: continue
            if (info.exported && info.isEnabled && info.applicationInfo.enabled) found.putIfAbsent(info.packageName, info to false)
        }
        val stockHomes = HashSet<String>()
        // Skyworth skyT963 (1AA46_V58FP, Android 9) ships three home packages — the 芒果
        // movieplatform, the officehomepage the Home key opens, and a blank
        // com.example.android.home stub — and every one got a same-named 原桌面 tile. There, add
        // only the home the Home key actually opens and drop the stub; other devices are
        // unaffected.
        val skyworthHomes = listOf("com.skyworth.officehomepage", "com.tianci.movieplatform")
            .any { runCatching { pm.getPackageInfo(it, 0) }.isSuccess }
        // The home the Home key opens first: the one the firmware names (CoocaaHome), then the list.
        // On Skyworth 8R734_A7HP that is com.tianci.movieplatform, and officehomepage, first in the
        // list for skyT963, is not what the set shows.
        val preferredHomes = listOfNotNull(CoocaaHome.launcher(context)?.packageName) + SKYWORTH_PREFERRED_STOCK_HOMES
        val stockInfos = stockLaunchers(pm)
            .filter { !skyworthHomes || it.packageName != "com.example.android.home" }
            .sortedBy {
                preferredHomes.indexOf(it.packageName).let { i -> if (i == -1) Int.MAX_VALUE else i }
            }
        for (info in stockInfos) {
            if (skyworthHomes && stockHomes.isNotEmpty()) continue
            if (found.putIfAbsent(info.packageName, info to false) == null) stockHomes += info.packageName
        }
        if (skyworthHomes) found.remove("com.example.android.home")
        found.remove(context.packageName)

        val byCategory = HashMap<String, SystemTile>()
        for ((category, tile) in SYSTEM_CATEGORIES) {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
                .forEach { byCategory.putIfAbsent(it.activityInfo.packageName, tile) }
        }
        pm.resolveActivity(Intent(android.provider.Settings.ACTION_SETTINGS), 0)
            ?.let { byCategory.putIfAbsent(it.activityInfo.packageName, SystemTile.Settings) }

        val queried = android.os.SystemClock.uptimeMillis()
        val whole = first?.invoke(found.keys)?.takeIf { it.isNotEmpty() }
        coroutineScope {
            found.values.map { (info, leanback) ->
                val home = info.packageName in stockHomes
                val later = whole != null && info.packageName !in whole
                async {
                    runCatching { entry(pm, info, leanback, byCategory, home, later) }
                        .onFailure { Log.w(TAG, "left ${info.packageName} out of Home", it) }
                        .getOrNull()?.let { if (home) it.copy(label = homeLabel) else it }
                        ?.let { e ->
                            val own = info.labelRes != 0 || info.nonLocalizedLabel != null
                            UNLISTED_NAMES[ComponentName(info.packageName, info.name)]
                                ?.takeIf { !own }?.let { e.copy(label = context.getString(it)) } ?: e
                        }
                }
            }.awaitAll().filterNotNull()
        }.plus(shortcuts(context, pm)).also {
            val now = android.os.SystemClock.uptimeMillis()
            lastTiming = longArrayOf(started, queried, now)
            loaded = it
            TileDiskCache.keepOnly(it.mapTo(HashSet()) { app -> app.packageName })
        }
    }

    /**
     * Places inside firmware apps worth a tile of their own. Xiaomi's children's mode lives in
     * PatchWall, which owners otherwise never open: it is where the children's channel is, and the
     * reason to go back to PatchWall at all in a home with Aerial (issue #332). Started directly
     * (KidsHomeActivity on MiTV-MFTR0), it is not PatchWall's home screen; MainActivity still marks
     * it opened on purpose, as the guard can see only its package (issue #1918). Home comes back to
     * Aerial.
     */
    private fun shortcuts(context: Context, pm: PackageManager): List<AppEntry> {
        val kids = Intent("android.intent.action.ENTER_KIDS_MODE").setPackage("com.mitv.tvhome")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val info = runCatching { pm.resolveActivity(kids, 0)?.activityInfo }.getOrNull()?.takeIf { it.exported } ?: return emptyList()
        return listOf(
            AppEntry(
                packageName = KIDS_KEY,
                label = context.getString(R.string.tile_kids),
                component = ComponentName(info.packageName, info.name),
                leanback = false,
                removable = false,
                // A picture chosen on the phone page, as for apps (issue #530).
                art = CustomIcons.load(KIDS_KEY)?.let {
                    runCatching { TileArtFactory.fromBanner(android.graphics.drawable.BitmapDrawable(android.content.res.Resources.getSystem(), it)) }.getOrNull()
                } ?: TileArtFactory.forSystem(SystemTile.Kids),
                shortcut = kids,
            ),
        )
    }

    private const val KIDS_KEY = "shortcut:kids"

    /** A tile of the app's [tint] alone, for one whose picture is read a moment later. Not kept in [cache]. */
    private fun placeholder(tint: androidx.compose.ui.graphics.Color): TileArt {
        val plain = android.graphics.Bitmap.createBitmap(16, 9, android.graphics.Bitmap.Config.ARGB_8888)
            .apply { eraseColor(tint.copy(alpha = 1f).toArgb()) }.asImageBitmap()
        return TileArt(plain, null, androidx.compose.ui.geometry.Rect.Zero, tint, plain, placeholder = true)
    }

    /** Stock homes worth a 原桌面 tile on Skyworth skyT963, most-used first; see load(). */
    private val SKYWORTH_PREFERRED_STOCK_HOMES = listOf("com.skyworth.officehomepage", "com.tianci.movieplatform")

    /**
     * The TV's own launcher, which some firmwares declare only as a Home: TCL's com.tcl.cyberui
     * (雷鸟, MT5879) has no launcher entry at all, and the maker's content (欢网 membership) is
     * only there (issues #110, #98). The ones Home Guard keeps away while it runs, else the other
     * Homes that are not fallbacks. Opening the tile goes through HomeGuardService.openStockLauncher,
     * so the guard leaves it in front until Aerial is back. Launchers with an entry of their own
     * (Xiaomi's PatchWall) keep that one.
     */
    private fun stockLaunchers(pm: PackageManager): List<ActivityInfo> {
        val guarded = HomeGuardService.stockHomes()
        if (guarded != null) {
            return guarded.mapNotNull { (pkg, classes) ->
                classes.firstNotNullOfOrNull { cls ->
                    runCatching { pm.getActivityInfo(ComponentName(pkg, cls), 0) }.getOrNull()
                        ?.takeIf { it.exported && it.isEnabled && it.applicationInfo.enabled }
                }
            }
        }
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .filter { it.priority >= 0 && it.activityInfo.exported }
            .map { it.activityInfo }
    }

    /**
     * loadIcon and loadBanner pick the density bucket of the screen: a 96 px icon at 320 dpi, 72 px
     * at TCL's 240 dpi, stretched to a 198 px tile it looks soft (Xiaomi MiTV4-ANSM0, issue #17).
     * Ask for the densest bucket the app ships instead; the bitmap layers of adaptive icons too.
     */
    private fun densest(pm: PackageManager, info: ActivityInfo, res: Int): android.graphics.drawable.Drawable? =
        if (res == 0) null else runCatching {
            pm.getResourcesForApplication(info.applicationInfo)
                .getDrawableForDensity(res, android.util.DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull()

    /**
     * The tile an APK file that is not installed would get, for [TileSheet]: apps from another TV
     * can be tried here without installing them. Its TV banner if it has one, else its icon.
     */
    fun archiveArt(pm: PackageManager, path: String): Pair<String, TileArt>? = runCatching {
        val pi = pm.getPackageArchiveInfo(path, PackageManager.GET_ACTIVITIES) ?: return null
        val ai = pi.applicationInfo ?: return null
        ai.sourceDir = path
        ai.publicSourceDir = path
        val res = pm.getResourcesForApplication(ai)
        fun drawable(id: Int) = if (id == 0) null else runCatching {
            res.getDrawableForDensity(id, android.util.DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull()
        val label = ai.loadLabel(pm).toString().trim().ifEmpty { pi.packageName }
        val bannerId = ai.banner.takeIf { it != 0 } ?: pi.activities?.firstOrNull { it.bannerResource != 0 }?.bannerResource ?: 0
        val banner = drawable(bannerId)?.takeIf { it.intrinsicWidth >= it.intrinsicHeight * 4 / 3 }
        val recipe = TileRecipes.of(pi.packageName, pm)
        val drawn = recipe?.glyph?.let { TileArtFactory.glyphTile(recipe.top ?: 0, recipe.bottom ?: 0, it) }
        val art = drawn ?: if (banner != null && recipe?.useIcon != true) TileArtFactory.fromBanner(banner)
            else TileArtFactory.fromIcon(drawable(ai.icon) ?: return null, recipe)
        label to art
    }.getOrNull()

    /**
     * The app's banner. Banner first: it is the artwork the app designed for a TV. ActivityInfo
     * falls back to the application's banner by itself. A "banner" that is not wide is the app's
     * square icon declared again (遥遥电视助手 on Xiaomi MiTV-MFTR0); covering the tile with it
     * blows the logo up past the edges.
     */
    private fun banner(pm: PackageManager, info: ActivityInfo, leanback: Boolean): android.graphics.drawable.Drawable? =
        (if (leanback) densest(pm, info, info.bannerResource) ?: runCatching { info.loadBanner(pm) }.getOrNull() else null)
            ?.takeIf { it.intrinsicWidth >= it.intrinsicHeight * 4 / 3 }

    /** The tile drawn from the app's own art: its recipe's glyph, its banner, or its icon. */
    private fun fromApp(pm: PackageManager, info: ActivityInfo, banner: android.graphics.drawable.Drawable?, recipe: TileRecipe?): TileArt = when {
        recipe?.glyph != null -> TileArtFactory.glyphTile(recipe.top ?: 0, recipe.bottom ?: 0, recipe.glyph)
        banner != null && recipe?.useIcon != true -> TileArtFactory.fromBanner(banner)
        else -> TileArtFactory.fromIcon(densest(pm, info, info.iconResource) ?: info.loadIcon(pm), recipe)
    }

    /**
     * The tile [entry] would get from its own art, without a picture from the phone or the icon
     * library: for the phone page to show beside the library's. Off the main thread.
     */
    fun ownArt(context: Context, entry: AppEntry): TileArt? = runCatching {
        // A firmware app's own tile is Aerial's, as Home draws it without a library picture.
        drawnByAerial[entry.packageName]?.let { return@runCatching TileArtFactory.forSystem(it) }
        val pm = context.packageManager
        val info = pm.getActivityInfo(entry.component, 0)
        fromApp(pm, info, banner(pm, info, entry.leanback), TileRecipes.of(entry.packageName, pm))
    }.getOrNull()

    private fun entry(
        pm: PackageManager, info: ActivityInfo, leanback: Boolean, byCategory: Map<String, SystemTile>,
        stockHome: Boolean = false, later: Boolean = false,
    ): AppEntry {
        val pkg = info.packageName
        // A picture chosen on the phone page changes the tile as much as an update does.
        // Drawn as the stock launcher or not is part of it too: the same package can be either.
        val stamp = runCatching { pm.getPackageInfo(pkg, 0).lastUpdateTime }.getOrDefault(0L) + CustomIcons.stamp(pkg) +
            IconLibrary.stamp(pkg) + if (stockHome) 1 else 0
        val system = (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val ownTile = if (stockHome) SystemTile.Home else if (system) SYSTEM_TILES[pkg] ?: byCategory[pkg]?.takeIf { TileRecipes.of(pkg, pm)?.keepsOwnArt != true } else null
        if (ownTile != null) drawnByAerial[pkg] = ownTile else drawnByAerial.remove(pkg)
        val inMemory = synchronized(cache) { cache[pkg] }?.takeIf { it.stamp == stamp && it.width == TileArtFactory.W }
        if (inMemory == null && later) {
            TileDiskCache.readHeader(pkg, TileDiskCache.key(stamp))?.let { (label, tint) ->
                return AppEntry(pkg, label, ComponentName(pkg, info.name), leanback, !system, placeholder(tint))
            }
        }
        val cached = inMemory
            ?: runCatching { TileDiskCache.read(pkg, TileDiskCache.key(stamp)) }.getOrNull()?.let { (label, art) ->
                Cached(stamp, TileArtFactory.W, label, art).also { synchronized(cache) { cache[pkg] = it } }
            }
        val label: String
        val art: TileArt
        if (cached != null) {
            label = cached.label
            art = cached.art
        } else {
            label = runCatching { info.loadLabel(pm).toString().trim() }.getOrDefault("").ifEmpty { pkg }
            val banner = banner(pm, info, leanback)
            // A launcher declared only as a Home has an icon for phones at best (TCL's cyberui: the
            // default robot), so it is drawn as Aerial's own.
            val own = if (stockHome) SystemTile.Home
                else if (system) SYSTEM_TILES[pkg] ?: byCategory[pkg]?.takeIf { banner == null && TileRecipes.of(pkg, pm)?.keepsOwnArt != true } else null
            val custom = CustomIcons.load(pkg)
            // Aerial's own tiles for the firmware's apps keep their look; any other app's
            // ready-made picture comes before what Aerial would draw from its banner or icon.
            val library = if (custom == null && (own == null || IconLibrary.pick(pkg) == IconLibrary.Pick.Library)) IconLibrary.load(pkg) else null
            val recipe = TileRecipes.of(pkg, pm)
            // A tile that cannot be drawn used to drop the app from Home altogether, without a word
            // in the log (com.fongmi.androidtv on TCL MT5879, issue #415). Its icon then, or
            // Android's default one, so it is always there.
            art = runCatching {
                when {
                    custom != null -> TileArtFactory.fromBanner(android.graphics.drawable.BitmapDrawable(android.content.res.Resources.getSystem(), custom))
                    library != null -> TileArtFactory.fromBanner(android.graphics.drawable.BitmapDrawable(android.content.res.Resources.getSystem(), library))
                    own != null -> TileArtFactory.forSystem(own)
                    else -> fromApp(pm, info, banner, recipe)
                }
            }.recoverCatching {
                Log.w(TAG, "could not draw the tile of $pkg; using its icon", it)
                TileArtFactory.fromIcon(info.loadIcon(pm), null)
            }.recoverCatching {
                Log.w(TAG, "could not draw the icon of $pkg either; using the default one", it)
                TileArtFactory.fromIcon(pm.defaultActivityIcon, null)
            }.getOrThrow()
            synchronized(cache) { cache[pkg] = Cached(stamp, TileArtFactory.W, label, art) }
            runCatching { TileDiskCache.write(pkg, TileDiskCache.key(stamp), label, art) }
        }
        val removable = !system
        return AppEntry(pkg, label, ComponentName(pkg, info.name), leanback, removable, art)
    }
}
