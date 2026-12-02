package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PhoneCalendarEventTest {
    private val first = LocalDate.of(2026, 12, 2)
    private val zone = ZoneId.of("America/Los_Angeles")
    private fun event(start: String, end: String, allDay: Boolean = false) =
        phoneCalendarEvent(1, 2, Instant.parse(start).toEpochMilli(), Instant.parse(end).toEpochMilli(), "일정", allDay, zone)

    @Test fun allDayDatesDoNotShiftWithDeviceTimeZone() {
        val holiday = event("2026-12-02T00:00:00Z", "2026-12-04T00:00:00Z", allDay = true)
        assertFalse(holiday.showsOn(first.minusDays(1)))
        assertEquals("종일", holiday.timeLabel(first))
        assertNull(holiday.onClock(first))
        assertTrue(holiday.showsOn(first.plusDays(1)))
        assertFalse(holiday.showsOn(first.plusDays(2)))
    }

    @Test fun longEventsKeepEachDayAndMidnightBoundary() {
        val trip = event("2026-12-03T04:00:00Z", "2026-12-05T08:00:00Z")
        assertEquals("20:00 – 24:00", trip.timeLabel(first))
        assertNotNull(trip.onClock(first))
        assertTrue(trip.showsOn(first.plusDays(1)))
        assertNull(trip.onClock(first.plusDays(1)))
        assertFalse(trip.showsOn(first.plusDays(3)))
    }

    @Test fun linkedBusyTimeProtectsAllDayAndTimedEventsWithoutBlockingFreeTime() {
        val trip = event("2026-12-03T04:00:00Z", "2026-12-03T06:00:00Z")
        val holiday = event("2026-12-02T00:00:00Z", "2026-12-03T00:00:00Z", allDay = true)
        assertFalse(listOf(holiday).conflictsWith(first.atTime(20, 0), first.atTime(21, 0)))
        assertTrue(listOf(holiday.copy(blocksTime = true)).conflictsWith(first.atTime(20, 0), first.atTime(21, 0)))
        assertFalse(listOf(trip).conflictsWith(first.atTime(18, 0), first.atTime(20, 0)))
        assertTrue(listOf(trip).conflictsWith(first.atTime(21, 0), first.atTime(22, 0)))
        assertFalse(listOf(trip.copy(blocksTime = false)).conflictsWith(first.atTime(21, 0), first.atTime(22, 0)))
    }
}
