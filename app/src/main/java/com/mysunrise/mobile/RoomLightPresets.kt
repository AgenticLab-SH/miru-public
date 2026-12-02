package com.mysunrise.mobile

import java.time.LocalTime
import kotlin.math.roundToInt

internal fun roomLightPresets(): List<LightPreset> {
    fun white(id: String, name: String, brightness: Int, kelvin: Int) =
        LightPreset("room-$id", name, LightMode.WHITE, brightness = brightness, kelvin = kelvin)
    fun color(id: String, name: String, brightness: Int, rgb: Int) =
        LightPreset("room-$id", name, LightMode.RGB, brightness = brightness, color = rgb)
    return listOf(
        LightPreset("dawn", "기상", LightMode.DAWN, brightness = 100, kelvin = 4600, minutes = 30),
        LightPreset("night", "취침", LightMode.NIGHT, minutes = 20),
        LightPreset("off", "끄기", LightMode.OFF),
        white("work", "집중 작업", 75, 4300),
        white("code", "코딩", 65, 4100),
        white("study", "공부", 80, 4600),
        white("write", "글쓰기", 65, 3800),
        white("read", "독서", 60, 3500),
        white("paper", "종이 문서 검토", 85, 4900),
        white("video-call", "화상 회의", 75, 4600),
        white("record", "영상 촬영", 90, 5000),
        white("draw", "그림 그리기", 85, 5000),
        white("detail", "정밀 작업", 95, 5200),
        white("dress", "옷 고르기", 80, 5000),
        white("get-ready", "외출 준비", 85, 4700),
        white("clean", "청소", 100, 5100),
        white("organize", "방 정리", 80, 4200),
        white("exercise", "실내 운동", 85, 4800),
        white("stretch", "스트레칭", 45, 3400),
        white("yoga", "요가", 32, 3100),
        white("meal", "식사", 58, 3200),
        white("guest", "손님 맞이", 68, 3600),
        white("talk", "대화", 45, 3000),
        white("movie", "영화 감상", 12, 2400),
        color("game", "게임", 28, 0xbc6749),
        color("music", "음악 감상", 25, 0xc05f48),
        white("relax", "저녁 휴식", 35, 2700),
        white("journal", "하루 회고", 28, 2600),
        white("meditation", "명상", 16, 2300),
        white("late-night", "잠깐 일어나기", 5, 2200),
    )
}

internal fun LightPreset.inRoomLightPeriod(now: LocalTime, bed: LocalTime, dawn: LocalTime): LightPreset {
    if (!id.startsWith("room-") || mode !in listOf(LightMode.WHITE, LightMode.RGB)) return this
    fun minutesAfter(start: LocalTime) = Math.floorMod(now.minuteOfDay() - start.minuteOfDay(), MINUTES_PER_DAY)
    val nightLength = Math.floorMod(dawn.minuteOfDay() - bed.minuteOfDay(), MINUTES_PER_DAY)
    val evening = if (mode == LightMode.RGB) copy(brightness = brightness.coerceAtMost(30), color = 0xff7940)
        else copy(brightness = brightness.coerceAtMost(45), kelvin = kelvin.coerceAtMost(3000))
    val night = if (mode == LightMode.RGB) copy(brightness = brightness.coerceAtMost(12), color = 0xff5104)
        else copy(brightness = brightness.coerceAtMost(12), kelvin = 2200)
    fun between(from: LightPreset, to: LightPreset, elapsed: Int, minutes: Int): LightPreset {
        val t = FadeShape.SOFT.value(elapsed.toDouble() / minutes)
        return copy(brightness = (from.brightness + (to.brightness - from.brightness) * t).roundToInt(),
            kelvin = (from.kelvin + (to.kelvin - from.kelvin) * t).roundToInt(),
            color = blendLightColor(from.color, to.color, t))
    }
    val daytime = MINUTES_PER_DAY - nightLength
    val sinceDawn = minutesAfter(dawn)
    val recovery = minOf(30, daytime / 4)
    val duskStart = maxOf(recovery, daytime - 180)
    val lateStart = maxOf(duskStart, daytime - 60)
    return when {
        sinceDawn >= daytime -> night
        sinceDawn < recovery -> between(night, this, sinceDawn, recovery)
        sinceDawn < duskStart -> this
        sinceDawn < minOf(lateStart, duskStart + 60) ->
            between(this, evening, sinceDawn - duskStart, minOf(60, lateStart - duskStart))
        sinceDawn < lateStart -> evening
        else -> between(evening, night, sinceDawn - lateStart, daytime - lateStart)
    }
}

internal const val WORK_LIGHT = "room-work"
internal val defaultBedTime: LocalTime = LocalTime.of(23, 0)
internal val defaultWakeTime: LocalTime = LocalTime.of(6, 30)

internal fun LightPlan.withRoomPresets(): LightPlan {
    val existing = presets.map { it.id }.toSet()
    val library = roomLightPresets().associateBy { it.id }
    val additions = library.values.filterNot { it.id in existing }
    require(presets.size + additions.size <= 40) { "조명 모드를 더 추가할 공간이 없어요. 기존 모드는 그대로 있어요." }
    val original = defaultLightPresets().toSet()
    val edited = presets.map { preset ->
        // An existing time slot may rely on the old ten-minute fade length.
        val priorDawn = library.getValue("dawn").copy(brightness = 80)
        if ((preset in original || preset == priorDawn) && slots.none { it.preset == preset.id }) library.getValue(preset.id)
        else preset
    }
    return copy(presets = edited + additions)
}

internal fun LightPlan.withSleepTimes(bulb: PlanBulb, bed: LocalTime, wake: LocalTime, dawnMinutes: Int): LightPlan {
    val dusk = bed.minusMinutes(20)
    val dawn = wake.minusMinutes(dawnMinutes.toLong())
    val untilDawn = java.time.Duration.between(bed, dawn).toMinutes().let { Math.floorMod(it, 1440L) }
    require(untilDawn in 1L..(1439L - 20L - dawnMinutes)) { "취침과 기상 사이에 조명이 꺼질 시간을 남겨 주세요." }
    val prefix = "sleep-${bulb.mac}-"
    val night = roomLightPresets().first { it.id == "night" }.copy(id = "sleep-night-20")
    val off = roomLightPresets().first { it.id == "off" }.copy(id = "sleep-off")
    val base = withRoomPresets()
    val updated = base.presets.filterNot { it.id == night.id || it.id == off.id } + listOf(night, off)
    return base.copy(enabled = true, presets = updated, slots = base.slots.filterNot { it.id.startsWith(prefix) } + listOf(
        LightSlot(prefix + "fade", bulb.mac, night.id, dusk, bed),
        LightSlot(prefix + "off", bulb.mac, off.id, bed, dawn),
    ))
}
