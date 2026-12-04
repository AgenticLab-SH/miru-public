package com.mysunrise.mobile

import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

internal fun parseScheduleProposal(text: String, current: DatedSchedule): DatedSchedule {
    require(text.length <= 1024)
    val fields = scheduleDraftObject(text)
    require(fields.keys().asSequence().toSet() == setOf("date", "start", "end"))
    require(current.canReschedule) { "고정했거나 시작·완료한 일정은 직접 편집해 주세요." }
    val times = parseScheduleTimes(fields)
    return current.copy(start = times.first, end = times.second).resetChangedReminder(current)
}

internal fun parseScheduleDraft(text: String): DatedSchedule {
    require(text.length <= 1024)
    val fields = scheduleDraftObject(text)
    require(fields.keys().asSequence().toSet() == setOf("title", "date", "start", "end"))
    val title = fields.getString("title").trim()
    require(title.length in 1..80 && title.none { it.isISOControl() })
    val times = parseScheduleTimes(fields)
    val identity = UUID.nameUUIDFromBytes("gpt-schedule:${times.first}:${times.second}:$title".toByteArray(Charsets.UTF_8))
    return DatedSchedule(identity.toString(), title, times.first, times.second, fixed = false)
}

private val draftFence = Regex("""^\x60{3}(?:json)?[ \t]*\r?\n([\s\S]*?)\r?\n\x60{3}$""", RegexOption.IGNORE_CASE)

private fun scheduleDraftObject(text: String): JSONObject {
    val stripped = text.trim()
    val input = draftFence.matchEntire(stripped)?.groupValues?.get(1) ?: stripped
    val json = org.json.JSONTokener(input)
    val result = json.nextValue() as? JSONObject ?: error("JSON object required")
    require(json.nextClean() == '\u0000')
    return result
}

private fun parseScheduleTimes(fields: JSONObject): Pair<java.time.LocalDateTime, java.time.LocalDateTime> {
    val dateText = fields.getString("date")
    val startText = fields.getString("start")
    val endText = fields.getString("end")
    require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(dateText))
    val date = LocalDate.parse(dateText)
    val start = parseDraftTime(startText)
    val end = parseDraftTime(endText)
    return date.atTime(start) to datedScheduleEnd(date, start, end)
}

internal fun parseRoutineDraft(text: String): Routine {
    require(text.length <= 1024)
    val fields = JSONObject(text.trim())
    require(fields.keys().asSequence().toSet() == setOf("title", "start", "end"))
    val title = fields.getString("title").trim()
    require(title.length in 1..80 && title.none { it.isISOControl() })
    val start = parseDraftTime(fields.getString("start"))
    val end = parseDraftTime(fields.getString("end"))
    val id = UUID.nameUUIDFromBytes("gpt-routine:$start:$end:$title".toByteArray(Charsets.UTF_8))
    return Routine(id.toString(), title, start, end)
}

private fun parseDraftTime(text: String): LocalTime {
    require(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(text))
    return LocalTime.parse(text)
}

internal fun conflictingSchedule(proposal: DatedSchedule, others: List<DatedSchedule>): DatedSchedule? =
    others.firstOrNull {
        it.id != proposal.id && it.start < proposal.end && proposal.start < it.end
    }

internal fun overlapsRoutine(proposal: DatedSchedule, routines: List<Routine>): Boolean =
    routineSlots(proposal, routines).any { (start, end) -> start < proposal.end && proposal.start < end }

internal fun fitScheduleAfterConflicts(
    proposal: DatedSchedule,
    schedules: List<DatedSchedule>,
    routines: List<Routine>,
): DatedSchedule? {
    val duration = Duration.between(proposal.start, proposal.end)
    val dayEnd = proposal.start.toLocalDate().plusDays(1).atStartOfDay()
    val occupied = schedules.filter { it.id != proposal.id }.map { it.start to it.end } +
        routineSlots(proposal, routines)
    var start = proposal.start
    for ((busyStart, busyEnd) in occupied.sortedBy { it.first }) {
        if (busyEnd <= start) continue
        if (busyStart >= start.plus(duration)) break
        start = busyEnd
    }
    val end = start.plus(duration)
    if (start == proposal.start || end > dayEnd) return null
    return proposal.copy(start = start, end = end).resetChangedReminder(proposal)
}

internal fun routineSlots(
    proposal: DatedSchedule,
    routines: List<Routine>,
): List<Pair<LocalDateTime, LocalDateTime>> {
    val day = proposal.start.toLocalDate()
    return listOf(day.minusDays(1), day, day.plusDays(1)).flatMap { date ->
        routines.map { routine ->
            val start = date.atTime(routine.start)
            start to start.plusMinutes((routine.durationMinutes ?: 1).toLong())
        }
    }
}
