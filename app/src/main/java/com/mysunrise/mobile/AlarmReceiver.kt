package com.mysunrise.mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.ZoneId

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val config = ConfigStore.load(context)
        val action = intent.action
        val primary = action == AlarmScheduler.ACTION_SUNRISE || action == AlarmScheduler.ACTION_RING
        if (primary && !config.enabled) return
        if (action == AlarmScheduler.ACTION_SUNRISE) {
            val now = System.currentTimeMillis()
            val ring = intent.getLongExtra(EXTRA_WAKE_AT, 0L)
            if (AlarmScheduler.claimSunrise(context, config, ring, now)) {
                val outcomes = SunriseOutcomeStore(context)
                runCatching { outcomes.save(ring, SunriseResult.RECEIVED) }
                start(context, Intent(context, SunriseService::class.java).setAction(SunriseService.START)
                    .putExtra(EXTRA_WAKE_AT, ring)).onFailure {
                    runCatching { outcomes.save(ring, SunriseResult.START_FAILED) }
                }
            }
            return
        }
        if (!primary && action != ExtraWakeScheduler.REGULAR && action != ExtraWakeScheduler.DELAYED) return
        val store = WakeAlarmStore(context)
        val id = if (primary) PRIMARY_WAKE else intent.getStringExtra(EXTRA_WAKE_ID) ?: return
        val alarm = if (id == PRIMARY_WAKE) config.asWakeAlarm()
            else runCatching { store.alarms().firstOrNull { it.id == id } }.getOrNull() ?: return
        if (!alarm.enabled) return
        val now = System.currentTimeMillis()
        val storedAt = intent.getLongExtra(EXTRA_WAKE_AT, 0L)
        val at = if (storedAt == 0L && primary) now else storedAt
        if (now < at) return
        try {
            val wake = if (action == ExtraWakeScheduler.DELAYED) {
                val delayed = ExtraWakeScheduler.takeDelay(context, id, at, now) ?: return
                RingWake(alarm, delayed.occurrence, delayed.count)
            } else {
                if (!primary && now - at > 10 * 60_000L) return
                if (storedAt > 0L && alarm.nextAt(at - 1, ZoneId.systemDefault()) != at) return
                val fresh = runCatching { store.record(id, at) }.getOrDefault(true)
                if (!fresh) return
                RingWake(alarm, at)
            }
            start(context, Intent(context, SunriseService::class.java).setAction(SunriseService.RING)
                .putExtra(EXTRA_WAKE_ID, wake.alarm.id).putExtra(EXTRA_WAKE_AT, wake.at)
                .putExtra(EXTRA_WAKE_DELAY, wake.delayed))
        } finally {
            if (primary) runCatching { AlarmScheduler.schedule(context) }
            else if (action == ExtraWakeScheduler.REGULAR) runCatching { ExtraWakeScheduler.refresh(context) }
        }
    }

    private fun start(context: Context, intent: Intent) = runCatching { context.startForegroundService(intent) }
}
