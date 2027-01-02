package app.orchard.tv.settings

/**
 * Limits repeated wrong parental PIN entries (issue #2143): after [FREE_TRIES] wrong entries the
 * pad ignores input for [FIRST_WAIT_MS], and each further run of wrong entries doubles that wait up
 * to [MAX_WAIT_MS]. A right entry clears both the count and the doubling.
 *
 * The times are wall-clock milliseconds, so closing Aerial or restarting it does not lift the
 * wait. The state is kept by [AerialSettings] under its own preferences keys.
 */
class PinGuard(
    private val now: () -> Long,
    failures: Int = 0,
    blocks: Int = 0,
    blockedUntil: Long = 0L,
) {
    var failures = failures
        private set
    var blocks = blocks
        private set
    var blockedUntil = blockedUntil
        private set

    /** Milliseconds left until the pad takes input again; 0 when it does now. */
    fun waitMs(): Long = (blockedUntil - now()).coerceAtLeast(0L)

    fun blocked(): Boolean = waitMs() > 0

    /** Counts one wrong entry; returns the wait it started, or 0 when the pad is still open. */
    fun failed(): Long {
        failures += 1
        if (failures < FREE_TRIES) return 0L
        failures = 0
        blocks += 1
        val wait = (FIRST_WAIT_MS shl (blocks - 1).coerceAtMost(4)).coerceAtMost(MAX_WAIT_MS)
        blockedUntil = now() + wait
        return wait
    }

    /** A right entry, or a new PIN: forget the count and the waiting. */
    fun succeeded() {
        failures = 0
        blocks = 0
        blockedUntil = 0L
    }

    companion object {
        const val FREE_TRIES = 5
        const val FIRST_WAIT_MS = 30_000L
        const val MAX_WAIT_MS = 5 * 60_000L
    }
}
