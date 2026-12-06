package com.nihal.lockfeed

/**
 * Whether the app in front should be guarded by a quiz. Pure logic, so it can be unit tested.
 * [LockStore.needsQuiz] reads the saved state and calls [decide].
 */
object NeedsQuiz {
    /**
     * One moment of lock state. [sessionUntilMs] is 0 for "until you leave". [unlockedUntil] is 0 when
     * there is no timed unlock. [pinGuarded] is Settings and the uninstall screens.
     *
     * [limitReached], [withinSchedule] and [unlockedUntil] run only on the branch that uses them.
     */
    data class Input(
        val pkg: String,
        val nowMs: Long,
        val essentials: Set<String> = emptySet(),
        val lockedApps: Set<String>,
        val enabled: Boolean,
        val inDetox: Boolean,
        val inUltraLock: Boolean,
        val detoxAll: Boolean,
        val pinGuard: Boolean,
        val sessionPkg: String?,
        val sessionUntilMs: Long,
        val limitReached: () -> Boolean,
        val withinSchedule: () -> Boolean,
        val unlockedUntil: () -> Long,
        val pinGuarded: Set<String> = LockStore.PIN_GUARDED,
    )

    /**
     * Ultra lock and the detox flag, sampled in the old order. [inUltraLock] is read first because
     * it checks the detox clock itself. The detox flag is the later read, so a detox that ends
     * between them is not still on.
     */
    internal class DetoxFlags(val inUltraLock: Boolean, val inDetox: Boolean)

    internal fun readUltraLockThenDetox(
        inUltraLock: () -> Boolean,
        inDetox: () -> Boolean,
    ): DetoxFlags = DetoxFlags(inUltraLock = inUltraLock(), inDetox = inDetox())

    /** True when [input] should currently be guarded by a quiz. */
    fun decide(input: Input): Boolean = with(input) {
        val sessionOk = pkg == sessionPkg && (sessionUntilMs == 0L || nowMs < sessionUntilMs)
        // Ultra lock: Settings and uninstall screens could end it, so they stay closed until it's over.
        if (inUltraLock && pkg in pinGuarded) return true
        // Parent PIN: these screens could turn LockFeed off. Always asked, even outside the schedule.
        if (pinGuard && pkg in pinGuarded) return !sessionOk
        // Detox can't be paused or scheduled around; the gate decides what to show.
        if (inDetox) {
            if (sessionOk) return false
            if (pkg in lockedApps) return true
            return detoxAll && pkg !in essentials
        }
        if (pkg !in lockedApps) return false
        if (!enabled) return false
        // Daily limit used up: locked for the rest of the day (the gate offers the parent PIN or a hard challenge).
        if (limitReached()) return true
        if (!withinSchedule()) return false
        if (sessionOk) return false
        return nowMs >= unlockedUntil()
    }
}
