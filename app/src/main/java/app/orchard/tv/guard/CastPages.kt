package app.orchard.tv.guard

/**
 * The pages a TV's own casting receiver plays a phone's picture or video on. Kids and Elders mode
 * lets them through, once locked too: casting is started by whoever holds the phone, and the owner
 * decided it should work whatever the mode says (issue #2120). Taken away, the receiver ended the
 * session about a second after the phone had connected, and the phone kept trying again.
 *
 * Only these pages, not the packages: the receiver's own menu, its settings and its history stay
 * with the rest of the apps. No permission or category tells such a page apart, so they are named.
 */
object CastPages {
    private val PAGES = mapOf(
        // Xiaomi 投屏. AirPlay mirroring from the reporter's logcat (MiTV-MFFU0, Android 14, #2120);
        // on MiTV-MFTR0 a real AirPlay video stayed up while locked. The other two are the same
        // receiver's DLNA and Miracast players as declared there (3.2.48), not tried with a phone.
        "com.xiaomi.mitv.smartshare" to setOf(
            "com.xiaomi.mitv.smartshare.mairplay.AirPlayerActivity",
            "com.xiaomi.mitv.smartshare.dlna.dmr.ui.DLNARenderActivity",
            "com.xiaomi.mitv.smartshare.wfd.WfdPlayerActivity",
        ),
        // TCL 多屏互动 and its Miracast sink, as declared on tcl_mt5879_cn (Android 11).
        "com.tcl.MultiScreenInteraction_TV" to setOf(
            "com.tcl.tcast.ui.activity.TCastPlayerActivity",
            "com.tcl.allcast.presentation.activity.PresentationActivity",
            "com.hpplay.sdk.sink.business.BusinessActivity",
            "com.tcl.component.huaweicast.PlayActivity",
        ),
        "com.tcl.miracast" to setOf("com.tcl.miracast.SinkActivity"),
    )

    fun isPage(pkg: String?, cls: String?): Boolean = pkg != null && cls != null && PAGES[pkg]?.contains(cls) == true

    /** Whether [pkg] is a receiver at all: one of its other pages may come up just before the player. */
    fun isReceiver(pkg: String?): Boolean = pkg != null && pkg in PAGES
}
