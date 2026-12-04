package com.mysunrise.mobile

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.time.ZoneId

internal data class WakeTimes(val ringAt: Long, val sunriseAt: Long) {
    fun lightTrigger(now: Long, lastRing: Long, allowLateStart: Boolean): Long? = when {
        ringAt <= lastRing -> null
        sunriseAt > now -> sunriseAt
        allowLateStart && now + 1_000L < ringAt -> now + 1_000L
        else -> null
    }
}

internal fun wakeTimes(config: SunriseConfig, nowMillis: Long, zone: ZoneId): WakeTimes {
    val ring = checkNotNull(config.asWakeAlarm().copy(enabled = true).nextAt(nowMillis, zone))
    return WakeTimes(ring, ring - config.durationMinutes * 60_000L)
}

internal data class SystemWakeAlarm(val at: Long, val owner: String?, val id: String? = null)

internal enum class WakeReservation { OFF, PERMISSION_REQUIRED, CONFIRMED, OTHER_ALARM_FIRST, UNCONFIRMED }

internal fun wakeReservation(
    expected: WakeTimes?, canSchedule: Boolean, systemAlarm: SystemWakeAlarm?, packageName: String,
): WakeReservation = when {
    expected == null -> WakeReservation.OFF
    !canSchedule -> WakeReservation.PERMISSION_REQUIRED
    systemAlarm == null -> WakeReservation.UNCONFIRMED
    systemAlarm.owner == packageName && systemAlarm.id == PRIMARY_WAKE && systemAlarm.at == expected.ringAt ->
        WakeReservation.CONFIRMED
    systemAlarm.owner != null && (systemAlarm.owner != packageName ||
        systemAlarm.id != null && systemAlarm.id != PRIMARY_WAKE) && systemAlarm.at <= expected.ringAt ->
        WakeReservation.OTHER_ALARM_FIRST
    else -> WakeReservation.UNCONFIRMED
}

/** Android may expose another alarm first; do not rewrite the saved reservation in that case. */
internal fun retryUnconfirmedWake(latest: WakeReservation, schedule: () -> Unit): Boolean {
    if (latest != WakeReservation.UNCONFIRMED) return false
    schedule()
    return true
}

/** Keep wake-up sound scheduling independent of the bulb network. */
object AlarmScheduler {
    const val ACTION_SUNRISE = "com.mysunrise.mobile.START_SUNRISE"
    const val ACTION_RING = "com.mysunrise.mobile.RING"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    private const val SUNRISE_RING = "sunrise_last_ring"
    private const val SUNRISE_ATTEMPT = "sunrise_attempt_at"

    private fun history(context: Context) = context.getSharedPreferences("miru_sunrise_execution", Context.MODE_PRIVATE)
    internal fun lastSunriseRing(context: Context): Long = history(context).getLong(SUNRISE_RING, 0L)
    internal fun lateSunriseRing(context: Context): Long = history(context).getLong(SUNRISE_ATTEMPT, 0L)

    private fun alarm(context: Context): AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun event(context: Context, code: Int, action: String, at: Long = 0L): PendingIntent =
        PendingIntent.getBroadcast(
            context, code, Intent(context, AlarmReceiver::class.java).setAction(action)
                .putExtra(EXTRA_WAKE_AT, at), FLAGS
        )

    fun canSchedule(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm(context).canScheduleExactAlarms()

    internal fun showWake(context: Context, id: String, existing: Boolean = false): PendingIntent? =
        PendingIntent.getActivity(context, if (id == PRIMARY_WAKE) 103 else 711,
            Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_WAKE)
                .setData(Uri.fromParts("miru-wake-open", id, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or (if (existing) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT))

    internal fun systemNext(context: Context): SystemWakeAlarm? = alarm(context).nextAlarmClock?.let { next ->
        val show = next.showIntent
        val owner = show?.creatorPackage
        val id = if (owner == context.packageName) {
            val ids = listOf(PRIMARY_WAKE) + runCatching { WakeAlarmStore(context).alarms().map { it.id } }.getOrDefault(emptyList())
            ids.firstOrNull { showWake(context, it, existing = true) == show }
        } else null
        SystemWakeAlarm(next.triggerTime, owner, id)
    }

    private fun cancel(context: Context) {
        alarm(context).cancel(event(context, 101, ACTION_SUNRISE))
        alarm(context).cancel(event(context, 102, ACTION_RING))
    }

    fun nextWakeMillis(config: SunriseConfig, nowMillis: Long = System.currentTimeMillis()): Long =
        wakeTimes(config, nowMillis, ZoneId.systemDefault()).ringAt

    /**
     * Exact permission must be approved by the person using the phone.
     * Returns next sound-alarm epoch, or null if disabled.
     */
    @Synchronized
    fun schedule(context: Context, allowLateSunrise: Boolean = false): Long? {
        val config = ConfigStore.load(context)
        if (!config.enabled) {
            cancel(context)
            return null
        }
        check(canSchedule(context)) { "알람 및 리마인더 권한이 필요합니다." }
        val now = System.currentTimeMillis()
        val times = wakeTimes(config, now, ZoneId.systemDefault())
        val manager = alarm(context)
        val openApp = checkNotNull(showWake(context, PRIMARY_WAKE))
        manager.setAlarmClock(
            AlarmManager.AlarmClockInfo(times.ringAt, openApp),
            event(context, 102, ACTION_RING, times.ringAt),
        )
        val last = lastSunriseRing(context)
        val late = allowLateSunrise || lateSunriseRing(context) == times.ringAt
        val trigger = times.lightTrigger(now, last, late)?.takeIf { config.bulbIp.isNotBlank() }
        if (trigger != null) {
            if (times.sunriseAt <= now && lateSunriseRing(context) != times.ringAt) {
                check(history(context).edit().putLong(SUNRISE_ATTEMPT, times.ringAt).commit())
            }
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger,
                event(context, 101, ACTION_SUNRISE, times.ringAt))
        } else manager.cancel(event(context, 101, ACTION_SUNRISE))
        return times.ringAt
    }

    @Synchronized
    internal fun claimSunrise(context: Context, config: SunriseConfig, ring: Long, now: Long): Boolean {
        if (config.bulbIp.isBlank() || ring <= now || ring <= lastSunriseRing(context)) return false
        val times = wakeTimes(config, now, ZoneId.systemDefault())
        if (times.ringAt != ring || times.sunriseAt > now) return false
        return history(context).edit().putLong(SUNRISE_RING, ring).remove(SUNRISE_ATTEMPT).commit()
    }
}
