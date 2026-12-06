package com.nihal.lockfeed

/**
 * Decides when a repeating error is worth another log line. The lock polls every 400 ms, so an error that comes
 * back on every poll would flood the log. The first error of each kind is logged straight away, then at most one
 * per [everyMs], saying how many were skipped in between. Kinds are counted apart, so a noisy one can't hide
 * another. Called from the poll thread and the main thread. Pure logic, so it can be unit tested.
 */
class LogThrottle(private val everyMs: Long = 60_000L) {
    private val lastAt = HashMap<String, Long>()
    private val skipped = HashMap<String, Int>()

    /** One error of kind [what] at [now]. Returns how many were skipped since the last line if this one should be
     *  logged, or null to skip it. */
    @Synchronized
    fun check(what: String, now: Long): Int? {
        val last = lastAt[what]
        if (last != null && now - last < everyMs) {
            skipped[what] = (skipped[what] ?: 0) + 1
            return null
        }
        lastAt[what] = now
        return skipped.remove(what) ?: 0
    }
}
