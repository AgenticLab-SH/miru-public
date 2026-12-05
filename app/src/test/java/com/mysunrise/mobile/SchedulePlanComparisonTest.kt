package com.mysunrise.mobile

import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SchedulePlanComparisonTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val day = LocalDate.parse("2026-12-05")
    private val week = weekDates(day)
    private val now = day.atTime(20, 0)

    private fun row(
        id: String, actualMinutes: Long, plannedMinutes: Long = 30,
        plannedStart: LocalDateTime = day.atTime(9, 0),
        actualStart: LocalDateTime = day.atTime(10, 0),
        progress: ScheduleProgress = ScheduleProgress.DONE,
    ): DatedSchedule {
        val started = actualStart.atZone(zone).toInstant()
        return DatedSchedule(id, "합성 일정", plannedStart, plannedStart.plusMinutes(plannedMinutes),
            fixed = false, progress = progress, actualStartedAt = started,
            actualCompletedAt = started.plusSeconds(actualMinutes * 60))
    }

    private fun review(rows: List<DatedSchedule>, days: List<LocalDate> = week, reviewZone: ZoneId = zone) =
        elapsedScheduleExecution(days, now, rows, reviewZone)

    @Test fun sparseOrInvalidRecordsDoNotProduceANumericRecommendation() {
        val valid = row("valid", 40)
        val pending = row("pending", 45, progress = ScheduleProgress.GOAL_PENDING)
        val invalid = listOf(
            row("legacy", 40).copy(actualStartedAt = null, actualCompletedAt = null),
            row("complete-only", 40).copy(actualStartedAt = null),
            row("start-only", 40).copy(actualCompletedAt = null),
            row("running", 40, progress = ScheduleProgress.STARTED),
            row("equal", 0),
            row("reversed", -1),
        )
        for (count in 0..2) {
            val comparison = review(invalid + listOf(valid, pending).take(count)).comparePlan(emptySet())
            check(comparison == SchedulePlanComparison(count, null))
            check(comparison.message == "비교할 기록 ${count}건 · ${3 - count}건 더 필요해요.")
        }
        val measured = review(invalid + listOf(valid, pending))
        check(measured.actualTime.measuredCount == 2)
        check(measured.actualTime.total == Duration.ofMinutes(85))
    }

    @Test fun signedPerOccurrenceMedianResistsOneExtremeValueAndHandlesEvenCounts() {
        // Differences are +5, +10, +300, not differences of separate aggregates.
        val rows = listOf(row("small", 15, 10), row("middle", 50, 40), row("extreme", 330))
        val result = review(rows).comparePlan(emptySet())
        check(result == SchedulePlanComparison(3, Duration.ofMinutes(10)))
        check(result.message == "기록 3건에서 계획보다 보통 10분 더 걸렸어요.")
        val even = review(rows + row("fourth", 50)).comparePlan(emptySet())
        check(even == SchedulePlanComparison(4, Duration.ofMinutes(15)))
        check(review(rows.reversed()).comparePlan(emptySet()) == result)
    }

    @Test fun shorterAndSubMinuteDifferencesUseTheCorrectMessage() {
        val shorter = review(listOf(row("a", 10), row("b", 20), row("c", 29))).comparePlan(emptySet())
        check(shorter == SchedulePlanComparison(3, Duration.ofMinutes(-10)))
        check(shorter.message == "기록 3건에서 계획보다 보통 10분 덜 걸렸어요.")
        val close = row("close", 30).let { it.copy(actualCompletedAt = it.actualCompletedAt!!.plusSeconds(59)) }
        val similar = review(listOf(close, close.copy(id = "b"), close.copy(id = "c"))).comparePlan(emptySet())
        check(similar.medianDifference == Duration.ofSeconds(59))
        check(similar.message == "기록 3건에서 계획과 실제 시간이 보통 비슷했어요.")
    }

    @Test fun overnightCompletionUsesSelectedWeekAndCurrentLocalZoneOnlyOnce() {
        val monday = week.first()
        val overnight = row("night", 45, plannedMinutes = 30,
            plannedStart = monday.minusDays(1).atTime(23, 45),
            actualStart = monday.minusDays(1).atTime(23, 55))
        val early = row("early", 20, plannedStart = day.atTime(21, 0))
        val rows = listOf(overnight, early)
        val current = review(rows)
        check(current.planSamples.size == 2 && current.actualTime.measuredCount == 2)
        check(current.planSamples.first() == SchedulePlanSample(monday, Duration.ofMinutes(15)))
        check(current.elapsed == 0)
        val previous = review(rows, weekDates(monday.minusDays(1)))
        check(previous.planSamples.isEmpty() && previous.actualTime.measuredCount == 0)
        // The same completion instant is still Sunday in UTC.
        val utc = review(rows, reviewZone = ZoneId.of("UTC"))
        check(utc.planSamples.size == 1 && utc.actualTime.measuredCount == 1)
        check(review(rows, weekDates(monday.minusDays(1)), ZoneId.of("UTC")).planSamples.size == 1)
    }

    @Test fun restDayChangesFilterActualCompletionDatesWithoutChangingExistingTotals() {
        val monday = week.first()
        val night = row("night", 45, plannedStart = monday.minusDays(1).atTime(23, 45),
            actualStart = monday.minusDays(1).atTime(23, 55))
        val rows = listOf(night, row("b", 40), row("c", 50))
        val execution = review(rows)
        check(execution.comparePlan(emptySet()) == SchedulePlanComparison(3, Duration.ofMinutes(15)))
        check(execution.comparePlan(setOf(monday)) == SchedulePlanComparison(2, null))
        check(execution.comparePlan(setOf(monday.minusDays(1))).count == 3)
        check(execution.comparePlan(setOf(day)) == SchedulePlanComparison(1, null))
        check(execution.actualTime.measuredCount == 3)
        check(execution.comparePlan(emptySet()).count == 3)
    }
}
