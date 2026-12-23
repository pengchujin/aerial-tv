package app.orchard.tv.system

import android.view.KeyEvent

/**
 * Presses that reach Aerial long after they were made, and the repeats Android adds to them.
 *
 * On TCL t982_ar31a8 (Android 11, issue #2091, the reporter's log) every key came 505 ms after its
 * event time: Android gives an accessibility service that filters keys 500 ms to answer, and one of
 * those bound there no longer did. The press itself had lasted 70 ms, but its lift was still
 * waiting in the queue, so Android took the key for held and sent repeats: focus moved two to four
 * places and OK opened a tile's menu. So after a late press its repeats are dropped until the key
 * has been down here for as long as Android itself waits before the first one; a lift that was
 * only queued arrives well before that, and a key really held repeats from then on.
 */
class LatePress(private val holdMs: Long) {
    private var lateKey = -1
    private var lateAt = 0L

    /** Presses in a row that came late. */
    var inARow = 0
        private set

    /** Notes a key; true when it is a repeat to drop. [now] and [eventTime] in uptime. */
    fun drops(action: Int, keyCode: Int, repeat: Int, eventTime: Long, now: Long): Boolean {
        if (action == KeyEvent.ACTION_UP) {
            if (keyCode == lateKey) lateKey = -1
            return false
        }
        if (repeat == 0) {
            val late = now - eventTime >= LATE_MS
            lateKey = if (late) keyCode else -1
            lateAt = now
            inARow = if (late) inARow + 1 else 0
            return false
        }
        return keyCode == lateKey && now - lateAt < holdMs
    }

    companion object {
        /** Under the 500 ms Android waits for a filtering service, over any delay of Aerial's own. */
        const val LATE_MS = 450L
    }
}
