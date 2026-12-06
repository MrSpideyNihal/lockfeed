package com.nihal.lockfeed

import android.os.SystemClock
import android.util.Log

/**
 * Best-effort calls where failure is expected and harmless: removing a window that's already gone, unregistering
 * twice, a toast during shutdown. The failure is logged at debug level instead of being swallowed silently.
 */
internal inline fun quietly(what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        Log.d("LockFeed", "$what: ${e.javaClass.simpleName}: ${e.message}")
    }
}

/** Like [quietly], for Flutter engine calls that can also throw errors (not only exceptions) while detaching. */
internal inline fun quietlyAny(what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        Log.d("LockFeed", "$what: ${e.javaClass.simpleName}: ${e.message}")
    }
}

private val lockErrors = LogThrottle()

/**
 * An error in the lock itself, which keeps going without it: the notification can still say the lock is on
 * while it isn't working. Unlike [quietly] this is not expected, so it is a warning with the stack trace. Some
 * of these come back on every poll, so each kind ([what]) is logged at most once a minute.
 * Read them with `adb logcat LockFeed:W *:S`.
 */
internal fun lockError(what: String, e: Throwable) {
    val skipped = lockErrors.check(what, SystemClock.elapsedRealtime()) ?: return
    val more = if (skipped > 0) " ($skipped more since the last one)" else ""
    Log.w("LockFeed", "Lock error: $what failed$more", e)
}
