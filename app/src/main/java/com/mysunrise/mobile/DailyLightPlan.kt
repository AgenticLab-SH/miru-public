package com.mysunrise.mobile

import java.time.LocalTime

internal data class DailyLightDraft(val presets: List<LightPreset>, val slots: List<LightSlot>) {
    fun conflicts(plan: LightPlan): List<LightSlot> {
        val additions = slots.map { it.routine(it.id) }
        return plan.slots.filter { existing ->
            existing.bulb == slots.first().bulb &&
                additions.any { generated ->
                    clockSegments(listOf(existing.routine(existing.id), generated)).last().track > 0
                }
        }
    }

    fun addTo(plan: LightPlan): LightPlan {
        require(conflicts(plan).isEmpty()) { "기존 조명 시간대와 겹쳐요. 시각을 바꿔 주세요." }
        require(plan.slots.size + slots.size <= 64 && plan.presets.size + presets.size <= 40) {
            "조명 예약이나 모드를 더 추가할 수 없어요. 사용하지 않는 항목을 먼저 정리해 주세요."
        }
        return plan.copy(presets = plan.presets + presets, slots = plan.slots + slots)
    }
}

internal fun draftDailyLights(
    plan: LightPlan, bulb: PlanBulb, wake: LocalTime, leave: LocalTime, bed: LocalTime, id: String,
): DailyLightDraft {
    val dawn = wake.minusMinutes(10)
    val night = bed.minusMinutes(10)
    fun offset(time: LocalTime) = Math.floorMod(time.minuteOfDay() - dawn.minuteOfDay(), MINUTES_PER_DAY)
    require(offset(leave) in 10 until offset(night) && offset(night) < offset(bed)) {
        "기상, 외출, 취침 순서로 정해 주세요. 취침 전에는 조명이 어두워질 10분이 필요해요."
    }
    val templates = defaultLightPresets()
    val created = mutableListOf<LightPreset>()
    val presets = templates.associate { template ->
        val existing = plan.presets.firstOrNull { it.copy(id = template.id, name = template.name) == template }
        template.mode to (existing ?: template.copy(id = "$id-${template.id}").also { created.add(it) }).id
    }
    fun slot(name: String, mode: LightMode, from: LocalTime, to: LocalTime) =
        LightSlot("$id-$name", bulb.mac, presets.getValue(mode), from, to)
    return DailyLightDraft(created, listOf(
        slot("dawn", LightMode.DAWN, dawn, wake),
        slot("leave", LightMode.OFF, leave, night),
        slot("night", LightMode.NIGHT, night, bed),
        slot("bed", LightMode.OFF, bed, dawn),
    ))
}
