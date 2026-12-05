package com.mysunrise.mobile

import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ScheduleActionPromptTest {
    @Test fun defaultAndUnknownValuesKeepOldPresentationAndAllModesRoundTrip() {
        for (value in listOf(null, "", "UNKNOWN", "direct", "0")) {
            check(ScheduleActionPromptMode.decode(value) == ScheduleActionPromptMode.OFF)
        }
        for (mode in ScheduleActionPromptMode.entries) {
            check(ScheduleActionPromptMode.decode(mode.name) == mode)
        }
        check(scheduleActionPrompt(ScheduleActionPromptMode.OFF, false, false, false, false, false) == null)
    }

    @Test fun initialDeliveryUsesOnlyTheSelectedFixedText() {
        val normal = scheduleActionPrompt(ScheduleActionPromptMode.NORMAL, false, false, false, false, false)
        val direct = scheduleActionPrompt(ScheduleActionPromptMode.DIRECT, false, false, false, false, false)
        check(normal == "할 수 있는 작은 행동 하나부터 시작해 보세요.")
        check(direct == "첫 행동 하나를 정하고 바로 시작하세요.")
        check(normal == ScheduleActionPromptMode.NORMAL.prompt)
        check(direct == ScheduleActionPromptMode.DIRECT.prompt)
    }

    @Test fun everySuppressionConditionOverridesEitherEnabledMode() {
        for (mode in ScheduleActionPromptMode.entries) {
            for (flags in 1..31) {
                check(scheduleActionPrompt(mode,
                    quietNow = flags and 1 != 0,
                    restDay = flags and 2 != 0,
                    statusUpdate = flags and 4 != 0,
                    hasProgress = flags and 8 != 0,
                    snoozed = flags and 16 != 0) == null)
            }
        }
    }

    @Test fun quietBoundarySuppressesPromptAndRestDayStillWinsAfterQuietHours() {
        val zone = ZoneId.of("Asia/Seoul")
        val day = LocalDate.parse("2026-12-05")
        val hours = ScheduleQuietHours(enabled = true)
        val mode = ScheduleActionPromptMode.DIRECT
        fun promptAt(hour: Int, minute: Int, rest: Boolean = false) =
            scheduleActionPrompt(mode, hours.isQuietAt(day.atTime(hour, minute).atZone(zone).toInstant(), zone),
                rest, false, false, false)
        check(promptAt(21, 59) == mode.prompt)
        check(promptAt(22, 0) == null)
        check(promptAt(0, 0) == null)
        check(promptAt(6, 59) == null)
        check(promptAt(7, 0) == mode.prompt)
        check(promptAt(7, 0, rest = true) == null)
    }
}
