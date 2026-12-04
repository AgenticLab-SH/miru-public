package com.mysunrise.mobile

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.time.ZoneId

internal object ExtraWakeScheduler {
    const val REGULAR = "com.mysunrise.mobile.EXTRA_WAKE"
    const val DELAYED = "com.mysunrise.mobile.SNOOZED_WAKE"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun manager(context: Context) = context.getSystemService(AlarmManager::class.java)

    private fun pending(context: Context, id: String, at: Long, action: String): PendingIntent =
        PendingIntent.getBroadcast(context, 710,
            Intent(context, AlarmReceiver::class.java).setAction(action)
                .setData(Uri.fromParts("miru-wake", id, null)).putExtra(EXTRA_WAKE_ID, id)
                .putExtra(EXTRA_WAKE_AT, at), FLAGS)

    private fun schedule(context: Context, id: String, at: Long, action: String, trigger: Long = at) {
        val show = checkNotNull(AlarmScheduler.showWake(context, id))
        manager(context).setAlarmClock(AlarmManager.AlarmClockInfo(trigger, show), pending(context, id, at, action))
    }

    @Synchronized
    fun refresh(context: Context) {
        if (!AlarmScheduler.canSchedule(context)) return
        val store = WakeAlarmStore(context)
        val rows = store.alarms()
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        for (alarm in rows) {
            val next = alarm.nextAt(now, zone)
            if (next != null) schedule(context, alarm.id, next, REGULAR)
            else manager(context).cancel(pending(context, alarm.id, 0L, REGULAR))
        }
        val enabled = (rows + ConfigStore.load(context).asWakeAlarm()).filter { it.enabled }.map { it.id }.toSet()
        for (item in store.delays()) {
            val trigger = item.triggerOnRefresh(now)
            if (item.id in enabled && trigger != null) schedule(context, item.id, item.at, DELAYED, trigger)
            else cancelDelay(context, item.id)
        }
    }

    @Synchronized
    fun takeDelay(context: Context, id: String, at: Long, now: Long): WakeDelay? {
        val store = WakeAlarmStore(context)
        val delay = store.delays().firstOrNull { it.id == id && it.at == at && it.at <= now } ?: return null
        // Consume under the same lock as refresh and snooze, even if two broadcasts were queued.
        store.delayFor(id, null)
        runCatching { manager(context).cancel(pending(context, id, at, DELAYED)) }
        return delay.takeIf { it.triggerOnRefresh(now) != null }
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        manager(context).cancel(pending(context, id, 0L, REGULAR))
        cancelDelay(context, id)
    }

    @Synchronized
    fun cancelDelay(context: Context, id: String) {
        val store = WakeAlarmStore(context)
        if (store.delays().any { it.id == id }) store.delayFor(id, null)
        manager(context).cancel(pending(context, id, 0L, DELAYED))
    }

    @Synchronized
    fun snooze(context: Context, ring: RingWake) {
        check(AlarmScheduler.canSchedule(context))
        val delayed = checkNotNull(ring.snoozeAt(System.currentTimeMillis()))
        val store = WakeAlarmStore(context)
        val previous = store.delays().firstOrNull { it.id == ring.alarm.id }
        store.delayFor(ring.alarm.id, delayed)
        try {
            schedule(context, ring.alarm.id, delayed.at, DELAYED)
        } catch (failure: Exception) {
            store.delayFor(ring.alarm.id, previous)
            throw failure
        }
    }
}
