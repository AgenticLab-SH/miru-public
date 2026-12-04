package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant
import java.time.ZoneId

class DatedScheduleTest {
    @get:Rule val files = TemporaryFolder()
    private val day = LocalDate.of(2026, 11, 22)

    @Test fun todayStartsAtTheNextQuarterHourIncludingAcrossMidnight() {
        assertEquals(day.atTime(9, 45), defaultScheduleStart(day, day.atTime(9, 34, 29)))
        assertEquals(day.atTime(10, 0), defaultScheduleStart(day, day.atTime(9, 45)))
        assertEquals(day.plusDays(1).atStartOfDay(), defaultScheduleStart(day, day.atTime(23, 59)))
        assertEquals(day.plusDays(1).atTime(7, 0), defaultScheduleStart(day.plusDays(1), day.atTime(23, 59)))
    }

    @Test fun overnightScheduleReusesItsIdAndClipsEachDay() {
        val event = schedule("overnight", "23:30", "00:15")
        val first = checkNotNull(event.onDay(day))
        val second = checkNotNull(event.onDay(day.plusDays(1)))
        assertEquals(event.clockId, first.id)
        assertEquals(first.id, second.id)
        assertEquals(30, first.durationMinutes)
        assertEquals(15, second.durationMinutes)
        assertFalse(first.isActiveAt(0))
        assertTrue(second.isActiveAt(0))
        assertFalse(second.isActiveAt(15))
        assertEquals("23:30 – 다음 날 00:15", event.timeLabelOn(day))
        assertEquals("전날 23:30 – 00:15", event.timeLabelOn(day.plusDays(1)))
        assertNull(event.onDay(day.minusDays(1)))
        assertNull(event.onDay(day.plusDays(2)))
    }

    @Test fun midnightEndDoesNotCreateAnotherDayRow() {
        val event = schedule("midnight", "23:30", "00:00")
        assertEquals(30, event.onDay(day)?.durationMinutes)
        assertNull(event.onDay(day.plusDays(1)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun equalTimesAreRejected() {
        schedule("invalid", "07:00", "07:00")
    }

    @Test fun reopeningReadsSavedDateTimesAndFixedValueWithoutDuplicatingTheId() {
        val path = files.root.toPath().resolve("dated-schedules-v1.json")
        val store = DatedScheduleStore(path)
        assertTrue(store.read().isEmpty())
        val original = schedule("first", "07:00", "08:00")
        store.save(original)
        assertEquals(listOf(original), DatedScheduleStore(path).read())

        val another = schedule("second", "11:00", "12:00")
        DatedScheduleStore(path).save(another)
        val updated = schedule(original.id, "23:30", "00:15").copy(fixed = true)
        store.save(updated)
        val saved = DatedScheduleStore(path).read()
        assertEquals(2, saved.size)
        assertEquals(mapOf(original.id to updated, another.id to another), saved.associateBy { it.id })
    }

    @Test fun goalActionLinkSurvivesReopeningScheduleEditsAndTimeMoves() {
        val path = files.root.toPath().resolve("dated-schedules-v1.json")
        val store = DatedScheduleStore(path)
        val original = schedule("first", "07:00", "08:00").copy(goalActionId = "goal-1")
        store.save(original)
        val reopened = DatedScheduleStore(path)
        assertEquals(original, reopened.read().single())
        val edited = original.copy(title = "새 이름")
        reopened.edit(original, edited)
        val moved = edited.copy(start = edited.start.plusHours(1), end = edited.end.plusHours(1))
        reopened.applyProposal(edited, moved)
        assertEquals(moved, store.read().single())
        reopened.undoProposal(edited, moved)
        assertEquals(edited, store.read().single())
    }

    @Test fun corruptOrUnsupportedDataCannotBeReplacedByASave() {
        val path = files.root.toPath().resolve("dated-schedules-v1.json")
        for (original in listOf("{", """{"version":4,"schedules":[]}""")) {
            Files.write(path, original.toByteArray(Charsets.UTF_8))
            val result = runCatching { DatedScheduleStore(path).save(schedule("first", "07:00", "08:00")) }
            assertTrue(result.isFailure)
            assertArrayEquals(original.toByteArray(Charsets.UTF_8), Files.readAllBytes(path))
        }
    }

    @Test fun checklistIsBackwardCompatibleAndDeletionChecksTheSavedValue() {
        val path = files.root.toPath().resolve("dated-schedules-v1.json")
        Files.write(path, """{"version":1,"schedules":[{"id":"first","title":"일정 first","start":"2026-11-22T07:00","end":"2026-11-22T08:00","fixed":false}]}""".toByteArray(Charsets.UTF_8))
        val store = DatedScheduleStore(path)
        val original = schedule("first", "07:00", "08:00")
        assertEquals(listOf(original), store.read())
        val edited = original.copy(checklist = listOf(ScheduleChecklistItem("준비", true), ScheduleChecklistItem("검토", false)))
        val other = schedule("second", "09:00", "10:00")
        store.save(edited)
        store.save(other)
        assertEquals(listOf(edited, other), DatedScheduleStore(path).read())
        assertThrows(ScheduleChangedException::class.java) { store.delete(original) }
        assertEquals(listOf(edited, other), DatedScheduleStore(path).read())
        assertEquals(listOf(other), store.delete(edited))
        assertEquals(listOf(other), DatedScheduleStore(path).read())
    }

    @Test fun weekShowsBothDaysOfAnOvernightScheduleUnderTheSameId() {
        val event = schedule("night", "23:30", "00:15")
        val monday = day.plusDays(1)
        val release = schedule("monday", "06:00", "07:00").let {
            it.copy(start = it.start.plusDays(1), end = it.end.plusDays(1), fixed = true)
        }
        assertEquals(listOf(event), scheduleWeek(day, listOf(release, event))[day])
        val nextWeek = scheduleWeek(monday, listOf(release, event))
        assertEquals(listOf(event, release), nextWeek[monday])
        assertEquals(emptyList<DatedSchedule>(), nextWeek[monday.plusDays(1)])
    }

    @Test fun weeklyOccurrencesKeepTheirOwnIdsAndAlarmTimeAcrossMidnight() {
        val first = schedule("series", "00:05", "00:35").copy(reminderMinutes = 10)
        val copies = scheduledOccurrences(first, ScheduleRepeat.WEEKLY)
        assertEquals(8, copies.size)
        assertEquals(8, copies.map { it.id }.distinct().size)
        assertEquals(first, copies.first().copy(series = null))
        assertEquals(first.start.plusWeeks(7), copies.last().start)
        assertEquals(copies, scheduledOccurrences(first, ScheduleRepeat.WEEKLY))
        assertEquals(Instant.parse("2026-11-21T14:55:00Z"), reminderAt(first, ZoneId.of("Asia/Seoul")))
        val store = DatedScheduleStore(files.root.toPath().resolve("dated-schedules-v1.json"))
        store.importNew(copies)
        store.delete(copies[2])
        assertEquals(copies.filterIndexed { index, _ -> index != 2 }, store.read())
    }

    @Test fun customEndIncludesMatchingStartDatesWithoutChangingOccurrenceIds() {
        val first = schedule("custom-series", "23:50", "00:15").copy(reminderMinutes = 10)
        val repeat = ScheduleRepeat.WEEKLY
        val end = day.plusWeeks(9)
        val custom = scheduledOccurrences(first, repeat, end)
        assertEquals(10, custom.size)
        assertEquals(scheduledOccurrences(first, repeat), custom.take(8))
        assertEquals(custom.dropLast(1), scheduledOccurrences(first, repeat, end.minusDays(1)))
        val last = custom.last()
        assertEquals(end, last.start.toLocalDate())
        assertEquals(end.plusDays(1), last.end.toLocalDate())
        assertEquals(last.start.minusMinutes(10).atZone(ZoneId.of("Asia/Seoul")).toInstant(),
            reminderAt(last, ZoneId.of("Asia/Seoul")))

        val path = files.root.toPath().resolve("custom-series.json")
        val store = DatedScheduleStore(path)
        store.importNew(custom)
        store.delete(custom[8])
        val reopened = DatedScheduleStore(path).read()
        assertEquals(custom.filterIndexed { index, _ -> index != 8 }, reopened)
        val selected = reopened.first()
        val shifted = selected.copy(start = selected.start.plusMinutes(5), end = selected.end.plusMinutes(5))
        val edited = store.edit(selected, shifted, reopened)
        assertEquals(last.id, edited.last().id)
        assertEquals(reminderAt(last, ZoneId.of("Asia/Seoul"))?.plusSeconds(300),
            reminderAt(edited.last(), ZoneId.of("Asia/Seoul")))
        assertEquals(edited, DatedScheduleStore(path).read())
    }

    @Test fun customDailyRangeCanShortenToOneAndRejectsInvalidOrExcessiveDates() {
        val first = schedule("short-series", "07:00", "07:30")
        val repeat = ScheduleRepeat.DAILY
        assertEquals(listOf(first), scheduledOccurrences(first, repeat, day))
        assertEquals(3, scheduledOccurrences(first, repeat, day.plusDays(2)).size)
        assertEquals(MAX_SCHEDULE_OCCURRENCES,
            scheduledOccurrences(first, repeat, day.plusDays((MAX_SCHEDULE_OCCURRENCES - 1).toLong())).size)
        assertThrows(IllegalArgumentException::class.java) {
            scheduledOccurrences(first, repeat, day.minusDays(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            scheduledOccurrences(first, repeat, day.plusDays(MAX_SCHEDULE_OCCURRENCES.toLong()))
        }
    }

    @Test fun changingStoredRangeKeepsExceptionsAndDeletedIdsAcrossShortenAndExtend() {
        val path = files.root.toPath().resolve("series-range.json")
        val store = DatedScheduleStore(path)
        val zone = ZoneId.of("Asia/Seoul")
        val first = schedule("range", "00:05", "00:35").copy(reminderMinutes = 10,
            checklist = listOf(ScheduleChecklistItem("준비", false)))
        val rows = newScheduledOccurrences(first, ScheduleRepeat.WEEKLY, day.plusWeeks(5))
        val unrelated = schedule("unrelated", "09:00", "10:00")
        store.importNew(rows + unrelated)
        val exception = rows[2].copy(title = "개별 수정", start = rows[2].start.plusHours(1),
            end = rows[2].end.plusHours(1), reminderMinutes = 20)
        val completed = rows[4].copy(checklist = listOf(ScheduleChecklistItem("준비", true)))
        store.edit(rows[2], exception)
        store.edit(rows[4], completed)
        val before = store.delete(rows[3]).filter { it.series != null }

        val shortened = store.changeSeriesEnd(before.last(), before, day.plusWeeks(1).plusDays(2))
        assertEquals(setOf(rows[0].id, rows[1].id, exception.id, completed.id, unrelated.id),
            shortened.map { it.id }.toSet())
        val reopened = DatedScheduleStore(path).read()
        assertEquals(shortened, reopened)
        val survivors = reopened.filter { it.series != null }
        val shifted = store.edit(survivors.first(), survivors.first().let {
            it.copy(start = it.start.plusDays(1), end = it.end.plusDays(1))
        }, survivors).filter { it.series != null }
        val end = day.plusWeeks(6).plusDays(1)
        val extended = store.changeSeriesEnd(shifted.first(), shifted, end).associateBy { it.id }
        assertEquals(extended, DatedScheduleStore(path).read().associateBy { it.id })
        assertNull(extended[rows[3].id])
        assertEquals(unrelated, extended[unrelated.id])
        val savedException = extended.getValue(exception.id)
        assertTrue(savedException.isSeriesException)
        assertEquals(exception.copy(series = null), savedException.copy(series = null))
        assertEquals(reminderAt(exception, zone), reminderAt(savedException, zone))
        assertEquals(completed.checklist, extended.getValue(completed.id).checklist)
        assertEquals(rows[5].start.plusDays(1), extended.getValue(rows[5].id).start)
        val added = extended.values.single { it.start.toLocalDate() == end }
        assertEquals(first.checklist, added.checklist)
        assertEquals(end.minusDays(1).atTime(23, 55).atZone(zone).toInstant(), reminderAt(added, zone))
    }

    @Test fun singleRemainingOccurrenceCanExtendAndStaleRangeCannotOverwriteOtherEdits() {
        val path = files.root.toPath().resolve("single-repeat.json")
        val store = DatedScheduleStore(path)
        val first = schedule("single-repeat", "07:00", "08:00")
        val single = newScheduledOccurrences(first, ScheduleRepeat.DAILY, day)
        store.importNew(single)
        val extended = store.changeSeriesEnd(single.single(), single, day.plusDays(2))
        val shortened = store.changeSeriesEnd(extended.first(), extended, day)
        assertEquals(single, shortened)
        val reopened = DatedScheduleStore(path).read()
        assertEquals(single, reopened)
        val restored = store.changeSeriesEnd(reopened.single(), reopened, day.plusDays(2))
        assertEquals(extended, restored)
        store.edit(restored.last(), restored.last().copy(title = "수동 수정"))
        val currentBytes = Files.readAllBytes(path)
        assertThrows(ScheduleChangedException::class.java) {
            store.changeSeriesEnd(restored.first(), restored, day)
        }
        assertArrayEquals(currentBytes, Files.readAllBytes(path))
    }

    @Test fun legacyRangeCanShortenWithoutRecreatingPreviouslyDeletedOccurrences() {
        val path = files.root.toPath().resolve("legacy-range.json")
        val store = DatedScheduleStore(path)
        val rows = scheduledOccurrences(schedule("legacy-range", "07:00", "08:00"), ScheduleRepeat.WEEKLY)
        val legacy = listOf(rows.first(), rows[2], rows[4])
        store.importNew(legacy)
        val snapshot = store.read()
        assertEquals(legacy, snapshot)
        val range = checkNotNull(editableSeriesRange(snapshot))
        assertTrue(range.legacy)
        assertThrows(IllegalArgumentException::class.java) {
            store.changeSeriesEnd(snapshot.first(), snapshot, range.last.plusWeeks(1))
        }
        val shortened = store.changeSeriesEnd(snapshot.first(), snapshot, day.plusWeeks(2))
        assertEquals(listOf(rows[0].id, rows[2].id), shortened.map { it.id })
        assertFalse(checkNotNull(editableSeriesRange(DatedScheduleStore(path).read())).allows(range.last))
    }

    @Test fun v2RestoredRowsSurviveV3WriteAndRepeatedRestore() {
        val backupPath = files.root.toPath().resolve("backup-v2.json")
        val backup = DatedScheduleStore(backupPath)
        val first = schedule("restored-series", "00:05", "00:35").copy(reminderMinutes = 10)
        val legacy = scheduledOccurrences(first, ScheduleRepeat.DAILY)
        backup.importNew(legacy)
        backup.edit(legacy[1], legacy[1].copy(title = "개별 일정", fixed = true))
        val archived = backup.read()
        val originalBytes = Files.readAllBytes(backupPath)
        assertEquals(2, org.json.JSONObject(String(originalBytes, Charsets.UTF_8)).getInt("version"))

        val path = files.root.toPath().resolve("restored-schedules.json")
        val store = DatedScheduleStore(path)
        store.importNew(archived)
        val edited = archived.first().copy(title = "복원 후 수정")
        store.edit(archived.first(), edited)
        val restored = store.read()
        val future = newScheduledOccurrences(first.copy(id = "new-series"), ScheduleRepeat.WEEKLY, day.plusWeeks(2))
        store.importNew(future)
        val withDeletion = store.delete(future[1])
        val beforeRetry = Files.readAllBytes(path)
        assertEquals(3, org.json.JSONObject(String(beforeRetry, Charsets.UTF_8)).getInt("version"))

        val reopened = DatedScheduleStore(path)
        assertEquals(withDeletion, reopened.read())
        assertEquals(withDeletion, reopened.importNew(backup.read()))
        assertEquals(restored, reopened.read().filter { it.series?.seriesId == first.id })
        assertTrue(reopened.read().first { it.id == legacy[1].id }.isSeriesException)
        assertEquals(setOf(future[1].id), reopened.read().first { it.id == future.first().id }.series?.range?.deletedIds)
        assertArrayEquals(beforeRetry, Files.readAllBytes(path))
        assertArrayEquals(originalBytes, Files.readAllBytes(backupPath))
    }

    private fun schedule(id: String, startText: String, endText: String): DatedSchedule {
        val start = LocalTime.parse(startText)
        val end = LocalTime.parse(endText)
        return DatedSchedule(id, "일정 $id", day.atTime(start), datedScheduleEnd(day, start, end), fixed = false)
    }

    @Test fun legacySeriesRetainsMovedDeletedAndCompletedOccurrences() {
        val first = schedule("legacy", "23:30", "00:15").copy(reminderMinutes = 10)
        val rows = scheduledOccurrences(first, ScheduleRepeat.WEEKLY)
        val moved = rows[1].copy(start = rows[1].start.plusHours(2), end = rows[1].end.plusHours(2))
        val done = rows[3].copy(checklist = listOf(ScheduleChecklistItem("준비", true)))
        val original = rows.map { if (it.id == moved.id) moved else if (it.id == done.id) done else it }
            .filterNot { it.id == rows[2].id }
        val file = files.root.toPath().resolve("dated-schedules-v1.json")
        val text = original.joinToString(",", prefix = """{"version":1,"schedules":[""", postfix = "]}") {
            val checklist = if (it.id == done.id) """[{"text":"준비","done":true}]""" else "[]"
            """{"id":"${it.id}","title":"${it.title}","start":"${it.start}","end":"${it.end}","fixed":false,"reminderMinutes":10,"checklist":$checklist}"""
        }
        val legacyBytes = text.toByteArray(Charsets.UTF_8)
        Files.write(file, legacyBytes)
        val store = DatedScheduleStore(file)
        val snapshot = store.read()
        assertArrayEquals(legacyBytes, Files.readAllBytes(file))
        assertEquals(original.map { it.copy(series = null) }, snapshot.map { it.copy(series = null) })
        assertEquals(listOf(moved.id), snapshot.filter { it.isSeriesException }.map { it.id })
        val anchor = snapshot.first()
        val edited = anchor.copy(start = anchor.start.plusHours(1), end = anchor.end.plusHours(1), fixed = true)
        store.edit(anchor, edited, snapshot)
        val persisted = DatedScheduleStore(file).read().associateBy { it.id }
        assertEquals(original.map { it.id }.toSet(), persisted.keys)
        assertEquals(snapshot[1], persisted[moved.id])
        val editedDone = checkNotNull(persisted[done.id])
        assertEquals(done.checklist, editedDone.checklist)
        assertEquals(done.start.plusHours(1), editedDone.start)
        assertTrue(editedDone.fixed)
        assertEquals(reminderAt(done, ZoneId.of("Asia/Seoul"))?.plusSeconds(3600),
            reminderAt(editedDone, ZoneId.of("Asia/Seoul")))
    }

    @Test fun exceptionChangeAndStaleSeriesCannotOverwriteOtherRows() {
        val rows = scheduledOccurrences(schedule("series", "07:00", "08:00"), ScheduleRepeat.DAILY)
        val store = DatedScheduleStore(files.root.toPath().resolve("dated-schedules-v1.json"))
        store.importNew(rows)
        val separate = rows[1].copy(title = "다른 일정", reminderMinutes = 10)
        val current = store.edit(rows[1], separate)
        assertTrue(current[1].isSeriesException)
        assertThrows(ScheduleChangedException::class.java) {
            store.edit(rows.first(), rows.first().copy(title = "새 이름"), rows)
        }
        assertEquals(current, store.read())
        val changed = store.edit(current.first(), current.first().copy(title = "새 이름"), current)
        assertEquals(current[1], changed[1])
        assertTrue(changed.filterIndexed { index, _ -> index != 1 }.all { it.title == "새 이름" })
    }

    @Test fun gptMoveAndUndoRetainMembershipAndRestoreGrouping() {
        val rows = scheduledOccurrences(schedule("series", "07:00", "08:00"), ScheduleRepeat.DAILY)
        val path = files.root.toPath().resolve("dated-schedules-v1.json")
        val store = DatedScheduleStore(path)
        store.importNew(rows)
        val first = rows.first()
        val moved = first.copy(start = first.start.plusHours(1), end = first.end.plusHours(1))
        assertTrue(store.applyProposal(first, moved).first().isSeriesException)
        assertEquals(moved, DatedScheduleStore(path).read().first())
        assertEquals(rows, store.undoProposal(first, moved))
        assertFalse(DatedScheduleStore(path).read().first().isSeriesException)
        val orphaned = rows.drop(1).map { it.copy(series = null) }
        assertEquals(orphaned, recoverLegacySeries(orphaned))
    }
}
