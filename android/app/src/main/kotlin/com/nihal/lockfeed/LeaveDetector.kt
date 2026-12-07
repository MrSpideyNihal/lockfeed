package com.nihal.lockfeed

/**
 * Decides when the app in front was left with no other app taking over (Recents, the app switcher).
 *
 * It tracks each screen (activity) of the front app: the newest time it resumed and the newest time it stopped.
 * The app is still in front while any screen resumed after it last stopped. Only newest times are kept, so
 * events seen twice (the poll re-reads a short overlap) or out of order can't confuse it. A screen change inside
 * the app resumes the new screen before the old one stops, so it never looks like a leave. All screens must be
 * stopped for [graceMs] before it counts.
 *
 * When the front app changes it starts again, and it then ignores screen events older than [historyMs] before
 * that change. The poll reads a wide window, so without this the screens of an app that just came to the front
 * come with stops from before it did, and a stop with no resume of its own would read as a leave straight away.
 * [historyMs] is the overlap the poll used to read, which is exactly the history that was always fed in.
 * Pure logic, so it can be unit tested.
 */
class LeaveDetector(private val graceMs: Long = 1_200L, private val historyMs: Long = 1_500L) {
    data class Event(val screen: String, val resumed: Boolean, val at: Long)

    private var app: String? = null
    /** Screen events before this time belong to whatever was in front before [app]; ignored. */
    private var visitFrom = Long.MIN_VALUE

    private val resumedAt = HashMap<String, Long>()
    private val stoppedAt = HashMap<String, Long>()

    /**
     * One poll. [newest] is the newest other app that came to the front (null = none), [front] the app we think
     * is in front, [events] that app's screen events from this poll, [since] the event time of the resume that
     * brought [front] in (0 when it arrived without one). Returns true once, when it counts as left.
     */
    fun update(
        newest: String?, front: String?, self: String, events: List<Event>, now: Long, since: Long = 0L,
    ): Boolean {
        if (front != app) {
            app = front
            resumedAt.clear()
            stoppedAt.clear()
            // The resume that brought this app in is where its screens start: a stop after it is its own, and
            // a stop before it belongs to whatever was here before. Without a resume to go by, keep the overlap
            // the poll used to read and drop anything older.
            visitFrom = if (since > 0) since else now - historyMs
        }
        if (front == null || front == self) return false
        for (e in events) {
            if (e.at < visitFrom) continue
            val map = if (e.resumed) resumedAt else stoppedAt
            if (e.at > (map[e.screen] ?: Long.MIN_VALUE)) map[e.screen] = e.at
        }
        if (newest != null && newest != front) return false
        if (stoppedAt.isEmpty()) return false
        val stillOpen = resumedAt.any { (screen, r) -> r > (stoppedAt[screen] ?: Long.MIN_VALUE) }
        if (stillOpen) return false
        val lastStop = stoppedAt.values.max()
        if (now - lastStop < graceMs) return false
        app = null // once
        resumedAt.clear()
        stoppedAt.clear()
        return true
    }

    /** Forget the visit in progress: the clock moved, so its timestamps no longer line up with the events. */
    fun reset() {
        app = null
        resumedAt.clear()
        stoppedAt.clear()
        visitFrom = Long.MIN_VALUE
    }
}
