package app.orchard.tv.ui.home

/** One still taken on the way into an app, consumed on the next player open. */
internal data class AerialReturn(val film: String, val positionMs: Long, val prepared: PreparedReturn? = null) {
    fun matches(id: String?, atMs: Long) = id == film && atMs == positionMs && atMs >= 0

    fun canReveal(ready: Boolean, rendered: Boolean, validSurface: Boolean) = ready && rendered && validSurface

    companion object {
        // Half a typical five-second interval between sync samples.
        private const val MAX_OFFSET_MS = 2_500L

        fun fromSample(film: String, atMs: Long, sampleMs: Long, durationMs: Long): AerialReturn? {
            // Even a small rewind can replay the same frames forever on short visits (#2045).
            if (atMs < 0 || sampleMs < atMs || sampleMs - atMs > MAX_OFFSET_MS || sampleMs >= durationMs) return null
            return AerialReturn(film, sampleMs)
        }
    }
}
