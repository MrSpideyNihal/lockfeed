package com.nihal.lockfeed

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Up to four gentle nudges a day (morning, lunch, evening, night). Text is built when the
 * alarm fires from the stats the Dart side stores, and a slot stays silent when there's
 * nothing positive or useful to say.
 */
object DailySummary {
    private const val CHANNEL = "daily_summary"
    const val ACTION_SHOW = "com.lockfeed.DAILY_SUMMARY"
    private const val EXTRA_SLOT = "slot"

    /** (hour, minute) per slot; slot 3 is the night summary. */
    private val SLOTS = listOf(9 to 0, 13 to 30, 18 to 0, 21 to 0)

    fun schedule(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nudges = LockStore.get(context).nudges
        SLOTS.forEachIndexed { slot, (h, m) ->
            val pi = pending(context, slot)
            am.cancel(pi)
            val on = when (nudges) {
                0 -> false
                1 -> slot == 3
                else -> true
            }
            if (!on) return@forEachIndexed
            val next = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, h)
                set(Calendar.MINUTE, m)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            // Inexact on purpose: no exact-alarm permission needed and kinder to the battery.
            am.setInexactRepeating(AlarmManager.RTC, next.timeInMillis, AlarmManager.INTERVAL_DAY, pi)
        }
    }

    private fun pending(context: Context, slot: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        slot,
        Intent(context, DailySummaryReceiver::class.java).setAction(ACTION_SHOW).putExtra(EXTRA_SLOT, slot),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun show(context: Context, slot: Int = 3) {
        if (!LockStore.get(context).dailySummary) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 24 && !nm.areNotificationsEnabled()) return
        val (title, body) = message(context, slot) ?: return

        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Daily nudges", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Short, positive messages about your focus and progress"
                }
            )
        }
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context)
        val n = builder
            .setSmallIcon(R.drawable.ic_stat_lockfeed)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(2100 + slot, n)
        LockWidget.refresh(context)
    }

    data class Day(val answered: Int, val correct: Int, val exits: Int)

    private fun today(context: Context): String {
        val c = Calendar.getInstance()
        return "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    fun stats(context: Context): Triple<Day, Int, Int> {
        val prefs = context.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        var day = Day(0, 0, 0)
        try {
            val days = JSONObject(prefs.getString("flutter.days", "{}") ?: "{}")
            val t = today(context)
            if (days.has(t)) {
                val d: JSONArray = days.getJSONArray(t)
                day = Day(d.optInt(0), d.optInt(1), d.optInt(3))
            }
        } catch (_: Exception) {
        }
        val lastActive = prefs.getString("flutter.last_active", "") ?: ""
        val streakRaw = (prefs.all["flutter.streak"] as? Number)?.toInt() ?: 0
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val yKey = "%04d-%02d-%02d".format(yesterday.get(Calendar.YEAR), yesterday.get(Calendar.MONTH) + 1, yesterday.get(Calendar.DAY_OF_MONTH))
        val streak = if (lastActive == today(context) || lastActive == yKey) streakRaw else 0
        val brain10 = (prefs.all["flutter.brain10"] as? Number)?.toInt() ?: 1000
        return Triple(day, streak, brain10)
    }

    /** Minutes spent in locked apps today, from the native usage log. */
    private fun lockedMinutesToday(context: Context): Int {
        val usage = LockStore.get(context).usage(1).values.firstOrNull() ?: return 0
        return (usage.values.sumOf { it[0] } / 60_000L).toInt()
    }

    private fun message(context: Context, slot: Int): Pair<String, String>? {
        val (day, streak, brain10) = stats(context)
        val prefs = context.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        val name = (prefs.getString("flutter.name", "") ?: "").trim()
        val hi = if (name.isNotEmpty()) "$name, " else ""
        val brain = brain10 / 10
        val saved = day.exits * 10
        val store = LockStore.get(context)
        if (store.inDetox && slot != 3) {
            val left = ((store.detoxUntil - System.currentTimeMillis()) / 60_000L).toInt()
            return "Detox going strong" to "About ${hm(left)} to go. Your brain will thank you."
        }
        return when (slot) {
            0 -> when {
                streak > 1 -> "Day ${streak + 1} starts now" to "${hi}keep your $streak-day streak alive with one quick question."
                else -> "Good morning" to "Scroll IQ $brain. Start sharp: one question before the first scroll."
            }
            1 -> when {
                day.exits > 0 -> "Nice restraint" to "You skipped scrolling ${plural(day.exits, "time")} already today. That's about $saved min back."
                day.correct > 0 -> "${plural(day.correct, "right answer")} so far" to "Your Scroll IQ is $brain. A path puzzle with lunch?"
                else -> null
            }
            2 -> {
                val mins = lockedMinutesToday(context)
                when {
                    mins in 1..44 -> "Light day on your apps" to "Only ${hm(mins)} in locked apps today. Keep the evening yours too."
                    mins >= 45 -> "Evening reset" to "${hm(mins)} in locked apps today. Try 20 phone-free minutes now."
                    else -> null
                }
            }
            else -> when {
                day.exits > 0 -> "You saved about $saved min today" to "${hi}you chose not to scroll ${plural(day.exits, "time")}. Keep it up!"
                day.correct > 0 -> {
                    val tail = if (streak > 1) "That's a $streak-day learning streak." else "Every unlock made you a little sharper."
                    "${plural(day.correct, "question")} answered right today" to "$hi$tail".replaceFirstChar { it.uppercase() }
                }
                day.answered > 0 -> "Good effort today" to "You tried ${plural(day.answered, "question")}. Tomorrow's another round."
                streak > 1 -> "Keep your $streak-day streak alive" to "One quick question is all it takes."
                else -> null
            }
        }
    }

    private fun hm(mins: Int) = if (mins < 60) "$mins min" else "${mins / 60}h ${mins % 60}m"

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

    fun slotFrom(intent: Intent) = intent.getIntExtra(EXTRA_SLOT, 3)
}

class DailySummaryReceiver : BroadcastReceiver() {
    private companion object {
        /** How long the boot broadcast is held so the delayed service start can finish. */
        const val BOOT_HOLD_MS = 3_000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            DailySummary.ACTION_SHOW -> {
                UsageLockService.ensure(context)
                DailySummary.show(context, DailySummary.slotFrom(intent))
            }
            UsageLockService.ACTION_WATCHDOG -> UsageLockService.ensure(context)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // goAsync: on Android 15+ the lock starts through a short-lived 1-pixel overlay
                // (startForegroundService only fires ~300 ms after onReceive returns). Once
                // onReceive returns the process can be cached or frozen before that delayed start
                // runs; holding the broadcast until then keeps it alive in between. Defensive
                // hardening - the delay measured on a OnePlus/OxygenOS 15 was the OS delivering
                // the broadcast late, not this gap.
                val pending = goAsync()
                // Posted first so finish() still runs if the work below throws. The delay covers
                // the overlay path's internal waits (300 ms start + 1.5 s removal).
                Handler(Looper.getMainLooper()).postDelayed({ pending.finish() }, BOOT_HOLD_MS)
                DailySummary.schedule(context)
                LockWidget.refresh(context)
                UsageLockService.ensure(context)
            }
        }
    }
}
