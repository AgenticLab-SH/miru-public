package com.mysunrise.mobile

import com.mysunrise.mobile.goals.GoalNode
import com.mysunrise.mobile.goals.GoalStore
import com.mysunrise.mobile.goals.GoalTree
import com.mysunrise.mobile.goals.GoalType
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleActualRecordTest {
    @get:Rule val files = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Seoul")
    private val start = LocalDateTime.parse("2026-12-04T23:50")
    private val at = start.atZone(zone).toInstant()
    private val first = DatedSchedule("first", "시험 일정", start, start.plusMinutes(30), fixed = false, reminderMinutes = 0)
    private val path get() = files.root.toPath().resolve("schedules.json")
    private val goalPath get() = files.root.toPath().resolve("goals.json")
    private val store get() = DatedScheduleStore(path)
    private val goals get() = GoalStore(goalPath)
    private val actions get() = ScheduleReminderActions(store, goals)

    @Test fun olderVersionsHaveNoInventedTimesAndDirectCompletionKeepsMissingStart() {
        for (version in 1..3) {
            path.toFile().writeText("""{"version":$version,"schedules":[{"id":"first","title":"legacy","start":"2026-12-04T23:50","end":"2026-12-05T00:20","fixed":false,"progress":"STARTED"},{"id":"old-done","title":"legacy done","start":"2026-12-04T23:00","end":"2026-12-04T23:30","fixed":false,"progress":"DONE"}]}""")
            val rows = store.read()
            check(rows.all { it.actualStartedAt == null && it.actualCompletedAt == null })
            check(actions.recordProgress(rows.first(), ReminderAction.COMPLETE, at.plusSeconds(60)) == ScheduleActionResult.DONE)
            val reopened = store.read()
            check(reopened.first().actualStartedAt == null)
            check(reopened.first().actualCompletedAt == at.plusSeconds(60))
            check(reopened.first().actualDuration == null && reopened.last() == rows.last())
        }
        val direct = first.copy(id = "direct")
        store.save(direct)
        check(actions.recordProgress(direct, ReminderAction.COMPLETE, at) == ScheduleActionResult.DONE)
        val saved = store.read().single { it.id == direct.id }
        check(saved.actualStartedAt == null && saved.actualCompletedAt == at && saved.actualDuration == null)
    }

    @Test fun directActionsPersistExactTimesAndStaleOrDuplicateActionsCannotRewriteThem() {
        store.save(first)
        check(actions.recordProgress(first, ReminderAction.START, at) == ScheduleActionResult.STARTED)
        val running = store.read().single()
        check(running.actualStartedAt == at && running.actualCompletedAt == null)
        check(actions.recordProgress(first, ReminderAction.COMPLETE, at.plusSeconds(10)) == ScheduleActionResult.STALE)
        check(actions.recordProgress(running, ReminderAction.START, at.plusSeconds(20)) == ScheduleActionResult.STALE)
        val completedAt = at.plusSeconds(120)
        check(actions.recordProgress(running, ReminderAction.COMPLETE, completedAt) == ScheduleActionResult.DONE)
        val done = store.read().single()
        check(done.actualStartedAt == at && done.actualCompletedAt == completedAt)
        check(done.actualDuration?.seconds == 120L)
        check(actions.recordProgress(done, ReminderAction.COMPLETE, at.plusSeconds(300)) == ScheduleActionResult.STALE)
        // The editor constructs an editable row without the execution fields.
        val edited = store.edit(done, first.copy(title = "이름 변경")).single()
        check(edited.actualStartedAt == at && edited.actualCompletedAt == completedAt)
        check(store.read().single() == edited)
    }

    @Test fun notificationCompletionKeepsTheOccurrenceAndGoalRetryTimes() {
        val series = newScheduledOccurrences(first.copy(goalActionId = "action"), ScheduleRepeat.DAILY,
            start.toLocalDate().plusDays(1))
        val delivered = series.first().copy(lastReminderAt = at)
        store.importNew(listOf(delivered, series.last()))
        check(actions.apply(delivered.id, at, ReminderAction.START, at.plusSeconds(10), zone) == ScheduleActionResult.STARTED)
        val completion = at.plusSeconds(240)
        goalPath.toFile().writeText("invalid")
        check(actions.apply(delivered.id, at, ReminderAction.COMPLETE, completion, zone) == ScheduleActionResult.GOAL_PENDING)
        val pending = store.read().first()
        check(pending.actualStartedAt == at.plusSeconds(10) && pending.actualCompletedAt == completion)
        check(store.read().last() == series.last())
        check(actions.apply(delivered.id, at, ReminderAction.COMPLETE, completion.plusSeconds(10), zone) == ScheduleActionResult.STALE)
        check(goalPath.toFile().delete())
        val goal = GoalNode("action", null, "목표", GoalType.LIFE)
        goals.write(null, GoalTree(listOf(goal)))
        // Simulate a crash after recording the goal receipt, before settling GOAL_PENDING.
        check(goals.completeAction(goal.id, delivered.id))
        val completedGoal = checkNotNull(goals.read())
        goals.write(completedGoal, completedGoal.update(goal.copy(ownProgress = 30)))
        check(actions.finishGoal(pending) == ScheduleActionResult.DONE)
        check(store.read().first() == pending.copy(progress = ScheduleProgress.DONE))
        check(goals.read()?.percent(goal.id) == 30)
        check(store.read().last() == series.last())
    }

    @Test fun repeatedRowsAndRangeExtensionNeverCopyExecutionAndKeepExceptions() {
        val recorded = first.copy(progress = ScheduleProgress.DONE, actualStartedAt = at, actualCompletedAt = at.plusSeconds(120))
        val rows = newScheduledOccurrences(recorded, ScheduleRepeat.DAILY, start.toLocalDate().plusDays(2))
        check(rows.first().actualStartedAt == at)
        check(rows.drop(1).all { it.progress == null && it.actualStartedAt == null && it.actualCompletedAt == null })
        store.importNew(rows)
        val exception = rows[1].copy(start = rows[1].start.plusMinutes(15), end = rows[1].end.plusMinutes(15))
        val snapshot = store.edit(rows[1], exception)
        val selected = snapshot.first()
        val extended = store.changeSeriesEnd(selected, snapshot, start.toLocalDate().plusDays(3))
        check(extended.last().progress == null && extended.last().actualStartedAt == null && extended.last().actualCompletedAt == null)
        check(extended[1].isSeriesException)
        check(extended[1].copy(series = null) == exception.copy(series = null))
        check(extended.first().actualCompletedAt == recorded.actualCompletedAt)
        val shifted = store.edit(extended.first(), extended.first().copy(title = "묶음 변경"), extended)
        check(shifted[1] == extended[1])
        check(shifted.first().actualDuration == recorded.actualDuration)
        check(store.read() == shifted)
    }
}
