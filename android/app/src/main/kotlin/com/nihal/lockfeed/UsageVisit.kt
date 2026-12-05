package com.nihal.lockfeed

/**
 * How much of one open visit to a locked app counts as use.
 *
 * The quiz overlay covers the app without another app coming to the front, so the visit stays open.
 * Time before the overlay counts, time under it does not, and time after it closes counts again.
 * The caller reports [covering] only once that overlay has drawn, and again at the instant it is
 * dismissed. A window that was added but never drew is not covering. Pure: the same state and
 * inputs always give the same split, so it can be unit tested.
 */
object UsageVisit {
    /**
     * True only when this overlay has drawn over the tracked app. Owning the window is not enough:
     * Android can accept it and still leave the app on screen.
     */
    fun overlayDrawnOver(ownedPkg: String?, trackedPkg: String?, drawn: Boolean): Boolean =
        drawn && ownedPkg != null && ownedPkg == trackedPkg

    /** [since] is the start of the unsaved stretch. [covered] means the quiz overlay is over this app. */
    data class State(val since: Long, val covered: Boolean)

    /** Milliseconds to record, and the state to keep for the next poll. */
    data class Split(val countedMs: Long, val state: State)

    /**
     * One checkpoint. [force] is leaving the app, or midnight: the stretch is saved even when it is
     * shorter than [minIntervalMs]. A normal poll saves only once that interval has passed.
     * A backwards clock saves nothing and does not move [State.since].
     */
    fun step(state: State, now: Long, covering: Boolean, force: Boolean, minIntervalMs: Long): Split {
        if (now < state.since) return Split(0L, state)
        // The overlay just appeared: keep the use up to this moment, and don't keep counting.
        if (covering && !state.covered) {
            return Split(now - state.since, State(now, covered = true))
        }
        // Still behind the quiz. A checkpoint only moves the start forward so this gap can't be added later.
        if (covering) {
            val move = force || now - state.since >= minIntervalMs
            return Split(0L, if (move) State(now, covered = true) else state)
        }
        // The overlay went away. The gap since it appeared is the quiz, so it adds nothing.
        if (state.covered) return Split(0L, State(now, covered = false))
        if (!force && now - state.since < minIntervalMs) return Split(0L, state)
        return Split(now - state.since, State(now, covered = false))
    }
}
