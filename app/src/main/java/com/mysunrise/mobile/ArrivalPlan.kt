package com.mysunrise.mobile

import java.time.LocalDateTime

internal data class ArrivalPhase(val label: String, val start: LocalDateTime, val end: LocalDateTime)

internal data class ArrivalPlan(
    val arrive: LocalDateTime,
    val travelStart: LocalDateTime,
    val leaveBy: LocalDateTime,
    val wake: LocalDateTime,
    val sunrise: LocalDateTime,
) {
    val phases: List<ArrivalPhase>
        get() = listOf(
            ArrivalPhase("일출", sunrise, wake),
            ArrivalPhase("준비", wake, leaveBy),
            ArrivalPhase("이동 여유", leaveBy, travelStart),
            ArrivalPhase("이동", travelStart, arrive),
        ).filter { it.start < it.end }
}

internal fun planArrival(arrive: LocalDateTime, travel: Int, buffer: Int, prepare: Int, sunrise: Int): ArrivalPlan {
    require(travel in 1..1440 && buffer in 0..1440 && prepare in 0..1440 && sunrise in 5..60)
    val travelStart = arrive.minusMinutes(travel.toLong())
    val leaveBy = travelStart.minusMinutes(buffer.toLong())
    val wake = leaveBy.minusMinutes(prepare.toLong())
    return ArrivalPlan(arrive, travelStart, leaveBy, wake, wake.minusMinutes(sunrise.toLong()))
}

internal fun ArrivalPhase.conflictLabels(schedules: List<DatedSchedule>, routines: List<Routine>): List<String> {
    val dated = schedules.filter { it.start < end && start < it.end }
        .map { if (it.fixed) "고정 일정 · ${it.title}" else "유연 일정 · ${it.title}" }
    val days = generateSequence(start.toLocalDate().minusDays(1)) { day ->
        day.plusDays(1).takeUnless { it > end.toLocalDate() }
    }.toList()
    val repeating = routines.filter { routine ->
        days.any { day ->
            val begins = day.atTime(routine.start)
            val finishes = begins.plusMinutes((routine.durationMinutes ?: 1).toLong())
            begins < end && start < finishes
        }
    }.map { "루틴 · ${it.title}" }
    return (dated + repeating).distinct()
}
