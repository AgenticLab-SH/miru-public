package com.mysunrise.mobile

import java.time.LocalDate

internal const val TODAY_CURRENT_LIMIT = 3

internal fun TodayAgenda.overflowTargetId(): String? =
    if (current.size > TODAY_CURRENT_LIMIT) current.first().id else null

// One ordered prefix drives both lazy rendering and ID-based scrolling.
internal enum class TodayTimelineSection(val key: String) {
    HEADING("today-heading"),
    TOOLS("day-tools"),
    UNDO("gpt-draft-undo"),
    VIEW("daily-view"),
}

internal fun todayTimelineSections(showUndo: Boolean): List<TodayTimelineSection> =
    TodayTimelineSection.entries.filter { showUndo || it != TodayTimelineSection.UNDO }

internal data class TodayTimelineJump(val date: LocalDate, val entryId: String)

internal fun todayTimelineRowIndex(
    jump: TodayTimelineJump,
    date: LocalDate,
    timeline: List<Routine>,
    sections: List<TodayTimelineSection>,
): Int? {
    if (jump.date != date) return null
    val index = timeline.indexOfFirst { it.id == jump.entryId }
    return if (index >= 0) sections.size + index else null
}
