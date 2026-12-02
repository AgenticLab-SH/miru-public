package com.mysunrise.mobile

import java.time.LocalDate
import java.time.LocalTime

internal data class RoutineReview(val completed: Int, val possible: Int, val suggestion: Routine?)

internal fun reviewRoutines(
    week: List<LocalDate>, today: LocalDate, restDays: Set<LocalDate>, routines: List<Routine>,
): RoutineReview {
    val elapsed = week.filter { it <= today && it !in restDays }
    val counts = routines.map { routine -> routine to elapsed.count { it in routine.completedDates } }
    val suggestion = counts
        .filter { (routine, completed) -> elapsed.size >= 3 && completed * 2 < elapsed.size && (routine.durationMinutes ?: 0) > 10 }
        .minByOrNull { it.second }?.first
    return RoutineReview(counts.sumOf { it.second }, elapsed.size * routines.size, suggestion)
}

internal fun suggestedRoutineEnd(routine: Routine): LocalTime = routine.start.plusMinutes(10)
