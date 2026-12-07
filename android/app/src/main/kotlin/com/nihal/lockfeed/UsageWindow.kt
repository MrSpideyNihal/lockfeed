package com.nihal.lockfeed

/**
 * The span of usage events one poll reads, and which of the resumes and pauses in it are news.
 *
 * The phone writes an event into the usage database a moment after it happens. Reading only from just before the
 * last poll (1.5 s) lost an app whose event the phone published later than that: the poll moved on, every later
 * query started after the event, and it was never seen, so the lock never asked that app anything.
 *
 * Reading a wider window fixes that, but then every poll re-reads the same events, and a batch that comes back
 * out of order can put an older app in front of a newer one - which switches the front app back and asks the
 * same app twice. [isNews] and [take] stop that: only a resume newer than the newest one already acted on
 * counts, so one launch is acted on once.
 *
 * Pauses need the same rule for a different reason. The recents peek reads "a launcher paused" as "the user came
 * back from Recents", so a pause the poll re-reads would look like the launcher leaving a second time and put
 * the old app in front while Recents is still on screen. [isNewsPause] and [takePause] keep that notification to
 * the first sight of a pause, per package: one app stopping must not hide a launcher pause that arrives late
 * behind it. Pure logic, so it can be unit tested.
 */
class UsageWindow(
    /** How far back each poll reads: long enough to still catch an event the phone published late. */
    private val lateMs: Long = LATE_MS,
) {
    // lastQuery is written from the screen receiver (main thread), so it and the resume watermark are volatile.
    @Volatile private var lastQuery = 0L
    @Volatile private var taken = 0L
    /** Bumped when the window begins again on a new clock, so a result from the old one cannot move [taken]. */
    @Volatile private var generation = 0
    /** True when the last [start] found the clock behind where it was and began again. */
    @Volatile private var rebased = false

    /** The current generation, for a poll result that has to say which one it came from. */
    val gen: Int get() = generation

    /** True when the last [start] saw a clock step back. */
    val beganAgain: Boolean get() = rebased
    /** Per package, the newest pause already reported. Reached from the poll thread only. */
    private val takenPause = HashMap<String, Long>()

    /**
     * Where this poll starts reading, for a poll at [now]. Remembers [now] as the last poll, so the next window
     * starts where this one did and overlaps it by [lateMs].
     */
    fun start(now: Long): Long {
        val last = lastQuery
        // The clock went backward: a network time correction, or someone setting it back by hand. Every stamp on
        // the new clock is older than what has already been acted on, so nothing would count as news again and
        // the lock would stay quiet for as long as the change was. Start again from the new clock instead. The
        // overlap is let through a second time, which can cost one extra question; the alternative is the lock
        // not asking at all, which is what a clock change would otherwise buy.
        if (last != 0L && now < last - BACK_STEP_MS) {
            taken = now - lateMs
            takenPause.clear()
            generation++
            rebased = true
            lastQuery = now
            return now - lateMs
        }
        rebased = false
        val from = if (last == 0L) now - lateMs else last - lateMs
        lastQuery = now
        return from
    }

    /** A resume at [at] is newer than everything already acted on, so this poll should act on it. */
    fun isNews(at: Long): Boolean = at > taken

    /**
     * This poll acted on a resume at [at], if [gen] is still the current generation. A result queued for the
     * main thread before a clock step must not move the watermark back onto the old clock once it runs.
     */
    fun take(at: Long, gen: Int = generation) {
        if (gen != generation) return
        if (at > taken) taken = at
    }

    /** This package's pause at [at] is newer than the one already reported, so it counts as a fresh one. */
    fun isNewsPause(pkg: String, at: Long): Boolean = at > (takenPause[pkg] ?: 0L)

    /** This poll reported a pause at [at] for [pkg]. */
    fun takePause(pkg: String, at: Long) {
        if (at > (takenPause[pkg] ?: 0L)) takenPause[pkg] = at
    }

    /**
     * The launcher came up and went away again inside the same batch: [newest] is a home package and the batch
     * holds a pause or stop of it at or after [newestAt]. Then nothing new is in front, even when that pause was
     * already reported by an earlier poll - the resume is what arrived late.
     */
    fun cameUpAndWentAgain(newest: String?, newestAt: Long, pauses: Map<String, Long>, homes: Set<String>): Boolean =
        newest != null && newest in homes && (pauses[newest] ?: 0L) >= newestAt

    /** Read far back again: the screen just came back on and the app shown then must still be noticed. */
    fun restart() {
        lastQuery = 0L
    }

    companion object {
        /** About 25 polls. An event written to the usage database later than this is lost, as it was before. */
        const val LATE_MS = 10_000L

        /** A bigger step back than this is a clock change, not the jitter between two polls next to each other. */
        private const val BACK_STEP_MS = 2_000L
    }
}