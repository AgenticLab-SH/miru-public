package com.mysunrise.mobile

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal data class ScheduleExecution(
    val completed: Int = 0, val elapsed: Int = 0, val actualTime: ScheduleActualTime = ScheduleActualTime(),
) {
    val percent: Int get() = if (elapsed == 0) 0 else completed * 100 / elapsed

    fun record(schedule: DatedSchedule) =
        copy(completed = completed + if (schedule.isComplete) 1 else 0, elapsed = elapsed + 1)
}

internal enum class ScheduleTimeOfDay(val label: String, val startHour: Int, val endHour: Int) {
    MORNING("오전", 0, 12), AFTERNOON("오후", 12, 18), EVENING("저녁", 18, 24);

    fun firstOn(day: LocalDate): LocalDateTime = day.atStartOfDay().plusHours(startHour.toLong())
    fun endOn(day: LocalDate): LocalDateTime = day.atStartOfDay().plusHours(endHour.toLong())
    operator fun contains(at: LocalDateTime): Boolean = at.hour in startHour until endHour
}

internal fun elapsedScheduleExecution(
    days: List<LocalDate>, now: LocalDateTime, schedules: List<DatedSchedule>,
    zone: ZoneId = ZoneId.systemDefault(),
): ScheduleExecution = schedules.asSequence()
    .filter { it.start.toLocalDate() in days && it.end <= now }
    .fold(ScheduleExecution(), ScheduleExecution::record)
    .copy(actualTime = summarizeScheduleActualTime(days, schedules, zone))

internal data class RecordedScheduleSuggestion(
    val move: ScheduleMove,
    val timeOfDay: ScheduleTimeOfDay,
    val execution: ScheduleExecution,
)

internal fun suggestFromScheduleExecution(
    missed: DatedSchedule, now: LocalDateTime, schedules: List<DatedSchedule>,
    routines: List<Routine>, restDays: Set<LocalDate>,
): RecordedScheduleSuggestion? {
    val today = now.toLocalDate()
    if (!missed.canReschedule || missed.end > now || missed.start.toLocalDate() != today || today in restDays) return null
    val week = weekDates(today)
    val comparable = schedules.filter { !it.fixed && it.id != missed.id && it.start.toLocalDate() !in restDays }
    val evidence = ScheduleTimeOfDay.entries.associateWith { period ->
        elapsedScheduleExecution(week, now, comparable.filter { it.start in period })
    }
    val originalEvidence = evidence.getValue(ScheduleTimeOfDay.entries.first { missed.start in it })
    // Do not infer a better period from a single success or from an unobserved original period.
    if (originalEvidence.elapsed < 3) return null
    val base = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
    return evidence.entries.sortedByDescending { it.value.percent }.firstNotNullOfOrNull { (period, stats) ->
        if (stats.elapsed < 3 || stats.percent <= originalEvidence.percent) return@firstNotNullOfOrNull null
        val wait = Duration.between(base, period.firstOn(today)).toMinutes().coerceAtLeast(1)
        val candidate = suggestScheduleDelay(missed, wait, schedules, routines, now) ?: return@firstNotNullOfOrNull null
        if (candidate.start !in period || candidate.end > period.endOn(today)) return@firstNotNullOfOrNull null
        RecordedScheduleSuggestion(ScheduleMove(missed, candidate), period, stats)
    }
}
