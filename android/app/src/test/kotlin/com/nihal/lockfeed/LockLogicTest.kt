package com.nihal.lockfeed

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

class LockLogicTest {
    private val self = "com.lockfeed.myapp"
    private val yt = "com.google.android.youtube"

    private fun r(screen: String, at: Long) = LeaveDetector.Event(screen, true, at)
    private fun s(screen: String, at: Long) = LeaveDetector.Event(screen, false, at)

    @Test fun leavingThroughRecentsCountsAfterTheGrace() {
        val d = LeaveDetector(1_200)
        assertFalse(d.update(null, yt, self, listOf(r("Main", 1_000)), now = 1_000))
        assertFalse(d.update(null, yt, self, listOf(s("Main", 5_000)), now = 5_100))
        assertFalse(d.update(null, yt, self, emptyList(), now = 5_800))
        assertTrue(d.update(null, yt, self, emptyList(), now = 6_300))
        // Only once.
        assertFalse(d.update(null, yt, self, emptyList(), now = 9_000))
    }

    @Test fun aScreenChangeInsideTheAppIsNotALeave() {
        val d = LeaveDetector(1_200)
        assertFalse(d.update(null, yt, self, listOf(r("Main", 1_000)), now = 1_000))
        // The next screen resumes first, then the old one stops a moment later; later polls only re-read the stop.
        assertFalse(d.update(null, yt, self, listOf(r("Watch", 5_000), s("Main", 5_600)), now = 5_700))
        assertFalse(d.update(null, yt, self, listOf(s("Main", 5_600)), now = 6_900))
        assertFalse(d.update(null, yt, self, emptyList(), now = 20_000))
    }

    @Test fun eventsSeenTwiceOrOutOfOrderDontConfuseIt() {
        val d = LeaveDetector(1_200)
        assertFalse(d.update(null, yt, self, listOf(s("Main", 5_000), r("Main", 1_000)), now = 5_100))
        // A re-read of the old resume doesn't bring the app back.
        assertFalse(d.update(null, yt, self, listOf(r("Main", 1_000)), now = 5_500))
        assertTrue(d.update(null, yt, self, emptyList(), now = 6_300))
    }

    @Test fun comingBackFromRecentsInTimeIsNotALeave() {
        val d = LeaveDetector(1_200)
        assertFalse(d.update(null, yt, self, listOf(r("Main", 1_000), s("Main", 5_000)), now = 5_100))
        assertFalse(d.update(yt, yt, self, listOf(r("Main", 5_800)), now = 5_900))
        assertFalse(d.update(null, yt, self, emptyList(), now = 9_000))
    }

    @Test fun anotherAppOpeningIsNotHandledAsALeave() {
        val d = LeaveDetector(1_200)
        assertFalse(d.update("com.whatsapp", yt, self, listOf(s("Main", 1_000)), now = 1_100))
    }

    @Test fun lockFeedItselfInFrontNeverCountsAsLeft() {
        val d = LeaveDetector(1_200)
        assertFalse(d.update(null, self, self, listOf(s("Main", 0)), now = 5_000))
        assertFalse(d.update(null, null, self, emptyList(), now = 9_000))
    }

    @Test fun aStopFromBeforeTheAppCameToTheFrontDoesNotEndTheVisit() {
        val d = LeaveDetector(1_200)
        // The app has been in front for a while on one of its screens.
        assertFalse(d.update(null, yt, self, listOf(r("Watch", 1_000)), now = 1_000))
        // Recents, then straight back. The wide window still holds a stop from another screen of the app that
        // happened before the return, and that screen's resume is outside the window: without the cut-off this
        // looks like the app left, and the visit ends while it is still open.
        assertFalse(d.update(null, null, self, emptyList(), now = 12_000))
        assertFalse(d.update(null, yt, self, listOf(s("Browse", 6_000)), now = 12_100))
        assertFalse(d.update(null, yt, self, emptyList(), now = 15_000))
    }

    @Test fun aLateResumeAndItsOwnStopAreNotHistory() {
        val d = LeaveDetector(1_200)
        // B comes to the front late: its resume at 10_000 and its own stop at 11_000 land in the batch that
        // brings it in, and the poll only sees that on the next one. The stop is after B's resume, so it is
        // B's own, not history from before the visit.
        assertFalse(d.update(null, "com.whatsapp", self, emptyList(), now = 13_000))
        assertTrue(d.update(null, yt, self, listOf(r("Main", 10_000), s("Main", 11_000)), now = 13_400, since = 10_000))
    }

    private val home = "com.google.android.apps.nexuslauncher"
    private val homes = setOf(home)

    @Test fun recentsAndStraightBackReturnsToTheApp() {
        val p = RecentsPeek()
        // Recents opens: the launcher resumes, YouTube logs nothing.
        assertNull(p.update(home, 10_000, yt, homes, emptyMap(), homeLeft = false))
        // The next polls re-read the same launcher event (front is the launcher by then).
        assertNull(p.update(home, 10_000, home, homes, emptyMap(), homeLeft = false))
        // Back to YouTube: the launcher pauses, nothing else resumes.
        assertEquals(yt, p.update(null, 0, home, homes, mapOf(home to 14_000L), homeLeft = true))
        // Only once.
        assertNull(p.update(null, 0, home, homes, mapOf(home to 14_000L), homeLeft = true))
    }

    @Test fun pressingHomeIsNotARecentsPeek() {
        val p = RecentsPeek()
        assertNull(p.update(home, 10_000, yt, homes, mapOf(yt to 9_990L), homeLeft = false))
        assertNull(p.update(null, 0, home, homes, mapOf(home to 30_000L), homeLeft = true))
    }

    @Test fun aLateLoggedPauseStillCountsAsHome() {
        val p = RecentsPeek()
        assertNull(p.update(home, 10_000, yt, homes, emptyMap(), homeLeft = false))
        assertNull(p.update(null, 0, home, homes, mapOf(yt to 10_050L), homeLeft = false))
        assertNull(p.update(null, 0, home, homes, mapOf(home to 30_000L), homeLeft = true))
    }

    @Test fun pickingAnotherAppFromRecentsGoesThere() {
        val p = RecentsPeek()
        assertNull(p.update(home, 10_000, yt, homes, emptyMap(), homeLeft = false))
        assertNull(p.update("com.whatsapp", 12_000, home, homes, mapOf(home to 12_000L), homeLeft = false))
        assertNull(p.update(null, 0, "com.whatsapp", homes, emptyMap(), homeLeft = false))
    }

    @Test fun screenOffForgetsThePeek() {
        val p = RecentsPeek()
        assertNull(p.update(home, 10_000, yt, homes, emptyMap(), homeLeft = false))
        p.reset()
        assertNull(p.update(null, 0, home, homes, mapOf(home to 14_000L), homeLeft = true))
    }

    private val minute = 60_000L

    /** Walks one visit. Each step is (now, overlay covering the app, leave or midnight). */
    private fun visit(vararg steps: Triple<Long, Boolean, Boolean>): Pair<Long, UsageVisit.State> {
        var state = UsageVisit.State(since = 0L, covered = false)
        var counted = 0L
        for ((now, covering, force) in steps) {
            val split = UsageVisit.step(state, now, covering, force, minute)
            counted += split.countedMs
            state = split.state
        }
        return counted to state
    }

    @Test fun normalUseIsCountedOnceAMinuteAndWhenLeaving() {
        val early = UsageVisit.step(UsageVisit.State(0L, false), 30_000L, covering = false, force = false, minute)
        assertEquals(0L, early.countedMs)
        assertEquals(0L, early.state.since)
        val saved = UsageVisit.step(early.state, 60_000L, covering = false, force = false, minute)
        assertEquals(60_000L, saved.countedMs)
        assertEquals(60_000L, saved.state.since)
        val left = UsageVisit.step(saved.state, 75_000L, covering = false, force = true, minute)
        assertEquals(15_000L, left.countedMs)
        assertEquals(75_000L, left.countedMs + saved.countedMs)
    }

    @Test fun overlayCoversUsageOnlyWhenItHasDrawnForThatApp() {
        assertFalse(UsageVisit.overlayDrawnOver(null, "yt", drawn = true))
        assertFalse(UsageVisit.overlayDrawnOver("yt", "yt", drawn = false))
        assertFalse(UsageVisit.overlayDrawnOver("yt", "maps", drawn = true))
        assertTrue(UsageVisit.overlayDrawnOver("yt", "yt", drawn = true))
    }

    @Test fun aSuppressedOverlayDoesNotRemoveAppTime() {
        val (counted, state) = visit(
            Triple(20_000L, false, false),
            Triple(90_000L, false, true),
        )
        assertEquals(90_000L, counted)
        assertFalse(state.covered)
    }

    @Test fun accountingTheDismissalLateDropsUseAfterTheQuiz() {
        val prompt = UsageVisit.step(UsageVisit.State(0L, false), 10_000L, covering = true, force = false, minute)
        val onTime = UsageVisit.step(prompt.state, 40_000L, covering = false, force = false, minute)
        val after = UsageVisit.step(onTime.state, 55_000L, covering = false, force = true, minute)
        assertEquals(25_000L, prompt.countedMs + onTime.countedMs + after.countedMs)
        // A later poll used as the uncover time drops the use between dismissal and that poll.
        val late = UsageVisit.step(prompt.state, 55_000L, covering = false, force = false, minute)
        assertEquals(0L, late.countedMs)
    }

    @Test fun quizOverlayTimeIsNotCounted() {
        val (counted, state) = visit(
            Triple(20_000L, true, false),
            Triple(50_000L, true, true),
        )
        assertEquals(20_000L, counted)
        assertTrue(state.covered)
        assertEquals(50_000L, state.since)
    }

    @Test fun useBeforeTheQuizIsKeptAndUseAfterItCounts() {
        val (counted, state) = visit(
            Triple(10_000L, true, false),
            Triple(40_000L, false, false),
            Triple(55_000L, false, true),
        )
        assertEquals(25_000L, counted)
        assertFalse(state.covered)
        assertEquals(55_000L, state.since)
    }

    @Test fun openingAndClosingTheQuizDoesNotCountItTwice() {
        val (counted, _) = visit(
            Triple(10_000L, true, false),
            Triple(12_000L, true, false),
            Triple(30_000L, true, false),
            Triple(30_000L, false, false),
            Triple(30_000L, false, true),
            Triple(45_000L, true, false),
            Triple(45_000L, false, false),
            Triple(50_000L, false, true),
        )
        // 10s before the first quiz, plus 15s between the quizzes, plus 5s after the second.
        assertEquals(30_000L, counted)
    }

    @Test fun aMinuteCheckpointBehindTheQuizDoesNotBringThatTimeBack() {
        val (counted, state) = visit(
            Triple(5_000L, true, false),
            Triple(70_000L, true, false),
            Triple(80_000L, false, false),
            Triple(80_000L, false, true),
        )
        assertEquals(5_000L, counted)
        assertEquals(80_000L, state.since)
        assertFalse(state.covered)
    }

    @Test fun aBackwardsClockAddsNothing() {
        val start = UsageVisit.State(since = 40_000L, covered = false)
        val split = UsageVisit.step(start, 39_000L, covering = true, force = true, minute)
        assertEquals(0L, split.countedMs)
        assertEquals(start, split.state)
        val covered = UsageVisit.State(since = 40_000L, covered = true)
        val still = UsageVisit.step(covered, 30_000L, covering = false, force = true, minute)
        assertEquals(0L, still.countedMs)
        assertEquals(covered, still.state)
    }

    @Test fun midnightSavesAShortVisitButNotTheQuizOnTopOfIt() {
        val open = UsageVisit.step(UsageVisit.State(0L, false), 5_000L, covering = false, force = true, minute)
        assertEquals(5_000L, open.countedMs)
        val underQuiz = UsageVisit.step(UsageVisit.State(0L, true), 5_000L, covering = true, force = true, minute)
        assertEquals(0L, underQuiz.countedMs)
        assertEquals(5_000L, underQuiz.state.since)
    }

    @Test fun scheduleWindowWrapsPastMidnight() {
        val night = 22 * 60
        val morning = 7 * 60
        assertTrue(LockStore.inWindow(23 * 60, night, morning))
        assertTrue(LockStore.inWindow(3 * 60, night, morning))
        assertFalse(LockStore.inWindow(12 * 60, night, morning))
        assertFalse(LockStore.inWindow(morning, night, morning))
        assertTrue(LockStore.inWindow(9 * 60, 9 * 60, 17 * 60))
        assertFalse(LockStore.inWindow(17 * 60, 9 * 60, 17 * 60))
        assertTrue(LockStore.inWindow(5, 600, 600))
    }

    private val settings = "com.android.settings"
    private val now = 10_000L

    private fun quiz(
        pkg: String = yt,
        nowMs: Long = now,
        essentials: Set<String> = emptySet(),
        lockedApps: Set<String> = setOf(yt),
        enabled: Boolean = true,
        inDetox: Boolean = false,
        inUltraLock: Boolean = false,
        detoxAll: Boolean = false,
        pinGuard: Boolean = false,
        sessionPkg: String? = null,
        sessionUntilMs: Long = 0L,
        unlockedUntilMs: Long = 0L,
        limitReached: Boolean = false,
        withinSchedule: Boolean = true,
    ) = NeedsQuiz.decide(
        NeedsQuiz.Input(
            pkg = pkg,
            nowMs = nowMs,
            essentials = essentials,
            lockedApps = lockedApps,
            enabled = enabled,
            inDetox = inDetox,
            inUltraLock = inUltraLock,
            detoxAll = detoxAll,
            pinGuard = pinGuard,
            sessionPkg = sessionPkg,
            sessionUntilMs = sessionUntilMs,
            limitReached = { limitReached },
            withinSchedule = { withinSchedule },
            unlockedUntil = { unlockedUntilMs },
        ),
    )

    @Test fun ultraLockQuizzesSettingsEvenDuringASession() {
        assertTrue(quiz(
            pkg = settings,
            inUltraLock = true,
            sessionPkg = settings,
            sessionUntilMs = 0L,
            enabled = false,
            lockedApps = emptySet(),
        ))
        // Ultra lock does not force a normal app; an open session still lets it through.
        assertFalse(quiz(inUltraLock = true, sessionPkg = yt, sessionUntilMs = 0L))
    }

    @Test fun parentPinQuizzesSettingsOnlyWhenTheSessionIsClosed() {
        assertFalse(quiz(pkg = settings, pinGuard = true, sessionPkg = settings, sessionUntilMs = 0L, enabled = false, withinSchedule = false))
        assertFalse(quiz(pkg = settings, pinGuard = true, sessionPkg = settings, sessionUntilMs = now + 1))
        // The window is closed at the exact end time, and these screens are asked even when the lock is off.
        assertTrue(quiz(pkg = settings, pinGuard = true, sessionPkg = settings, sessionUntilMs = now, enabled = false, lockedApps = emptySet(), withinSchedule = false))
        assertTrue(quiz(pkg = settings, pinGuard = true, lockedApps = emptySet(), withinSchedule = false))
    }

    @Test fun anOpenDetoxSessionLetsTheAppThrough() {
        assertFalse(quiz(inDetox = true, sessionPkg = yt, sessionUntilMs = 0L))
        assertFalse(quiz(inDetox = true, sessionPkg = yt, sessionUntilMs = now + 1))
    }

    @Test fun detoxQuizzesALockedApp() {
        assertTrue(quiz(inDetox = true))
    }

    @Test fun detoxQuizzesOtherAppsOnlyWhenTheWholePhoneIsBlocked() {
        val other = "com.whatsapp"
        assertFalse(quiz(pkg = other, inDetox = true, detoxAll = false))
        assertTrue(quiz(pkg = other, inDetox = true, detoxAll = true))
        assertFalse(quiz(pkg = other, inDetox = true, detoxAll = true, essentials = setOf(other)))
    }

    @Test fun detoxStillQuizzesALockedAppWhenTheLockIsOff() {
        assertTrue(quiz(inDetox = true, enabled = false))
    }

    @Test fun anOpenDetoxSessionBeatsAUsedUpDailyLimit() {
        assertFalse(quiz(inDetox = true, sessionPkg = yt, sessionUntilMs = 0L, limitReached = true))
    }

    @Test fun anAppThatIsNotLockedOpens() {
        assertFalse(quiz(pkg = "com.whatsapp", limitReached = true))
    }

    @Test fun theLockBeingOffOpens() {
        assertFalse(quiz(enabled = false, limitReached = true))
    }

    @Test fun aUsedUpDailyLimitQuizzes() {
        // Used up before the schedule or a leftover unlock can open it.
        assertTrue(quiz(limitReached = true, withinSchedule = false, unlockedUntilMs = now + 1))
    }

    @Test fun outsideTheScheduleOpens() {
        assertFalse(quiz(withinSchedule = false, unlockedUntilMs = 0L))
    }

    @Test fun anOpenSessionLetsTheAppThrough() {
        assertFalse(quiz(sessionPkg = yt, sessionUntilMs = 0L, unlockedUntilMs = 0L))
        assertFalse(quiz(sessionPkg = yt, sessionUntilMs = now + 1, unlockedUntilMs = 0L))
        // Another app's session does not count, and the window is closed at the exact end time.
        assertTrue(quiz(sessionPkg = "com.whatsapp", sessionUntilMs = 0L, unlockedUntilMs = 0L))
        assertTrue(quiz(sessionPkg = yt, sessionUntilMs = now, unlockedUntilMs = 0L))
    }

    @Test fun noUnlockTimeQuizzes() {
        assertTrue(quiz(unlockedUntilMs = 0L))
    }

    @Test fun aFutureUnlockOpens() {
        assertFalse(quiz(unlockedUntilMs = now + 1))
    }

    @Test fun aPastUnlockQuizzes() {
        assertTrue(quiz(unlockedUntilMs = now - 1))
        assertTrue(quiz(unlockedUntilMs = now))
    }

    @Test fun aNonLaunchableAppCountsAsItsOwnEssential() {
        // UsageLockService passes the app itself as the only essential when it is not launchable.
        val shade = "com.android.systemui"
        assertFalse(quiz(pkg = shade, inDetox = true, detoxAll = true, lockedApps = emptySet(), essentials = setOf(shade)))
    }

    @Test fun dailyLimitScheduleAndUnlockAreReadOnlyOnTheirBranch() {
        fun reads(
            vararg touched: String,
            pkg: String = yt,
            essentials: Set<String> = emptySet(),
            lockedApps: Set<String> = setOf(yt),
            enabled: Boolean = true,
            inDetox: Boolean = false,
            inUltraLock: Boolean = false,
            detoxAll: Boolean = false,
            pinGuard: Boolean = false,
            sessionPkg: String? = null,
            sessionUntilMs: Long = 0L,
            unlockedUntilMs: Long = 0L,
            limitReached: Boolean = false,
            withinSchedule: Boolean = true,
        ): Boolean {
            val seen = mutableListOf<String>()
            val result = NeedsQuiz.decide(
                NeedsQuiz.Input(
                    pkg = pkg,
                    nowMs = now,
                    essentials = essentials,
                    lockedApps = lockedApps,
                    enabled = enabled,
                    inDetox = inDetox,
                    inUltraLock = inUltraLock,
                    detoxAll = detoxAll,
                    pinGuard = pinGuard,
                    sessionPkg = sessionPkg,
                    sessionUntilMs = sessionUntilMs,
                    limitReached = { seen += "limit"; limitReached },
                    withinSchedule = { seen += "schedule"; withinSchedule },
                    unlockedUntil = { seen += "unlock"; unlockedUntilMs },
                ),
            )
            assertEquals(touched.toList(), seen)
            return result
        }

        assertTrue(reads(pkg = settings, inUltraLock = true, sessionPkg = settings, enabled = false, lockedApps = emptySet()))
        // Ultra lock only forces Settings. A normal app still reaches the daily limit and the schedule, then an open session stops before the unlock time.
        assertFalse(reads("limit", "schedule", inUltraLock = true, sessionPkg = yt))
        assertFalse(reads(pkg = settings, pinGuard = true, sessionPkg = settings, enabled = false))
        assertTrue(reads(pkg = settings, pinGuard = true, lockedApps = emptySet(), enabled = false, withinSchedule = false))
        assertFalse(reads(inDetox = true, sessionPkg = yt, limitReached = true))
        assertTrue(reads(inDetox = true))
        assertTrue(reads(inDetox = true, enabled = false))
        assertFalse(reads(pkg = "com.whatsapp", inDetox = true))
        assertTrue(reads(pkg = "com.whatsapp", inDetox = true, detoxAll = true))
        assertFalse(reads(pkg = "com.whatsapp", inDetox = true, detoxAll = true, essentials = setOf("com.whatsapp")))
        assertFalse(reads(pkg = "com.whatsapp", limitReached = true))
        assertFalse(reads(enabled = false, limitReached = true))
        assertTrue(reads("limit", limitReached = true, withinSchedule = false, unlockedUntilMs = now + 1))
        assertFalse(reads("limit", "schedule", withinSchedule = false, unlockedUntilMs = 0L))
        assertFalse(reads("limit", "schedule", sessionPkg = yt, unlockedUntilMs = 0L))
        assertTrue(reads("limit", "schedule", "unlock", unlockedUntilMs = 0L))
        assertFalse(reads("limit", "schedule", "unlock", unlockedUntilMs = now + 1))
        assertTrue(reads("limit", "schedule", "unlock", unlockedUntilMs = now))
    }

    @Test fun detoxThatEndsAfterTheUltraReadDoesNotForceAQuiz() {
        // Same shape as LockStore: ultra lock reads the detox clock, then detox is read again.
        // The window ends between those reads.
        var now = 1_000L
        val until = 1_500L
        var reads = 0
        fun inDetox(): Boolean {
            val on = now < until
            if (reads++ == 0) now = until
            return on
        }
        fun inUltraLock() = inDetox() && true

        val flags = NeedsQuiz.readUltraLockThenDetox(::inUltraLock, ::inDetox)

        assertTrue(flags.inUltraLock)
        assertFalse(flags.inDetox)
        // A locked app outside the schedule stays open once the later read says detox is over.
        assertFalse(quiz(inUltraLock = flags.inUltraLock, inDetox = flags.inDetox, withinSchedule = false))
        // Settings was already in ultra lock on the first read, which is where the old code returned.
        assertTrue(quiz(
            pkg = settings,
            inUltraLock = flags.inUltraLock,
            inDetox = flags.inDetox,
            lockedApps = emptySet(),
            enabled = false,
            withinSchedule = false,
        ))
    }

    @Test fun activeAndFinishedDetoxStayTheSameWhenTheClockDoesNotMove() {
        fun sample(now: Long, until: Long, hard: Boolean): NeedsQuiz.DetoxFlags {
            fun inDetox() = now < until
            fun inUltraLock() = inDetox() && hard
            return NeedsQuiz.readUltraLockThenDetox(::inUltraLock, ::inDetox)
        }

        val activeUltra = sample(now = 1_000L, until = 5_000L, hard = true)
        assertTrue(activeUltra.inUltraLock)
        assertTrue(activeUltra.inDetox)
        assertTrue(quiz(inDetox = activeUltra.inDetox, inUltraLock = activeUltra.inUltraLock))
        assertTrue(quiz(
            pkg = settings,
            inDetox = activeUltra.inDetox,
            inUltraLock = activeUltra.inUltraLock,
            lockedApps = emptySet(),
            enabled = false,
        ))

        val activeDetox = sample(now = 1_000L, until = 5_000L, hard = false)
        assertFalse(activeDetox.inUltraLock)
        assertTrue(activeDetox.inDetox)
        assertTrue(quiz(inDetox = activeDetox.inDetox, inUltraLock = activeDetox.inUltraLock))
        assertFalse(quiz(
            pkg = settings,
            inDetox = activeDetox.inDetox,
            inUltraLock = activeDetox.inUltraLock,
            lockedApps = emptySet(),
            enabled = false,
            withinSchedule = false,
        ))

        val finished = sample(now = 5_000L, until = 5_000L, hard = true)
        assertFalse(finished.inUltraLock)
        assertFalse(finished.inDetox)
        assertFalse(quiz(inDetox = finished.inDetox, inUltraLock = finished.inUltraLock, withinSchedule = false))
    }

    @Test fun needsQuizReadsUltraLockBeforeDetox() {
        // Calls the real needsQuiz wiring. Detox is on and ultra lock is off, so the two getters
        // disagree. Swapping the lambdas swaps those answers: the locked app would open and Settings
        // would be quizzed.
        val store = LockStore(prefs(mapOf(
            "locked_apps" to setOf(yt),
            "enabled" to false,
            "detox_until" to Long.MAX_VALUE,
            "detox_hard" to false,
        )))
        assertTrue(store.needsQuiz(yt))
        assertFalse(store.needsQuiz(settings))
    }

    private fun prefs(values: Map<String, Any?>): SharedPreferences {
        val handler = InvocationHandler { proxy, method, args ->
            val key = args?.getOrNull(0) as? String
            when (method.name) {
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                "toString" -> "prefs"
                "getAll" -> values.toMutableMap()
                "contains" -> key in values
                "getString", "getStringSet" -> if (key != null && key in values) values[key] else args?.getOrNull(1)
                "getInt", "getLong", "getFloat", "getBoolean" ->
                    if (key != null && key in values) values[key] else args?.getOrNull(1)
                "edit" -> error("not used")
                else -> null
            }
        }
        return Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
            handler,
        ) as SharedPreferences
    }
}
