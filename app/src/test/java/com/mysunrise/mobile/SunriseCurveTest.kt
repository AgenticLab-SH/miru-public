package com.mysunrise.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SunriseCurveTest {
    @Test fun boundaries() {
        assertEquals(SunriseCurve.Step(1, 2200), SunriseCurve.at(0.0, 80))
        assertEquals(SunriseCurve.Step(80, 4000), SunriseCurve.at(1.0, 80))
    }
    @Test fun monotonic() {
        val steps = (0..100).map { SunriseCurve.at(it / 100.0, 80) }
        assertTrue(steps.zipWithNext().all { (a, b) ->
            a.brightness <= b.brightness && checkNotNull(a.kelvin) <= checkNotNull(b.kelvin)
        })
    }
    @Test fun clampsInput() {
        assertEquals(SunriseCurve.at(0.0, 80), SunriseCurve.at(-2.0, 80))
        assertEquals(SunriseCurve.at(1.0, 80), SunriseCurve.at(2.0, 80))
    }

    @Test fun previewReachesTargetWithoutAnEndJump() {
        val config = SunriseConfig(maxBrightness = 80)
        val steps = SunriseCurve.steps(config, 45_000, SunriseCurve.Step(1, 2200))
        assertEquals(61, steps.size)
        assertEquals(80, steps.last().brightness)
        assertTrue(steps.zipWithNext().all { (a, b) -> b.brightness - a.brightness in 0..3 })
    }

    @Test fun anAlreadyBrightSceneDoesNotDimOrChangeItsColor() {
        val from = SunriseCurve.Step(87, null)
        val steps = SunriseCurve.steps(SunriseConfig(maxBrightness = 50), 45_000, from)
        assertTrue(steps.all { it == from })
    }

    @Test fun stylesChangeTheShapeWithTheSameEndValue() {
        assertTrue(SunriseCurve.at(.25, 80, FadeShape.EARLY).brightness > SunriseCurve.at(.25, 80, FadeShape.EVEN).brightness)
        assertEquals(80, SunriseCurve.at(1.0, 80, FadeShape.EARLY).brightness)
    }
}
