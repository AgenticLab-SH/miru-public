package com.mysunrise.mobile

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

internal data class ScheduleQuietHours(
    val enabled: Boolean = false,
    val startMinute: Int = 22 * 60,
    val endMinute: Int = 7 * 60,
) {
    init { require(startMinute in 0..1439 && endMinute in 0..1439) }

    val canSave: Boolean get() = !enabled || startMinute != endMinute
    val start: LocalTime get() = LocalTime.of(startMinute / 60, startMinute % 60)
    val end: LocalTime get() = LocalTime.of(endMinute / 60, endMinute % 60)

    // Start inclusive, end exclusive; a crossing interval also covers the previous night's tail.
    fun isQuietAt(now: Instant, zone: ZoneId): Boolean {
        if (!enabled || startMinute == endMinute) return false
        val local = now.atZone(zone).toLocalTime()
        return if (startMinute < endMinute) local >= start && local < end
        else local >= start || local < end
    }

    fun encode(): String {
        require(canSave)
        return "1:${if (enabled) 1 else 0}:$startMinute:$endMinute"
    }

    companion object {
        fun decode(value: String?): ScheduleQuietHours {
            val parts = value?.split(':') ?: return ScheduleQuietHours()
            if (parts.size != 4 || parts[0] != "1" || parts[1] !in setOf("0", "1")) return ScheduleQuietHours()
            val start = parts[2].toIntOrNull()?.takeIf { it in 0..1439 } ?: return ScheduleQuietHours()
            val end = parts[3].toIntOrNull()?.takeIf { it in 0..1439 } ?: return ScheduleQuietHours()
            val restored = ScheduleQuietHours(parts[1] == "1", start, end)
            return restored.takeIf { it.canSave } ?: ScheduleQuietHours()
        }
    }
}

// Ordered from least to most restrictive. Do not relax a user's existing lock-screen choice.
internal enum class ScheduleLockscreenPrivacy { PUBLIC, SYSTEM_DEFAULT, PRIVATE, SECRET }
internal data class ScheduleChannelState(
    val blocked: Boolean,
    val importance: Int,
    val privacy: ScheduleLockscreenPrivacy,
    val showsBadge: Boolean,
)
internal enum class ScheduleChannelRoute { NORMAL, QUIET, BLOCKED }

internal fun scheduleChannelRoute(
    quietNow: Boolean, normal: ScheduleChannelState, quiet: ScheduleChannelState?,
): ScheduleChannelRoute {
    if (normal.blocked) return ScheduleChannelRoute.BLOCKED
    if (!quietNow) return ScheduleChannelRoute.NORMAL
    if (quiet == null || quiet.blocked) return ScheduleChannelRoute.BLOCKED
    // If switching would weaken existing visibility/importance/badge preferences, use
    // the existing channel with per-notification silence instead. Never bypass a blocked channel.
    return if (quiet.privacy < normal.privacy || quiet.importance > normal.importance ||
        (!normal.showsBadge && quiet.showsBadge)) ScheduleChannelRoute.NORMAL
    else ScheduleChannelRoute.QUIET
}
