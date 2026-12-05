package com.mysunrise.mobile

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

internal enum class ScheduleRepeat(val label: String, val interval: Long, val count: Int) {
    ONCE("한 번", 1, 1),
    DAILY("매일", 1, 7),
    WEEKLY("매주", 7, 8);

    fun defaultLastDate(first: LocalDate): LocalDate = first.plusDays((count - 1) * interval)

    fun countThrough(first: LocalDate, last: LocalDate?): Int? {
        if (this == ONCE || last == null) return count
        val days = ChronoUnit.DAYS.between(first, last)
        if (days < 0) return null
        val occurrences = days / interval + 1
        return occurrences.takeIf { it <= MAX_SCHEDULE_OCCURRENCES }?.toInt()
    }
}

internal const val MAX_SCHEDULE_OCCURRENCES = 90

internal data class ScheduleOccurrence(
    val seriesId: String,
    val baseStart: LocalDateTime,
    val baseEnd: LocalDateTime,
    val editedSeparately: Boolean = false,
    val range: ScheduleSeriesRange? = null,
) {
    init {
        require(seriesId.isNotBlank() && baseEnd > baseStart && baseEnd < baseStart.plusDays(1))
    }
}

internal data class ScheduleSeriesRange(
    val repeat: ScheduleRepeat,
    val first: LocalDate,
    val last: LocalDate,
    val deletedIds: Set<String> = emptySet(),
    val legacy: Boolean = false,
) {
    init {
        require(repeat != ScheduleRepeat.ONCE && repeat.countThrough(first, last) != null)
        require(deletedIds.size <= MAX_SCHEDULE_OCCURRENCES)
    }

    fun allows(lastDate: LocalDate): Boolean =
        repeat.countThrough(first, lastDate) != null && (!legacy || lastDate <= last)

    fun shifted(days: Long) = copy(first = first.plusDays(days), last = last.plusDays(days))
}

internal val DatedSchedule.isSeriesException: Boolean
    get() = series?.let { it.editedSeparately || start != it.baseStart || end != it.baseEnd } ?: false

private fun occurrenceId(seriesId: String, offset: Long): String =
    if (offset == 0L) seriesId else UUID.nameUUIDFromBytes("repeat:$seriesId:$offset".toByteArray(Charsets.UTF_8)).toString()

internal fun scheduledOccurrences(
    first: DatedSchedule,
    repeat: ScheduleRepeat,
    lastDate: LocalDate? = null,
): List<DatedSchedule> {
    val count = requireNotNull(repeat.countThrough(first.start.toLocalDate(), lastDate)) { "Invalid repeat date range" }
    if (count == 1) return listOf(first)
    return List(count) { index ->
        val offset = index * repeat.interval
        val start = first.start.plusDays(offset)
        val end = first.end.plusDays(offset)
        val row = first.copy(id = if (index == 0) first.id else occurrenceId(first.id, offset),
            start = start, end = end, series = ScheduleOccurrence(first.id, start, end))
        if (index == 0) row else row.copy(progress = null, snoozedUntil = null, lastReminderAt = null,
            actualStartedAt = null, actualCompletedAt = null)
    }
}

internal fun newScheduledOccurrences(first: DatedSchedule, repeat: ScheduleRepeat, last: LocalDate?): List<DatedSchedule> {
    if (repeat == ScheduleRepeat.ONCE) return listOf(first)
    val date = first.start.toLocalDate()
    val range = ScheduleSeriesRange(repeat, date, last ?: repeat.defaultLastDate(date))
    val rows = scheduledOccurrences(first, repeat, last)
    if (rows.size == 1) {
        return listOf(first.copy(series = ScheduleOccurrence(first.id, first.start, first.end, range = range)))
    }
    return rows.map { it.withSeriesRange(range) }
}

internal fun DatedSchedule.withSeriesRange(range: ScheduleSeriesRange): DatedSchedule =
    copy(series = checkNotNull(series).copy(range = range))

internal fun editableSeriesRange(members: List<DatedSchedule>): ScheduleSeriesRange? {
    val ranges = members.map { it.series?.range }.distinct()
    if (ranges.size != 1) return null
    ranges.single()?.let { return it }
    val id = members.firstOrNull()?.series?.seriesId ?: return null
    val common = members.filterNot { it.isSeriesException }
    if (common.isEmpty()) return null
    // Flat legacy rows may fit both cadences. The offsets still identify the same
    // observed bounds, and legacy ranges can only shrink, so no cadence is used to fill gaps.
    return listOf(ScheduleRepeat.DAILY, ScheduleRepeat.WEEKLY).firstNotNullOfOrNull { repeat ->
        val offsets = (0 until MAX_SCHEDULE_OCCURRENCES).associate { index ->
            val offset = index * repeat.interval
            occurrenceId(id, offset) to offset
        }
        if (members.any { it.id !in offsets }) return@firstNotNullOfOrNull null
        val anchors = common.map { row -> row.start.toLocalDate().minusDays(offsets.getValue(row.id)) }.distinct()
        val first = anchors.singleOrNull() ?: return@firstNotNullOfOrNull null
        val last = first.plusDays(members.maxOf { offsets.getValue(it.id) })
        ScheduleSeriesRange(repeat, first, last, legacy = true)
    }
}

internal data class SeriesRangeChange(val removedIds: Set<String>, val added: List<DatedSchedule>)

internal fun planSeriesRangeChange(
    members: List<DatedSchedule>, selected: DatedSchedule, range: ScheduleSeriesRange, last: LocalDate,
): SeriesRangeChange {
    require(range.allows(last))
    val existing = members.mapTo(mutableSetOf()) { it.id }
    val removed = members.filter { row ->
        !row.isSeriesException && row.start.toLocalDate() > last && row.progress == null && row.checklist.none { it.done }
    }.mapTo(mutableSetOf()) { it.id }
    require(members.any { !it.isSeriesException && it.id !in removed }) { "Keep one common occurrence" }
    if (last <= range.last) return SeriesRangeChange(removed, emptyList())
    val seriesId = checkNotNull(selected.series).seriesId
    val duration = Duration.between(selected.start, selected.end)
    val count = checkNotNull(range.repeat.countThrough(range.first, last))
    val added = (0 until count).mapNotNull { index ->
        val offset = index * range.repeat.interval
        val date = range.first.plusDays(offset)
        val id = occurrenceId(seriesId, offset)
        if (date <= range.last || id in existing || id in range.deletedIds) return@mapNotNull null
        val start = date.atTime(selected.start.toLocalTime())
        val end = start.plus(duration)
        selected.copy(id = id, start = start, end = end,
            checklist = selected.checklist.map { it.copy(done = false) },
            progress = null, snoozedUntil = null, lastReminderAt = null,
            actualStartedAt = null, actualCompletedAt = null,
            series = ScheduleOccurrence(seriesId, start, end, range = range.copy(last = last)))
    }
    return SeriesRangeChange(removed, added)
}

/** Old versions stored flat rows. Reconnect only IDs that the old repeat generator could have created. */
internal fun recoverLegacySeries(schedules: List<DatedSchedule>): List<DatedSchedule> {
    val byId = schedules.associateBy { it.id }
    val recovered = mutableMapOf<String, ScheduleOccurrence>()
    for (anchor in schedules) {
        if (anchor.series != null || anchor.id in recovered) continue
        val childrenByRepeat = listOf(ScheduleRepeat.DAILY, ScheduleRepeat.WEEKLY).map { repeat ->
            (1 until repeat.count).mapNotNull { index ->
                val offset = index * repeat.interval
                byId[occurrenceId(anchor.id, offset)]?.takeIf { it.series == null && it.id !in recovered }
                    ?.let { it to offset }
            }
        }.filter { it.isNotEmpty() }
        val children = childrenByRepeat.singleOrNull() ?: continue
        val members = listOf(anchor to 0L) + children
        val groups = members.groupBy { (row, offset) ->
            SeriesPattern(row.title, row.start.minusDays(offset), row.end.minusDays(offset), row.fixed, row.reminderMinutes)
        }
        val shared = groups.entries.singleOrNull { it.value.size > members.size / 2 }?.key
        for ((row, offset) in members) {
            val baseStart = shared?.start?.plusDays(offset) ?: row.start
            val baseEnd = shared?.end?.plusDays(offset) ?: row.end
            recovered[row.id] = ScheduleOccurrence(anchor.id, baseStart, baseEnd,
                editedSeparately = shared == null || row.title != shared.title || row.fixed != shared.fixed ||
                    row.reminderMinutes != shared.reminderMinutes)
        }
    }
    return schedules.map { row -> recovered[row.id]?.let { row.copy(series = it) } ?: row }
}

private data class SeriesPattern(
    val title: String, val start: LocalDateTime, val end: LocalDateTime,
    val fixed: Boolean, val reminderMinutes: Int?,
)

internal fun editSeriesMember(
    row: DatedSchedule, selected: DatedSchedule, edited: DatedSchedule,
): DatedSchedule {
    val series = checkNotNull(row.series)
    val shiftDays = ChronoUnit.DAYS.between(selected.start.toLocalDate(), edited.start.toLocalDate())
    val timingChanged = selected.start != edited.start || selected.end != edited.end
    val start = if (timingChanged) row.start.toLocalDate().plusDays(shiftDays).atTime(edited.start.toLocalTime()) else row.start
    val end = if (timingChanged) start.plus(Duration.between(edited.start, edited.end)) else row.end
    return row.copy(
        title = if (selected.title != edited.title) edited.title else row.title,
        start = start,
        end = end,
        fixed = if (selected.fixed != edited.fixed) edited.fixed else row.fixed,
        reminderMinutes = if (selected.reminderMinutes != edited.reminderMinutes) edited.reminderMinutes else row.reminderMinutes,
        checklist = if (row.id == selected.id) edited.checklist else row.checklist,
        series = series.copy(baseStart = start, baseEnd = end),
    ).resetChangedReminder(row)
}
