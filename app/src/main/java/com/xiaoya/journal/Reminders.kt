package com.xiaoya.journal

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

internal object Reminders {
    const val OPEN = "com.xiaoya.journal.OPEN_RECORD"
    const val FIRE = "com.xiaoya.journal.FIRE"
    private const val CHANNEL = "care_reminders"
    private const val WHEN = "when"
    const val KIND = "kind"

    private fun alarms(context: Context) = context.getSystemService(AlarmManager::class.java)
    private fun notifications(context: Context) = context.getSystemService(NotificationManager::class.java)
    fun canExact(context: Context) = Build.VERSION.SDK_INT < 31 || alarms(context).canScheduleExactAlarms()
    fun canNotify(context: Context): Boolean {
        val manager = notifications(context)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }
    private fun alarmIntent(context: Context, kind: Kind, time: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, kind.ordinal, Intent(context, ReminderReceiver::class.java)
            .setAction(FIRE).putExtra(KIND, kind.name).putExtra(WHEN, time), flags or PendingIntent.FLAG_IMMUTABLE)

    fun sync(context: Context, store: LocalJournal) {
        notifications(context).createNotificationChannel(
            NotificationChannel(CHANNEL, "育儿记录提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val state = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        Kind.entries.forEach { kind ->
            val next = store.next(kind, now)
            val rule = store.rules.getValue(kind)
            val exact = rule.exact && canExact(context)
            val notify = canNotify(context)
            val previous = state.getLong(kind.name, 0)
            val old = alarmIntent(context, kind, 0, PendingIntent.FLAG_NO_CREATE)
            // A scheduled inexact alarm may still be queued after its nominal time.
            val waitingForInterval = next.state == Due.DUE && next.time == previous
            val suppressed = sleepReminderSuppressed(kind, store.sleeping)
            val waitingForFixed = !suppressed && rule.mode == Mode.FIXED && previous in 1..now &&
                schedule(rule, kind, store.entries, previous - 1, java.time.ZoneId.systemDefault()).time == previous
            if (notify && old != null && (waitingForInterval || waitingForFixed)) return@forEach
            val desired = if (next.state == Due.UPCOMING && notify) next.time else 0L
            if (desired != 0L && old != null && previous == desired &&
                state.getBoolean("exact_${kind.name}", false) == exact) return@forEach
            old?.let { alarms(context).cancel(it); it.cancel() }
            if (suppressed || rule.mode == Mode.OFF || (rule.mode == Mode.INTERVAL && state.getLong("shown_${kind.name}", 0) != next.time)) {
                notifications(context).cancel(kind.ordinal)
            }
            if (desired != 0L) {
                val pending = requireNotNull(alarmIntent(context, kind, desired, PendingIntent.FLAG_UPDATE_CURRENT))
                if (exact) {
                    try { alarms(context).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, desired, pending) }
                    catch (_: SecurityException) { alarms(context).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, desired, pending) }
                } else alarms(context).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, desired, pending)
            }
            state.edit().putLong(kind.name, desired).putBoolean("exact_${kind.name}", exact).apply()
        }
    }

    fun receive(context: Context, intent: Intent) {
        val store = LocalJournal(context)
        val state = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)
        if (intent.action != FIRE) {
            // Recompute after reboot or wall-clock changes; old platform timers cannot be trusted.
            state.edit().clear().apply()
            sync(context, store)
            return
        }
        val kind = Kind.entries.firstOrNull { it.name == intent.getStringExtra(KIND) } ?: return
        if (sleepReminderSuppressed(kind, store.sleeping)) {
            sync(context, store)
            return
        }
        val planned = intent.getLongExtra(WHEN, 0)
        val rule = store.rules.getValue(kind)
        if (planned == 0L || state.getLong(kind.name, 0) != planned || rule.mode == Mode.OFF) return
        if (rule.mode == Mode.INTERVAL && store.next(kind).time != planned) return
        // Fixed recurrences evaluate strictly after the occurrence being delivered.
        alarmIntent(context, kind, 0, PendingIntent.FLAG_NO_CREATE)?.cancel()
        sync(context, store)
        if (!canNotify(context)) return
        state.edit().putLong("shown_${kind.name}", planned).apply()
        val manager = notifications(context)
        val open = PendingIntent.getActivity(context, kind.ordinal, Intent(context, MainActivity::class.java)
            .setAction(OPEN).putExtra(KIND, kind.name).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(kind.ordinal, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notice).setContentTitle("${kind.label}提醒")
            .setContentText("到你设定的${kind.label}提醒时间了")
            .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build())
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Reminders.FIRE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Reminders.receive(context, intent)
        }
    }
}
