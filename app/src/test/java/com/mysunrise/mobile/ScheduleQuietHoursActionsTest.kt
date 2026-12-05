package com.mysunrise.mobile

import com.mysunrise.mobile.goals.GoalStore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleQuietHoursActionsTest {
    @get:Rule val files = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Seoul")

    @Test fun snoozeCrossesIntoQuietHoursWithoutChangingScheduleOrConsumingOtherOccurrences() {
        val store = DatedScheduleStore(files.root.toPath().resolve("schedules.json"))
        val actions = ScheduleReminderActions(store, GoalStore(files.root.toPath().resolve("goals.json")))
        val start = LocalDateTime.parse("2026-12-05T21:58")
        val at = start.atZone(zone).toInstant()
        val quiet = ScheduleQuietHours.decode(ScheduleQuietHours(enabled = true).encode())
        val first = DatedSchedule("one", "일정", start, start.plusMinutes(30), fixed = true, reminderMinutes = 0,
            lastReminderAt = at)
        val other = first.copy(id = "other", start = start.plusDays(1), end = first.end.plusDays(1), lastReminderAt = null)
        store.importNew(listOf(first, other))
        check(!quiet.isQuietAt(at, zone))
        check(actions.apply(first.id, at, ReminderAction.SNOOZE, at, zone) == ScheduleActionResult.SNOOZED)
        val next = at.plusSeconds(300)
        val snoozed = store.read().first()
        check(snoozed == first.copy(snoozedUntil = next))
        check(quiet.isQuietAt(next, zone))
        check(actions.apply(first.id, at, ReminderAction.COMPLETE, next, zone) == ScheduleActionResult.STALE)
        check(canDeliverReminder(snoozed, next, next, zone))
        checkNotNull(store.updateOccurrence(snoozed) { it.copy(lastReminderAt = next) })
        check(actions.apply(first.id, next, ReminderAction.START, next, zone) == ScheduleActionResult.STARTED)
        check(actions.apply(first.id, next, ReminderAction.COMPLETE, next.plusSeconds(60), zone) == ScheduleActionResult.DONE)
        val done = store.read().first()
        check(done.isComplete && done.start == first.start && done.end == first.end && done.fixed)
        check(actions.apply(first.id, next, ReminderAction.COMPLETE, next.plusSeconds(90), zone) == ScheduleActionResult.STALE)
        check(store.read() == listOf(done, other))
    }
}
