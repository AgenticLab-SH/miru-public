package com.mysunrise.mobile

import com.mysunrise.mobile.goals.GoalStore
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal enum class ReminderAction { START, SNOOZE, COMPLETE }
internal enum class ScheduleActionResult { STARTED, SNOOZED, DONE, GOAL_PENDING, GOAL_UNAVAILABLE, STALE }

internal fun reminderAt(schedule: DatedSchedule, zone: ZoneId): Instant? =
    schedule.reminderMinutes?.let { minutes ->
        if (schedule.isComplete || schedule.progress == ScheduleProgress.STARTED) null
        else schedule.snoozedUntil ?: schedule.start.atZone(zone).toInstant().minusSeconds(minutes * 60L)
    }

internal fun canDeliverReminder(schedule: DatedSchedule, expected: Instant, now: Instant, zone: ZoneId): Boolean =
    reminderAt(schedule, zone) == expected && schedule.lastReminderAt != expected &&
        expected <= now && now < schedule.end.atZone(zone).toInstant()

internal class ScheduleReminderActions(private val schedules: DatedScheduleStore, private val goals: GoalStore) {
    fun apply(id: String, expected: Instant, action: ReminderAction, now: Instant, zone: ZoneId): ScheduleActionResult {
        val schedule = schedules.read().firstOrNull { it.id == id } ?: return ScheduleActionResult.STALE
        if (schedule.lastReminderAt != expected || schedule.isComplete ||
            now >= schedule.end.atZone(zone).toInstant()) return ScheduleActionResult.STALE
        // Start keeps the same notification available for completion. Snoozing consumes that occurrence.
        if (schedule.progress == ScheduleProgress.STARTED) {
            if (action != ReminderAction.COMPLETE) return ScheduleActionResult.STALE
        } else if (reminderAt(schedule, zone) != expected) {
            return ScheduleActionResult.STALE
        }
        if (action == ReminderAction.SNOOZE) {
            val next = now.plusSeconds(300).truncatedTo(ChronoUnit.MILLIS)
            if (next >= schedule.end.atZone(zone).toInstant()) return ScheduleActionResult.STALE
            return if (schedules.updateOccurrence(schedule) { it.copy(snoozedUntil = next) } != null)
                ScheduleActionResult.SNOOZED else ScheduleActionResult.STALE
        }
        return recordProgress(schedule, action, now)
    }

    fun recordProgress(
        schedule: DatedSchedule, action: ReminderAction, now: Instant = Instant.now(),
    ): ScheduleActionResult {
        if (schedule.isComplete) return ScheduleActionResult.STALE
        val progress = when (action) {
            ReminderAction.START -> ScheduleProgress.STARTED
            ReminderAction.COMPLETE -> if (schedule.goalActionId == null) ScheduleProgress.DONE else ScheduleProgress.GOAL_PENDING
            ReminderAction.SNOOZE -> error("Snooze requires a delivered reminder")
        }
        if (progress == schedule.progress) return ScheduleActionResult.STALE
        val saved = schedules.updateOccurrence(schedule) {
            it.copy(progress = progress, snoozedUntil = null,
                actualStartedAt = if (action == ReminderAction.START) now else it.actualStartedAt,
                actualCompletedAt = if (action == ReminderAction.COMPLETE) now else it.actualCompletedAt)
        } ?: return ScheduleActionResult.STALE
        return when (progress) {
            ScheduleProgress.STARTED -> ScheduleActionResult.STARTED
            ScheduleProgress.DONE -> ScheduleActionResult.DONE
            ScheduleProgress.GOAL_PENDING -> finishGoal(saved)
        }
    }

    fun finishGoal(schedule: DatedSchedule): ScheduleActionResult {
        check(schedule.progress == ScheduleProgress.GOAL_PENDING)
        val goalId = checkNotNull(schedule.goalActionId)
        return try {
            val applied = goals.completeAction(goalId, schedule.id)
            if (schedules.updateOccurrence(schedule) { it.copy(progress = ScheduleProgress.DONE) } == null)
                ScheduleActionResult.GOAL_PENDING
            else if (applied) ScheduleActionResult.DONE else ScheduleActionResult.GOAL_UNAVAILABLE
        } catch (_: Exception) {
            ScheduleActionResult.GOAL_PENDING
        }
    }
}
