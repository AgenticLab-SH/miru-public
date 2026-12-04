package com.mysunrise.mobile

import android.content.Context

internal enum class SunriseResult(val label: String) {
    RECEIVED("일출 요청을 받았어요."),
    CHECKING("전구에 연결하고 있어요."),
    RUNNING("전구에서 밝기 변화를 확인했어요."),
    CONFIRMED("일출 조명이 목표 밝기에 도달했어요."),
    KEEP("설정에 따라 전구 상태를 유지했어요."),
    NO_BULB("전구가 연결되어 있지 않아요."),
    UNREACHABLE("전구와 통신하지 못했어요. Wi-Fi와 전구를 확인해 주세요."),
    START_FAILED("Android에서 일출 실행을 시작하지 못했어요."),
    UNCONFIRMED("전구 상태가 바뀌었거나 요청한 밝기를 확인하지 못했어요."),
    STOPPED("목표 밝기 확인 전에 일출 조명이 멈췄어요."),
}

internal data class SunriseOutcome(val wakeAt: Long, val observedAt: Long, val result: SunriseResult)

internal class SunriseOutcomeStore(context: Context) {
    private val prefs = context.getSharedPreferences("miru_sunrise_execution", Context.MODE_PRIVATE)

    fun latest(): SunriseOutcome? = synchronized(lock) {
        val wakeAt = prefs.getLong("outcome_wake", 0)
        val observedAt = prefs.getLong("outcome_time", 0)
        val name = prefs.getString("outcome_result", null)
        val result = SunriseResult.entries.firstOrNull { it.name == name }
        if (wakeAt > 0 && observedAt > 0 && result != null) SunriseOutcome(wakeAt, observedAt, result) else null
    }

    fun save(wakeAt: Long, result: SunriseResult) = synchronized(lock) {
        if (wakeAt <= 0 || wakeAt < prefs.getLong("outcome_wake", 0)) return@synchronized
        prefs.edit().putLong("outcome_wake", wakeAt).putLong("outcome_time", System.currentTimeMillis())
            .putString("outcome_result", result.name).commit()
        Unit
    }

    private companion object { val lock = Any() }
}
