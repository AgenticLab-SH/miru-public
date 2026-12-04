package com.mysunrise.mobile

import com.mysunrise.mobile.goals.GoalNode
import com.mysunrise.mobile.goals.GoalStore
import com.mysunrise.mobile.goals.GoalTree
import com.mysunrise.mobile.goals.GoalType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleReminderActionsTest {
    @get:Rule val files = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Seoul")
    private val start = LocalDateTime.parse("2026-12-04T23:58")
    private val first = DatedSchedule("schedule", "시험", start, start.plusMinutes(30), fixed = true,
        reminderMinutes = 0, goalActionId = "action")
    private val at = start.atZone(zone).toInstant()
    private val goal = GoalNode("action", null, "합성 목표", GoalType.LIFE)
    private val root get() = files.root.toPath()
    private val schedulePath get() = root.resolve("schedules.json")
    private val goalPath get() = root.resolve("goals.json")
    private val store get() = DatedScheduleStore(schedulePath)
    private val goals get() = GoalStore(goalPath)
    private val actions get() = ScheduleReminderActions(store, goals)

    @Test fun completingOneOccurrencePersistsAndDoesNotOverwriteLaterGoalEdits() {
        val series = newScheduledOccurrences(first, ScheduleRepeat.DAILY, start.toLocalDate().plusDays(1))
        val delivered = series[0].copy(lastReminderAt = at)
        store.importNew(listOf(delivered, series[1]))
        goals.write(null, GoalTree(listOf(goal)))

        assertEquals(ScheduleActionResult.DONE, actions.apply(first.id, at, ReminderAction.COMPLETE, at, zone))
        assertEquals(ScheduleProgress.DONE, store.read().first().progress)
        assertNull(reminderAt(store.read().first(), zone))
        assertEquals(series[1], store.read().last())
        val savedGoal = checkNotNull(goals.read())
        assertEquals(100, savedGoal.percent(goal.id))
        goals.write(savedGoal, savedGoal.update(goal.copy(ownProgress = 60)))
        assertEquals(ScheduleActionResult.STALE, actions.apply(first.id, at, ReminderAction.COMPLETE, at, zone))
        assertEquals(60, goals.read()?.percent(goal.id))
    }

    @Test fun targetReminderIsConsumedOnceAndSnoozeSurvivesMidnight() {
        store.save(first.copy(lastReminderAt = at))
        val now = at.plusSeconds(30)
        val later = now.plusSeconds(300)
        assertEquals(ScheduleActionResult.SNOOZED, actions.apply(first.id, at, ReminderAction.SNOOZE, now, zone))
        assertEquals(ScheduleActionResult.STALE, actions.apply(first.id, at, ReminderAction.SNOOZE, now, zone))
        assertEquals(ScheduleActionResult.STALE, actions.apply(first.id, at, ReminderAction.COMPLETE, now, zone))
        val reopened = store.read().single()
        assertEquals(first.start, reopened.start)
        assertEquals(first.end, reopened.end)
        assertTrue(reopened.fixed)
        assertFalse(canDeliverReminder(reopened, at, now, zone))
        assertFalse(canDeliverReminder(reopened, later, now, zone))
        assertTrue(canDeliverReminder(reopened, later, later, zone))
        val delivered = checkNotNull(store.updateOccurrence(reopened) { it.copy(lastReminderAt = later) })
        assertFalse(canDeliverReminder(delivered, later, later, zone))
        assertEquals(ScheduleActionResult.STARTED, actions.apply(first.id, later, ReminderAction.START, later, zone))
        assertNull(reminderAt(store.read().single(), zone))
        assertEquals(ScheduleActionResult.STALE, actions.apply(first.id, later, ReminderAction.START, later, zone))
        assertEquals(ScheduleActionResult.GOAL_UNAVAILABLE, actions.apply(first.id, later, ReminderAction.COMPLETE, later, zone))
        assertEquals(ScheduleProgress.DONE, store.read().single().progress)
    }

    @Test fun goalFailureKeepsCompletionPendingAndLaterRetryCompletesOnce() {
        val delivered = first.copy(lastReminderAt = at)
        store.save(delivered)
        goalPath.toFile().writeText("invalid")
        assertEquals(ScheduleActionResult.GOAL_PENDING, actions.recordProgress(delivered, ReminderAction.COMPLETE))
        val pending = store.read().single()
        assertEquals(ScheduleProgress.GOAL_PENDING, pending.progress)
        assertNull(reminderAt(pending, zone))
        assertEquals("invalid", goalPath.toFile().readText())
        assertTrue(goalPath.toFile().delete())
        goals.write(null, GoalTree(listOf(goal)))

        // Simulate stopping after committing the goal, before marking the schedule complete.
        assertTrue(goals.completeAction(goal.id, first.id))
        goals.write(goals.read(), GoalTree(listOf(goal.copy(ownProgress = 30))))
        assertEquals(ScheduleActionResult.DONE, actions.finishGoal(pending))
        assertEquals(30, goals.read()?.percent(goal.id))
        assertEquals(ScheduleProgress.DONE, store.read().single().progress)
    }

    @Test fun editedAndExpiredNotificationsCannotChangeSchedules() {
        val before = first.copy(lastReminderAt = at)
        store.save(before)
        val moved = store.edit(before, before.copy(start = start.plusMinutes(15), end = first.end.plusMinutes(15))).single()
        assertNull(moved.lastReminderAt)
        assertEquals(ScheduleActionResult.STALE, actions.apply(first.id, at, ReminderAction.COMPLETE, at, zone))
        val late = first.end.atZone(zone).toInstant().minusSeconds(60)
        store.save(before)
        assertEquals(ScheduleActionResult.STALE, actions.apply(first.id, at, ReminderAction.SNOOZE, late, zone))
        assertEquals(ScheduleActionResult.STALE, actions.apply(first.id, at, ReminderAction.START, late.plusSeconds(60), zone))
        assertEquals(before, store.read().single())
    }

    @Test fun automaticMovesProtectStartedAndCompletedSchedules() {
        val moving = first.copy(fixed = false, start = start.minusHours(1), end = start.minusMinutes(30))
        val busy = first.copy(id = "busy", fixed = false, progress = ScheduleProgress.DONE)
        assertNull(suggestScheduleCascade(moving, 45, listOf(busy)))

        val started = moving.copy(progress = ScheduleProgress.STARTED)
        val proposed = started.copy(start = started.start.plusMinutes(5), end = started.end.plusMinutes(5))
        store.save(started)
        assertNull(suggestScheduleDelay(started, 5, emptyList()))
        assertThrows(ScheduleChangedException::class.java) { store.applyProposal(started, proposed) }
        assertEquals(started, store.read().single())
    }
}
