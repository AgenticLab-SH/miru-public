package com.mysunrise.mobile

import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_CALENDAR_BYTES = 1_048_576
private const val MIRU_UID_SUFFIX = "@my-sunrise.local"
private val calendarTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

internal data class CalendarFilePreview(val schedules: List<DatedSchedule>, val skipped: Int)

internal fun readCalendarFile(source: InputStream, zone: ZoneId): CalendarFilePreview {
    val buffer = ByteArray(MAX_CALENDAR_BYTES + 1)
    var size = 0
    while (size < buffer.size) {
        val count = source.read(buffer, size, buffer.size - size)
        if (count < 0) break
        size += count
    }
    require(size <= MAX_CALENDAR_BYTES)
    // Unfold bytes before decoding because some exporters split a UTF-8 character.
    val lines = String(buffer, 0, size, Charsets.ISO_8859_1)
        .replace(Regex("\\r?\\n[ \\t]"), "")
        .toByteArray(Charsets.ISO_8859_1).decodeToString(throwOnInvalidSequence = true)
        .removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull().equals("BEGIN:VCALENDAR", true) && lines.lastOrNull().equals("END:VCALENDAR", true))
    val hasEmbeddedZones = lines.any { it.equals("BEGIN:VTIMEZONE", true) }

    val schedules = mutableListOf<DatedSchedule>()
    val components = mutableListOf<String>()
    val event = mutableListOf<String>()
    var skipped = 0
    for (line in lines) {
        when {
            line.startsWith("BEGIN:", true) -> {
                components += line.substringAfter(':').uppercase(Locale.ROOT)
                if (components == listOf("VCALENDAR", "VEVENT")) event.clear()
            }
            line.startsWith("END:", true) -> {
                val closing = line.substringAfter(':').uppercase(Locale.ROOT)
                require(components.lastOrNull() == closing)
                if (components == listOf("VCALENDAR", "VEVENT")) {
                    val schedule = runCatching {
                        parseCalendarEvent(event, zone, hasEmbeddedZones)
                    }.getOrNull()
                    if (schedule == null) skipped++ else schedules += schedule
                }
                components.removeAt(components.lastIndex)
            }
            components == listOf("VCALENDAR", "VEVENT") -> event += line
        }
    }
    require(components.isEmpty())
    return CalendarFilePreview(schedules, skipped)
}

private fun parseCalendarEvent(lines: List<String>, zone: ZoneId, hasEmbeddedZones: Boolean): DatedSchedule {
    val fields = lines.groupBy { it.substringBefore(':').substringBefore(';').uppercase(Locale.ROOT) }
    require(fields.keys.none { it in setOf("RRULE", "RDATE", "EXDATE", "RECURRENCE-ID") })
    require(!fields["STATUS"]?.singleOrNull().equals("STATUS:CANCELLED", true))
    fun value(name: String): String = fields.getValue(name).single().substringAfter(':')

    fun time(name: String): LocalDateTime {
        val line = fields.getValue(name).single()
        val raw = line.substringAfter(':')
        val parameters = line.substringBefore(':').split(';').drop(1).associate {
            it.substringBefore('=').uppercase(Locale.ROOT) to it.substringAfter('=').removeSurrounding("\"")
        }
        require(parameters["VALUE"]?.equals("DATE-TIME", true) != false)
        val parsed = LocalDateTime.parse(raw.removeSuffix("Z"), calendarTime)
        return when {
            raw.endsWith("Z") -> parsed.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime()
            "TZID" in parameters -> {
                require(!hasEmbeddedZones)
                val sourceZone = ZoneId.of(parameters.getValue("TZID"))
                val offset = sourceZone.rules.getValidOffsets(parsed).firstOrNull() ?: error("Invalid event time")
                parsed.atOffset(offset).atZoneSameInstant(zone).toLocalDateTime()
            }
            else -> parsed
        }
    }

    val uid = unescapeCalendarText(value("UID"))
    require(uid.isNotBlank())
    val miruId = uid.takeIf { it.endsWith(MIRU_UID_SUFFIX) }?.removeSuffix(MIRU_UID_SUFFIX)
    val id = miruId ?: UUID.nameUUIDFromBytes("ics:$uid".toByteArray(Charsets.UTF_8)).toString()
    val fixed = fields["X-MIRU-FIXED"]?.singleOrNull()?.substringAfter(':') != "FALSE"
    return DatedSchedule(id, unescapeCalendarText(value("SUMMARY")), time("DTSTART"), time("DTEND"), fixed)
}

internal fun writeCalendarFile(schedules: List<DatedSchedule>, now: Instant): String {
    val stamp = calendarTime.format(now.atOffset(ZoneOffset.UTC)) + "Z"
    val lines = buildList {
        add("BEGIN:VCALENDAR")
        add("VERSION:2.0")
        add("PRODID:-//My Sunrise//Miru Calendar//KO")
        for (schedule in schedules) {
            add("BEGIN:VEVENT")
            add("UID:" + escapeCalendarText(schedule.id + MIRU_UID_SUFFIX))
            add("DTSTAMP:$stamp")
            add("DTSTART:" + calendarTime.format(schedule.start))
            add("DTEND:" + calendarTime.format(schedule.end))
            add("SUMMARY:" + escapeCalendarText(schedule.title))
            add("X-MIRU-FIXED:" + if (schedule.fixed) "TRUE" else "FALSE")
            add("END:VEVENT")
        }
        add("END:VCALENDAR")
    }
    return lines.joinToString(separator = "\r\n", postfix = "\r\n") { foldCalendarLine(it) }
}

internal fun writeMcpScheduleSnapshot(schedules: List<DatedSchedule>, now: Instant, zone: ZoneId): String {
    require(zone.id in setOf("Asia/Seoul", "ROK")) { "현재 미루 MCP 일정 파일은 한국 시간대만 지원해요." }
    require(schedules.size <= 1000)
    val format = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm", Locale.ROOT)
    val rows = schedules.map { event ->
        require(event.title.trim().length in 1..80 && event.title.none(Char::isISOControl))
        require(event.start.second == 0 && event.start.nano == 0 && event.end.second == 0 && event.end.nano == 0)
        JSONObject().put("id", event.id).put("title", event.title.trim()).put("start", event.start.format(format))
            .put("end", event.end.format(format)).put("fixed", event.fixed)
    }
    return JSONObject().put("version", 1).put("zone", "Asia/Seoul").put("exportedAt", now.toString())
        .put("schedules", JSONArray(rows)).toString()
}

private fun escapeCalendarText(text: String): String = text.replace("\\", "\\\\")
    .replace("\r\n", "\n").replace("\r", "\n").replace("\n", "\\n")
    .replace(";", "\\;").replace(",", "\\,")

private fun unescapeCalendarText(text: String): String =
    Regex("\\\\([nN,;\\\\])").replace(text) {
        val escaped = it.groupValues[1]
        if (escaped.equals("n", true)) "\n" else escaped
    }

private fun foldCalendarLine(line: String): String = buildString {
    var width = 0
    var index = 0
    while (index < line.length) {
        val size = Character.charCount(line.codePointAt(index))
        val character = line.substring(index, index + size)
        val bytes = character.toByteArray(Charsets.UTF_8).size
        if (width + bytes > 75) {
            append("\r\n ")
            width = 1
        }
        append(character)
        width += bytes
        index += size
    }
}
