package com.nihal.lockfeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageWindowTest {
    private companion object {
        /** The launcher's package, as the service spells it. */
        const val HOME = "com.google.android.apps.nexuslauncher"
    }

    private val yt = "com.google.android.youtube"
    private val wa = "com.whatsapp"

    /**
     * The part of the service this test needs: a phone that publishes usage events when it gets round to it,
     * and a poll that reads whatever is inside the window, the way `newestApp()` does.
     */
    private class Phone(
        private val lateMs: Long = UsageWindow.LATE_MS,
        private val homes: Set<String> = setOf(HOME),
    ) {
        private val window = UsageWindow(lateMs)
        /** (app, when it happened). Added in the order the phone wrote it, which is not always timestamp order. */
        private val published = ArrayList<Pair<String, Long>>()
        /** (app, when it paused or stopped). */
        private val stopped = ArrayList<Pair<String, Long>>()

        var front: String? = null
        /** The apps the lock asked a question for, in order. */
        val gated = ArrayList<String>()
        /** A launcher paused or stopped in the poll just run: the recents peek reads that as coming back. */
        var homeLeft = false

        fun event(pkg: String, at: Long) {
            published.add(pkg to at)
        }

        fun pause(pkg: String, at: Long) {
            stopped.add(pkg to at)
        }

        fun screenOff() {
            front = null
        }

        fun screenOn() {
            window.restart()
        }

        /** Android re-stamps the stored events onto the new clock after a time change. */
        fun clockMovedBack(by: Long) {
            val events = published.toList()
            published.clear()
            for ((pkg, at) in events) published.add(pkg to (at - by))
            val stops = stopped.toList()
            stopped.clear()
            for ((pkg, at) in stops) stopped.add(pkg to (at - by))
        }

        /** One poll at [now]: returns the newest app it acted on, the way newestApp() decides it. */
        fun poll(now: Long): String? {
            val from = window.start(now)
            var newest: String? = null
            var newestAt = 0L
            val pauses = HashMap<String, Long>()
            homeLeft = false
            for ((pkg, at) in published) {
                if (at < from) continue
                if (window.isNews(at) && at >= newestAt) {
                    newest = pkg
                    newestAt = at
                }
            }
            for ((pkg, at) in stopped) {
                if (at < from) continue
                // Filled every time, so a launcher that resumes after its pause is still recognised as gone.
                if (at > (pauses[pkg] ?: 0L)) pauses[pkg] = at
                if (pkg in homes && window.isNewsPause(pkg, at)) {
                    homeLeft = true
                    window.takePause(pkg, at)
                }
            }
            window.take(newestAt)
            // A launcher that came up and went away again inside the batch is not what is in front.
            if (window.cameUpAndWentAgain(newest, newestAt, pauses, homes)) newest = null
            // onPolled: a new app in front is the only thing that asks the quiz (onFront -> gate).
            if (newest != null && newest != front) {
                front = newest
                gated.add(newest)
            }
            return newest
        }
    }

    @Test fun theWindowStartsAFullLateSpanBeforeTheLastPoll() {
        val w = UsageWindow(10_000)
        assertEquals(-9_000L, w.start(1_000))
        // The next window still starts at the same place, so the two overlap by the poll interval instead of
        // leaving a gap between them.
        assertEquals(-9_000L, w.start(1_400))
        assertEquals(-8_600L, w.start(5_000))
    }

    @Test fun anEventThePhonePublishedLateStillSwitchesTheApp() {
        val phone = Phone()
        phone.front = yt
        // The user opens WhatsApp at 1_000, but the phone only writes the event at 3_000.
        assertNull(phone.poll(1_000))
        assertNull(phone.poll(1_400))
        assertNull(phone.poll(1_800))
        assertNull(phone.poll(2_200))
        assertNull(phone.poll(2_600))
        phone.event(wa, 1_000)
        assertEquals(wa, phone.poll(3_000))
        assertEquals(listOf(wa), phone.gated)
    }

    @Test fun theOldWindowIsWhyTheEventWasMissed() {
        // The same phone and the same polls, with the 1.5 s lookback newestApp() used to read over: by the
        // time the event is written, the window has moved past it, and no later poll reaches it again.
        val phone = Phone(lateMs = 1_500)
        phone.front = yt
        assertNull(phone.poll(1_000))
        assertNull(phone.poll(1_400))
        assertNull(phone.poll(1_800))
        assertNull(phone.poll(2_200))
        assertNull(phone.poll(2_600))
        phone.event(wa, 1_000)
        assertNull(phone.poll(3_000))
        assertNull(phone.poll(5_000))
        assertEquals(yt, phone.front)
        assertEquals(emptyList<String>(), phone.gated)
    }

    @Test fun theSameLaunchIsGatedOnce() {
        val phone = Phone()
        phone.front = yt
        phone.event(wa, 1_000)
        assertEquals(wa, phone.poll(1_200))
        // The window is wide, so the next polls read the same event again. It must not ask a second time.
        for (t in 1_600L..5_200L step 400) assertNull(phone.poll(t))
        assertEquals(listOf(wa), phone.gated)
    }

    @Test fun anOlderResumeBehindANewerOneDoesNotSwitchBack() {
        val phone = Phone()
        phone.front = null
        // One batch, newest first: the order the events come back in is not guaranteed.
        phone.event(wa, 3_000)
        phone.event(yt, 2_000)
        assertEquals(wa, phone.poll(3_100))
        assertEquals(listOf(wa), phone.gated)
        // And the older one in that batch is not news later either.
        assertNull(phone.poll(3_500))
        assertEquals(listOf(wa), phone.gated)
    }

    @Test fun anEventOlderThanOneAlreadyActedOnIsNotUsed() {
        val phone = Phone()
        phone.front = null
        phone.event(yt, 1_000)
        assertEquals(yt, phone.poll(1_100))
        // Published late, but it happened before what the lock already acted on: going back would gate twice.
        phone.event(wa, 900)
        assertNull(phone.poll(1_500))
        assertEquals(yt, phone.front)
        assertEquals(listOf(yt), phone.gated)
    }

    @Test fun theScreenComingBackDoesNotReplayAStaleLaunch() {
        val phone = Phone()
        phone.front = yt
        phone.event(wa, 5_000)
        assertEquals(wa, phone.poll(5_200))
        phone.screenOff()
        phone.screenOn()
        // The wide window still holds the WhatsApp launch the lock already acted on: it is not news.
        assertNull(phone.poll(6_000))
        assertNull(phone.front)
        // Unlocking puts an app back in front, which is a new resume, so it is noticed.
        phone.event(wa, 6_100)
        assertEquals(wa, phone.poll(6_400))
    }

    @Test fun anAppShownAfterUnlockingIsNoticed() {
        val phone = Phone()
        phone.front = yt
        phone.screenOff()
        phone.screenOn()
        // Unlocking puts YouTube back in front, logged while the screen was coming on.
        phone.event(yt, 6_000)
        assertEquals(yt, phone.poll(6_400))
    }

    @Test fun aResultFromBeforeAClockStepCannotRaiseTheWatermark() {
        val w = UsageWindow(10_000)
        assertEquals(-9_000L, w.start(1_000))
        val oldGen = w.gen
        // The clock steps back ten seconds and the window begins again on the new one.
        assertEquals(-20_000L, w.start(-10_000))
        // A poll result from before the step arrives late. Acting on it would drag the watermark onto the old
        // clock, and every resume on the new one would then look older than what was already used.
        w.take(50_000, oldGen)
        assertTrue(w.isNews(-9_000))
    }

    @Test fun aPauseAlreadyReportedIsNotALauncherExitAgain() {
        val phone = Phone()
        phone.front = yt
        // The launcher paused when the user opened YouTube, long before Recents came up.
        phone.pause(HOME, 2_000)
        phone.poll(3_000)
        assertTrue(phone.homeLeft)
        // The wide window still holds that pause. Reporting it as the launcher leaving again would put YouTube
        // back in front while Recents is the screen the user is looking at.
        phone.poll(9_000)
        assertFalse(phone.homeLeft)
        phone.poll(12_500)
        assertFalse(phone.homeLeft)
    }

    @Test fun aDelayedLauncherResumeIsStillSuppressedByItsPause() {
        val phone = Phone()
        phone.front = yt
        // The launcher paused at 11_000 and that is published first; its resume at 10_000 is published late.
        phone.pause(HOME, 11_000)
        assertNull(phone.poll(11_200))
        assertTrue(phone.homeLeft)
        phone.event(HOME, 10_000)
        // The resume is news now, but the pause that came after it is still in the batch: the launcher came up
        // and went away again, so YouTube is what is in front, not the launcher.
        assertNull(phone.poll(11_600))
        assertEquals(yt, phone.front)
    }

    @Test fun aBackwardClockChangeDoesNotSilenceTheLock() {
        val phone = Phone()
        phone.front = yt
        phone.event(wa, 100_000)
        assertEquals(wa, phone.poll(100_100))
        // The clock is corrected ten minutes back and the stored events are re-stamped. New resumes now carry
        // stamps below the watermark; without moving it, every one of them would look older than what was
        // already acted on and the lock would ask nothing until the clock caught up.
        assertNull(phone.poll(100_500))
        phone.clockMovedBack(10_000)
        phone.event(yt, 90_100)
        assertEquals(yt, phone.poll(90_500))
    }
}