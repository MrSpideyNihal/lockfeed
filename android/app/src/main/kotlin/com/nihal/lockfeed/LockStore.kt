package com.nihal.lockfeed

import android.content.Context
import android.content.SharedPreferences
import java.util.Calendar

/**
 * Native source of truth for everything the lock service needs to decide
 * whether an app should be locked. Read on every window change, so keep it cheap.
 */
class LockStore internal constructor(private val prefs: SharedPreferences) {

    @Volatile private var lockedCache: Set<String>? = null

    var lockedApps: Set<String>
        get() = lockedCache ?: (prefs.getStringSet(KEY_LOCKED, emptySet())?.toSet() ?: emptySet()).also { lockedCache = it }
        set(value) {
            lockedCache = value.toSet()
            prefs.edit().putStringSet(KEY_LOCKED, value.toSet()).apply()
        }

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var unlockMinutes: Int
        get() = prefs.getInt(KEY_UNLOCK_MIN, 0)
        set(value) = prefs.edit().putInt(KEY_UNLOCK_MIN, value).apply()

    var scheduleEnabled: Boolean
        get() = prefs.getBoolean(KEY_SCHED_ON, false)
        set(value) = prefs.edit().putBoolean(KEY_SCHED_ON, value).apply()

    /** Minutes from midnight. */
    var scheduleStart: Int
        get() = prefs.getInt(KEY_SCHED_START, 9 * 60)
        set(value) = prefs.edit().putInt(KEY_SCHED_START, value).apply()

    var scheduleEnd: Int
        get() = prefs.getInt(KEY_SCHED_END, 22 * 60)
        set(value) = prefs.edit().putInt(KEY_SCHED_END, value).apply()

    /** Positive nudges per day: 0 = off, 1 = evening summary only, 4 = morning to night. */
    var nudges: Int
        get() = prefs.getInt(KEY_NUDGES, if (prefs.getBoolean(KEY_DAILY, true)) 1 else 0)
        set(value) = prefs.edit().putInt(KEY_NUDGES, value).apply()

    val dailySummary: Boolean get() = nudges > 0

    /** Ultra-strict (Pro): no free pass, two right answers in a row to unlock. */
    var strict: Boolean
        get() = prefs.getBoolean(KEY_STRICT, false)
        set(value) = prefs.edit().putBoolean(KEY_STRICT, value).apply()

    /** Dopamine detox (Pro): every locked app is blocked until this time (epoch ms). */
    var detoxUntil: Long
        get() = prefs.getLong(KEY_DETOX, 0L)
        set(value) = prefs.edit().putLong(KEY_DETOX, value).apply()

    val inDetox: Boolean get() = System.currentTimeMillis() < detoxUntil

    /** Ultra lock (Pro): the detox has no way out. No emergency unlock, and Settings/uninstall are blocked too. */
    var detoxHard: Boolean
        get() = prefs.getBoolean("detox_hard", false)
        set(value) = prefs.edit().putBoolean("detox_hard", value).apply()

    val inUltraLock: Boolean get() = inDetox && detoxHard


    /** Ask again as soon as you leave an unlocked app, even if its time hasn't run out. */
    var relockOnLeave: Boolean
        get() = prefs.getBoolean(KEY_RELOCK, false)
        set(value) = prefs.edit().putBoolean(KEY_RELOCK, value).apply()

    /** Detox blocks the whole phone except essentials (calls, messages, camera, clock, settings). */
    var detoxAll: Boolean
        get() = prefs.getBoolean(KEY_DETOX_ALL, false)
        set(value) = prefs.edit().putBoolean(KEY_DETOX_ALL, value).apply()

    /** Reels/Shorts counter and the small "island" pop-up. */
    var reelsOn: Boolean
        get() = prefs.getBoolean(KEY_REELS, true)
        set(value) = prefs.edit().putBoolean(KEY_REELS, value).apply()

    /** Where the user dragged the counter bubble (-1 = default spot). */
    var pillX: Int
        get() = prefs.getInt(KEY_PILL_X, -1)
        set(value) = prefs.edit().putInt(KEY_PILL_X, value).apply()

    var pillY: Int
        get() = prefs.getInt(KEY_PILL_Y, -1)
        set(value) = prefs.edit().putInt(KEY_PILL_Y, value).apply()

    var islandOn: Boolean
        get() = prefs.getBoolean(KEY_ISLAND, true)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND, value).apply()

    /** A parent PIN is set: Android Settings and the uninstall screen ask for it first. */
    var pinGuard: Boolean
        get() {
            val reset = prefs.getLong("pin_reset_at", 0L)
            // A "lost the PIN and the code" reset ran its 48 hours: the guard is off.
            if (reset > 0 && System.currentTimeMillis() >= reset) return false
            return prefs.getBoolean(KEY_PIN_GUARD, false)
        }
        set(value) = prefs.edit().putBoolean(KEY_PIN_GUARD, value).remove("pin_reset_at").apply()

    /** When a pending PIN reset takes effect (0 = none). */
    var pinResetAt: Long
        get() = prefs.getLong("pin_reset_at", 0L)
        set(value) = prefs.edit().putLong("pin_reset_at", value).apply()

    /**
     * The app currently open after a correct answer: it ends when another app or the home screen
     * comes to the front. [sessionUntil] is 0 for "until you leave", or the time the usage window
     * runs out. Saved, so Android restarting the lock service doesn't ask again mid-visit (kept for
     * 5 minutes).
     */
    @Volatile var sessionPkg: String? =
        if (System.currentTimeMillis() - prefs.getLong("session_at", 0L) < 5 * 60_000L) prefs.getString("session_pkg", null) else null
        private set
    @Volatile private var sessionUntil = if (sessionPkg != null) prefs.getLong("session_until", 0L) else 0L

    private fun saveSession() {
        prefs.edit()
            .putString("session_pkg", sessionPkg)
            .putLong("session_until", sessionUntil)
            .putLong("session_at", System.currentTimeMillis())
            .apply()
    }

    fun unlockedUntil(pkg: String): Long = prefs.getLong(KEY_UNTIL + pkg, 0L)

    /** End of the current unlock for [pkg] (0 = none, Long.MAX for "until you leave"). */
    fun unlockEnds(pkg: String): Long {
        if (pkg == sessionPkg) return if (sessionUntil == 0L) Long.MAX_VALUE else sessionUntil
        return unlockedUntil(pkg)
    }

    fun grantUnlock(pkg: String, minutes: Int) {
        sessionPkg = pkg
        if (minutes <= 0) {
            sessionUntil = 0L
            prefs.edit().remove(KEY_UNTIL + pkg).apply()
            saveSession()
            return
        }
        val until = System.currentTimeMillis() + minutes * 60_000L
        sessionUntil = until
        prefs.edit().putLong(KEY_UNTIL + pkg, until).apply()
        saveSession()
    }

    /** Called when [pkg] is now in front; leaving an unlocked app may end its unlock. */
    fun onForeground(pkg: String) {
        val prev = sessionPkg ?: return
        if (prev == pkg) return
        sessionPkg = null
        sessionUntil = 0L
        saveSession()
        if (relockOnLeave) prefs.edit().remove(KEY_UNTIL + prev).apply()
    }

    fun revokeAll() {
        sessionPkg = null
        sessionUntil = 0L
        saveSession()
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(KEY_UNTIL) }.forEach { editor.remove(it) }
        editor.apply()
    }

    fun isWithinSchedule(now: Calendar = Calendar.getInstance()): Boolean {
        if (!scheduleEnabled) return true
        val m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return inWindow(m, scheduleStart, scheduleEnd)
    }

    /** True when [pkg] should currently be guarded by a quiz. The rules live in [NeedsQuiz]. */
    fun needsQuiz(pkg: String, essentials: Set<String> = emptySet()): Boolean {
        val now = System.currentTimeMillis()
        val detoxFlags = NeedsQuiz.readUltraLockThenDetox({ inUltraLock }, { inDetox })
        return NeedsQuiz.decide(
            NeedsQuiz.Input(
                pkg = pkg,
                nowMs = now,
                essentials = essentials,
                lockedApps = lockedApps,
                enabled = enabled,
                inDetox = detoxFlags.inDetox,
                inUltraLock = detoxFlags.inUltraLock,
                detoxAll = detoxAll,
                pinGuard = pinGuard,
                sessionPkg = sessionPkg,
                sessionUntilMs = sessionUntil,
                limitReached = { limitReached(pkg) },
                withinSchedule = { isWithinSchedule() },
                unlockedUntil = { unlockedUntil(pkg) },
            ),
        )
    }

    // ── Daily time limits per app (Pro) ──

    @Volatile private var limitsCache: Map<String, Int>? = null

    /** pkg -> minutes allowed per day. Empty for free users (Dart only sends limits while Pro is on). */
    var limits: Map<String, Int>
        get() = limitsCache ?: run {
            val obj = try { org.json.JSONObject(prefs.getString("app_limits", "{}") ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
            val m = HashMap<String, Int>()
            obj.keys().forEach { k -> obj.optInt(k).takeIf { it > 0 }?.let { m[k] = it } }
            m.also { limitsCache = it }
        }
        set(value) {
            limitsCache = value.filterValues { it > 0 }
            prefs.edit().putString("app_limits", org.json.JSONObject(limitsCache!!).toString()).apply()
        }

    /** Extra minutes earned today (parent PIN or the hard challenge) on top of the limit. */
    fun limitExtra(pkg: String): Int {
        val obj = try { org.json.JSONObject(prefs.getString("limit_extra_" + dayKey(), "{}") ?: "{}") } catch (_: Exception) { return 0 }
        return obj.optInt(pkg)
    }

    fun addLimitExtra(pkg: String, minutes: Int) {
        val key = "limit_extra_" + dayKey()
        val obj = try { org.json.JSONObject(prefs.getString(key, "{}") ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
        obj.put(pkg, obj.optInt(pkg) + minutes)
        val editor = prefs.edit().putString(key, obj.toString())
        prefs.all.keys.filter { it.startsWith("limit_extra_") && it != key }.forEach { editor.remove(it) }
        editor.apply()
    }

    /** The locked app being timed right now (not yet saved by [addUsage]) and since when (elapsedRealtime). */
    @Volatile var livePkg: String? = null
    @Volatile var liveSince = 0L

    @Volatile private var usageDay = ""
    @Volatile private var usageToday: Map<String, Long> = emptyMap()

    /** Time in [pkg] today, including the session that's still running. */
    fun usedTodayMs(pkg: String): Long {
        val day = dayKey()
        if (day != usageDay) {
            usageDay = day
            usageToday = (usage(1)[day] ?: emptyMap()).mapValues { it.value[0] }
        }
        val live = if (pkg == livePkg && liveSince > 0) android.os.SystemClock.elapsedRealtime() - liveSince else 0L
        return (usageToday[pkg] ?: 0L) + live
    }

    fun limitReached(pkg: String): Boolean {
        val l = limits[pkg] ?: return false
        return usedTodayMs(pkg) >= (l + limitExtra(pkg)) * 60_000L
    }

    fun limitInfo(pkg: String): Map<String, Any> = mapOf(
        "limit" to (limits[pkg] ?: 0),
        "extra" to limitExtra(pkg),
        "usedMin" to (usedTodayMs(pkg) / 60_000L).toInt(),
        "reached" to limitReached(pkg),
    )

    // ── Buddy: time in scroll apps today and how he talks ──

    /** 0 kind (default), 1 roast, 2 off. See [BuddyLines]. */
    var buddyTone: Int
        get() = prefs.getInt("buddy_tone", BuddyLines.TONE_KIND)
        set(value) = prefs.edit().putInt("buddy_tone", value).apply()

    fun addScroll(ms: Long) {
        if (ms <= 0) return
        val key = "scroll_" + dayKey()
        val editor = prefs.edit().putLong(key, prefs.getLong(key, 0L) + ms.coerceAtMost(60_000L))
        prefs.all.keys.filter { it.startsWith("scroll_") && it.removePrefix("scroll_") < dayKey(System.currentTimeMillis() - 42L * 86_400_000L) }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun scrollMinutesToday(): Int = (prefs.getLong("scroll_" + dayKey(), 0L) / 60_000L).toInt()

    /** Highest Buddy time milestone (minutes) already announced today. */
    fun timeMilestoneDone(): Int {
        val parts = (prefs.getString("time_milestone", "") ?: "").split(":")
        return if (parts.size == 2 && parts[0] == dayKey()) parts[1].toIntOrNull() ?: 0 else 0
    }

    fun setTimeMilestoneDone(m: Int) = prefs.edit().putString("time_milestone", "${dayKey()}:$m").apply()

    // ── Reels & Shorts counter (estimated, stored per day per app) ──

    @Synchronized
    /** Adds [amount] to the hour-of-day bucket (0..23) for the day containing [atMs]. */
    private fun bumpHour(prefix: String, amount: Long, atMs: Long) {
        val key = prefix + dayKey(atMs)
        val arr = try { org.json.JSONArray(prefs.getString(key, null)) } catch (_: Exception) { org.json.JSONArray() }
        while (arr.length() < 24) arr.put(0L)
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = atMs }
        val h = cal.get(java.util.Calendar.HOUR_OF_DAY)
        arr.put(h, arr.optLong(h) + amount)
        val editor = prefs.edit().putString(key, arr.toString())
        val cutoff = dayKey(System.currentTimeMillis() - 42L * 86_400_000L)
        prefs.all.keys.filter { it.startsWith(prefix) && it.removePrefix(prefix) < cutoff }.forEach { editor.remove(it) }
        editor.apply()
    }

    /** day -> 24 hourly values for the last [days] days. kind = "reels" (count) or "usage" (minutes). */
    fun hours(kind: String, days: Int): Map<String, List<Int>> {
        val prefix = if (kind == "usage") KEY_USAGE_HOURS else KEY_REEL_HOURS
        val div = if (kind == "usage") 60_000L else 1L
        val out = LinkedHashMap<String, List<Int>>()
        for (i in days - 1 downTo 0) {
            val d = dayKey(System.currentTimeMillis() - i * 86_400_000L)
            val arr = try { org.json.JSONArray(prefs.getString(prefix + d, null)) } catch (_: Exception) { null }
            out[d] = List(24) { h -> ((arr?.optLong(h) ?: 0L) / div).toInt() }
        }
        return out
    }

    fun addReel(pkg: String, n: Int = 1) {
        bumpHour(KEY_REEL_HOURS, n.toLong(), System.currentTimeMillis())
        val key = KEY_REELS_DAY + dayKey()
        val obj = try { org.json.JSONObject(prefs.getString(key, "{}") ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
        obj.put(pkg, obj.optInt(pkg) + n)
        val editor = prefs.edit().putString(key, obj.toString())
        val cutoff = dayKey(System.currentTimeMillis() - 42L * 86_400_000L)
        prefs.all.keys.filter { it.startsWith(KEY_REELS_DAY) && it.removePrefix(KEY_REELS_DAY) < cutoff }.forEach { editor.remove(it) }
        editor.apply()
    }

    private var seenWrittenAt = 0L

    /** A reels-style list was seen (for the Settings "counter check"). Written at most every 5 s. */
    fun noteReelSeen(pkg: String) {
        val now = System.currentTimeMillis()
        if (now - seenWrittenAt < 5000) return
        seenWrittenAt = now
        prefs.edit().putLong(KEY_REEL_SEEN_AT, now).putString(KEY_REEL_SEEN_PKG, pkg).apply()
    }

    fun noteReelCounted(pkg: String, tier: String = "exact") {
        prefs.edit().putLong(KEY_REEL_COUNTED_AT, System.currentTimeMillis()).putString(KEY_REEL_SEEN_PKG, pkg)
            .putString(KEY_REEL_TIER, tier).apply()
    }

    fun reelStatus(): Map<String, Any?> = mapOf(
        "seenAt" to prefs.getLong(KEY_REEL_SEEN_AT, 0L),
        "countedAt" to prefs.getLong(KEY_REEL_COUNTED_AT, 0L),
        "pkg" to prefs.getString(KEY_REEL_SEEN_PKG, null),
        "tier" to prefs.getString(KEY_REEL_TIER, null),
        "today" to reelsToday(),
    )

    /** This phone blocked the quiz screen once, so the quiz runs in an overlay window instead. */
    var overlayGate: Boolean
        get() = prefs.getBoolean("overlay_gate", false)
        set(value) = prefs.edit().putBoolean("overlay_gate", value).apply()

    /** The overlay quiz never drew on this phone (seen on Samsung Exynos): don't use it again. */
    var overlayBroken: Boolean
        get() = prefs.getBoolean("overlay_broken", false)
        set(value) = prefs.edit().putBoolean("overlay_broken", value).apply()

    /**
     * When LockFeed was opened and found the lock not running although it was set up: the phone had stopped it
     * and nothing could restart it. 0 = not since the user last saw the warning.
     */
    /** The lock service has run at least once, so "not running" later means something stopped it. */
    var serviceEverStarted: Boolean
        get() = prefs.getBoolean("service_ever_started", false)
        set(value) = prefs.edit().putBoolean("service_ever_started", value).apply()

    var lockWasOffAt: Long
        get() = prefs.getLong("lock_was_off_at", 0L)
        set(value) = prefs.edit().putLong("lock_was_off_at", value).apply()

    /** Quiz screens in a row that didn't appear in time. Two in a row switch to the overlay (one slow start doesn't). */
    var gateMisses: Int
        get() = prefs.getInt("gate_misses", 0)
        set(value) = prefs.edit().putInt("gate_misses", value).apply()

    /** Overlay quizzes in a row that never drew. Two in a row mark the overlay broken. */
    var overlayMisses: Int
        get() = prefs.getInt("overlay_misses", 0)
        set(value) = prefs.edit().putInt("overlay_misses", value).apply()

    /** When [overlayGate] was switched on; after two days the normal quiz screen is tried again. */
    var overlayGateAt: Long
        get() = prefs.getLong("overlay_gate_at", 0L)
        set(value) = prefs.edit().putLong("overlay_gate_at", value).apply()

    /** App version that last decided [overlayGate]; a new version tries the normal quiz screen again. */
    var overlayGateVersion: Long
        get() = prefs.getLong("overlay_gate_ver", 0L)
        set(value) = prefs.edit().putLong("overlay_gate_ver", value).apply()

    /** Highest reel milestone already announced today (resets each day). */
    fun milestoneDone(): Int {
        val v = prefs.getString("milestone_done", "") ?: ""
        val parts = v.split(":")
        return if (parts.size == 2 && parts[0] == dayKey()) parts[1].toIntOrNull() ?: 0 else 0
    }

    fun setMilestoneDone(m: Int) {
        prefs.edit().putString("milestone_done", "${dayKey()}:$m").apply()
    }

    fun reelsToday(): Int {
        val obj = try { org.json.JSONObject(prefs.getString(KEY_REELS_DAY + dayKey(), "{}") ?: "{}") } catch (_: Exception) { return 0 }
        var n = 0
        obj.keys().forEach { n += obj.optInt(it) }
        return n
    }

    /** day -> {pkg -> count} for the last [days] days. */
    fun reels(days: Int): Map<String, Map<String, Int>> {
        val out = LinkedHashMap<String, Map<String, Int>>()
        for (i in days - 1 downTo 0) {
            val d = dayKey(System.currentTimeMillis() - i * 86_400_000L)
            val obj = try { org.json.JSONObject(prefs.getString(KEY_REELS_DAY + d, "{}") ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
            val m = HashMap<String, Int>()
            obj.keys().forEach { m[it] = obj.optInt(it) }
            out[d] = m
        }
        return out
    }

    // ── Usage: time and opens per locked app per day (no screen content, just foreground app) ──

    private fun dayKey(t: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance().apply { timeInMillis = t }
        return "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    @Synchronized
    fun addUsage(pkg: String, ms: Long, open: Boolean) {
        if (ms <= 0 && !open) return
        if (ms > 0) {
            val capped = ms.coerceAtMost(6 * 3_600_000L)
            // Attribute the session to the hour it was mostly in.
            bumpHour(KEY_USAGE_HOURS, capped, System.currentTimeMillis() - capped / 2)
        }
        usageDay = "" // the cached "today" totals for daily limits are out of date now
        val key = KEY_USAGE + dayKey()
        val obj = try { org.json.JSONObject(prefs.getString(key, "{}") ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
        val arr = obj.optJSONArray(pkg) ?: org.json.JSONArray().put(0L).put(0)
        arr.put(0, arr.optLong(0) + ms.coerceAtMost(6 * 3_600_000L))
        if (open) arr.put(1, arr.optInt(1) + 1)
        obj.put(pkg, arr)
        val editor = prefs.edit().putString(key, obj.toString())
        // Keep ~6 weeks.
        val cutoff = dayKey(System.currentTimeMillis() - 42L * 86_400_000L)
        prefs.all.keys.filter { it.startsWith(KEY_USAGE) && it.removePrefix(KEY_USAGE) < cutoff }.forEach { editor.remove(it) }
        editor.apply()
    }

    /** day -> {pkg -> [ms, opens]} for the last [days] days. */
    fun usage(days: Int): Map<String, Map<String, List<Long>>> {
        val out = LinkedHashMap<String, Map<String, List<Long>>>()
        for (i in days - 1 downTo 0) {
            val d = dayKey(System.currentTimeMillis() - i * 86_400_000L)
            val obj = try { org.json.JSONObject(prefs.getString(KEY_USAGE + d, "{}") ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
            val m = HashMap<String, List<Long>>()
            obj.keys().forEach { k ->
                val a = obj.getJSONArray(k)
                m[k] = listOf(a.optLong(0), a.optLong(1))
            }
            out[d] = m
        }
        return out
    }

    companion object {
        /** Is minute-of-day [m] inside [start, end)? Wraps past midnight (22:00-07:00); start == end is all day. */
        fun inWindow(m: Int, start: Int, end: Int): Boolean =
            if (start == end) true else if (start < end) m in start until end else m >= start || m < end

        private const val KEY_LOCKED = "locked_apps"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_UNLOCK_MIN = "unlock_minutes"
        private const val KEY_SCHED_ON = "schedule_enabled"
        private const val KEY_SCHED_START = "schedule_start"
        private const val KEY_SCHED_END = "schedule_end"
        private const val KEY_UNTIL = "until_"
        private const val KEY_DAILY = "daily_summary"
        private const val KEY_NUDGES = "nudges"
        private const val KEY_STRICT = "strict"
        private const val KEY_DETOX = "detox_until"
        private const val KEY_USAGE = "usage_"
        private const val KEY_RELOCK = "relock_on_leave"
        private const val KEY_DETOX_ALL = "detox_all"
        private const val KEY_REELS = "reels_on"
        private const val KEY_ISLAND = "island_on"
        private const val KEY_PIN_GUARD = "pin_guard"

        /** Android Settings and the uninstall screens (the gate shows a PIN pad for these). */
        val PIN_GUARDED = setOf(
            "com.android.settings",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.miui.packageinstaller",
            "com.android.vending", // the Play Store can uninstall LockFeed too
        )
        private const val KEY_PILL_X = "pill_x"
        private const val KEY_PILL_Y = "pill_y"
        private const val KEY_REELS_DAY = "reels_"
        private const val KEY_REEL_HOURS = "reelh_"
        private const val KEY_USAGE_HOURS = "usageh_"
        private const val KEY_REEL_SEEN_AT = "reel_seen_at"
        private const val KEY_REEL_COUNTED_AT = "reel_counted_at"
        private const val KEY_REEL_SEEN_PKG = "reel_seen_pkg"
        private const val KEY_REEL_TIER = "reel_tier"

        @Volatile private var instance: LockStore? = null

        fun get(context: Context): LockStore =
            instance ?: synchronized(this) {
                instance ?: LockStore(
                    context.applicationContext.getSharedPreferences("lockfeed_native", Context.MODE_PRIVATE),
                ).also { instance = it }
            }
    }
}
