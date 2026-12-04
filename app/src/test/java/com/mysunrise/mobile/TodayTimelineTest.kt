package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class TodayTimelineTest {
    private val date = LocalDate.of(2026, 12, 5)

    @Test fun busyAfternoonKeepsTimelineOrderAndJumpsToFirstActiveRowWithOrWithoutUndo() {
        val past = List(24) { index ->
            Routine("past:$index", "지난 일정 $index", LocalTime.NOON.plusMinutes(index * 5L))
        }
        // Equal start times intentionally retain the existing timeline's order across sources.
        val active = listOf(
            row("phone-calendar:1:2:3", "14:00", "16:00"),
            row("dated:meeting", "14:00", "16:30"),
            row("routine", "14:10", "16:00"),
            row("dated:fourth", "14:15", "16:00"),
            row("phone-calendar:4:5:6", "14:20", "16:30"),
        )
        val next = row("dated:next", "16:00", "17:00")
        val timeline = past + active + next
        assertEquals(30, timeline.size)
        val agenda = todayAgenda(timeline, 15 * 60, date)
        assertEquals(active, agenda.current)
        assertEquals(active.take(3), agenda.current.take(TODAY_CURRENT_LIMIT))
        assertEquals(next, agenda.next)
        val jump = TodayTimelineJump(date, checkNotNull(agenda.overflowTargetId()))
        assertEquals(active.first().id, jump.entryId)
        assertEquals(listOf(TodayTimelineSection.HEADING, TodayTimelineSection.TOOLS, TodayTimelineSection.VIEW),
            todayTimelineSections(false))
        assertEquals(27, todayTimelineRowIndex(jump, date, timeline, todayTimelineSections(false)))
        assertEquals(28, todayTimelineRowIndex(jump, date, timeline, todayTimelineSections(true)))
        for (showUndo in listOf(false, true)) {
            val sections = todayTimelineSections(showUndo)
            val renderedKeys = sections.map { it.key } + timeline.map { it.id }
            assertEquals(jump.entryId, renderedKeys[checkNotNull(todayTimelineRowIndex(jump, date, timeline, sections))])
        }
    }

    @Test fun jumpFollowsIdAfterRowsChangeButDoesNotCrossDatesOrTargetMissingRows() {
        val first = row("routine", "13:00", "16:00")
        val target = row("dated:target", "14:00", "16:00")
        val other = row("phone-calendar:1:2:3", "14:15", "16:00")
        val jump = TodayTimelineJump(date, target.id)
        val sections = todayTimelineSections(true)
        assertEquals(5, todayTimelineRowIndex(jump, date, listOf(first, target, other), sections))
        assertEquals(4, todayTimelineRowIndex(jump, date, listOf(target, other), sections))
        assertNull(todayTimelineRowIndex(jump, date, listOf(first, other), sections))
        assertNull(todayTimelineRowIndex(jump, date.plusDays(1), listOf(target), sections))
        assertNull(todayTimelineRowIndex(jump, date, emptyList(), sections))
    }

    @Test fun overflowRequiresFourRemainingCurrentEntriesAndDoesNotTreatNextAsCurrent() {
        val active = List(4) { index -> row("active:$index", "14:00", "16:00") }
        val next = row("dated:next", "17:00", "18:00")
        assertNull(todayAgenda(active.take(3) + next, 15 * 60, date).overflowTargetId())
        assertNull(todayAgenda(listOf(active.first().withCompletionToggled(date)) + active.drop(1) + next,
            15 * 60, date).overflowTargetId())
        assertEquals(active.first().id, todayAgenda(active + next, 15 * 60, date).overflowTargetId())
        assertNull(todayAgenda(emptyList(), 15 * 60, date).overflowTargetId())
    }

    private fun row(id: String, start: String, end: String): Routine =
        Routine(id, id, LocalTime.parse(start), LocalTime.parse(end))
}
