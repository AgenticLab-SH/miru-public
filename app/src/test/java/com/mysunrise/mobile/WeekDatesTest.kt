package com.mysunrise.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class WeekDatesTest {
    @Test fun sundaySelectsTheWeekThatCrossedTheNewYear() {
        val sunday = LocalDate.of(2027, 1, 3)
        val expected = listOf(
            "2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31",
            "2027-01-01", "2027-01-02", "2027-01-03",
        )
        assertEquals(expected, weekDates(sunday).map(LocalDate::toString))
        assertEquals(sunday.plusDays(1), weekDates(sunday.plusDays(1)).first())
    }

    @Test fun everyDayInALeapWeekReturnsTheSameSevenDates() {
        val leapDay = LocalDate.of(2028, 2, 29)
        val days = weekDates(leapDay)
        assertEquals(LocalDate.of(2028, 2, 28), days.first())
        assertEquals(LocalDate.of(2028, 3, 5), days.last())
        days.forEach { assertEquals(days, weekDates(it)) }
    }
}
