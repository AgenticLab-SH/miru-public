package com.mysunrise.mobile

import java.time.LocalDate
import java.time.Instant

internal data class FocusSession(val id: String, val day: LocalDate, val minutes: Int) {
    init { require(id.isNotBlank() && minutes in 1..120) }
}

internal data class FocusRun(val id: String, val day: LocalDate, val minutes: Int, val deadline: Instant) {
    fun remainingSeconds(now: Instant): Long =
        java.time.Duration.between(now, deadline).toMillis().coerceAtLeast(0).let { (it + 999) / 1000 }
}

internal data class FocusState(
    val weeklyGoal: Int = 100,
    val active: FocusRun? = null,
    val sessions: List<FocusSession> = emptyList(),
) {
    fun settled(now: Instant): FocusState {
        val run = active ?: return this
        if (now < run.deadline) return this
        return copy(active = null, sessions = sessions + FocusSession(run.id, run.day, run.minutes))
    }
}
