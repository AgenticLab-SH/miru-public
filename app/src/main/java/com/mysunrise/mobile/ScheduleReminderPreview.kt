package com.mysunrise.mobile

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Mirror the selected occurrence's save semantics without writing anything.
internal fun scheduleReminderPreviewDraft(
    existing: DatedSchedule?, start: LocalDateTime, end: LocalDateTime, reminderMinutes: Int?,
): DatedSchedule = if (existing == null) {
    DatedSchedule("preview", "preview", start, end, fixed = false, reminderMinutes = reminderMinutes)
} else {
    existing.copy(start = start, end = end, reminderMinutes = reminderMinutes).resetChangedReminder(existing)
}

internal data class ScheduleReminderPreview(val text: String, val refreshAt: Instant? = null)

private val reminderPreviewFormat = DateTimeFormatter.ofPattern("M월 d일 HH:mm", Locale.KOREAN)

internal fun scheduleReminderPreview(
    draft: DatedSchedule, repeat: ScheduleRepeat, now: Instant, zone: ZoneId,
): ScheduleReminderPreview {
    val scope = when {
        draft.series != null -> "이 회차 · "
        repeat != ScheduleRepeat.ONCE -> "첫 회차 · "
        else -> ""
    }
    fun result(text: String, refreshAt: Instant? = null) = ScheduleReminderPreview(scope + text, refreshAt)
    if (draft.reminderMinutes == null) return result("알림 없음")
    if (draft.isComplete) return result("완료한 일정 · 새 알림 없음")
    if (draft.progress == ScheduleProgress.STARTED) return result("시작한 일정 · 새 알림 없음")
    val at = reminderAt(draft, zone) ?: return result("알림 없음")
    val local = at.atZone(zone)
    val previousDay = if (local.toLocalDate() < draft.start.toLocalDate()) "전날 " else ""
    val label = previousDay + local.format(reminderPreviewFormat)
    if (draft.lastReminderAt == at) return result("이미 처리한 알림 · $label")
    val end = draft.end.atZone(zone).toInstant()
    if (now >= end || at >= end) return result("종료된 알림 시각 · $label · 새 알림 없음")
    if (at <= now) {
        // Existing snoozed reminders can be re-registered immediately before the occurrence ends.
        return if (draft.snoozedUntil != null) result("미룬 알림 $label · 저장 후 다시 알림 대상", end)
        else result("지난 알림 시각 · $label · 새 알림 없음")
    }
    val kind = if (draft.snoozedUntil != null) "다시 알림 예정" else "알림 예정"
    return result("$kind · $label", at)
}
