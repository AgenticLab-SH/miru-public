package com.mysunrise.mobile

import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

// Actual elapsed wall-clock time, not the planned duration or active work time.
internal val DatedSchedule.actualDuration: Duration?
    get() {
        val started = actualStartedAt ?: return null
        val completed = actualCompletedAt ?: return null
        return if (isComplete && completed > started) Duration.between(started, completed) else null
    }

internal data class ScheduleActualTime(
    val measuredCount: Int = 0,
    val total: Duration = Duration.ZERO,
    val withoutDurationCount: Int = 0,
)

// Count each completed occurrence on its actual completion date in the current local zone.
// This is independent of the existing planned-end-based completion statistics.
internal fun summarizeScheduleActualTime(
    days: List<LocalDate>, schedules: List<DatedSchedule>, zone: ZoneId,
): ScheduleActualTime {
    val selected = days.toSet()
    return schedules.asSequence()
        .filter { it.isComplete && it.actualCompletedAt?.atZone(zone)?.toLocalDate() in selected }
        .fold(ScheduleActualTime()) { summary, schedule ->
            val duration = schedule.actualDuration
            if (duration == null) summary.copy(withoutDurationCount = summary.withoutDurationCount + 1)
            else summary.copy(measuredCount = summary.measuredCount + 1, total = summary.total.plus(duration))
        }
}

internal fun formatScheduleActualDuration(total: Duration): String {
    val minutes = total.toMinutes()
    if (minutes == 0L) return "1분 미만"
    val hours = minutes / 60
    val remaining = minutes % 60
    return if (hours == 0L) "${minutes}분"
        else if (remaining == 0L) "${hours}시간"
        else "${hours}시간 ${remaining}분"
}
