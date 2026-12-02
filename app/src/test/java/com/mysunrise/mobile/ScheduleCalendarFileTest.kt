package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleCalendarFileTest {
    @get:Rule val folder = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Seoul")

    @Test fun roundTripIncludesOvernightTimesAndLongKoreanText() {
        val original = DatedSchedule("calendar-test", "미루, 준비;\\\n" + "다음 날 확인🌅".repeat(10),
            LocalDateTime.parse("2026-11-23T23:30"), LocalDateTime.parse("2026-11-24T00:15"), fixed = false)
        val text = writeCalendarFile(listOf(original), Instant.parse("2026-11-23T00:00:00Z"))
        assertTrue(text.split("\r\n").all { it.toByteArray(Charsets.UTF_8).size <= 75 })
        assertEquals(CalendarFilePreview(listOf(original), 0), readCalendarFile(text.byteInputStream(), zone))
    }

    @Test fun importConvertsUtcSkipsUnsupportedEventsAndDoesNotOverwriteEdits() {
        val text = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:external-one
            DTSTART:20261123T143000Z
            DTEND:20261123T151500Z
            SUMMARY:합성 일정
            END:VEVENT
            BEGIN:VEVENT
            UID:external-series
            DTSTART:20261123T143000
            DTEND:20261123T151500
            RRULE:FREQ=DAILY
            SUMMARY:반복 일정
            END:VEVENT
            BEGIN:VEVENT
            UID:external-all-day
            DTSTART;VALUE=DATE:20261123
            DTEND;VALUE=DATE:20261124
            SUMMARY:종일 일정
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val preview = readCalendarFile(text.byteInputStream(), zone)
        assertEquals(2, preview.skipped)
        val event = preview.schedules.single()
        assertEquals(LocalDateTime.parse("2026-11-23T23:30"), event.start)
        assertEquals(LocalDateTime.parse("2026-11-24T00:15"), event.end)
        assertTrue(event.fixed)
        val path = folder.root.toPath().resolve("calendar.json")
        val store = DatedScheduleStore(path)
        assertEquals(listOf(event), store.importNew(preview.schedules + event))
        val edited = event.copy(title = "수동 편집")
        store.save(edited)
        assertEquals(listOf(edited), DatedScheduleStore(path).importNew(preview.schedules))
    }
}
