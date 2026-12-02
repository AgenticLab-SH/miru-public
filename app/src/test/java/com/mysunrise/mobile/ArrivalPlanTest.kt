package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.LocalTime

class ArrivalPlanTest {
    @get:Rule val folder = TemporaryFolder()
    private fun at(value: String) = LocalDateTime.parse(value)

    @Test fun reversesDeadlineAcrossMidnightAndListsExactIntervals() {
        val plan = planArrival(at("2026-12-02T00:40"), travel = 30, buffer = 10, prepare = 20, sunrise = 10)
        assertEquals(at("2026-12-02T00:00"), plan.leaveBy)
        assertEquals(at("2026-12-01T23:40"), plan.wake)
        assertEquals(at("2026-12-01T23:30"), plan.sunrise)
        assertEquals(listOf("일출", "준비", "이동 여유", "이동"), plan.phases.map { it.label })
        assertTrue(plan.phases.zipWithNext().all { (earlier, later) -> earlier.end == later.start })
    }

    @Test fun previewListsFixedFlexibleAndOvernightRoutineWithHalfOpenEdges() {
        val phase = ArrivalPhase("준비", at("2026-12-02T00:00"), at("2026-12-02T00:20"))
        val fixed = DatedSchedule("fixed", "합성 고정", phase.start, phase.start.plusMinutes(5), fixed = true)
        val flexible = DatedSchedule("flex", "합성 유연", phase.end.minusMinutes(5), phase.end, fixed = false)
        val touching = fixed.copy(id = "boundary", start = phase.end, end = phase.end.plusMinutes(10))
        val routine = Routine("overnight", "전날부터 이어지는 루틴", LocalTime.of(23, 55), LocalTime.of(0, 10))
        assertEquals(listOf("고정 일정 · 합성 고정", "유연 일정 · 합성 유연", "루틴 · 전날부터 이어지는 루틴"),
            phase.conflictLabels(listOf(fixed, flexible, touching), listOf(routine)))
    }

    @Test fun omitsZeroLengthPhasesAndRejectsOutOfRangeMinutes() {
        val arrival = at("2026-12-02T09:00")
        val plan = planArrival(arrival, 45, 0, 0, 30)
        assertEquals(plan.leaveBy, plan.wake)
        assertEquals(listOf("일출", "이동"), plan.phases.map { it.label })
        assertThrows(IllegalArgumentException::class.java) { planArrival(arrival, 0, 0, 0, 30) }
        assertThrows(IllegalArgumentException::class.java) { planArrival(arrival, 45, -1, 0, 30) }
    }

    @Test fun repeatedPreviewLeavesFixedSchedulesAndUndoSnapshotUnchanged() {
        val file = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(file)
        val date = "2026-12-02"
        val fixed = DatedSchedule("fixed", "합성 고정", at("${date}T08:15"), at("${date}T08:20"), fixed = true)
        val draft = parseScheduleDraft("""{"title":"합성 초안","date":"2026-12-02","start":"09:30","end":"10:00"}""")
        store.save(fixed)
        store.saveDraft(draft)
        val before = Files.readAllBytes(file)
        repeat(3) {
            val plan = planArrival(at("${date}T09:00"), travel = 30, buffer = 10, prepare = 15, sunrise = 10)
            val conflicts = plan.phases.flatMap { it.conflictLabels(store.read(), emptyList()) }
            assertEquals(listOf("고정 일정 · 합성 고정"), conflicts)
        }
        assertArrayEquals(before, Files.readAllBytes(file))
        assertEquals(DatedScheduleSnapshot(listOf(fixed, draft), draft), DatedScheduleStore(file).readSnapshot())
    }
}
