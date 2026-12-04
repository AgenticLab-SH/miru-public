package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleReminderRecommendationTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun regularImportantAndAmbiguousUseConservativeLocalRules() {
        assertEquals(ScheduleReminderRecommendation.NORMAL, recommendScheduleReminder("책 읽기", fixed = false))
        val important = recommendScheduleReminder("채용 면접", fixed = true)
        assertEquals(WakeLevel.IMPORTANT, important.level)
        assertEquals(20, important.minutes)
        for (title in listOf("면접 후보", "면접?", "면접 아님", "상담", "시험적으로")) {
            val result = recommendScheduleReminder(title, fixed = true)
            assertEquals(title, ScheduleReminderRecommendation.AMBIGUOUS, result)
            assertEquals(10, result.minutes)
        }
        assertEquals(ScheduleReminderRecommendation.AMBIGUOUS, recommendScheduleReminder("마감", fixed = false))
    }

    @Test fun savedManualTimeOrOffWinsEvenWhenAnImportantRecommendationExists() {
        val file = files.root.toPath().resolve("schedules.json")
        val store = DatedScheduleStore(file)
        val start = LocalDateTime.parse("2026-12-05T08:00")
        val zone = ZoneId.of("Asia/Seoul")
        val event = DatedSchedule("interview", "채용 면접", start, start.plusMinutes(30), fixed = true, reminderMinutes = 5)
        store.save(event)
        val recommendation = recommendScheduleReminder(event.title, event.fixed)
        assertEquals(20, recommendation.minutes)
        assertEquals(start.atZone(zone).toInstant().minusSeconds(300), reminderAt(store.read().single(), zone))
        val selected = store.edit(event, event.copy(reminderMinutes = recommendation.minutes)).single()
        val atStart = store.edit(selected, selected.copy(reminderMinutes = 0)).single()
        assertEquals(start.atZone(zone).toInstant(), reminderAt(DatedScheduleStore(file).read().single(), zone))
        store.edit(atStart, atStart.copy(reminderMinutes = null))
        assertNull(reminderAt(DatedScheduleStore(file).read().single(), zone))
        assertEquals(start, store.read().single().start)
        assertTrue(store.read().single().fixed)
    }
}
