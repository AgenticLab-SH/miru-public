package com.mysunrise.mobile

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mysunrise.mobile.goals.GoalStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

internal object ScheduleReminder {
    private const val CHANNEL = "miru_schedule_reminders"
    private const val QUIET_CHANNEL = "miru_schedule_reminders_quiet"
    private const val TAG = "schedule:"
    private val lock = Any()

    private fun intent(context: Context, scheduleId: String): Intent =
        Intent(context, ScheduleReminderReceiver::class.java).setData(Uri.Builder()
            .scheme("miru-schedule").authority("reminder").appendPath(scheduleId).build())

    private fun store(context: Context) =
        DatedScheduleStore(context.filesDir.toPath().resolve("dated-schedules-v1.json"))

    fun update(context: Context, previous: List<DatedSchedule>) = synchronized(lock) {
        val store = store(context)
        val actions = ScheduleReminderActions(store, GoalStore(context))
        val current = store.read()
        current.filter { it.progress == ScheduleProgress.GOAL_PENDING }.forEach { actions.finishGoal(it) }
        val byId = current.associateBy { it.id }
        val zone = ZoneId.systemDefault()
        for (schedule in previous) {
            val replacement = byId[schedule.id]
            if (schedule.reminderMinutes == null || replacement != null &&
                replacement.title == schedule.title && replacement.end == schedule.end &&
                reminderAt(replacement, zone) == reminderAt(schedule, zone)) continue
            cancel(context, schedule.id)
        }
        val now = Instant.now()
        for (schedule in current) {
            if (schedule.isComplete && schedule.reminderMinutes != null) {
                cancel(context, schedule.id)
                continue
            }
            val at = reminderAt(schedule, zone) ?: continue
            if (schedule.lastReminderAt == at) continue
            if (at > now || schedule.snoozedUntil != null && now < schedule.end.atZone(zone).toInstant()) {
                register(context, schedule.id, at, maxOf(at, now))
            }
        }
    }

    private fun register(context: Context, id: String, expected: Instant, at: Instant) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(context, 0, intent(context, id)
            .putExtra("expected", expected.toEpochMilli()), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (AlarmScheduler.canSchedule(context)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
                return
            } catch (_: SecurityException) {
                // The user can revoke exact alarm access while this call is in flight.
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
    }

    private fun cancel(context: Context, id: String) {
        PendingIntent.getBroadcast(context, 0, intent(context, id),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
            context.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
        context.getSystemService(NotificationManager::class.java).cancel(TAG + id, 0)
    }

    fun refresh(context: Context) {
        update(context, emptyList())
    }

    fun receive(context: Context, incoming: Intent): Unit = synchronized(lock) {
        val id = incoming.data?.lastPathSegment ?: return
        val whenMillis = incoming.getLongExtra("expected", -1L)
        if (whenMillis < 0) return
        val expected = Instant.ofEpochMilli(whenMillis)
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val store = store(context)
        val entry = store.read().firstOrNull { it.id == id } ?: return
        if (incoming.action == null) {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled() ||
                !canDeliverReminder(entry, expected, now, zone)) return
            val saved = store.updateOccurrence(entry) { it.copy(lastReminderAt = expected) } ?: return
            show(context, saved, expected, incoming.data)
            return
        }
        val action = ReminderAction.entries.firstOrNull { ACTION_PREFIX + it.name == incoming.action } ?: return
        if (action == ReminderAction.SNOOZE && entry.lastReminderAt == expected && reminderAt(entry, zone) == expected &&
            now.plusSeconds(300) >= entry.end.atZone(zone).toInstant()) {
            show(context, entry, expected, incoming.data, "일정 종료까지 5분 미만이라 미룰 수 없어요.")
            return
        }
        val result = try {
            ScheduleReminderActions(store, GoalStore(context)).apply(id, expected, action, now, zone)
        } catch (_: Exception) {
            show(context, entry, expected, incoming.data, "저장하지 못했어요. 다시 시도해 주세요.")
            return
        }
        when (result) {
            ScheduleActionResult.SNOOZED -> {
                val updated = store.read().firstOrNull { it.id == id } ?: return
                val at = reminderAt(updated, zone) ?: return
                try {
                    register(context, id, at, at)
                    context.getSystemService(NotificationManager::class.java).cancel(TAG + id, 0)
                } catch (_: Exception) {
                    show(context, updated, expected, incoming.data,
                        "미루기를 저장했어요. 미루를 열어 알림 예약을 다시 확인해 주세요.", statusOnly = true)
                }
            }
            ScheduleActionResult.STARTED -> {
                val updated = store.read().firstOrNull { it.id == id } ?: return
                show(context, updated, expected, incoming.data, "시작했어요.")
            }
            ScheduleActionResult.DONE -> cancel(context, id)
            ScheduleActionResult.GOAL_PENDING, ScheduleActionResult.GOAL_UNAVAILABLE -> {
                cancel(context, id)
                show(context, entry, expected, incoming.data, if (result == ScheduleActionResult.GOAL_PENDING)
                    "일정을 완료했어요. 앱을 다시 열면 목표 반영을 재시도해요."
                else "일정을 완료했어요. 연결한 행동은 내 목표에서 확인해 주세요.", statusOnly = true)
            }
            ScheduleActionResult.STALE -> Unit
        }
    }

    private fun channelState(manager: NotificationManager, channel: NotificationChannel): ScheduleChannelState {
        val groupBlocked = if (Build.VERSION.SDK_INT >= 28) {
            channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true
        } else false
        val privacy = when (channel.lockscreenVisibility) {
            Notification.VISIBILITY_PUBLIC -> ScheduleLockscreenPrivacy.PUBLIC
            Notification.VISIBILITY_PRIVATE -> ScheduleLockscreenPrivacy.PRIVATE
            Notification.VISIBILITY_SECRET -> ScheduleLockscreenPrivacy.SECRET
            else -> ScheduleLockscreenPrivacy.SYSTEM_DEFAULT
        }
        return ScheduleChannelState(groupBlocked || channel.importance == NotificationManager.IMPORTANCE_NONE,
            channel.importance, privacy, channel.canShowBadge())
    }

    private fun channelFor(manager: NotificationManager, quietNow: Boolean): String? {
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "미루 일정 알림", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val normal = manager.getNotificationChannel(CHANNEL) ?: return null
        val normalState = channelState(manager, normal)
        if (normalState.blocked) return null
        if (!quietNow) return CHANNEL

        if (manager.getNotificationChannel(QUIET_CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(QUIET_CHANNEL, "미루 일정 알림 (조용한 시간)",
                NotificationManager.IMPORTANCE_LOW).apply {
                description = "미루에서 정한 조용한 시간의 일정 알림"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(normal.canShowBadge())
                normal.group?.let { group = it }
            })
        }
        val quiet = manager.getNotificationChannel(QUIET_CHANNEL)?.let { channelState(manager, it) }
        return when (scheduleChannelRoute(true, normalState, quiet)) {
            ScheduleChannelRoute.NORMAL -> CHANNEL
            ScheduleChannelRoute.QUIET -> QUIET_CHANNEL
            ScheduleChannelRoute.BLOCKED -> null
        }
    }

    private fun show(context: Context, entry: DatedSchedule, expected: Instant, uri: Uri?, message: String? = null,
        statusOnly: Boolean = false,
    ) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        // Use actual delivery time, including a fresh decision on every snoozed reminder.
        val shownAt = Instant.now()
        val localZone = ZoneId.systemDefault()
        val quietNow = readScheduleQuietHours(context).isQuietAt(shownAt, localZone)
        val channel = channelFor(notifications, quietNow) ?: return
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java)
                .setAction(OPEN_SCHEDULE)
                .setData(uri)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val lockScreen = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("미루 일정 알림")
            .setContentText(if (statusOnly) "미루에서 결과를 확인해 주세요." else "미루에서 일정을 확인할 수 있어요.")
            .setContentIntent(open)
            .setAutoCancel(true)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("미루 일정 알림")
            .setContentText(message ?: entry.title)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        if (quietNow || message != null) builder.setSilent(true)
        val prompt = scheduleActionPrompt(
            mode = readScheduleActionPromptMode(context),
            quietNow = quietNow,
            restDay = isSchedulePromptRestDay(context, shownAt.atZone(localZone).toLocalDate()),
            statusUpdate = statusOnly || message != null,
            hasProgress = entry.progress != null,
            snoozed = entry.snoozedUntil != null,
        )
        // The collapsed text and separately built public version stay unchanged.
        // Only the private expanded template receives the fixed action prompt.
        if (prompt != null) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText("${entry.title}\n\n$prompt"))
        }
        fun addAction(action: ReminderAction, label: String) {
            val button = intent(context, entry.id).setAction(ACTION_PREFIX + action.name)
                .setData(uri?.buildUpon()?.appendQueryParameter("occurrence", expected.toEpochMilli().toString())?.build())
                .putExtra("expected", expected.toEpochMilli())
            val pending = PendingIntent.getBroadcast(context, 0, button, PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(0, label, pending)
            lockScreen.addAction(0, label, pending)
        }
        if (!statusOnly) {
            if (entry.progress != ScheduleProgress.STARTED) {
                addAction(ReminderAction.START, "시작")
                if (Instant.now().plusSeconds(300) < entry.end.atZone(ZoneId.systemDefault()).toInstant()) {
                    addAction(ReminderAction.SNOOZE, "5분 뒤 알림")
                }
            }
            addAction(ReminderAction.COMPLETE, "완료")
        }
        notifications.notify(TAG + entry.id, 0, builder.setPublicVersion(lockScreen.build()).build())
    }

    const val OPEN_SCHEDULE = "com.mysunrise.mobile.OPEN_SCHEDULE_REMINDER"
    private const val ACTION_PREFIX = "com.mysunrise.mobile.SCHEDULE_"
}

class ScheduleReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ScheduleReminder.receive(context.applicationContext, intent)
            } catch (_: Exception) {
                Log.w("MiruReminder", "Schedule reminder could not be processed")
            } finally {
                pending.finish()
            }
        }
    }
}

class ScheduleReminderRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { ScheduleReminder.refresh(context) }
            .onFailure { Log.w("MiruReminder", "Schedule reminders could not be registered") }
    }
}
