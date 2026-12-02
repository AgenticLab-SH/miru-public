package com.mysunrise.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.ln

internal enum class LightMode(val label: String) {
    OFF("끄기"), WHITE("흰빛"), RGB("색상 선택"), SCENE("WiZ 효과"),
    DAWN("일출 조명"), NIGHT("취침 조명"),
}

internal data class LightPreset(
    val id: String, val name: String, val mode: LightMode, val brightness: Int = 70,
    val color: Int = 0xff3830, val kelvin: Int = 4300, val scene: Int = 0, val minutes: Int = 10,
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && name.length <= 40)
        require(brightness in 1..100 && color in 0..0xffffff && kelvin in 2200..6500 && minutes in 1..60)
        require(mode != LightMode.SCENE || scene in 1..255)
    }
}

internal fun defaultLightPresets() = listOf(
    LightPreset("dawn", "아침 햇살", LightMode.DAWN),
    LightPreset("night", "밤 페이드아웃", LightMode.NIGHT),
    LightPreset("off", "꺼짐", LightMode.OFF),
)

internal fun privateBulbAddress(value: String): Boolean {
    val parts = value.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 } || parts.joinToString(".") != value) return false
    return parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) ||
        (parts[0] == 172 && parts[1] in 16..31)
}

internal fun JSONObject.bulbIdentity(): String =
    optString("mac").replace(":", "").lowercase().takeIf { it.matches(Regex("[0-9a-f]{12}")) }.orEmpty()

internal data class PlanBulb(val mac: String, val name: String, val address: String, val scene: Int = 0) {
    init {
        require(mac.matches(Regex("[0-9a-f]{12}")) && name.isNotBlank() && name.length <= 40)
        require(privateBulbAddress(address) && scene in 0..255)
    }
}

internal data class LightSlot(
    val id: String, val bulb: String, val preset: String, val start: LocalTime, val end: LocalTime,
) {
    init { require(id.isNotBlank() && start != end) }
    val duration: Int get() = Math.floorMod(end.minuteOfDay() - start.minuteOfDay(), MINUTES_PER_DAY)
    fun routine(title: String) = Routine(id, title, start, end)
}

internal data class LightPlan(
    val enabled: Boolean = false,
    val bulbs: List<PlanBulb> = emptyList(),
    val presets: List<LightPreset> = defaultLightPresets(),
    val slots: List<LightSlot> = emptyList(),
    val skipDate: LocalDate? = null,
) {
    init {
        require(bulbs.size <= 8 && presets.size <= 40 && slots.size <= 64)
        require(bulbs.distinctBy { it.mac }.size == bulbs.size && bulbs.distinctBy { it.address }.size == bulbs.size)
        require(presets.distinctBy { it.id }.size == presets.size && slots.distinctBy { it.id }.size == slots.size)
        require(slots.all { slot ->
            val bulb = bulbs.firstOrNull { it.mac == slot.bulb }
            val preset = presets.firstOrNull { it.id == slot.preset }
            bulb != null && preset != null &&
                (preset.mode != LightMode.SCENE || bulb.scene == preset.scene) &&
                (preset.mode !in listOf(LightMode.DAWN, LightMode.NIGHT) || preset.minutes <= slot.duration)
        }) { "전구와 조명 모드를 확인해 주세요. 밝기가 바뀌는 시간은 예약보다 길 수 없어요." }
        require(slots.groupBy { it.bulb }.values.none { group ->
            clockSegments(group.map { it.routine(it.id) }).any { it.track > 0 }
        }) { "같은 전구의 시간대가 겹쳐요." }
    }
}

internal fun lightSlotStart(slot: LightSlot, now: Instant, zone: ZoneId): Instant {
    val today = now.atZone(zone).toLocalDate()
    val first = today.atTime(slot.start).atZone(zone).toInstant()
    return if (first > now) first else today.plusDays(1).atTime(slot.start).atZone(zone).toInstant()
}

internal fun lightSlotDue(slot: LightSlot, at: Instant, now: Instant, zone: ZoneId): Boolean =
    !now.isBefore(at) && now.isBefore(at.plusSeconds(45)) &&
        lightSlotStart(slot, at.minusMillis(1), zone) == at

internal data class NextLight(val at: Instant, val slots: List<LightSlot>)

internal fun LightPlan.nextLight(now: Instant, zone: ZoneId): NextLight? {
    if (!enabled) return null
    val upcoming = slots.groupBy { slot ->
        val start = lightSlotStart(slot, now, zone)
        if (start.atZone(zone).toLocalDate() == skipDate) lightSlotStart(slot, start, zone) else start
    }
    val first = upcoming.keys.minOrNull() ?: return null
    return NextLight(first, upcoming.getValue(first))
}

internal fun LightPlan.dueLights(at: Instant, now: Instant, zone: ZoneId): List<LightSlot> =
    if (!enabled || at.atZone(zone).toLocalDate() == skipDate) emptyList()
    else slots.filter { lightSlotDue(it, at, now, zone) }

internal const val DAWN_RED = 0xff1804

internal fun lightStep(
    preset: LightPreset, initial: JSONObject, fraction: Double, minimumBrightness: Int = 1,
): JSONObject {
    val progress = fraction.coerceIn(0.0, 1.0)
    val floor = minimumBrightness.coerceIn(1, 100)
    fun white(temperature: Int, brightness: Int) = JSONObject().put("state", true)
        .put("sceneId", 0).put("temp", temperature).put("dimming", brightness)
    fun rgb(color: Int, brightness: Int) = JSONObject().put("state", true).put("sceneId", 0)
        .put("r", color shr 16 and 255).put("g", color shr 8 and 255).put("b", color and 255)
        .put("dimming", brightness)
    val on = initial.optBoolean("state")
    val fromLevel = if (on) initial.optInt("dimming", floor).coerceIn(floor, 100) else floor
    val fromScene = initial.optInt("sceneId")
    val fromTemperature = initial.optInt("temp").takeIf { on && it in 2200..6500 }
    val fromRgb = if (on && initial.optInt("sceneId") == 0 && initial.optInt("temp", 0) == 0 &&
        listOf("r", "g", "b").all { initial.has(it) }) {
        (initial.getInt("r") shl 16) or (initial.getInt("g") shl 8) or initial.getInt("b")
    } else null
    val eased = FadeShape.SOFT.value(progress)
    val targetLevel = preset.brightness.coerceAtLeast(floor)
    fun lerp(a: Int, b: Int, t: Double = eased) = (a + (b - a) * t).roundToInt()
    fun dim(brightness: Int) = JSONObject().put("state", true).put("dimming", brightness)
    fun blend(a: Int, b: Int, t: Double) = blendLightColor(a, b, t)
    // A named scene drives its own colors. Dim it before changing modes so the handoff is less visible.
    if (on && fromScene > 0 && preset.mode in listOf(LightMode.WHITE, LightMode.RGB, LightMode.NIGHT)) {
        val handoff = .35
        if (progress <= handoff) return dim(lerp(fromLevel, floor, FadeShape.SOFT.value(progress / handoff)))
        val warm = white(initial.optInt("temp").takeIf { it in 2200..6500 } ?: 2200, floor)
        return lightStep(preset, warm, (progress - handoff) / (1 - handoff), floor)
    }
    fun toWhite(temperature: Int, brightness: Int): JSONObject = when {
        fromRgb != null && progress < .35 -> rgb(blend(fromRgb, temperatureRgb(2200),
            FadeShape.SOFT.value(progress / .35)), brightness)
        fromRgb != null -> white(naturalDawnTemperature((progress - .35) / .65, 2200, temperature), brightness)
        else -> white(lerp(fromTemperature ?: 2200, temperature), brightness)
    }
    fun warmDown(): JSONObject = when {
        !on || progress == 1.0 -> JSONObject().put("state", false)
        progress == 0.0 -> dim(fromLevel)
        preset.mode == LightMode.OFF -> dim(lerp(fromLevel, floor))
        fromRgb != null -> rgb(blend(fromRgb, DAWN_RED, eased), lerp(fromLevel, floor))
        progress < .60 -> white(lerp(fromTemperature ?: 3500, 2200,
            FadeShape.SOFT.value(progress / .60)), lerp(fromLevel, floor))
        else -> rgb(blend(temperatureRgb(2200), DAWN_RED, FadeShape.SOFT.value((progress - .60) / .40)),
            lerp(fromLevel, floor))
    }
    return when (preset.mode) {
        LightMode.OFF, LightMode.NIGHT -> warmDown()
        LightMode.WHITE -> toWhite(preset.kelvin, lerp(fromLevel, targetLevel))
        LightMode.RGB -> rgb(blend(fromRgb ?: fromTemperature?.let(::temperatureRgb) ?: preset.color,
            preset.color, eased), lerp(fromLevel, targetLevel))
        LightMode.SCENE -> if (progress < .5 && on) dim(lerp(fromLevel, floor, FadeShape.SOFT.value(2 * progress)))
            else JSONObject().put("state", true).put("sceneId", preset.scene).put("dimming",
                lerp(floor, targetLevel, FadeShape.SOFT.value((2 * progress - 1).coerceAtLeast(0.0))))
        LightMode.DAWN -> {
            val level = lerp(fromLevel, targetLevel.coerceAtLeast(fromLevel), FadeShape.NATURAL.value(progress))
            when {
                on && fromTemperature != null && fromScene == 0 ->
                    white(naturalDawnTemperature(progress, fromTemperature, preset.kelvin), level)
                on && fromRgb != null -> toWhite(preset.kelvin, level)
                on -> dim(level)
                progress < .22 -> rgb(blend(DAWN_RED, 0xff5305, FadeShape.SOFT.value(progress / .22)), level)
                progress < .44 -> rgb(blend(0xff5305, temperatureRgb(2200), FadeShape.SOFT.value((progress - .22) / .22)), level)
                else -> white(naturalDawnTemperature((progress - .44) / .56, 2200, preset.kelvin), level)
            }
        }
    }
}

internal fun blendLightColor(from: Int, to: Int, progress: Double): Int = listOf(16, 8, 0).fold(0) { rgb, shift ->
    val start = (from shr shift) and 255
    val end = (to shr shift) and 255
    rgb or ((start + (end - start) * progress).roundToInt() shl shift)
}

// Approximate the same warm-white appearance on the RGB side of a WiZ mode change.
private fun temperatureRgb(kelvin: Int): Int {
    val t = kelvin.coerceIn(2200, 6500) / 100.0
    val green = (99.4708 * ln(t) - 161.1196).roundToInt().coerceIn(0, 255)
    val blue = (138.5177 * ln(t - 10) - 305.0448).roundToInt().coerceIn(0, 255)
    return 0xff0000 or (green shl 8) or blue
}

internal fun encodeLightPlan(plan: LightPlan): String = JSONObject().put("version", 1)
    .put("enabled", plan.enabled)
    .put("skipDate", plan.skipDate?.toString())
    .put("bulbs", JSONArray(plan.bulbs.map { JSONObject().put("mac", it.mac).put("name", it.name)
        .put("address", it.address).put("scene", it.scene) }))
    .put("presets", JSONArray(plan.presets.map { JSONObject().put("id", it.id).put("name", it.name)
        .put("mode", it.mode.name).put("brightness", it.brightness).put("color", it.color)
        .put("kelvin", it.kelvin).put("scene", it.scene).put("minutes", it.minutes) }))
    .put("slots", JSONArray(plan.slots.map { JSONObject().put("id", it.id).put("bulb", it.bulb)
        .put("preset", it.preset).put("start", it.start.toString()).put("end", it.end.toString()) }))
    .toString()

internal fun decodeLightPlan(raw: String): LightPlan {
    val root = JSONObject(raw)
    require(root.getInt("version") == 1)
    fun <T> rows(key: String, max: Int, parse: (JSONObject) -> T): List<T> {
        val rows = root.getJSONArray(key)
        require(rows.length() <= max)
        return List(rows.length()) { parse(rows.getJSONObject(it)) }
    }
    return LightPlan(root.getBoolean("enabled"),
        rows("bulbs", 8) { PlanBulb(it.getString("mac"), it.getString("name"), it.getString("address"), it.getInt("scene")) },
        rows("presets", 40) { LightPreset(it.getString("id"), it.getString("name"), LightMode.valueOf(it.getString("mode")),
            it.getInt("brightness"), it.getInt("color"), it.getInt("kelvin"), it.getInt("scene"), it.getInt("minutes")) },
        rows("slots", 64) { LightSlot(it.getString("id"), it.getString("bulb"), it.getString("preset"),
            LocalTime.parse(it.getString("start")), LocalTime.parse(it.getString("end"))) },
        if (root.has("skipDate")) LocalDate.parse(root.getString("skipDate")) else null)
}
