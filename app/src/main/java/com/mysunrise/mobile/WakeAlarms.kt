package com.mysunrise.mobile

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

internal const val PRIMARY_WAKE = "primary"
internal const val EVERY_DAY = 127
internal const val WEEKDAYS = 31
internal const val EXTRA_WAKE_ID = "wake_id"
internal const val EXTRA_WAKE_AT = "wake_at"
internal const val EXTRA_WAKE_DELAY = "wake_delay"
internal const val EXTRA_WAKE_TOKEN = "wake_token"

enum class WakeLevel(val label: String, val fadeSeconds: Int, val vibration: Boolean) {
    SOFT("부드럽게", 30, false), NORMAL("일반", 0, false), IMPORTANT("중요", 10, true),
}

enum class WakeTone(val label: String) {
    DEFAULT("시스템 알람음"), CHIME("맑은 차임"), SOFT("잔잔한 차임"),
    WIND_BELLS("바람 풍경"), MORNING_BIRDS("아침 새소리"),
}

enum class WakeVibration(val label: String) {
    OFF("끄기"), GENTLE("짧게"), STRONG("두 번 반복"),
}

data class WakeBehavior(
    val level: WakeLevel = WakeLevel.NORMAL,
    val tone: WakeTone = WakeTone.DEFAULT,
    val vibration: WakeVibration = WakeVibration.OFF,
    val fade: Int = 0,
    val snoozeMinutes: Int = 0,
    val snoozeLimit: Int = 0,
    val math: Int = 0,
) : Serializable

private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: fallback

internal fun WakeBehavior.encode(): JSONObject = JSONObject()
    .put("level", level.name).put("tone", tone.name).put("vibration", vibration.name)
    .put("fade", fade).put("snoozeMinutes", snoozeMinutes).put("snoozeLimit", snoozeLimit).put("math", math)

internal fun decodeWakeBehavior(raw: JSONObject?) = if (raw == null) WakeBehavior() else WakeBehavior(
    enumOr(raw.optString("level"), WakeLevel.NORMAL),
    enumOr(raw.optString("tone"), WakeTone.DEFAULT),
    enumOr(raw.optString("vibration"), WakeVibration.OFF),
    raw.optInt("fade").coerceIn(0, 60), raw.optInt("snoozeMinutes").coerceIn(0, 20),
    raw.optInt("snoozeLimit").coerceIn(0, 5), raw.optInt("math").coerceIn(0, 3),
)

internal data class WakeAlarm(
    val id: String,
    val name: String,
    val hour: Int,
    val minute: Int,
    val days: Int = EVERY_DAY,
    val enabled: Boolean = true,
    val date: LocalDate? = null,
    val skip: LocalDate? = null,
    val behavior: WakeBehavior = WakeBehavior(),
    val group: String = "",
)

internal fun WakeAlarm.withGroupEnabled(enabled: Boolean, now: Long, zone: ZoneId): WakeAlarm {
    val updated = copy(enabled = enabled)
    return if (enabled && updated.nextAt(now, zone) == null) this else updated
}

internal fun SunriseConfig.asWakeAlarm() =
    WakeAlarm(PRIMARY_WAKE, wakeName, hour, minute, wakeDays ?: if (weekdaysOnly) WEEKDAYS else EVERY_DAY,
        enabled, skip = skipWake, behavior = wakeBehavior)

internal fun WakeAlarm.nextAt(now: Long, zone: ZoneId): Long? {
    if (!enabled) return null
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val clock = LocalTime.of(hour, minute)
    val candidates = date?.let { sequenceOf(it) } ?: (0L..14L).asSequence().map(today::plusDays)
    return candidates.firstNotNullOfOrNull { day ->
        if (day == skip || (date == null && days and (1 shl (day.dayOfWeek.value - 1)) == 0)) null
        else day.atTime(clock).atZone(zone).toInstant().toEpochMilli().takeIf { it > now }
    }
}

internal fun WakeAlarm.encode(): JSONObject = JSONObject()
    .put("id", id).put("name", name).put("hour", hour).put("minute", minute).put("days", days)
    .put("enabled", enabled).put("date", date?.toString()).put("skip", skip?.toString())
    .put("behavior", behavior.encode()).put("group", group.takeIf(String::isNotBlank))

internal fun decodeWakeAlarm(raw: JSONObject): WakeAlarm {
    val id = raw.getString("id").also { require(it.matches(Regex("[A-Za-z0-9_-]{1,40}")) && it != PRIMARY_WAKE) }
    return WakeAlarm(id, raw.getString("name").take(40), raw.getInt("hour").also { require(it in 0..23) },
        raw.getInt("minute").also { require(it in 0..59) }, raw.getInt("days").also { require(it in 1..127) },
        raw.getBoolean("enabled"), raw.optString("date").takeIf(String::isNotBlank)?.let(LocalDate::parse),
        raw.optString("skip").takeIf(String::isNotBlank)?.let(LocalDate::parse),
        decodeWakeBehavior(raw.optJSONObject("behavior")), raw.optString("group").trim().take(28))
}

internal data class WakeDelay(val id: String, val at: Long, val occurrence: Long, val count: Int) {
    // Recreate a canceled reservation if it is still within the existing ring delivery window.
    fun triggerOnRefresh(now: Long): Long? =
        if (now - at > 10 * 60_000L) null else maxOf(at, now)
}
internal data class RingWake(val alarm: WakeAlarm, val at: Long, val delayed: Int = 0) {
    val token: String get() = "${alarm.id}:$at:$delayed"

    fun snoozeAt(now: Long): WakeDelay? {
        val behavior = alarm.behavior
        if (behavior.snoozeMinutes <= 0 || delayed >= behavior.snoozeLimit) return null
        return WakeDelay(alarm.id, now + behavior.snoozeMinutes * 60_000L, at, delayed + 1)
    }
}
internal data class WakeRecord(val id: String, val at: Long, val day: LocalDate, val finishedAt: Long? = null)
internal fun List<WakeRecord>.forWakeWeek(monday: LocalDate): List<WakeRecord> =
    filter { it.day >= monday && it.day < monday.plusWeeks(1) }
internal data class WakeMath(val left: Int, val right: Int, val answers: List<Int>) {
    fun correct(answer: Int) = answer == left + right
}

internal fun wakeMath(seed: Long, index: Int): WakeMath {
    val random = Random(seed xor (index.toLong() shl 32))
    val left = random.nextInt(2, 10)
    val right = random.nextInt(2, 10)
    val sum = left + right
    return WakeMath(left, right, listOf(sum, sum - 2, sum + 3).shuffled(random))
}

internal class WakeAlarmStore(context: Context) {
    private val prefs = context.getSharedPreferences("miru_wake_alarms_v1", Context.MODE_PRIVATE)

    private fun objects(key: String): List<JSONObject> {
        val array = JSONArray(prefs.getString(key, "[]"))
        return List(array.length()) { array.getJSONObject(it) }
    }

    private fun save(editor: SharedPreferences.Editor, key: String, values: List<JSONObject>) {
        check(editor.putString(key, JSONArray(values).toString()).commit())
    }

    fun alarms(): List<WakeAlarm> = objects("alarms").map(::decodeWakeAlarm).also { rows ->
        require(rows.size <= 32 && rows.distinctBy { it.id }.size == rows.size)
    }

    fun update(alarm: WakeAlarm) = synchronized(lock) {
        val current = alarms()
        val next = if (current.any { it.id == alarm.id }) current.map { if (it.id == alarm.id) alarm else it }
        else current + alarm
        require(next.size <= 32)
        save(prefs.edit(), "alarms", next.map(WakeAlarm::encode))
    }

    fun remove(id: String) = synchronized(lock) {
        save(prefs.edit(), "alarms", alarms().filterNot { it.id == id }.map(WakeAlarm::encode))
    }

    fun setGroupEnabled(group: String, enabled: Boolean, now: Long, zone: ZoneId): List<WakeAlarm> = synchronized(lock) {
        require(group.isNotBlank())
        val before = alarms()
        val after = before.map { if (it.group == group) it.withGroupEnabled(enabled, now, zone) else it }
        if (before != after) save(prefs.edit(), "alarms", after.map(WakeAlarm::encode))
        after
    }

    fun delays(): List<WakeDelay> = objects("delays").map {
        WakeDelay(it.getString("id"), it.getLong("at"), it.getLong("occurrence"), it.getInt("count"))
    }

    fun delayFor(id: String, value: WakeDelay?) = synchronized(lock) {
        val items = delays().filterNot { it.id == id } + listOfNotNull(value)
        save(prefs.edit(), "delays", items.map { JSONObject().put("id", it.id).put("at", it.at)
            .put("occurrence", it.occurrence).put("count", it.count) })
    }

    fun records(): List<WakeRecord> = objects("report").map {
        WakeRecord(it.getString("id"), it.getLong("at"), LocalDate.parse(it.getString("day")),
            it.optLong("finished").takeIf { end -> end > 0 })
    }

    fun record(id: String, occurrence: Long, finished: Long? = null): Boolean = synchronized(lock) {
        val rows = records()
        val prior = rows.firstOrNull { it.id == id && it.at == occurrence }
        if (finished == null && prior != null) return false
        if (finished != null && (prior == null || prior.finishedAt != null)) return false
        val day = Instant.ofEpochMilli(occurrence).atZone(ZoneId.systemDefault()).toLocalDate()
        val next = (rows.filterNot { it.id == id && it.at == occurrence } +
            WakeRecord(id, occurrence, prior?.day ?: day, finished)).sortedBy { it.at }.takeLast(512)
        save(prefs.edit(), "report", next.map { JSONObject().put("id", it.id).put("at", it.at)
            .put("day", it.day.toString()).put("finished", it.finishedAt) })
        true
    }

    private companion object { val lock = Any() }
}
