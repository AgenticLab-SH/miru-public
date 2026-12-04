package com.mysunrise.mobile

internal enum class ScheduleReminderRecommendation(val level: WakeLevel, val minutes: Int, val reason: String) {
    IMPORTANT(WakeLevel.IMPORTANT, 20, "시간이 정해진 일정에 마감 또는 예약 단서가 있어요."),
    NORMAL(WakeLevel.NORMAL, 10, "별도 중요 단서가 없는 일정에는 기본 시간을 제안해요."),
    AMBIGUOUS(WakeLevel.NORMAL, 10, "제목과 일정 유형만으로 중요도를 판단하기 어려워 기본 시간을 제안해요."),
}

private val importantScheduleWord = Regex("""(?<![\p{L}\p{N}])(?:마감|면접|진료|시험|출국|탑승)(?![\p{L}\p{N}])""")
private val uncertainScheduleWord = Regex("""(?<![\p{L}\p{N}])(?:미정|취소|가안|보류|후보|아님|없음)(?![\p{L}\p{N}])""")

internal fun recommendScheduleReminder(title: String, fixed: Boolean): ScheduleReminderRecommendation {
    val explicit = importantScheduleWord.containsMatchIn(title)
    if (title.isBlank() || '?' in title || uncertainScheduleWord.containsMatchIn(title)) {
        return ScheduleReminderRecommendation.AMBIGUOUS
    }
    return when {
        explicit && fixed -> ScheduleReminderRecommendation.IMPORTANT
        explicit || fixed -> ScheduleReminderRecommendation.AMBIGUOUS
        else -> ScheduleReminderRecommendation.NORMAL
    }
}
