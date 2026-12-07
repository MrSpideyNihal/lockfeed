package com.nihal.lockfeed

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

/**
 * The lock, without an Accessibility service. Google Pay (India) blocks payments while any app it doesn't trust
 * has Accessibility on, so LockFeed watches which app is in front through Usage access and opens the quiz with
 * the "Display over other apps" permission (which also lets it start a screen from the background).
 *
 * It also tracks time and opens in locked apps, shows Buddy's counter over Instagram/YouTube and, unless the
 * optional exact counter (LockService, Accessibility) is on, estimates Reels/Shorts from the time spent there.
 * Runs as a foreground service with a quiet notification so Android keeps it alive.
 */
class UsageLockService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: LockStore
    private lateinit var usm: UsageStatsManager
    private lateinit var island: IslandOverlay
    private lateinit var blocker: BlockOverlay

    /** The usage events each poll reads: wide enough for late ones, and each launch acted on once. */
    private val window = UsageWindow()
    @Volatile private var front: String? = null
    /** Main thread only. The event time of the resume that brought [front] in, or 0 when it came without one. */
    private var frontResumeAt = 0L
    private var gatePkg: String? = null
    private var gateAt = 0L
    /** Main thread only. */
    private val leave = LeaveDetector()
    private var gateSeenAt = 0L
    private var trackedPkg: String? = null
    private var trackedSince = 0L
    private var trackedDay = 0
    /** The quiz overlay is covering [trackedPkg], so the stretch since [trackedSince] is not app use. */
    private var quizCovered = false
    private var screenOffAt = 0L
    @Volatile private var screenOn = true
    private var reelSince = 0L
    private var lastReelWall = 0L
    private var scrollTickAt = 0L
    private var scrollPending = 0L

    @Volatile private var ignored: Set<String> = BASE_IGNORED
    /** Launchers; one of them also shows Recents. */
    @Volatile private var homes: Set<String> = emptySet()
    /** Main thread only. */
    private val peek = RecentsPeek()
    private var essentials: Set<String> = emptySet()
    private var launchable: Set<String> = emptySet()
    private var neverLock: Set<String> = emptySet()

    /**
     * The usage query (a call into the system, every 400 ms) runs on its own thread so it never janks the UI or the
     * quiz on cheap phones; what to do with the answer (overlays, the quiz) runs on the main thread.
     */
    private val pollThread = android.os.HandlerThread("lockfeed-poll").apply { start() }
    private val pollHandler = Handler(pollThread.looper)

    private val tick = object : Runnable {
        override fun run() {
            if (screenOn) {
                val res = try { newestApp() } catch (e: Exception) { lockError("Reading usage events", e); null }
                handler.post {
                    try {
                        if (res != null) {
                            // The clock moved: the visit so far is stamped on the old one and cannot be judged.
                            if (res.beganAgain) leave.reset()
                            onPolled(res)
                            // Only once the main thread has applied it: if that threw, the event has to come
                            // back on the next poll instead of being spent on a poll that changed nothing.
                            window.take(res.newestAt, res.gen)
                        }
                    } catch (e: Exception) {
                        lockError("Acting on the poll", e)
                    }
                }
            }
            pollHandler.postDelayed(this, POLL_MS)
        }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    peek.reset()
                    screenOffAt = SystemClock.elapsedRealtime()
                    flushScroll()
                    endTracking()
                    island.dismiss(immediate = true)
                    blocker.dismiss()
                    gatePkg = null
                    front = null
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    val off = screenOffAt
                    screenOffAt = 0L
                    // Phone put down for a while: an unlock shouldn't still be running when it's picked up again.
                    if (off > 0 && SystemClock.elapsedRealtime() - off >= RELOCK_AFTER_IDLE_MS) store.revokeAll()
                    // Look again from a little before now, so the app shown after unlocking is noticed.
                    window.restart()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = LockStore.get(this)
        usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        island = IslandOverlay(this)
        blocker = BlockOverlay(
            this,
            onBroken = { pkg -> if (front == pkg && needsQuiz(pkg)) LockActivity.show(this, pkg) },
            onCoverChanged = { noteUsage(SystemClock.elapsedRealtime(), force = false) },
        )
        startInForeground()
        store.serviceEverStarted = true
        // A new app version tries the normal quiz screen again (one slow start must not stick for ever).
        val version = try {
            val info = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        } catch (_: Exception) { 0L }
        if (store.overlayGateVersion != version) {
            store.overlayGate = false
            store.overlayBroken = false
            store.overlayGateVersion = version
        }
        refreshApps()
        window.restart()
        val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, f, RECEIVER_NOT_EXPORTED) else registerReceiver(screen, f)
        pollHandler.post(tick)
        handler.post { LockEngine.ensure(applicationContext) }
        DailySummary.schedule(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        pollHandler.removeCallbacksAndMessages(null)
        pollThread.quitSafely()
        handler.removeCallbacksAndMessages(null)
        quietly("unregisterReceiver") { unregisterReceiver(screen) }
        endTracking()
        if (::island.isInitialized) island.dismiss(immediate = true)
        if (::blocker.isInitialized) blocker.dismiss()
        if (instance === this) instance = null
        super.onDestroy()
    }


    // ── Which app is in front ──

    /** On the poll thread: the newest app that came to the front since the last look (pop-ups ignored). */
    private class Poll(
        val newest: String?, val newestAt: Long, val frontEvents: List<LeaveDetector.Event>,
        val pauses: Map<String, Long>, val homeLeft: Boolean,
        /** Which window generation this poll came from, and whether that window began again on a new clock. */
        val gen: Int, val beganAgain: Boolean,
    )

    private fun newestApp(): Poll {
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(window.start(now), now)
        val gen = window.gen
        val e = UsageEvents.Event()
        var newest: String? = null
        var newestAt = 0L
        val pauses = HashMap<String, Long>()
        var homeLeft = false
        val h = homes
        // The front app's own screen events: leaving it with no other app taking over (Recents, the app switcher)
        // ends an "until you leave" unlock too. See LeaveDetector.
        val f = front
        val frontEvents = ArrayList<LeaveDetector.Event>()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val resumed = e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                (Build.VERSION.SDK_INT >= 29 && e.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
            // Only a resume newer than the newest one already acted on: the window is wide, so every poll
            // re-reads the last few seconds, and a batch can come back out of order. See UsageWindow.
            if (resumed && e.packageName !in ignored && window.isNews(e.timeStamp) && e.timeStamp >= newestAt) {
                newest = e.packageName
                newestAt = e.timeStamp
            }
            if (Build.VERSION.SDK_INT >= 29 && (e.eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                    e.eventType == UsageEvents.Event.ACTIVITY_STOPPED)
            ) {
                val p = e.packageName
                // The map is always filled: a launcher that resumes after this pause has to be recognised as one
                // that came up and went away inside the batch, even when the pause itself was read before.
                if (e.timeStamp > (pauses[p] ?: 0L)) pauses[p] = e.timeStamp
                // The recents peek reads "a launcher paused" as the user coming back, so a launcher pause is
                // reported once and never again: a re-read must not look like a second exit. See UsageWindow.
                if (p in h && window.isNewsPause(p, e.timeStamp)) {
                    homeLeft = true
                    window.takePause(p, e.timeStamp)
                }
            }
            if (e.packageName == f && Build.VERSION.SDK_INT >= 29) {
                val stopped = e.eventType == UsageEvents.Event.ACTIVITY_STOPPED
                if (resumed || stopped) frontEvents.add(LeaveDetector.Event(e.className ?: "", resumed, e.timeStamp))
            }
        }
        // A launcher that came up and went away within this batch (a quick look at Recents): nothing new is in
        // front. A launcher that paused before another app resumed is just the normal hand-over.
        val n = newest
        if (window.cameUpAndWentAgain(n, newestAt, pauses, h)) newest = null
        else if (newest != null) homeLeft = false
        // The resume watermark moves on the main thread, once the poll has been applied. See tick.
        return Poll(newest, newestAt, frontEvents, pauses, homeLeft, gen, window.beganAgain)
    }

    /** On the main thread. */
    private fun onPolled(poll: Poll) {
        tickScroll()
        val back = peek.update(poll.newest, poll.newestAt, front, homes, poll.pauses, poll.homeLeft)
        val pkg = back ?: poll.newest
        if (back == null && leave.update(pkg, front, packageName, poll.frontEvents, System.currentTimeMillis(), frontResumeAt)) {
            // Left through Recents or similar: end the visit, so coming back asks again where it should.
            store.onForeground("")
            flushScroll()
            endTracking()
            island.dismiss()
            front = null
            return
        }
        if (pkg != null && pkg != front) {
            // The resume that brought this app in, so the leave check can tell the app's own screens from the
            // history before it. A Recents return has no resume of its own, so it gets 0 and the check falls
            // back to the overlap the poll used to read.
            frontResumeAt = if (back == null) poll.newestAt else 0L
            onFront(pkg)
        } else {
            front?.let { stillOpen(it) }
        }
    }

    private fun onFront(pkg: String) {
        track(pkg)
        val was = front
        front = pkg
        if (pkg == packageName) {
            gateSeenAt = SystemClock.elapsedRealtime()
            island.dismiss()
            return
        }
        // The first Reel counts a few seconds after opening, then one per ESTIMATE_MS.
        if (was != pkg) reelSince = SystemClock.elapsedRealtime() - ESTIMATE_MS + FIRST_REEL_MS
        store.onForeground(pkg)
        if (blocker.pkg != null && blocker.pkg != pkg) blocker.dismiss()
        // Left and came back: ask again straight away (the 2.5 s guard is only for one launch reporting twice).
        if (was != pkg && was != packageName) gatePkg = null
        if (needsQuiz(pkg)) gate(pkg) else gatePkg = null
        if (was != pkg) {
            flushScroll()
            if (pkg in REEL_APPS && !needsQuiz(pkg)) showBuddy()
            else island.dismiss()
        }
    }

    /** The same app is still in front: an unlock may have run out, and the Reels estimate ticks. */
    private fun stillOpen(pkg: String) {
        if (pkg == packageName) return
        if (needsQuiz(pkg)) gate(pkg)
        // The overlay covers the app without a new app in front, so the visit has to be cut here.
        saveRunningSession()
        if (needsQuiz(pkg)) return
        estimateReels(pkg)
        // Keep Buddy on screen and his minutes current (show() does nothing when nothing changed).
        if (pkg in REEL_APPS) showBuddy()
        buddyMilestone(pkg)
    }

    private fun needsQuiz(pkg: String) =
        pkg !in neverLock && store.needsQuiz(pkg, if (pkg in launchable) essentials else setOf(pkg))

    private fun gate(pkg: String) {
        val t = SystemClock.elapsedRealtime()
        if (pkg == gatePkg && t - gateAt < 2_500) return
        gatePkg = pkg
        gateAt = t
        island.dismiss(immediate = true)
        if (store.overlayGate && System.currentTimeMillis() - store.overlayGateAt > 2 * 24 * 3_600_000L) {
            // Retry the normal quiz screen now and then: the slow start that switched it off may be long gone.
            store.overlayGate = false
            store.gateMisses = 1
        }
        if (store.overlayGate && !store.overlayBroken) {
            blocker.show(pkg, LockActivity.labelFor(this, pkg))
            saveRunningSession()
            return
        }
        try {
            LockActivity.show(this, pkg)
        } catch (_: Throwable) {
        }
        // Some phones block screens started from the background: cover the app ourselves if the quiz didn't appear.
        handler.postDelayed({
            if (gateSeenAt < t && front == pkg && needsQuiz(pkg)) {
                if (store.overlayBroken) {
                    blocker.showNative(pkg, LockActivity.labelFor(this, pkg))
                } else {
                    // Cover the app this time; only switch to the overlay for good after two misses in a row.
                    val misses = store.gateMisses + 1
                    store.gateMisses = misses
                    if (misses >= 2) {
                        store.overlayGate = true
                        store.overlayGateAt = System.currentTimeMillis()
                    }
                    blocker.show(pkg, LockActivity.labelFor(this, pkg))
                }
                // The show happens 2.5 s after the poll. Cut the visit now, not on the next one.
                saveRunningSession()
            }
        }, 2_500)
    }

    // ── Time and opens in locked apps ──

    private fun track(pkg: String) {
        if (pkg == trackedPkg) return
        val now = SystemClock.elapsedRealtime()
        val previous = front
        noteUsage(now, force = true)
        trackedPkg = null
        quizCovered = false
        store.livePkg = null
        if (pkg in store.lockedApps) {
            trackedPkg = pkg
            trackedSince = now
            trackedDay = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
            if (previous != packageName) store.addUsage(pkg, 0, open = true)
            store.liveSince = now
            store.livePkg = pkg
        }
    }

    /** Saves time in the open locked app once a minute, so a killed process or midnight doesn't lose it. */
    private fun saveRunningSession() {
        val dayChanged = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR) != trackedDay
        noteUsage(SystemClock.elapsedRealtime(), force = dayChanged)
    }

    /**
     * Records the unsaved stretch of [trackedPkg]. Time under a quiz overlay that has actually drawn does
     * not count, and it is not added later when that overlay closes. While it is up, the live total used
     * for daily limits is paused too. A window that was only added, or the plain native cover, does not
     * pause this.
     */
    private fun noteUsage(now: Long, force: Boolean) {
        val pkg = trackedPkg ?: return
        val split = UsageVisit.step(
            UsageVisit.State(trackedSince, quizCovered),
            now,
            quizCovering(),
            force,
            60_000L,
        )
        if (split.countedMs > 0) store.addUsage(pkg, split.countedMs, open = false)
        val moved = split.state.since != trackedSince || split.state.covered != quizCovered
        trackedSince = split.state.since
        quizCovered = split.state.covered
        if (quizCovered) {
            store.livePkg = null
        } else if (moved) {
            store.livePkg = pkg
            store.liveSince = trackedSince
        }
        if (moved) trackedDay = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
    }

    /**
     * True only after the Flutter quiz has drawn over the tracked app. Owning the window is not enough:
     * the system can keep the app on screen. The plain native cover has no frame, so it does not pause
     * the visit either.
     */
    private fun quizCovering(): Boolean {
        if (!::blocker.isInitialized) return false
        val pkg = trackedPkg ?: return false
        return UsageVisit.overlayDrawnOver(blocker.pkg, pkg, blocker.drawn)
    }

    private fun endTracking() {
        noteUsage(SystemClock.elapsedRealtime(), force = true)
        trackedPkg = null
        quizCovered = false
        store.livePkg = null
    }

    // ── Buddy: time in scroll apps today, and the Reels estimate for Stats ──

    /** Adds the time since the last poll while Instagram/YouTube (not behind the quiz) is in front. */
    private fun tickScroll() {
        val now = SystemClock.elapsedRealtime()
        val pkg = front
        if (screenOn && pkg != null && pkg in REEL_APPS && blocker.pkg != pkg && !needsQuiz(pkg) && scrollTickAt > 0) {
            scrollPending += (now - scrollTickAt).coerceAtMost(2_000L)
            if (scrollPending >= 15_000L) flushScroll()
        }
        scrollTickAt = now
    }

    private fun flushScroll() {
        store.addScroll(scrollPending)
        scrollPending = 0L
    }

    private fun scrollMinutes() = store.scrollMinutesToday() + (scrollPending / 60_000L).toInt()

    /**
     * Buddy stays on screen with today's minutes for as long as a scroll app is open (users read a bubble that
     * vanished after a few seconds as "Buddy stopped working"). He can be dragged out of the way, and turned off
     * in Settings. Landscape (full-screen video) hides him.
     */
    private fun showBuddy() {
        val portrait = resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        if (!store.reelsOn || !store.islandOn || !portrait || blocker.pkg == front) {
            island.dismiss()
            return
        }
        island.show(scrollMinutes(), false, minutes = true)
    }

    private fun updateIsland() {
        val pkg = front
        if (pkg == null || pkg !in REEL_APPS || needsQuiz(pkg)) island.dismiss() else showBuddy()
    }

    /** Buddy speaks up at 10, 20, 30, 45, 60 ... minutes of scrolling today. */
    private fun buddyMilestone(pkg: String) {
        if (pkg !in REEL_APPS || !store.reelsOn) return
        val mins = scrollMinutes()
        val m = BuddyLines.crossed(mins, store.timeMilestoneDone()) ?: return
        if (mins - m > 15) { // opened the app long after: don't announce an old milestone
            store.setTimeMilestoneDone(m)
            return
        }
        val tone = store.buddyTone
        val flutter = getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        val exam = flutter.getString("flutter.exam_id", null)
        val kid = (flutter.all["flutter.kid_apps"]?.toString() ?: "").contains(pkg)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (tone != BuddyLines.TONE_OFF && store.islandOn) {
            showBuddy()
            if (!island.visible) return // landscape or hidden: say it once he's back
            island.cloud(BuddyLines.line(m, tone, hour, exam, kid))
        }
        store.setTimeMilestoneDone(m)
        if (BuddyLines.notifies(m) && !kid) ReelAlerts.postTime(this, m, exam)
    }

    /**
     * Without screen access, a Reel or Short can't be seen: one is counted for every [ESTIMATE_MS] spent in
     * Instagram or YouTube. Only kept for the Stats history now; Buddy shows time.
     */
    private fun estimateReels(pkg: String) {
        if (pkg !in REEL_APPS || !store.reelsOn) return
        val now = SystemClock.elapsedRealtime()
        if (now - reelSince < ESTIMATE_MS) return
        reelSince = now
        lastReelWall = System.currentTimeMillis()
        store.addReel(pkg)
        store.noteReelCounted(pkg, "time")
    }

    val foregroundPackage: String? get() = front

    fun onConfigChanged() {
        refreshApps()
        updateIsland()
    }

    // ── Setup ──

    private fun refreshApps() {
        val ign = BASE_IGNORED.toMutableSet()
        try {
            // Keyboards pop up over apps too.
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.enabledInputMethodList.forEach { ign.add(it.packageName) }
        } catch (_: Exception) {
        }
        ignored = ign
        homes = try {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .map { it.activityInfo.packageName }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
        launchable = try {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
        essentials = computeEssentials()
        neverLock = NativeBridge.neverLockable(this)
    }

    /** Apps that stay usable during a whole-phone detox. */
    private fun computeEssentials(): Set<String> {
        val pm = packageManager
        val set = mutableSetOf(packageName, "com.android.settings")
        fun add(i: Intent) = try {
            pm.queryIntentActivities(i, 0).forEach { set.add(it.activityInfo.packageName) }
        } catch (_: Exception) {
        }
        add(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        add(Intent(Intent.ACTION_DIAL))
        add(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")))
        add(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
        add(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        try {
            (getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage?.let { set.add(it) }
        } catch (_: Exception) {
        }
        try {
            Telephony.Sms.getDefaultSmsPackage(this)?.let { set.add(it) }
        } catch (_: Exception) {
        }
        return set
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "LockFeed running", NotificationManager.IMPORTANCE_MIN).apply {
                    setShowBadge(false)
                    description = "Keeps the lock working. You can hide this notification in Android settings."
                }
            )
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val n: Notification = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("LockFeed is on")
            .setContentText("Your locked apps ask a question first.")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTE_ID, n)
            }
            // Running again: the "lock is off" notice can go.
            LockOffAlert.clear(this)
        } catch (_: Exception) {
            // Android refused a start from the background: tell the user (the watchdog or the next app open tries
            // again).
            LockOffAlert.post(applicationContext)
            stopSelf()
        }
    }

    companion object {
        const val ACTION_WATCHDOG = "com.nihal.lockfeed.WATCHDOG"

        /** Scroll apps: Buddy's minutes and the Reels estimate. */
        val REEL_APPS = setOf("com.instagram.android", "com.google.android.youtube")

        /** Screen off at least this long ends every unlock. */
        const val RELOCK_AFTER_IDLE_MS = 5 * 60_000L

        /**
         * Every ~15 minutes, check the lock is still running and start it again if Android, a battery saver or
         * "Active apps > Stop" ended it (otherwise it stayed off until LockFeed was opened).
         */
        fun scheduleWatchdog(context: Context) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
                val pi = PendingIntent.getBroadcast(
                    context, 77,
                    Intent(context, DailySummaryReceiver::class.java).setAction(ACTION_WATCHDOG),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                // One alarm at a time, set again on every run (ensure() calls this). "AllowWhileIdle" still fires
                // while the phone sleeps (Doze), where a repeating alarm can wait for hours.
                am.cancel(pi)
                am.setAndAllowWhileIdle(
                    android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 15 * 60_000L,
                    pi,
                )
            } catch (_: Exception) {
            }
        }

        private const val CHANNEL = "lock_running"
        private const val NOTE_ID = 4711
        private const val POLL_MS = 400L

        /** One estimated Reel/Short per this much time in Instagram or YouTube. */
        const val ESTIMATE_MS = 15_000L
        const val FIRST_REEL_MS = 5_000L

        /** System screens and pop-ups that appear over apps; they're not "another app opened". */
        val BASE_IGNORED = setOf(
            "com.android.systemui", "android", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.google.android.gms",
            "com.google.android.googlequicksearchbox", // Assistant / Circle to Search
            "com.android.intentresolver", // the share sheet (Android 13+)
            "com.google.android.providers.media.module", "com.android.providers.media.module", // photo picker
            "com.samsung.android.app.cocktailbarservice", // Samsung edge panel
        )

        @Volatile var instance: UsageLockService? = null
            private set

        fun hasUsageAccess(context: Context): Boolean {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun canDrawOver(context: Context): Boolean = Settings.canDrawOverlays(context)

        /** Both permissions given: the lock can run. */
        fun ready(context: Context) = hasUsageAccess(context) && canDrawOver(context)

        /** Adds an invisible 1-pixel overlay, starts the service once it's on screen, then removes it. */
        private fun startBehindPixel(context: Context, i: Intent): Boolean {
            if (!canDrawOver(context) || Looper.myLooper() != Looper.getMainLooper()) return false
            val app = context.applicationContext
            val wm = app.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            val v = android.view.View(app)
            val lp = android.view.WindowManager.LayoutParams(
                1, 1, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                android.graphics.PixelFormat.TRANSPARENT,
            ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START }
            try {
                wm.addView(v, lp)
            } catch (_: Exception) {
                return false
            }
            val h = Handler(Looper.getMainLooper())
            h.postDelayed({
                try {
                    app.startForegroundService(i)
                } catch (_: Exception) {
                    LockOffAlert.post(app)
                }
                h.postDelayed({ quietly("removeView") { wm.removeView(v) } }, 1_500)
            }, 300)
            return true
        }

        /** Start (or keep) the lock running if both permissions are given; stop it if one was taken away. */
        fun ensure(context: Context) {
            if (!ready(context)) {
                instance?.stopSelf()
                return
            }
            scheduleWatchdog(context)
            if (instance != null) return
            val i = Intent(context, UsageLockService::class.java)
            if (Build.VERSION.SDK_INT >= 35) {
                // Android 15+: an app may start its lock from the background only while one of its overlay windows
                // is visible. Show a 1-pixel one for a moment, then start.
                if (startBehindPixel(context, i)) return
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
            } catch (_: Exception) {
                // Android won't let it start from the background (Android 12+ rules, stricter on 15): ask the user
                // to tap, instead of the lock staying off without anyone knowing.
                LockOffAlert.post(context)
            }
        }
    }
}
