package com.mysunrise.mobile

import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ScheduleActualTimeTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val day = LocalDate.parse("2026-12-05")
    private val at = day.atTime(10, 0).atZone(zone).toInstant()
    private fun row(id: String, progress: ScheduleProgress?, started: Instant? = null, completed: Instant? = null) =
        DatedSchedule(id, id, day.atTime(9, 0), day.atTime(9, 30), fixed = false,
            progress = progress, actualStartedAt = started, actualCompletedAt = completed)

    @Test fun actualSummaryIncludesOnlyOrderedCompletedPairsAndNeverPlannedTime() {
        val rows = listOf(
            row("done", ScheduleProgress.DONE, at, at.plusSeconds(2400)),
            row("pending", ScheduleProgress.GOAL_PENDING, at, at.plusSeconds(1500)),
            row("old", ScheduleProgress.DONE),
            row("only-complete", ScheduleProgress.DONE, completed = at),
            row("reversed", ScheduleProgress.DONE, at.plusSeconds(10), at),
            row("equal", ScheduleProgress.DONE, at, at),
            row("running", ScheduleProgress.STARTED, at),
        )
        val actual = summarizeScheduleActualTime(listOf(day), rows, zone)
        check(actual == ScheduleActualTime(2, Duration.ofMinutes(65), 3))
        check(formatScheduleActualDuration(actual.total) == "1시간 5분")
        check(formatScheduleActualDuration(Duration.ofSeconds(29)) == "1분 미만")
        check(rows[2].actualDuration == null && rows[6].actualDuration == null)
    }

    @Test fun overnightAndEarlyCompletionBelongToActualCompletionDateOnly() {
        val midnight = day.atStartOfDay(zone).toInstant()
        val overnight = row("overnight", ScheduleProgress.DONE, midnight.minusSeconds(900), midnight.plusSeconds(600))
            .copy(start = day.minusDays(1).atTime(23, 0), end = day.atTime(1, 0))
        val early = row("early", ScheduleProgress.DONE, at, at.plusSeconds(60))
            .copy(start = day.atTime(16, 0), end = day.atTime(17, 0))
        check(summarizeScheduleActualTime(listOf(day.minusDays(1)), listOf(overnight, early), zone) == ScheduleActualTime())
        check(summarizeScheduleActualTime(listOf(day), listOf(overnight, early), zone) ==
            ScheduleActualTime(2, Duration.ofMinutes(26), 0))
    }
}
