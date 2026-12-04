package com.mysunrise.mobile

import java.time.LocalDate
import org.json.JSONObject

internal const val NOTION_DASHBOARD_URL = "https://www.notion.so/"

internal enum class NotionWeeklyItem(val label: String) {
    GOAL("주간 집중 목표"),
    COMPLETION("루틴 완료율"),
    REVIEW("루틴 회고"),
}

internal fun notionWeeklyHeading(day: LocalDate) = "미루 주간 요약 · ${weekDates(day).first()}"

internal data class NotionWeeklyPreview(val week: LocalDate, val text: String, val fields: JSONObject)

internal fun notionWeeklyPreview(
    today: LocalDate,
    selected: Set<NotionWeeklyItem>,
    focus: FocusState?,
    review: RoutineReview?,
): String? = notionWeeklyDraft(today, selected, focus, review)?.text

internal fun notionWeeklyDraft(
    today: LocalDate, selected: Set<NotionWeeklyItem>, focus: FocusState?, review: RoutineReview?,
): NotionWeeklyPreview? {
    if (selected.isEmpty()) return null
    val days = weekDates(today)
    val fields = JSONObject()
    val lines = selected.sortedBy { it.ordinal }.map { item ->
        when (item) {
            NotionWeeklyItem.GOAL -> {
                val record = focus ?: return null
                val minutes = record.sessions.filter { it.day in days && it.day <= today }.sumOf { it.minutes }
                fields.put("focus", JSONObject().put("goalMinutes", record.weeklyGoal).put("completedMinutes", minutes))
                "${item.label} · ${record.weeklyGoal}분 중 ${minutes}분"
            }
            NotionWeeklyItem.COMPLETION -> {
                val record = review ?: return null
                fields.put("routines", JSONObject().put("completed", record.completed).put("possible", record.possible))
                if (record.possible == 0) "${item.label} · 집계할 루틴이 없어요."
                else "${item.label} · ${record.completed}/${record.possible}회 (${100 * record.completed / record.possible}%)"
            }
            NotionWeeklyItem.REVIEW -> {
                val record = review ?: return null
                val (code, reflection) = when {
                    record.possible == 0 -> "no_records" to "이번 주에 돌아볼 루틴 기록이 없어요."
                    record.completed == record.possible -> "all_done" to "집계한 루틴을 모두 마쳤어요."
                    record.suggestion != null -> "shorten_one" to "다음 주에는 부담된 루틴 한 가지를 10분으로 줄여 보세요."
                    else -> "restart_one" to "놓친 날 뒤에는 가능한 루틴 한 가지부터 다시 시작해 보세요."
                }
                fields.put("review", code)
                "${item.label} · $reflection"
            }
        }
    }
    val text = (listOf(notionWeeklyHeading(today), "${days.first()} ~ ${days.last()}") + lines).joinToString("\n")
    return NotionWeeklyPreview(days.first(), text, fields)
}
