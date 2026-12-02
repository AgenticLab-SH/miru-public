package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class RoutineReviewTest {
    @Test fun restDaysAndFutureDaysAreExcludedAndSuggestionsPreserveHistory() {
        val monday = LocalDate.of(2026, 11, 23)
        val rest = monday.plusDays(1)
        val routine = Routine("one", "합성", LocalTime.of(23, 55), LocalTime.of(0, 25), setOf(rest, monday))
        val review = reviewRoutines(weekDates(monday), monday.plusDays(3), setOf(rest), listOf(routine))
        assertEquals(1, review.completed)
        assertEquals(3, review.possible)
        assertEquals(routine, review.suggestion)
        assertEquals(LocalTime.of(0, 5), suggestedRoutineEnd(routine))
        assertEquals(setOf(rest, monday), routine.completedDates)
        assertNull(reviewRoutines(weekDates(monday), monday.plusDays(2), setOf(rest), listOf(routine)).suggestion)
    }
}
