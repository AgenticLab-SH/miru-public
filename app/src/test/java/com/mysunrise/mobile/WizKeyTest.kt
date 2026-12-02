package com.mysunrise.mobile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WizKeyTest {
    private val example = "0123456789abcdef".repeat(2)

    @Test fun readsTheSameHomeKeyOnceFromNestedExport() {
        val bytes = parseWizHomeKey("""{"homes":[{"udp_signing_key":"$example"},{"udp_signing_key":"${example.uppercase()}"}]}""")
        assertArrayEquals(byteArrayOf(1, 35, 69, 103, -119, -85, -51, -17).let { it + it }, bytes)
    }

    @Test fun rejectsMissingMultipleMalformedOrTrailingData() {
        val invalid = listOf("{}", """{"udp_signing_key":"wrong"}""",
            """[{"udp_signing_key":"$example"},{"udp_signing_key":"${"f".repeat(32)}"}]""",
            """{"udp_signing_key":"$example"} trailing""")
        invalid.forEach { assertTrue(runCatching { parseWizHomeKey(it) }.isFailure) }
    }
}
