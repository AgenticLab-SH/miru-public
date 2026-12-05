package com.mysunrise.mobile

import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ScheduleReminderPreviewTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val day = LocalDate.parse("2026-12-05")
    private val start = day.atTime(0, 5)
    private val end = start.plusMinutes(30)
    private val now = day.minusDays(1).atTime(23, 0).atZone(zone).toInstant()
    private fun draft(minutes: Int?, existing: DatedSchedule? = null) =
        scheduleReminderPreviewDraft(existing, start, end, minutes)

    @Test fun previewMatchesReminderAtAcrossMidnightAndUsesActualSelectedMinutes() {
        val recommended = recommendScheduleReminder("시험", fixed = true).minutes
        check(recommended == 20)
        val selected = draft(recommended)
        val before = scheduleReminderPreview(selected, ScheduleRepeat.ONCE, now, zone)
        check(before.text == "알림 예정 · 전날 12월 4일 23:45")
        check(before.refreshAt == reminderAt(selected, zone))
        val manual = draft(0)
        val changed = scheduleReminderPreview(manual, ScheduleRepeat.ONCE, now, zone)
        check(changed.text == "알림 예정 · 12월 5일 00:05")
        check(changed.refreshAt == reminderAt(manual, zone))
        check(scheduleReminderPreview(draft(null), ScheduleRepeat.ONCE, now, zone).text == "알림 없음")
    }

    @Test fun equalAndPastReminderTimesAreNotPromisedAsNewReservations() {
        val row = draft(10)
        val at = checkNotNull(reminderAt(row, zone))
        check(scheduleReminderPreview(row, ScheduleRepeat.ONCE, at.minusMillis(1), zone).refreshAt == at)
        for (time in listOf(at, at.plusSeconds(60))) {
            val preview = scheduleReminderPreview(row, ScheduleRepeat.ONCE, time, zone)
            check(preview.text == "지난 알림 시각 · 전날 12월 4일 23:55 · 새 알림 없음")
            check(preview.refreshAt == null)
        }
    }

    @Test fun repeatPreviewDistinguishesNewFirstAndSelectedExistingOccurrence() {
        val row = draft(10)
        val repeated = newScheduledOccurrences(row, ScheduleRepeat.DAILY, day.plusDays(1))
        check(repeated.size == 2)
        val first = scheduleReminderPreview(row, ScheduleRepeat.DAILY, now, zone)
        check(first.text == "첫 회차 · 알림 예정 · 전날 12월 4일 23:55")
        val second = scheduleReminderPreview(repeated[1], ScheduleRepeat.ONCE, now, zone)
        check(second.text == "이 회차 · 알림 예정 · 전날 12월 5일 23:55")
        check(second.refreshAt == reminderAt(repeated[1], zone))
    }

    @Test fun existingProgressAndAlreadyHandledReminderAreNotAdvertisedAsUpcoming() {
        val row = draft(10)
        val at = checkNotNull(reminderAt(row, zone))
        check(scheduleReminderPreview(row.copy(lastReminderAt = at), ScheduleRepeat.ONCE, now, zone)
            .text.startsWith("이미 처리한 알림"))
        check(scheduleReminderPreview(row.copy(progress = ScheduleProgress.STARTED), ScheduleRepeat.ONCE, now, zone)
            .text == "시작한 일정 · 새 알림 없음")
        for (progress in listOf(ScheduleProgress.DONE, ScheduleProgress.GOAL_PENDING)) {
            check(scheduleReminderPreview(row.copy(progress = progress), ScheduleRepeat.ONCE, now, zone)
                .text == "완료한 일정 · 새 알림 없음")
        }
    }

    @Test fun snoozedOccurrenceKeepsItsTimeUntilTimingOrReminderSelectionChanges() {
        val row = draft(10)
        val at = checkNotNull(reminderAt(row, zone))
        val snooze = at.plusSeconds(300)
        val saved = row.copy(lastReminderAt = at, snoozedUntil = snooze)
        val unchanged = draft(10, saved)
        check(unchanged == saved)
        val upcoming = scheduleReminderPreview(unchanged, ScheduleRepeat.ONCE, now, zone)
        check(upcoming.text == "다시 알림 예정 · 12월 5일 00:00" && upcoming.refreshAt == snooze)
        val due = scheduleReminderPreview(unchanged, ScheduleRepeat.ONCE, snooze, zone)
        check(due.text.contains("저장 후 다시 알림 대상") && due.refreshAt == end.atZone(zone).toInstant())
        val expired = scheduleReminderPreview(unchanged, ScheduleRepeat.ONCE, end.atZone(zone).toInstant(), zone)
        check(expired.text.contains("새 알림 없음") && expired.refreshAt == null)
        val changed = draft(20, saved)
        check(changed.snoozedUntil == null && changed.lastReminderAt == null)
        check(scheduleReminderPreview(changed, ScheduleRepeat.ONCE, now, zone).refreshAt == reminderAt(changed, zone))
    }
}
