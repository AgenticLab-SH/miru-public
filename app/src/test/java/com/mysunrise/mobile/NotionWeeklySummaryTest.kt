package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class NotionWeeklySummaryTest {
    private val today = LocalDate.parse("2026-12-04")

    @Test fun headingIdentifiesTheSameWeekAcrossEditsAndTheYearBoundary() {
        val thursday = LocalDate.parse("2026-12-31")
        assertEquals("미루 주간 요약 · 2026-12-28", notionWeeklyHeading(thursday))
        assertEquals(notionWeeklyHeading(thursday), notionWeeklyHeading(thursday.plusDays(3)))
        assertNotEquals(notionWeeklyHeading(thursday), notionWeeklyHeading(thursday.plusDays(4)))
    }

    @Test fun previewOnlyIncludesChosenFieldsAndNoPrivateRoutineIdentity() {
        val privateRoutine = Routine("secret-id", "개인 루틴", LocalTime.of(7, 0), LocalTime.of(7, 30),
            completedDates = setOf(today.minusDays(1), today.minusDays(9)))
        val review = reviewRoutines(weekDates(today), today, setOf(today.minusDays(2)), listOf(privateRoutine))
        val preview = checkNotNull(notionWeeklyPreview(today,
            setOf(NotionWeeklyItem.COMPLETION, NotionWeeklyItem.REVIEW), null, review))
        assertTrue(preview.contains("1/4회 (25%)"))
        assertTrue(preview.contains("10분"))
        assertFalse(preview.contains(NotionWeeklyItem.GOAL.label))
        assertFalse(preview.contains("개인 루틴"))
        assertFalse(preview.contains("secret-id"))
        assertFalse(preview.contains("07:00"))
        assertNull(notionWeeklyPreview(today, emptySet(), null, review))
        assertNull(notionWeeklyPreview(today, setOf(NotionWeeklyItem.GOAL), null, review))
    }

    @Test fun weeklyFocusAggregatesOnlyCompletedMinutesFromTheSelectedWeek() {
        val focus = FocusState(weeklyGoal = 100, sessions = listOf(
            FocusSession("recent", today, 15),
            FocusSession("previous-week", today.minusDays(7), 25),
            FocusSession("future", today.plusDays(1), 10),
        ))
        val preview = checkNotNull(notionWeeklyPreview(today, setOf(NotionWeeklyItem.GOAL), focus, null))
        assertTrue(preview.contains("100분 중 15분"))
        assertFalse(preview.contains("recent"))
        assertFalse(preview.contains(NotionWeeklyItem.COMPLETION.label))
        assertFalse(preview.contains(NotionWeeklyItem.REVIEW.label))
    }
}
