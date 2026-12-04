package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

class WakeRulesTest {
    @Test fun savingWakeAndFadeSettingsOnlyAppliesTheirOwnFields() {
        val saved = SunriseConfig(bulbIp = "192.0.2.20", hour = 6, minute = 30, enabled = true,
            maxBrightness = 80, fadeSteps = 60)
        val draft = saved.copy(bulbIp = "192.0.2.21", hour = 8, minute = 0, enabled = false,
            durationMinutes = 50, maxBrightness = 100, fadeSteps = 90)
        assertEquals(saved.copy(hour = 8, minute = 0, enabled = false, durationMinutes = 50),
            saved.withWakeSettings(draft))
        assertEquals(saved.copy(maxBrightness = 100, fadeSteps = 90), saved.withFadeSettings(draft))
    }

    @Test fun overnightIncludesMidnightAndExcludesEnd() {
        val rule = WakeRules(enabled = true)
        assertFalse(rule.activeAt(LocalTime.of(22, 59)))
        assertTrue(rule.activeAt(LocalTime.of(23, 0)))
        assertTrue(rule.activeAt(LocalTime.MIDNIGHT))
        assertTrue(rule.activeAt(LocalTime.of(6, 59)))
        assertFalse(rule.activeAt(LocalTime.of(7, 0)))
    }

    @Test fun equalTimesAndDisabledRulesNeverTrigger() {
        val noon = LocalTime.NOON
        assertFalse(WakeRules(enabled = true, from = noon, until = noon).activeAt(noon))
        assertFalse(WakeRules().activeAt(LocalTime.MIDNIGHT))
    }

    @Test fun contactSourcesUseAnExactNameOnlyWhenAllowed() {
        val rule = WakeRules(contactName = "합성 연락처", number = "+821055501234", calls = true, sms = true,
            kakaoTitle = "합성 대화")
        fun matches(source: String, token: String, allowName: Boolean = true) =
            rule.matches(source, token, allowName, String::equals)
        assertTrue(matches("call", "+821055501234", allowName = false))
        assertTrue(matches("call", "합성 연락처"))
        assertFalse(matches("call", "합성 연락처", allowName = false))
        assertFalse(matches("call", "+821055501235"))
        assertFalse(matches("call", "합성 연락처 (2)"))
        assertTrue(matches("sms", "합성 연락처"))
        assertTrue(matches("kakao", "합성 대화"))
        assertFalse(matches("kakao", "합성 연락처"))
        assertFalse(matches("kakao", ""))
        assertFalse(rule.copy(calls = false).matches("call", "합성 연락처", true, String::equals))
    }
}
