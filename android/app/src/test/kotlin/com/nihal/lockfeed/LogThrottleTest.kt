package com.nihal.lockfeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogThrottleTest {
    @Test fun theFirstErrorIsLoggedStraightAway() {
        val t = LogThrottle(60_000)
        assertEquals(0, t.check("poll", now = 1_000))
    }

    @Test fun anErrorOnEveryPollIsLoggedOnceAMinuteWithTheCount() {
        val t = LogThrottle(60_000)
        assertEquals(0, t.check("poll", now = 0))
        // The poll runs every 400 ms: a minute of failures is 149 more, all skipped.
        var now = 400L
        while (now < 60_000) {
            assertNull(t.check("poll", now))
            now += 400
        }
        // A minute after the last line: logged, saying how many were skipped.
        assertEquals(149, t.check("poll", now = 60_000))
        // The count starts again.
        assertNull(t.check("poll", now = 60_400))
        assertEquals(1, t.check("poll", now = 120_000))
    }

    @Test fun eachKindIsThrottledOnItsOwn() {
        val t = LogThrottle(60_000)
        assertEquals(0, t.check("poll", now = 0))
        assertNull(t.check("poll", now = 400))
        // A different error is not hidden by the noisy one.
        assertEquals(0, t.check("cover", now = 800))
        assertNull(t.check("cover", now = 1_200))
        assertEquals(1, t.check("poll", now = 60_000))
        assertEquals(1, t.check("cover", now = 60_800))
    }

    @Test fun anErrorAfterAQuietSpellIsLoggedWithNothingSkipped() {
        val t = LogThrottle(60_000)
        assertEquals(0, t.check("poll", now = 0))
        assertEquals(0, t.check("poll", now = 10 * 60_000L))
    }
}
