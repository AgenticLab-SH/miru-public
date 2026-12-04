package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ScheduleExecutionReviewTest {
    private val day = LocalDate.parse("2026-12-04")
    private val now = day.atTime(11, 0)
    private val missed = schedule("missed", day, 9)
    private val records = (1L..3L).flatMap { back ->
        listOf(schedule("morning-$back", day.minusDays(back), 9, ScheduleProgress.STARTED),
            schedule("afternoon-$back", day.minusDays(back), 12, ScheduleProgress.DONE))
    }

    private fun schedule(id: String, on: LocalDate, hour: Int, progress: ScheduleProgress? = null): DatedSchedule {
        val start = on.atTime(hour, 0)
        return DatedSchedule(id, "합성 일정", start, start.plusMinutes(30), fixed = false, progress = progress)
    }

    @Test fun weekCountsEachElapsedOccurrenceOnceAndDistinguishesRecordedCompletion() {
        val overnight = schedule("overnight", day.minusDays(1), 23, ScheduleProgress.GOAL_PENDING)
            .copy(end = day.atTime(0, 30))
        val future = schedule("future", day, 12, ScheduleProgress.DONE)
        val priorWeek = schedule("prior", day.minusWeeks(1), 9, ScheduleProgress.DONE)
        assertEquals(ScheduleExecution(4, 8),
            elapsedScheduleExecution(weekDates(day), now, records + listOf(missed, overnight, future, priorWeek)))
    }

    @Test fun evidenceOffersOnlyOneFreeMoveWithOriginalDurationAndLeavesInputsIntact() {
        val routine = Routine("lunch", "점심", LocalTime.NOON, LocalTime.of(12, 30))
        val schedules = records + missed
        val suggestion = checkNotNull(suggestFromScheduleExecution(missed, now, schedules, listOf(routine), emptySet()))
        assertEquals(ScheduleExecution(3, 3), suggestion.execution)
        assertEquals(day.atTime(12, 30), suggestion.move.after.start)
        assertEquals(day.atTime(13, 0), suggestion.move.after.end)
        assertEquals(missed, suggestion.move.before)
        assertEquals(missed, schedules.last())
    }

    @Test fun sparseRecordsRestDaysAndProtectedOrUnavailableSlotsUseTheExistingFallback() {
        val avoid = setOf(day.minusDays(2))
        val fixed = schedule("fixed", day, 12).copy(fixed = true)
        val ties = records.map { it.copy(progress = ScheduleProgress.DONE) }
        assertNull(suggestFromScheduleExecution(missed, now, records, emptyList(), avoid))
        assertNull(suggestFromScheduleExecution(missed, now, records, emptyList(), setOf(day)))
        assertNull(suggestFromScheduleExecution(missed, now, records + fixed, emptyList(), emptySet()))
        assertNull(suggestFromScheduleExecution(missed, now, ties, emptyList(), emptySet()))
        assertNull(suggestFromScheduleExecution(missed.copy(progress = ScheduleProgress.STARTED), now,
            records, emptyList(), emptySet()))
        assertNull(suggestFromScheduleExecution(missed.copy(fixed = true), now, records, emptyList(), emptySet()))
    }
}
