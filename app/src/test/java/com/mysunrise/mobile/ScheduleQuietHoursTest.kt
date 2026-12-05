package com.mysunrise.mobile

import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ScheduleQuietHoursTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val day = LocalDate.parse("2026-12-05")
    private fun instant(hour: Int, minute: Int = 0, second: Int = 0) =
        day.atTime(hour, minute, second).atZone(zone).toInstant()

    @Test fun missingOrInvalidSettingsAreOffAndSavedChoicesRoundTrip() {
        check(ScheduleQuietHours.decode(null) == ScheduleQuietHours())
        for (bad in listOf("", "2:1:1320:420", "1:2:1320:420", "1:1:-1:420", "1:1:1320:1440", "1:1:600:600")) {
            check(ScheduleQuietHours.decode(bad) == ScheduleQuietHours())
        }
        val on = ScheduleQuietHours(true, 21 * 60 + 15, 6 * 60 + 45)
        check(ScheduleQuietHours.decode(on.encode()) == on)
        val off = on.copy(enabled = false)
        check(ScheduleQuietHours.decode(off.encode()) == off)
        check(!off.isQuietAt(instant(23), zone))
        check(!ScheduleQuietHours(true, 600, 600).canSave)
        check(ScheduleQuietHours(false, 600, 600).canSave)
    }

    @Test fun overnightIntervalIncludesPreviousNightAndUsesExclusiveEnd() {
        val quiet = ScheduleQuietHours(enabled = true)
        check(!quiet.isQuietAt(instant(21, 59, 59), zone))
        check(quiet.isQuietAt(instant(22), zone))
        check(quiet.isQuietAt(instant(23, 59, 59), zone))
        check(quiet.isQuietAt(instant(0), zone))
        check(quiet.isQuietAt(instant(6, 59, 59), zone))
        check(!quiet.isQuietAt(instant(7), zone))
        check(!quiet.isQuietAt(instant(12), zone))
    }

    @Test fun sameDayIntervalAndSnoozedDeliveryUseActualLocalTime() {
        val quiet = ScheduleQuietHours(true, 9 * 60, 11 * 60)
        check(!quiet.isQuietAt(instant(8, 59, 59), zone))
        check(quiet.isQuietAt(instant(9), zone))
        check(quiet.isQuietAt(instant(10, 59, 59), zone))
        check(!quiet.isQuietAt(instant(11), zone))
        val night = ScheduleQuietHours(enabled = true)
        check(!night.isQuietAt(instant(21, 58), zone))
        check(night.isQuietAt(instant(21, 58).plusSeconds(300), zone))
        check(night.isQuietAt(instant(6, 58), zone))
        check(!night.isQuietAt(instant(6, 58).plusSeconds(300), zone))
    }

    @Test fun quietChannelRespectsBlockedAndMoreRestrictiveExistingSettings() {
        val normal = ScheduleChannelState(false, 3, ScheduleLockscreenPrivacy.SYSTEM_DEFAULT, true)
        val quiet = normal.copy(importance = 2)
        check(scheduleChannelRoute(false, normal, quiet) == ScheduleChannelRoute.NORMAL)
        check(scheduleChannelRoute(true, normal, quiet) == ScheduleChannelRoute.QUIET)
        check(scheduleChannelRoute(true, normal.copy(blocked = true), quiet) == ScheduleChannelRoute.BLOCKED)
        check(scheduleChannelRoute(true, normal, quiet.copy(blocked = true)) == ScheduleChannelRoute.BLOCKED)
        check(scheduleChannelRoute(false, normal, quiet.copy(blocked = true)) == ScheduleChannelRoute.NORMAL)
        check(scheduleChannelRoute(true, normal, null) == ScheduleChannelRoute.BLOCKED)
        check(scheduleChannelRoute(true, normal.copy(privacy = ScheduleLockscreenPrivacy.SECRET), quiet) == ScheduleChannelRoute.NORMAL)
        check(scheduleChannelRoute(true, normal.copy(privacy = ScheduleLockscreenPrivacy.PRIVATE), quiet) == ScheduleChannelRoute.NORMAL)
        check(scheduleChannelRoute(true, normal, quiet.copy(privacy = ScheduleLockscreenPrivacy.PUBLIC)) == ScheduleChannelRoute.NORMAL)
        check(scheduleChannelRoute(true, normal.copy(importance = 1), quiet) == ScheduleChannelRoute.NORMAL)
        check(scheduleChannelRoute(true, normal.copy(showsBadge = false), quiet) == ScheduleChannelRoute.NORMAL)
        check(scheduleChannelRoute(true, normal, quiet.copy(privacy = ScheduleLockscreenPrivacy.SECRET)) == ScheduleChannelRoute.QUIET)
    }
}
