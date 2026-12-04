package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class WakeAlarmsTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(value: String) = LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()

    @Test fun oldSettingsKeepTheSameRepeatAndOutputDefaults() {
        val old = SunriseConfig(hour = 7, minute = 45, weekdaysOnly = true, enabled = true)
        val alarm = old.asWakeAlarm()
        assertEquals(WEEKDAYS, alarm.days)
        assertEquals(WakeTone.DEFAULT, alarm.behavior.tone)
        assertEquals(WakeVibration.OFF, alarm.behavior.vibration)
        assertEquals(at("2026-12-07T07:45"), alarm.nextAt(at("2026-12-04T09:00"), zone))
        assertEquals(EVERY_DAY, old.copy(weekdaysOnly = false).asWakeAlarm().days)
    }

    @Test fun customDaysAndOneSkippedDateReopenWithAllOptions() {
        val mondayAndSaturday = 1 or (1 shl 5)
        val alarm = WakeAlarm("secondary-1", "백업", 8, 15, mondayAndSaturday,
            skip = LocalDate.parse("2026-12-05"), behavior = WakeBehavior(WakeLevel.IMPORTANT,
                WakeTone.CHIME, WakeVibration.STRONG, 10, 5, 2, 3))
        val reopened = decodeWakeAlarm(org.json.JSONObject(alarm.encode().toString()))
        assertEquals(alarm, reopened)
        assertEquals(at("2026-12-07T08:15"), reopened.nextAt(at("2026-12-04T20:00"), zone))
        assertNull(reopened.copy(enabled = false).nextAt(at("2026-12-04T20:00"), zone))
    }

    @Test fun oneTimeAlarmExpiresWithoutNextDayRepeat() {
        val alarm = WakeAlarm("one", "약속", 0, 5, date = LocalDate.parse("2026-12-05"))
        assertEquals(at("2026-12-05T00:05"), alarm.nextAt(at("2026-12-04T23:59"), zone))
        assertNull(alarm.nextAt(at("2026-12-05T00:05"), zone))
    }

    @Test fun groupAndOnlineSourceTonesReopenAndGroupEnableRespectsExpiredAlarms() {
        val now = at("2026-12-05T09:00")
        val alarm = WakeAlarm("group-a", "이동 준비", 10, 0, enabled = false,
            behavior = WakeBehavior(tone = WakeTone.WIND_BELLS), group = "출근")
        assertEquals(alarm, decodeWakeAlarm(alarm.encode()))
        val birds = alarm.copy(behavior = WakeBehavior(tone = WakeTone.MORNING_BIRDS))
        assertEquals(birds, decodeWakeAlarm(birds.encode()))
        assertTrue(alarm.withGroupEnabled(true, now, zone).enabled)
        assertFalse(alarm.copy(date = LocalDate.parse("2026-12-04")).withGroupEnabled(true, now, zone).enabled)
        assertFalse(alarm.copy(enabled = true).withGroupEnabled(false, now, zone).enabled)
        val legacy = alarm.encode().also { it.remove("group") }
        assertEquals("", decodeWakeAlarm(legacy).group)
    }

    @Test fun snoozeKeepsTheOccurrenceAndStopsAtTheConfiguredLimit() {
        val alarm = WakeAlarm("snooze", "기상", 7, 0, behavior = WakeBehavior(snoozeMinutes = 5, snoozeLimit = 2))
        val start = at("2026-12-01T07:00")
        val first = checkNotNull(RingWake(alarm, start).snoozeAt(start + 15_000))
        assertEquals(WakeDelay(alarm.id, start + 315_000, start, 1), first)
        val second = checkNotNull(RingWake(alarm, first.occurrence, first.count).snoozeAt(first.at))
        assertEquals(start, second.occurrence)
        assertEquals(2, second.count)
        assertNull(RingWake(alarm, second.occurrence, second.count).snoozeAt(second.at))
        assertNull(RingWake(alarm.copy(behavior = WakeBehavior()), start).snoozeAt(start))
    }

    @Test fun refreshRecoversAnOverdueSnoozeWithoutChangingItsOccurrenceOrCount() {
        val start = at("2026-12-04T23:58")
        val scheduled = at("2026-12-05T00:03")
        val delay = WakeDelay(PRIMARY_WAKE, scheduled, start, 2)

        assertEquals(scheduled, delay.triggerOnRefresh(scheduled - 1))
        assertEquals(scheduled, delay.triggerOnRefresh(scheduled))
        val reopenedAt = at("2026-12-05T00:06")
        assertEquals(reopenedAt, delay.triggerOnRefresh(reopenedAt))
        assertEquals(at("2026-12-05T00:13"), delay.triggerOnRefresh(at("2026-12-05T00:13")))
        assertNull(delay.triggerOnRefresh(at("2026-12-05T00:13") + 1))
        assertEquals(scheduled, delay.at)
        assertEquals(start, delay.occurrence)
        assertEquals(2, delay.count)
    }

    @Test fun mathChoicesHaveOneCorrectAnswerAndRecreateAfterRotation() {
        val seed = 1796078700000L
        for (index in 0..2) {
            val problem = wakeMath(seed, index)
            assertEquals(problem, wakeMath(seed, index))
            assertEquals(3, problem.answers.distinct().size)
            assertEquals(1, problem.answers.count(problem::correct))
        }
    }

    @Test fun reportKeepsDeliveryAndAcknowledgementDistinctWithinTheSelectedWeek() {
        val monday = LocalDate.parse("2026-11-30")
        val delivered = WakeRecord("primary", 2, monday)
        val finished = WakeRecord("second", 3, monday.plusDays(6), 4)
        val week = listOf(delivered.copy(day = monday.minusDays(1)), delivered, finished,
            delivered.copy(day = monday.plusDays(7))).forWakeWeek(monday)
        assertEquals(listOf(delivered, finished), week)
        assertEquals(1, week.count { it.finishedAt != null })
    }
}
