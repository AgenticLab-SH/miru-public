package com.mysunrise.mobile

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.Instant
import java.time.ZoneId

internal fun reminderAt(schedule: DatedSchedule, zone: ZoneId): Instant? =
    schedule.reminderMinutes?.let { schedule.start.atZone(zone).toInstant().minusSeconds(it * 60L) }

internal object ScheduleReminder {
    private const val CHANNEL = "miru_schedule_reminders"
    private const val TAG = "schedule:"
    private val lock = Any()

    private fun intent(context: Context, scheduleId: String): Intent =
        Intent(context, ScheduleReminderReceiver::class.java).setData(Uri.Builder()
            .scheme("miru-schedule").authority("reminder").appendPath(scheduleId).build())

    fun update(context: Context, previous: List<DatedSchedule>) = synchronized(lock) {
        val current = DatedScheduleStore(context.filesDir.toPath().resolve("dated-schedules-v1.json")).read()
        val am = context.getSystemService(AlarmManager::class.java)
        val byId = current.associateBy { it.id }
        for (schedule in previous) {
            val replacement = byId[schedule.id]
            if (schedule.reminderMinutes == null || replacement?.copy(series = schedule.series) == schedule) continue
            PendingIntent.getBroadcast(context, 0, intent(context, schedule.id),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let { am.cancel(it); it.cancel() }
            context.getSystemService(NotificationManager::class.java).cancel(TAG + schedule.id, 0)
        }
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        for (schedule in current) {
            val at = reminderAt(schedule, zone) ?: continue
            if (at <= now) continue
            val pending = PendingIntent.getBroadcast(context, 0, intent(context, schedule.id)
                .putExtra("expected", at.toEpochMilli()), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            if (AlarmScheduler.canSchedule(context)) {
                try {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
                    continue
                } catch (_: SecurityException) {
                    // The user can revoke exact alarm access while this call is in flight.
                }
            }
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
        }
    }

    fun refresh(context: Context) {
        update(context, emptyList())
    }

    fun deliver(context: Context, incoming: Intent) {
        val id = incoming.data?.lastPathSegment ?: return
        val schedules = DatedScheduleStore(context.filesDir.toPath().resolve("dated-schedules-v1.json")).read()
        val entry = schedules.firstOrNull { it.id == id } ?: return
        val whenMillis = reminderAt(entry, ZoneId.systemDefault())?.toEpochMilli() ?: return
        if (incoming.getLongExtra("expected", -1L) != whenMillis) return
        if (Instant.now() > entry.end.atZone(ZoneId.systemDefault()).toInstant()) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "미루 일정 알림", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java)
                .setAction(OPEN_SCHEDULE)
                .setData(incoming.data)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        notifications.notify(TAG + id, 0,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("미루 일정 알림")
                .setContentText(entry.title)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
    }

    const val OPEN_SCHEDULE = "com.mysunrise.mobile.OPEN_SCHEDULE_REMINDER"
}

class ScheduleReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { ScheduleReminder.deliver(context, intent) }
            .onFailure { Log.w("MiruReminder", "Schedule reminder could not be delivered") }
    }
}

class ScheduleReminderRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { ScheduleReminder.refresh(context) }
            .onFailure { Log.w("MiruReminder", "Schedule reminders could not be registered") }
    }
}
