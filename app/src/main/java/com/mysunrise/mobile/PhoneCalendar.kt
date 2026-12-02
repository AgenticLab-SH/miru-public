package com.mysunrise.mobile

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Intent
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

internal data class PhoneCalendar(val id: Long, val name: String)

internal data class PhoneCalendarEvent(
    val calendarId: Long,
    val eventId: Long,
    val begin: Long,
    val end: Long,
    val title: String,
    val allDay: Boolean,
    val start: LocalDateTime,
    val finish: LocalDateTime,
    val blocksTime: Boolean = !allDay,
) {
    val id: String get() = "phone-calendar:$calendarId:$eventId:$begin"

    fun showsOn(day: LocalDate): Boolean =
        start < day.plusDays(1).atStartOfDay() && (finish > day.atStartOfDay() || start.toLocalDate() == day)

    fun onClock(day: LocalDate): Routine? {
        if (allDay || !showsOn(day)) return null
        val dayStart = day.atStartOfDay()
        val nextDay = dayStart.plusDays(1)
        if (start <= dayStart && finish >= nextDay) return null
        val startTime = maxOf(start, dayStart).toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        val endTime = minOf(finish, nextDay).toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        return Routine(id, title, startTime, endTime.takeUnless { it == startTime })
    }

    fun timeLabel(day: LocalDate): String {
        if (allDay) return "종일"
        val dayStart = day.atStartOfDay()
        val nextDay = dayStart.plusDays(1)
        val first = if (start < dayStart) "00:00" else start.format(routineTimeFormat)
        val last = if (finish >= nextDay) "24:00" else finish.format(routineTimeFormat)
        return if (first == last) first else "$first – $last"
    }
}

internal fun phoneCalendarEvent(
    calendarId: Long, eventId: Long, begin: Long, end: Long, title: String?, allDay: Boolean, zone: ZoneId,
    blocksTime: Boolean = !allDay,
): PhoneCalendarEvent {
    // Calendar Provider encodes all-day dates at UTC midnight.
    val eventZone = if (allDay) ZoneOffset.UTC else zone
    val start = Instant.ofEpochMilli(begin).atZone(eventZone).toLocalDateTime()
    val decodedEnd = Instant.ofEpochMilli(maxOf(begin, end)).atZone(eventZone).toLocalDateTime()
    val finish = if (allDay) maxOf(decodedEnd, start.plusDays(1)) else maxOf(start, decodedEnd)
    return PhoneCalendarEvent(calendarId, eventId, begin, end, title?.takeIf(String::isNotBlank) ?: "제목 없는 일정",
        allDay, start, finish, blocksTime)
}

internal fun phoneCalendarEvents(
    resolver: ContentResolver, first: LocalDate, last: LocalDate, zone: ZoneId,
): List<PhoneCalendarEvent> {
    val from = first.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val until = last.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
    val fields = arrayOf(Instances.CALENDAR_ID, Instances.EVENT_ID, Instances.BEGIN, Instances.END,
        Instances.TITLE, Instances.ALL_DAY, Instances.STATUS, Instances.AVAILABILITY)
    val endDay = last.plusDays(1).atStartOfDay()
    return checkNotNull(Instances.query(resolver, fields, from, until)).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                if (!cursor.isNull(6) && cursor.getInt(6) == Events.STATUS_CANCELED) continue
                val allDay = cursor.getInt(5) != 0
                val blocksTime = if (cursor.isNull(7)) !allDay else cursor.getInt(7) == Events.AVAILABILITY_BUSY
                val event = phoneCalendarEvent(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2),
                    cursor.getLong(3), cursor.getString(4), allDay, zone, blocksTime)
                if (event.start < endDay && event.showsOn(maxOf(first, event.start.toLocalDate()))) {
                    add(event)
                }
            }
        }.distinctBy { it.id }.sortedBy { it.start }
    }
}

internal fun List<PhoneCalendarEvent>.conflictsWith(start: LocalDateTime, end: LocalDateTime): Boolean =
    any { it.blocksTime && it.start < it.finish && it.start < end && start < it.finish }

internal fun phoneCalendarDetails(event: PhoneCalendarEvent): Intent =
    Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(Events.CONTENT_URI, event.eventId))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)

internal fun phoneCalendars(resolver: ContentResolver): List<PhoneCalendar> =
    checkNotNull(resolver.query(Calendars.CONTENT_URI,
        arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME),
        "${Calendars.VISIBLE} = ?", arrayOf("1"), Calendars.CALENDAR_DISPLAY_NAME)).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(PhoneCalendar(cursor.getLong(0), cursor.getString(1) ?: "캘린더"))
        }
    }

internal fun phoneCalendarWeek(
    resolver: ContentResolver,
    calendar: PhoneCalendar,
    weekStart: LocalDate,
    zone: ZoneId,
): CalendarFilePreview {
    val from = weekStart.atStartOfDay(zone).toInstant().toEpochMilli()
    val until = weekStart.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
    val fields = arrayOf(Instances.CALENDAR_ID, Instances.EVENT_ID, Instances.BEGIN, Instances.END,
        Instances.TITLE, Instances.ALL_DAY, Instances.STATUS)
    val result = mutableListOf<DatedSchedule>()
    var skipped = 0
    checkNotNull(Instances.query(resolver, fields, from, until)).use { cursor ->
        while (cursor.moveToNext()) {
            if (cursor.getLong(0) != calendar.id) continue
            if (!cursor.isNull(6) && cursor.getInt(6) == Events.STATUS_CANCELED) continue
            val begin = cursor.getLong(2)
            val end = cursor.getLong(3)
            if (begin >= until || end <= from) continue
            val startTime = Instant.ofEpochMilli(begin).atZone(zone).toLocalDateTime()
            val endTime = Instant.ofEpochMilli(end).atZone(zone).toLocalDateTime()
            if (cursor.getInt(5) != 0 || endTime <= startTime || endTime >= startTime.plusDays(1)) {
                skipped++
                continue
            }
            result += DatedSchedule(
                "phone-calendar:${calendar.id}:${cursor.getLong(1)}:$begin",
                cursor.getString(4)?.takeIf(String::isNotBlank) ?: "제목 없는 일정",
                startTime, endTime, fixed = true,
            )
        }
    }
    return CalendarFilePreview(result.distinctBy { it.id }, skipped)
}

internal fun phoneCalendarDraft(schedule: DatedSchedule, zone: ZoneId): Intent =
    Intent(Intent.ACTION_INSERT, Events.CONTENT_URI)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, schedule.start.atZone(zone).toInstant().toEpochMilli())
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, schedule.end.atZone(zone).toInstant().toEpochMilli())
        .putExtra(Events.TITLE, schedule.title)
