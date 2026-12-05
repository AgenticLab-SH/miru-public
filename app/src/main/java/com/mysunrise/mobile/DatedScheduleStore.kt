package com.mysunrise.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal class ScheduleChangedException(val schedules: List<DatedSchedule>) :
    IllegalStateException("원래 일정이 바뀌었어요. 상세를 다시 열어 주세요.")

internal data class DatedScheduleSnapshot(val schedules: List<DatedSchedule>, val undoDraft: DatedSchedule? = null)

internal class DatedScheduleStore(private val file: Path) {
    fun read(): List<DatedSchedule> = synchronized(writeLock) { readFile() }
    fun readSnapshot(): DatedScheduleSnapshot = synchronized(writeLock) { readSnapshotFile() }

    fun save(schedule: DatedSchedule): List<DatedSchedule> = synchronized(writeLock) {
        writeFile(readFile().filterNot { it.id == schedule.id } + schedule)
    }

    fun updateOccurrence(expected: DatedSchedule, change: (DatedSchedule) -> DatedSchedule): DatedSchedule? =
        synchronized(writeLock) {
            val current = readFile()
            if (current.firstOrNull { it.id == expected.id } != expected) return@synchronized null
            val updated = change(expected)
            if (updated != expected) writeFile(current.map { if (it.id == expected.id) updated else it })
            updated
        }

    fun edit(
        expected: DatedSchedule,
        edited: DatedSchedule,
        seriesSnapshot: List<DatedSchedule>? = null,
    ): List<DatedSchedule> = synchronized(writeLock) {
        val current = readFile()
        require(expected.id == edited.id)
        if (current.firstOrNull { it.id == expected.id } != expected) throw ScheduleChangedException(current)
        if (seriesSnapshot == null) {
            val series = expected.series?.let { membership ->
                // Checklist progress is local to each date and does not prevent later group edits.
                val localChange = expected.title != edited.title || expected.start != edited.start ||
                    expected.end != edited.end || expected.fixed != edited.fixed ||
                    expected.reminderMinutes != edited.reminderMinutes
                membership.copy(editedSeparately = membership.editedSeparately || localChange)
            }
            val updated = expected.copy(title = edited.title, start = edited.start, end = edited.end,
                fixed = edited.fixed, checklist = edited.checklist, reminderMinutes = edited.reminderMinutes,
                series = series).resetChangedReminder(expected)
            return@synchronized writeFile(current.map { if (it.id == expected.id) updated else it })
        }
        val members = checkSeries(current, expected, seriesSnapshot)
        val ids = members.mapTo(mutableSetOf()) { it.id }
        val shift = ChronoUnit.DAYS.between(expected.start.toLocalDate(), edited.start.toLocalDate())
        val shiftedRange = expected.series?.range?.shifted(shift)
        writeFile(current.map { row ->
            if (row.id !in ids) row else {
                val updated = if (row.isSeriesException) row else editSeriesMember(row, expected, edited)
                shiftedRange?.let { updated.withSeriesRange(it) } ?: updated
            }
        })
    }

    fun changeSeriesEnd(
        expected: DatedSchedule, seriesSnapshot: List<DatedSchedule>, last: LocalDate,
    ): List<DatedSchedule> = synchronized(writeLock) {
        val current = readFile()
        val members = checkSeries(current, expected, seriesSnapshot)
        val range = checkNotNull(editableSeriesRange(members))
        if (last == range.last) return@synchronized current
        val change = planSeriesRangeChange(members, expected, range, last)
        val ids = members.mapTo(mutableSetOf()) { it.id }
        val existingIds = current.mapTo(mutableSetOf()) { it.id }
        check(change.added.none { it.id in existingIds })
        val updatedRange = range.copy(last = last)
        writeFile(current.filterNot { it.id in change.removedIds }.map { row ->
            if (row.id in ids) row.withSeriesRange(updatedRange) else row
        } + change.added)
    }

    private fun checkSeries(
        current: List<DatedSchedule>, expected: DatedSchedule, snapshot: List<DatedSchedule>,
    ): List<DatedSchedule> {
        val id = checkNotNull(expected.series).seriesId
        check(!expected.isSeriesException)
        val members = current.filter { it.series?.seriesId == id }
        if (members.none { it == expected } || members.associateBy { it.id } != snapshot.associateBy { it.id }) {
            throw ScheduleChangedException(current)
        }
        return members
    }

    fun delete(expected: DatedSchedule): List<DatedSchedule> = synchronized(writeLock) {
        val schedules = readFile()
        if (schedules.firstOrNull { it.id == expected.id } != expected) {
            throw ScheduleChangedException(schedules)
        }
        val updated = schedules.filterNot { it.id == expected.id }
        val series = expected.series
        val range = series?.range
        if (range == null) return@synchronized writeFile(updated)
        val remainingRange = range.copy(deletedIds = range.deletedIds + expected.id)
        writeFile(updated.map { row ->
            if (row.series?.seriesId == series.seriesId) row.withSeriesRange(remainingRange) else row
        })
    }

    fun importNew(schedules: List<DatedSchedule>): List<DatedSchedule> = synchronized(writeLock) {
        val current = readFile()
        val existingIds = current.mapTo(mutableSetOf()) { it.id }
        val additions = schedules.filter { existingIds.add(it.id) }
        if (additions.isEmpty()) current else writeFile(current + additions)
    }

    fun saveDraft(draft: DatedSchedule, rejectChanged: Boolean = false): DatedScheduleSnapshot = synchronized(writeLock) {
        val snapshot = readSnapshotFile()
        val current = snapshot.schedules
        val existing = current.firstOrNull { it.id == draft.id }
        if (existing != null) {
            if (rejectChanged && existing != draft) throw ScheduleChangedException(current)
            return@synchronized snapshot
        }
        check(!draft.fixed && draft.series == null && draft.checklist.isEmpty() && draft.reminderMinutes == null &&
            draft.goalActionId == null && draft.progress == null)
        check(conflictingSchedule(draft, current) == null)
        DatedScheduleSnapshot(writeFile(current + draft, draft), draft)
    }

    fun undoDraft(expected: DatedSchedule): List<DatedSchedule> = synchronized(writeLock) {
        val snapshot = readSnapshotFile()
        if (snapshot.undoDraft != expected || snapshot.schedules.firstOrNull { it.id == expected.id } != expected) {
            throw ScheduleChangedException(snapshot.schedules)
        }
        writeFile(snapshot.schedules.filterNot { it.id == expected.id }, undoDraft = null)
    }

    fun applyProposal(original: DatedSchedule, proposal: DatedSchedule): List<DatedSchedule> =
        replaceProposalTimes(original, proposal, checkOverlap = true)

    fun undoProposal(before: DatedSchedule, after: DatedSchedule): List<DatedSchedule> =
        // A manual schedule may have occupied an overlapping slot before GPT moved it.
        replaceProposalTimes(after, before, checkOverlap = false)

    fun applyMoves(moves: List<ScheduleMove>): List<DatedSchedule> =
        replaceMovedSchedules(moves.map { it.before to it.after }, checkOverlap = true)

    fun undoMoves(moves: List<ScheduleMove>): List<DatedSchedule> =
        replaceMovedSchedules(moves.map { it.after to it.before }, checkOverlap = false)

    private fun replaceProposalTimes(
        expected: DatedSchedule,
        replacement: DatedSchedule,
        checkOverlap: Boolean,
    ): List<DatedSchedule> {
        check(replacement.copy(start = expected.start, end = expected.end,
            snoozedUntil = expected.snoozedUntil, lastReminderAt = expected.lastReminderAt) == expected)
        return replaceMovedSchedules(listOf(expected to replacement), checkOverlap)
    }

    private fun replaceMovedSchedules(
        changes: List<Pair<DatedSchedule, DatedSchedule>>,
        checkOverlap: Boolean,
    ): List<DatedSchedule> = synchronized(writeLock) {
        val schedules = readFile()
        val current = schedules.associateBy { it.id }
        if (changes.any { (expected, _) -> current[expected.id] != expected || !expected.canReschedule }) {
            throw ScheduleChangedException(schedules)
        }
        val replacements = changes.associate { (expected, replacement) -> expected.id to replacement }
        check(replacements.isNotEmpty() && replacements.size == changes.size)
        val updated = schedules.map { replacements[it.id] ?: it }
        if (checkOverlap) check(replacements.values.none { conflictingSchedule(it, updated) != null }) { "다른 일정과 겹쳐요." }
        writeFile(updated)
    }

    private fun writeFile(
        updated: List<DatedSchedule>,
        undoDraft: DatedSchedule? = readSnapshotFile().undoDraft,
    ): List<DatedSchedule> {
        val rows = JSONArray()
        for (item in updated) {
            val checklist = JSONArray()
            for (step in item.checklist) {
                checklist.put(JSONObject().put("text", step.text).put("done", step.done))
            }
            val row = JSONObject().put("id", item.id).put("title", item.title)
                .put("start", item.start.toString()).put("end", item.end.toString()).put("fixed", item.fixed)
                .put("checklist", checklist).put("reminderMinutes", item.reminderMinutes ?: JSONObject.NULL)
            item.goalActionId?.let { row.put("goalActionId", it) }
            item.progress?.let { row.put("progress", it.name) }
            item.snoozedUntil?.let { row.put("snoozedUntil", it.toString()) }
            item.lastReminderAt?.let { row.put("lastReminderAt", it.toString()) }
            item.actualStartedAt?.let { row.put("actualStartedAt", it.toString()) }
            item.actualCompletedAt?.let { row.put("actualCompletedAt", it.toString()) }
            item.series?.let {
                val series = JSONObject().put("id", it.seriesId)
                    .put("start", it.baseStart.toString()).put("end", it.baseEnd.toString())
                    .put("separate", it.editedSeparately)
                it.range?.let { range ->
                    series.put("range", JSONObject().put("repeat", range.repeat.name)
                        .put("first", range.first.toString()).put("last", range.last.toString())
                        .put("deletedIds", JSONArray(range.deletedIds.sorted())).put("legacy", range.legacy))
                }
                row.put("series", series)
            }
            rows.put(row)
        }
        val version = if (updated.any { it.series?.range != null }) 3 else 2
        val payload = JSONObject().put("version", version).put("schedules", rows)
        if (undoDraft != null && undoDraft in updated) {
            payload.put("undoDraft", JSONObject().put("id", undoDraft.id).put("title", undoDraft.title)
                .put("start", undoDraft.start.toString()).put("end", undoDraft.end.toString()))
        }
        val temp = Files.createTempFile(file.parent, "schedule-", ".tmp")
        try {
            FileOutputStream(temp.toFile()).use { output ->
                output.write(payload.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
        return updated
    }

    private fun readFile(): List<DatedSchedule> = readSnapshotFile().schedules

    private fun readSnapshotFile(): DatedScheduleSnapshot {
        if (Files.notExists(file)) return DatedScheduleSnapshot(emptyList())
        val payload = JSONObject(String(Files.readAllBytes(file), Charsets.UTF_8))
        val version = payload.getInt("version")
        require(version in 1..3) { "Unsupported schedule file version" }
        val rows = payload.getJSONArray("schedules")
        val schedules = List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val checklist = if (row.has("checklist")) {
                val steps = row.getJSONArray("checklist")
                List(steps.length()) { stepIndex ->
                    val step = steps.getJSONObject(stepIndex)
                    ScheduleChecklistItem(step.getString("text"), step.getBoolean("done"))
                }
            } else emptyList()
            val series = if (version >= 2 && row.has("series")) row.getJSONObject("series").let {
                val range = if (version == 3 && it.has("range")) it.getJSONObject("range").let { data ->
                    val deleted = data.getJSONArray("deletedIds")
                    ScheduleSeriesRange(ScheduleRepeat.valueOf(data.getString("repeat")),
                        LocalDate.parse(data.getString("first")), LocalDate.parse(data.getString("last")),
                        List(deleted.length()) { index -> deleted.getString(index) }.toSet(), data.getBoolean("legacy"))
                } else null
                ScheduleOccurrence(it.getString("id"), LocalDateTime.parse(it.getString("start")),
                    LocalDateTime.parse(it.getString("end")), it.getBoolean("separate"), range)
            } else null
            DatedSchedule(row.getString("id"), row.getString("title"),
                LocalDateTime.parse(row.getString("start")), LocalDateTime.parse(row.getString("end")),
                row.getBoolean("fixed"), checklist,
                if (row.isNull("reminderMinutes")) null else row.getInt("reminderMinutes"), series,
                if (row.isNull("goalActionId")) null else row.getString("goalActionId"),
                if (row.isNull("progress")) null else ScheduleProgress.valueOf(row.getString("progress")),
                if (row.isNull("snoozedUntil")) null else Instant.parse(row.getString("snoozedUntil")),
                if (row.isNull("lastReminderAt")) null else Instant.parse(row.getString("lastReminderAt")),
                actualStartedAt = if (row.isNull("actualStartedAt")) null else Instant.parse(row.getString("actualStartedAt")),
                actualCompletedAt = if (row.isNull("actualCompletedAt")) null else Instant.parse(row.getString("actualCompletedAt")))
        }
        require(schedules.distinctBy { it.id }.size == schedules.size) { "Duplicate schedule IDs" }
        val loaded = if (version == 1) recoverLegacySeries(schedules) else schedules
        val undo = payload.optJSONObject("undoDraft")
        val undoDraft = undo?.let {
            loaded.firstOrNull { row ->
                row.id == it.optString("id") && row.title == it.optString("title") &&
                    row.start.toString() == it.optString("start") && row.end.toString() == it.optString("end") &&
                    !row.fixed && row.series == null && row.checklist.isEmpty() && row.reminderMinutes == null &&
                    row.goalActionId == null && row.progress == null
            }
        }
        return DatedScheduleSnapshot(loaded, undoDraft)
    }

    private companion object {
        val writeLock = Any()
    }
}
