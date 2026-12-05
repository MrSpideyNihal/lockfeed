package com.nihal.lockfeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
