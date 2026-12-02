package com.mysunrise.mobile

import android.content.Context
import java.time.LocalTime

internal data class WakeRules(
    val enabled: Boolean = false,
    val from: LocalTime = LocalTime.of(23, 0),
    val until: LocalTime = LocalTime.of(7, 0),
    val contactName: String = "",
    val number: String = "",
    val calls: Boolean = false,
    val kakaoTitle: String = "",
    val sms: Boolean = false,
) {
    fun activeAt(time: LocalTime): Boolean = enabled && from != until &&
        if (from < until) time >= from && time < until else time >= from || time < until

    fun matches(source: String, token: String, allowName: Boolean, numbersMatch: (String, String) -> Boolean): Boolean {
        if (token.isBlank()) return false
        if (source == "kakao") return kakaoTitle == token
        if (!(source == "call" && calls || source == "sms" && sms) || number.isBlank()) return false
        return numbersMatch(number, token) || allowName && contactName.isNotBlank() && contactName == token
    }
}

internal object WakeRuleStore {
    private fun prefs(context: Context) = context.getSharedPreferences("miru_priority_wake", Context.MODE_PRIVATE)

    fun read(context: Context): WakeRules {
        val prefs = prefs(context)
        fun time(key: String, default: LocalTime) =
            prefs.getString(key, null)?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: default
        return WakeRules(prefs.getBoolean("enabled", false), time("from", LocalTime.of(23, 0)),
            time("until", LocalTime.of(7, 0)), prefs.getString("name", "").orEmpty(), prefs.getString("number", "").orEmpty(),
            prefs.getBoolean("calls", false), prefs.getString("kakaoTitle", "").orEmpty(), prefs.getBoolean("sms", false))
    }

    fun save(context: Context, rule: WakeRules) {
        prefs(context).edit().putBoolean("enabled", rule.enabled).putString("from", rule.from.toString())
            .putString("until", rule.until.toString()).putString("name", rule.contactName).putString("number", rule.number)
            .putBoolean("calls", rule.calls).putString("kakaoTitle", rule.kakaoTitle.trim()).putBoolean("sms", rule.sms).apply()
    }
}
