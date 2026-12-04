package com.mysunrise.mobile

import java.time.Duration
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

internal data class ScheduleMove(val before: DatedSchedule, val after: DatedSchedule) {
    init {
        require(before.canReschedule && before != after)
        require(after.copy(start = before.start, end = before.end) == before.copy(
            snoozedUntil = after.snoozedUntil, lastReminderAt = after.lastReminderAt))
    }
}

internal fun suggestScheduleCascade(
    schedule: DatedSchedule,
    delayMinutes: Long,
    schedules: List<DatedSchedule>,
    routines: List<Routine> = emptyList(),
): List<ScheduleMove>? {
    if (!schedule.canReschedule || delayMinutes !in 1..360) return null
    val until = schedule.start.toLocalDate().plusDays(1).atStartOfDay()
    val moved = schedule.copy(start = schedule.start.plusMinutes(delayMinutes), end = schedule.end.plusMinutes(delayMinutes))
        .resetChangedReminder(schedule)
    if (moved.start >= until) return null
    val moves = mutableListOf(ScheduleMove(schedule, moved))
    var cursor = moved.end
    val others = schedules.filter { it.id != schedule.id }.sortedBy { it.start }
    for (other in others) {
        if (other.end <= schedule.start) continue
        if (other.start >= cursor) break
        if (!other.canReschedule) return null
        if (other.end <= moved.start && other.start < schedule.start) continue
        if (other.start < schedule.start || cursor >= until) return null
        val after = other.copy(start = cursor, end = cursor.plus(Duration.between(other.start, other.end)))
            .resetChangedReminder(other)
        moves += ScheduleMove(other, after)
        cursor = after.end
    }
    return moves.takeUnless { rows -> rows.any { overlapsRoutine(it.after, routines) } }
}

internal fun suggestScheduleDelay(
    schedule: DatedSchedule,
    delayMinutes: Long,
    schedules: List<DatedSchedule>,
    routines: List<Routine> = emptyList(),
    now: LocalDateTime? = null,
): DatedSchedule? {
    if (!schedule.canReschedule || delayMinutes !in 1..360) return null
    val duration = Duration.between(schedule.start, schedule.end)
    val base = if (now != null && schedule.end <= now) now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
        else schedule.start
    var start = base.plusMinutes(delayMinutes)
    val limit = schedule.start.toLocalDate().plusDays(1).atStartOfDay()
    val others = schedules.filter { it.id != schedule.id }
    val occupied = others.map { it.start to it.end } + routineSlots(schedule, routines)
    for ((busyStart, busyEnd) in occupied.sortedBy { it.first }) {
        if (busyEnd <= start) continue
        if (busyStart >= start.plus(duration)) break
        start = busyEnd
    }
    if (start >= limit || others.any { !it.canReschedule && it.end > base && it.start < start.plus(duration) }) return null
    return schedule.copy(start = start, end = start.plus(duration)).resetChangedReminder(schedule)
}
