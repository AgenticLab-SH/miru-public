package com.mysunrise.mobile

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters.previousOrSame

internal fun weekDates(date: LocalDate): List<LocalDate> {
    val monday = date.with(previousOrSame(DayOfWeek.MONDAY))
    return List(7) { monday.plusDays(it.toLong()) }
}

internal fun scheduleWeek(date: LocalDate, schedules: List<DatedSchedule>): Map<LocalDate, List<DatedSchedule>> {
    val sorted = schedules.sortedBy { it.start }
    return weekDates(date).associateWith { day -> sorted.filter { it.onDay(day) != null } }
}
