package com.mysunrise.mobile

import kotlin.math.roundToInt

enum class FadeShape(val label: String) {
    NATURAL("자연 일출 · 붉은빛에서 아침 햇살로"),
    SOFT("부드러운 시작과 끝"),
    EVEN("일정한 속도"),
    EARLY("초반부터 밝게");

    fun value(t: Double): Double = when (this) {
        NATURAL -> t * t * (1 + 2 * t - 2 * t * t)
        SOFT -> t * t * (3 - 2 * t)
        EVEN -> t
        EARLY -> 1 - (1 - t) * (1 - t)
    }
}

enum class LitBulbMode(val label: String) {
    CONTINUE("현재 밝기에서 이어가기"),
    KEEP("현재 조명 유지"),
}

enum class DarkBulbMode(val label: String) {
    FADE("약하게 켜서 서서히 밝히기"),
    KEEP("꺼진 상태 유지"),
}

/** Pure logic: independent of WiZ, Android, wall clock, and device availability. */
object SunriseCurve {
    data class Step(val brightness: Int, val kelvin: Int?)

    fun at(
        progress: Double,
        maxBrightness: Int,
        shape: FadeShape = FadeShape.SOFT,
        from: Step = Step(1, 2200),
    ): Step {
        val eased = shape.value(progress.coerceIn(0.0, 1.0))
        val ceiling = maxBrightness.coerceIn(10, 100).coerceAtLeast(from.brightness)
        return Step(
            brightness = (from.brightness + (ceiling - from.brightness) * eased).roundToInt(),
            kelvin = from.kelvin?.let {
                if (shape == FadeShape.NATURAL) naturalDawnTemperature(progress, it, 4600)
                else (it + (4000 - it) * eased).roundToInt()
            },
        )
    }

    fun steps(config: SunriseConfig, durationMillis: Long, from: Step): List<Step> {
        val increments = config.fadeSteps.coerceIn(20, 90).coerceAtMost((durationMillis / 750L).toInt().coerceAtLeast(1))
        return (0..increments).map { index -> at(index.toDouble() / increments, config.maxBrightness, config.fadeShape, from) }
    }
}

internal fun naturalDawnTemperature(progress: Double, start: Int, target: Int): Int {
    val daylight = FadeShape.SOFT.value(progress.coerceIn(0.0, 1.0))
    return (start + (target - start) * daylight).roundToInt()
}
