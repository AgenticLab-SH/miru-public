package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test

class LightDraftTest {
    @Test fun onlyExplicitOnOffAndInRangeLightValuesAreAllowed() {
        assertEquals(LightDraft(false, null, null), parseLightDraft("""{"on":false}"""))
        assertEquals(LightDraft(true, 40, 2700), parseLightDraft("""{"on":true,"brightness":40,"kelvin":2700}"""))
        for (input in listOf(
            """{"on":false,"brightness":40}""",
            """{"on":true,"brightness":0,"kelvin":2700}""",
            """{"on":"true","brightness":40,"kelvin":2700}""",
            """{"on":true,"brightness":40,"kelvin":2700,"bulbIp":"fixture"}""",
        )) assertTrue(runCatching { parseLightDraft(input) }.isFailure)
    }
}
