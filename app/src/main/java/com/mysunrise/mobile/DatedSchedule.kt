package com.mysunrise.mobile

import java.time.LocalDate
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

internal data class ScheduleChecklistItem(val text: String, val done: Boolean)

internal enum class ScheduleProgress { STARTED, GOAL_PENDING, DONE }

internal data class DatedSchedule(
    val id: String,
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val fixed: Boolean,
    val checklist: List<ScheduleChecklistItem> = emptyList(),
    val reminderMinutes: Int? = null,
    val series: ScheduleOccurrence? = null,
    val goalActionId: String? = null,
    val progress: ScheduleProgress? = null,
    val snoozedUntil: Instant? = null,
    val lastReminderAt: Instant? = null,
    // Device-local wall-clock instants recorded only by explicit start/complete actions.
    val actualStartedAt: Instant? = null,
    val actualCompletedAt: Instant? = null,
) {
    init {
        require(id.isNotBlank() && title.isNotBlank())
        require(end.isAfter(start) && end.isBefore(start.plusDays(1)))
        require(checklist.all { it.text.isNotBlank() })
        require(reminderMinutes == null || reminderMinutes in 0..1440)
        require(goalActionId == null || goalActionId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
    }

    val clockId: String get() = "dated:$id"
    val isComplete: Boolean get() = progress == ScheduleProgress.DONE || progress == ScheduleProgress.GOAL_PENDING
    val canReschedule: Boolean get() = !fixed && progress == null
    val progressLabel: String? get() = when (progress) {
        ScheduleProgress.STARTED -> "시작함"
        ScheduleProgress.GOAL_PENDING -> "일정 완료 · 목표 반영 대기"
        ScheduleProgress.DONE -> "완료"
        null -> null
    }

    fun resetChangedReminder(before: DatedSchedule): DatedSchedule =
        if (start == before.start && end == before.end && reminderMinutes == before.reminderMinutes) this
        else copy(snoozedUntil = null, lastReminderAt = null)

    fun onDay(date: LocalDate): Routine? {
        val dayStart = date.atStartOfDay()
        val dayEnd = dayStart.plusDays(1)
        if (start >= dayEnd || end <= dayStart) return null
        // The clock already represents midnight as 00:00 and wraps the arc to that boundary.
        return Routine(clockId, title, maxOf(start, dayStart).toLocalTime(), minOf(end, dayEnd).toLocalTime())
    }

    fun timeLabelOn(date: LocalDate): String {
        val startDay = if (start.toLocalDate() < date) "전날 " else ""
        val endDay = if (end.toLocalDate() > date) "다음 날 " else ""
        return "$startDay${start.format(routineTimeFormat)} – $endDay${end.format(routineTimeFormat)}"
    }
}

internal fun datedScheduleEnd(date: LocalDate, start: LocalTime, end: LocalTime): LocalDateTime =
    date.plusDays(if (end < start) 1 else 0).atTime(end)

internal fun defaultScheduleStart(date: LocalDate, now: LocalDateTime): LocalDateTime {
    if (date != now.toLocalDate()) return date.atTime(7, 0)
    val minute = now.truncatedTo(ChronoUnit.MINUTES)
    return minute.plusMinutes(15L - minute.minute % 15)
}
