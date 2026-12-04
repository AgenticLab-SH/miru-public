package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

class ScheduleDelayTest {
    @get:Rule val folder = TemporaryFolder()
    private val start = LocalDateTime.parse("2026-11-23T21:00")
    private val event = DatedSchedule("move", "합성 일정", start, start.plusMinutes(30), false)

    @Test fun nextFreeSlotPreservesOtherSchedulesAndRespectsHalfOpenBoundaries() {
        val flex = event.copy(id = "flex", start = start.plusMinutes(30), end = start.plusHours(1))
        val fixed = event.copy(id = "fixed", fixed = true, start = start.plusMinutes(90), end = start.plusHours(2))
        val proposal = suggestScheduleDelay(event, 30, listOf(event, flex, fixed))
        assertEquals(event.copy(start = flex.end, end = fixed.start), proposal)
    }

    @Test fun aDelayCannotCrossFixedOrStartOnTheFollowingDay() {
        val fixed = event.copy(id = "fixed", fixed = true, start = start.plusHours(1), end = start.plusHours(2))
        assertNull(suggestScheduleDelay(event, 120, listOf(fixed)))
        assertNull(suggestScheduleDelay(event, 180, emptyList()))
        assertNull(suggestScheduleDelay(fixed, 10, listOf(event)))
        val overnight = suggestScheduleDelay(event, 165, emptyList())
        assertEquals(start.plusMinutes(195), overnight?.end)
    }

    @Test fun delaySkipsRepeatingRoutineAndCascadeStopsAtIt() {
        val routine = Routine("routine", "휴식", start.plusMinutes(45).toLocalTime(), start.plusHours(1).toLocalTime())
        val proposal = suggestScheduleDelay(event, 25, listOf(event), listOf(routine))
        assertEquals(start.plusHours(1), proposal?.start)
        assertNull(suggestScheduleCascade(event, 25, listOf(event), listOf(routine)))
        val fixed = event.copy(id = "fixed", fixed = true, start = start.plusMinutes(75), end = start.plusMinutes(90))
        assertNull(suggestScheduleDelay(event, 25, listOf(event, fixed), listOf(routine)))
    }

    @Test fun missedEventUsesTimeFromNowAndKeepsTheRestOfThePlan() {
        val missed = event.copy(start = start.minusHours(2), end = start.minusMinutes(90))
        val now = start.withSecond(20)
        val routine = Routine("routine", "휴식", start.plusMinutes(15).toLocalTime(), start.plusMinutes(30).toLocalTime())
        val suggested = checkNotNull(suggestScheduleDelay(missed, 5, listOf(missed), listOf(routine), now))
        assertEquals(start.plusMinutes(30), suggested.start)
        assertEquals(start.plusHours(1), suggested.end)

        val store = DatedScheduleStore(folder.root.toPath().resolve("missed.json"))
        store.save(missed)
        val move = ScheduleMove(missed, suggested)
        store.applyMoves(listOf(move))
        assertEquals(suggested, store.read().single())
        store.undoMoves(listOf(move))
        assertEquals(missed, store.read().single())
        assertNull(suggestScheduleDelay(missed, 5, listOf(missed), now = start.toLocalDate().plusDays(1).atStartOfDay()))
    }

    @Test fun cascadeMovesTheCollisionChainAndUndoesTogether() {
        val second = event.copy(id = "second", start = event.end, end = event.end.plusMinutes(15))
        val fixed = event.copy(id = "fixed", fixed = true, start = second.end.plusMinutes(15), end = second.end.plusHours(1))
        val before = listOf(event, second, fixed)
        val moves = checkNotNull(suggestScheduleCascade(event, 15, before))
        assertEquals(listOf(event.id, second.id), moves.map { it.after.id })
        assertEquals(fixed.start, moves.last().after.end)
        assertNull(suggestScheduleCascade(event, 16, before))
        val store = DatedScheduleStore(folder.root.toPath().resolve("state.json"))
        store.importNew(before)
        assertEquals(moves.map { it.after } + fixed, store.applyMoves(moves))
        assertEquals(before, store.undoMoves(moves))
        store.applyMoves(moves)
        val manual = moves.last().after.copy(title = "수동 편집")
        store.save(manual)
        assertThrows(ScheduleChangedException::class.java) { store.undoMoves(moves) }
        assertEquals(setOf(moves.first().after, manual, fixed), store.read().toSet())
    }
}
