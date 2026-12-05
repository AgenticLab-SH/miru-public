package com.mysunrise.mobile

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal data class ScheduleExecution(
    val completed: Int = 0, val elapsed: Int = 0, val actualTime: ScheduleActualTime = ScheduleActualTime(),
    val planSamples: List<SchedulePlanSample> = emptyList(),
) {
    val percent: Int get() = if (elapsed == 0) 0 else completed * 100 / elapsed

    fun record(schedule: DatedSchedule) =
        copy(completed = completed + if (schedule.isComplete) 1 else 0, elapsed = elapsed + 1)

    fun comparePlan(restDays: Set<LocalDate>): SchedulePlanComparison {
        val differences = planSamples.filterNot { it.completedOn in restDays }.map { it.difference }.sorted()
        val count = differences.size
        if (count < MIN_PLAN_COMPARISON_SAMPLES) return SchedulePlanComparison(count, null)
        val middle = differences[count / 2]
        val median = if (count % 2 == 1) middle else {
            val lower = differences[count / 2 - 1]
            lower.plus(middle.minus(lower).dividedBy(2))
        }
        return SchedulePlanComparison(count, median)
    }
}

private const val MIN_PLAN_COMPARISON_SAMPLES = 3

internal data class SchedulePlanSample(val completedOn: LocalDate, val difference: Duration)

internal data class SchedulePlanComparison(val count: Int, val medianDifference: Duration?) {
    val message: String get() {
        val median = medianDifference
        if (median == null) {
            return "비교할 기록 ${count}건 · ${MIN_PLAN_COMPARISON_SAMPLES - count}건 더 필요해요."
        }
        val minutes = median.abs().toMinutes()
        return when {
            minutes == 0L -> "기록 ${count}건에서 계획과 실제 시간이 보통 비슷했어요."
            median.isNegative -> "기록 ${count}건에서 계획보다 보통 ${minutes}분 덜 걸렸어요."
            else -> "기록 ${count}건에서 계획보다 보통 ${minutes}분 더 걸렸어요."
        }
    }
}

private fun schedulePlanSamples(
    days: List<LocalDate>, schedules: List<DatedSchedule>, zone: ZoneId,
): List<SchedulePlanSample> {
    val selected = days.toSet()
    return schedules.mapNotNull { schedule ->
        // The same completion-date and valid-pair rules as the actual-time summary.
        val actual = schedule.actualDuration ?: return@mapNotNull null
        val completedOn = schedule.actualCompletedAt?.atZone(zone)?.toLocalDate() ?: return@mapNotNull null
        if (completedOn !in selected) return@mapNotNull null
        val planned = Duration.between(schedule.start, schedule.end)
        SchedulePlanSample(completedOn, actual.minus(planned))
    }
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
    .copy(actualTime = summarizeScheduleActualTime(days, schedules, zone),
        planSamples = schedulePlanSamples(days, schedules, zone))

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
