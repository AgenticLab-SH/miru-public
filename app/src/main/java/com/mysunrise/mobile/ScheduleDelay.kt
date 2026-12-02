package com.mysunrise.mobile

import java.time.Duration

internal data class ScheduleMove(val before: DatedSchedule, val after: DatedSchedule) {
    init {
        require(!before.fixed && before != after)
        require(after.copy(start = before.start, end = before.end) == before)
    }
}

internal fun suggestScheduleCascade(
    schedule: DatedSchedule,
    delayMinutes: Long,
    schedules: List<DatedSchedule>,
    routines: List<Routine> = emptyList(),
): List<ScheduleMove>? {
    if (schedule.fixed || delayMinutes !in 1..360) return null
    val until = schedule.start.toLocalDate().plusDays(1).atStartOfDay()
    val moved = schedule.copy(start = schedule.start.plusMinutes(delayMinutes), end = schedule.end.plusMinutes(delayMinutes))
    if (moved.start >= until) return null
    val moves = mutableListOf(ScheduleMove(schedule, moved))
    var cursor = moved.end
    val others = schedules.filter { it.id != schedule.id }.sortedBy { it.start }
    for (other in others) {
        if (other.end <= schedule.start) continue
        if (other.start >= cursor) break
        if (other.fixed) return null
        if (other.end <= moved.start && other.start < schedule.start) continue
        if (other.start < schedule.start || cursor >= until) return null
        val after = other.copy(start = cursor, end = cursor.plus(Duration.between(other.start, other.end)))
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
): DatedSchedule? {
    if (schedule.fixed || delayMinutes !in 1..360) return null
    val duration = Duration.between(schedule.start, schedule.end)
    var start = schedule.start.plusMinutes(delayMinutes)
    val limit = schedule.start.toLocalDate().plusDays(1).atStartOfDay()
    val others = schedules.filter { it.id != schedule.id }
    val occupied = others.map { it.start to it.end } + routineSlots(schedule, routines)
    for ((busyStart, busyEnd) in occupied.sortedBy { it.first }) {
        if (busyEnd <= start) continue
        if (busyStart >= start.plus(duration)) break
        start = busyEnd
    }
    if (start >= limit || others.any { it.fixed && it.end > schedule.start && it.start < start.plus(duration) }) return null
    return schedule.copy(start = start, end = start.plus(duration))
}
