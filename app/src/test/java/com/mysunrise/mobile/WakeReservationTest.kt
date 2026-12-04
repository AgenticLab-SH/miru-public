package com.mysunrise.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class WakeReservationTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val config = SunriseConfig(hour = 7, minute = 45, durationMinutes = 30, enabled = true)
    private val owner = "com.mysunrise.mobile"

    private fun millis(local: String) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()

    @Test fun startTimeRemainsVisibleAndLateStartIsExplicitAndSingleUse() {
        val beforeSunrise = wakeTimes(config, millis("2026-12-01T07:14:59"), zone)
        assertEquals(millis("2026-12-01T07:15"), beforeSunrise.sunriseAt)
        assertEquals(millis("2026-12-01T07:45"), beforeSunrise.ringAt)
        val afterSunrise = wakeTimes(config, millis("2026-12-01T07:15"), zone)
        assertEquals(beforeSunrise.ringAt, afterSunrise.ringAt)
        assertEquals(beforeSunrise.sunriseAt, afterSunrise.sunriseAt)
        val now = millis("2026-12-01T07:15")
        assertNull(afterSunrise.lightTrigger(now, 0, false))
        assertEquals(now + 1000L, afterSunrise.lightTrigger(now, 0, true))
        assertNull(afterSunrise.lightTrigger(now, afterSunrise.ringAt, true))
        assertNull(afterSunrise.lightTrigger(afterSunrise.ringAt - 500, 0, true))
    }

    @Test fun minuteOfDayIsIndependentOfTheFiftyMinuteSunriseSetting() {
        val next = wakeTimes(config.copy(hour = 6, minute = 50, durationMinutes = 50), millis("2026-12-01T05:58"), zone)
        assertEquals(millis("2026-12-01T06:00"), next.sunriseAt)
        assertEquals(millis("2026-12-01T06:50"), next.ringAt)
    }

    @Test fun weekdayScheduleRollsOverAndSunriseCanStartTheDayBefore() {
        val next = wakeTimes(config.copy(hour = 0, minute = 10, weekdaysOnly = true),
            millis("2026-12-04T00:10"), zone)
        assertEquals(millis("2026-12-07T00:10"), next.ringAt)
        assertEquals(millis("2026-12-06T23:40"), next.sunriseAt)
    }

    @Test fun onlyUnconfirmedReservationMayBeRetried() {
        var calls = 0
        for (reservation in WakeReservation.entries) {
            val requested = retryUnconfirmedWake(reservation) { calls++ }
            assertEquals(reservation == WakeReservation.UNCONFIRMED, requested)
        }
        assertEquals(1, calls)
    }

    @Test fun confirmationRequiresMatchingTimeAndOwner() {
        val expected = wakeTimes(config, millis("2026-12-01T07:00"), zone)
        val match = SystemWakeAlarm(expected.ringAt, owner, PRIMARY_WAKE)
        assertEquals(WakeReservation.CONFIRMED, wakeReservation(expected, true, match, owner))
        assertEquals(WakeReservation.UNCONFIRMED, wakeReservation(expected, true, match.copy(owner = null), owner))
        assertEquals(WakeReservation.OTHER_ALARM_FIRST, wakeReservation(expected, true, match.copy(id = "extra"), owner))
        assertEquals(WakeReservation.UNCONFIRMED, wakeReservation(expected, true, match.copy(at = match.at + 60_000), owner))
        assertEquals(WakeReservation.OTHER_ALARM_FIRST,
            wakeReservation(expected, true, match.copy(owner = "other.clock"), owner))
        assertEquals(WakeReservation.OTHER_ALARM_FIRST,
            wakeReservation(expected, true, match.copy(owner = "other.clock", at = match.at - 60_000), owner))
        assertEquals(WakeReservation.UNCONFIRMED,
            wakeReservation(expected, true, match.copy(owner = "other.clock", at = match.at + 60_000), owner))
        assertEquals(WakeReservation.UNCONFIRMED, wakeReservation(expected, true, null, owner))
        assertEquals(WakeReservation.PERMISSION_REQUIRED, wakeReservation(expected, false, match, owner))
        assertEquals(WakeReservation.OFF, wakeReservation(null, true, match, owner))
    }
}
