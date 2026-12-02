package com.mysunrise.mobile

import java.nio.file.Files
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScheduleProposalTest {
    @get:Rule val folder = TemporaryFolder()
    private val original = DatedSchedule("first", "합성 일정", LocalDateTime.parse("2026-11-23T07:00"),
        LocalDateTime.parse("2026-11-23T08:00"), fixed = false)
    private val answer = """{"date":"2026-11-24","start":"23:30","end":"00:15"}"""

    @Test fun nextGapSkipsOvernightRoutineAndFixedScheduleWithoutMovingEither() {
        val start = LocalDateTime.parse("2026-11-24T00:10")
        val draft = original.copy(start = start, end = start.plusMinutes(30))
        val overnight = Routine("night", "합성 루틴", LocalTime.of(23, 30), LocalTime.of(0, 30))
        val fixed = draft.copy(id = "fixed", fixed = true, start = start.plusMinutes(25), end = start.plusMinutes(45))
        assertTrue(overlapsRoutine(draft, listOf(overnight)))
        val next = draft.copy(start = fixed.end, end = fixed.end.plusMinutes(30))
        assertEquals(next, fitScheduleAfterConflicts(draft, listOf(fixed), listOf(overnight)))
        assertFalse(overlapsRoutine(next, listOf(overnight)))
        assertNull(conflictingSchedule(next, listOf(fixed)))
    }

    @Test fun nextGapKeepsDayBoundaryAndTreatsPointRoutineAsOneMinute() {
        val end = LocalDateTime.parse("2026-11-25T00:00")
        val draft = original.copy(start = end.minusMinutes(40), end = end.minusMinutes(20))
        val point = Routine("point", "합성 루틴", LocalTime.of(23, 39))
        val exactFit = draft.copy(start = end.minusMinutes(20), end = end)
        assertEquals(exactFit, fitScheduleAfterConflicts(draft, emptyList(), listOf(point)))
        assertNull(fitScheduleAfterConflicts(draft, emptyList(), listOf(point.copy(start = LocalTime.of(23, 40)))))
        assertNull(fitScheduleAfterConflicts(exactFit, emptyList(), listOf(point)))
        val overnight = draft.copy(start = end.minusMinutes(10), end = end.plusMinutes(10))
        assertTrue(overlapsRoutine(overnight, listOf(point.copy(start = LocalTime.MIDNIGHT))))
    }

    @Test fun overnightProposalOnlyChangesTheTimes() {
        val proposal = parseScheduleProposal(answer, original)
        assertEquals(original.id, proposal.id)
        assertEquals(original.title, proposal.title)
        assertEquals(LocalDateTime.parse("2026-11-25T00:15"), proposal.end)
        assertFalse(proposal.fixed)
    }

    @Test fun acceptsOneFencedObjectAndRejectsTrailingText() {
        val fence = "```"
        assertEquals(parseScheduleProposal(answer, original),
            parseScheduleProposal("${fence}json\r\n$answer\r\n$fence", original))
        assertThrows(IllegalArgumentException::class.java) { parseScheduleProposal("$answer {}", original) }
    }

    @Test fun fixedAndInvalidProposalsAreRejected() {
        assertTrue(runCatching { parseScheduleProposal(answer, original.copy(fixed = true)) }.isFailure)
        assertTrue(runCatching { parseScheduleProposal(answer.replace("23:30", "24:00"), original) }.isFailure)
        assertTrue(runCatching { parseScheduleProposal(answer.replace("00:15", "23:30"), original) }.isFailure)
        assertTrue(runCatching { parseScheduleProposal(answer.dropLast(1) + ",\"fixed\":true}", original) }.isFailure)
    }

    @Test fun conflictAndRepeatAreRejectedWithoutChangingOtherSchedules() {
        val store = DatedScheduleStore(folder.root.toPath().resolve("schedules.json"))
        val proposal = parseScheduleProposal(answer, original)
        val fixed = proposal.copy(id = "other", fixed = true)
        store.save(original)
        store.save(fixed)
        assertTrue(runCatching { store.applyProposal(original, proposal) }.isFailure)
        assertEquals(setOf(original, fixed), store.read().toSet())
        val available = proposal.copy(start = fixed.end, end = fixed.end.plusMinutes(30))
        assertEquals(setOf(available, fixed), store.applyProposal(original, available).toSet())
        assertTrue(runCatching { store.applyProposal(original, available) }.isFailure)
        assertEquals(setOf(available, fixed), store.read().toSet())
    }

    @Test fun undoRestoresOriginalSlotAndPreservesOtherSchedulesAfterReopen() {
        val path = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(path)
        val fixed = original.copy(id = "fixed", fixed = true)
        val proposal = parseScheduleProposal(answer, original)
        store.save(original)
        store.save(fixed)
        store.applyProposal(original, proposal)
        assertEquals(setOf(proposal, fixed), DatedScheduleStore(path).read().toSet())

        assertEquals(setOf(original, fixed), store.undoProposal(original, proposal).toSet())
        assertEquals(setOf(original, fixed), DatedScheduleStore(path).read().toSet())
        assertThrows(ScheduleChangedException::class.java) { store.undoProposal(original, proposal) }
    }

    @Test fun undoRejectsChangedScheduleAndMismatchedOriginalId() {
        val path = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(path)
        val proposal = parseScheduleProposal(answer, original)
        store.save(original)
        store.applyProposal(original, proposal)
        assertThrows(IllegalStateException::class.java) {
            store.undoProposal(original.copy(id = "other"), proposal)
        }
        assertEquals(listOf(proposal), store.read())

        for (edited in listOf(
            proposal.copy(title = "수동 변경"),
            proposal.copy(fixed = true),
            proposal.copy(start = proposal.start.plusMinutes(15)),
        )) {
            DatedScheduleStore(path).save(edited)
            val error = assertThrows(ScheduleChangedException::class.java) { store.undoProposal(original, proposal) }
            assertEquals(listOf(edited), error.schedules)
            assertEquals(listOf(edited), store.read())
        }
    }

    @Test fun undoKeepsSavedProposalWhenTheStoreCannotOpen() {
        val path = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(path)
        val proposal = parseScheduleProposal(answer, original)
        store.save(original)
        store.applyProposal(original, proposal)
        val savedFile = path.resolveSibling("applied-schedule.json")
        Files.move(path, savedFile)
        Files.createDirectory(path)

        assertTrue(runCatching { store.undoProposal(original, proposal) }.isFailure)
        assertTrue(Files.isDirectory(path))
        assertEquals(listOf(proposal), DatedScheduleStore(savedFile).read())
    }

    @Test fun savingTheSameGptDraftDoesNotDuplicateOrOverwriteIt() {
        val path = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(path)
        val draft = parseScheduleDraft("""{"title":"합성 초안","date":"2026-11-24","start":"23:30","end":"00:15"}""")
        assertEquals(DatedScheduleSnapshot(listOf(draft), draft), store.saveDraft(draft))
        val edited = draft.copy(title = "편집")
        store.save(edited)
        assertEquals(DatedScheduleSnapshot(listOf(edited)), store.saveDraft(draft))
        assertThrows(IllegalStateException::class.java) {
            store.saveDraft(draft.copy(id = "another"))
        }
    }

    @Test fun serverDraftRetryOnlyAcceptsAnUnchangedEntry() {
        val path = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(path)
        val draft = parseScheduleDraft("""{"title":"합성 일정","date":"2026-11-24","start":"23:30","end":"00:15"}""")
        val saved = store.saveDraft(draft, rejectChanged = true)
        val reopened = DatedScheduleStore(path)
        assertEquals(saved, reopened.saveDraft(draft, rejectChanged = true))

        val edited = draft.copy(title = "사용자가 수정한 일정")
        reopened.edit(draft, edited)
        val before = Files.readAllBytes(path)
        val error = assertThrows(ScheduleChangedException::class.java) {
            reopened.saveDraft(draft, rejectChanged = true)
        }
        assertEquals(listOf(edited), error.schedules)
        assertArrayEquals(before, Files.readAllBytes(path))
    }

    @Test fun approvedGptDraftCanBeUndoneAfterReopenWithoutRemovingOtherSchedules() {
        val path = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(path)
        val fixed = original.copy(fixed = true)
        store.save(fixed)
        val draft = parseScheduleDraft("""{"title":"합성 초안","date":"2026-11-24","start":"23:30","end":"00:15"}""")
        assertEquals(DatedScheduleSnapshot(listOf(fixed)), store.readSnapshot())
        store.saveDraft(draft)

        val reopened = DatedScheduleStore(path)
        assertEquals(DatedScheduleSnapshot(listOf(fixed, draft), draft), reopened.readSnapshot())
        assertEquals(listOf(fixed), reopened.undoDraft(draft))
        assertEquals(DatedScheduleSnapshot(listOf(fixed)), DatedScheduleStore(path).readSnapshot())
        assertThrows(ScheduleChangedException::class.java) { reopened.undoDraft(draft) }
    }

    @Test fun manualEditsAndLaterDraftsInvalidateAnOlderUndo() {
        val path = folder.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(path)
        val draft = parseScheduleDraft("""{"title":"합성 초안","date":"2026-11-24","start":"23:30","end":"00:15"}""")
        store.saveDraft(draft)
        val changed = draft.copy(checklist = listOf(ScheduleChecklistItem("나중에 추가", false)))
        store.edit(draft, changed)
        assertEquals(DatedScheduleSnapshot(listOf(changed)), DatedScheduleStore(path).readSnapshot())
        assertThrows(ScheduleChangedException::class.java) { store.undoDraft(draft) }

        val first = draft.copy(id = "another", start = draft.start.minusHours(2), end = draft.end.minusHours(2))
        val second = first.copy(id = "latest", start = first.start.minusHours(2), end = first.end.minusHours(2))
        store.saveDraft(first)
        store.saveDraft(second)
        assertThrows(ScheduleChangedException::class.java) { store.undoDraft(first) }
        assertEquals(listOf(changed, first), store.undoDraft(second))
    }

    @Test fun routineDraftKeepsAnOvernightDurationAndStableIdentity() {
        val draft = parseRoutineDraft("""{"title":" 준비 ","start":"23:45","end":"00:15"}""")
        val reordered = parseRoutineDraft("""{"end":"00:15","start":"23:45","title":"준비"}""")
        assertEquals(draft, reordered)
        assertEquals(30, draft.durationMinutes)
        assertTrue(draft.completedDates.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            parseRoutineDraft("""{"title":"준비","start":"07:00","end":"07:00"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseRoutineDraft("""{"title":"준비","start":"07:00","end":"08:00","completed":true}""")
        }
    }
}
