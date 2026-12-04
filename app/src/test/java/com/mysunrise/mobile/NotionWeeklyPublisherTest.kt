package com.mysunrise.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class NotionWeeklyPublisherTest {
    private val today = LocalDate.parse("2026-12-04")
    private val week = today.minusDays(4)
    private val baseline = "a".repeat(64)
    private val original = "b".repeat(64)
    private val preview = checkNotNull(notionWeeklyDraft(today, setOf(NotionWeeklyItem.COMPLETION),
        FocusState(weeklyGoal = 91), RoutineReview(2, 3, null)))

    private fun reply(state: String, hash: String, day: LocalDate = week) = OraclePhoneReply(
        if (state == "unknown") 202 else 200,
        JSONObject().put("state", state).put("week", day.toString())
            .put("version", baseline).put("contentHash", hash),
    )

    @Test fun checksWeekThenPostsOnlyTheExactConfirmedPreview() {
        val calls = mutableListOf<String>()
        val hash = NotionWeeklyPublisher { _, _ -> error("no network") }.contentHash(preview)
        val client = NotionWeeklyPublisher { method, body ->
            calls += method
            if (method == "GET") {
                assertNull(body)
                reply("ready", original)
            } else {
                assertNotNull(body)
                checkNotNull(body)
                assertEquals(setOf("week", "confirmed", "baseVersion", "summary"), body.keys().asSequence().toSet())
                assertEquals(week.toString(), body.getString("week"))
                assertTrue(body.getBoolean("confirmed"))
                assertEquals(baseline, body.getString("baseVersion"))
                assertEquals("""{"routines":{"completed":2,"possible":3}}""",
                    body.getJSONObject("summary").toString())
                reply("published", hash)
            }
        }
        val status = client.status(week)
        assertEquals(listOf("GET"), calls)
        assertFalse(client.matches(preview, status))
        assertTrue(client.matches(preview, client.publish(preview, status)))
        assertEquals(listOf("GET", "PUT"), calls)
    }

    @Test fun missingResponseIsUnknownAndOnlyLookupCanConfirmTheSameContent() {
        val calls = mutableListOf<String>()
        val hash = NotionWeeklyPublisher { _, _ -> error("no network") }.contentHash(preview)
        val client = NotionWeeklyPublisher { method, _ ->
            calls += method
            if (method == "PUT") throw java.io.IOException("synthetic response loss")
            reply("published", hash)
        }
        val error = assertThrows(NotionPublishException::class.java) {
            client.publish(preview, NotionWeekStatus(baseline, original))
        }
        assertEquals("notion_unknown", error.code)
        assertTrue(client.matches(preview, client.status(week)))
        assertEquals(listOf("PUT", "GET"), calls)
    }

    @Test fun unavailableWrongWeekAndUnknownResponsesNeverConfirmPublication() {
        val offline = NotionWeeklyPublisher { _, _ -> OraclePhoneReply(404, null) }
        assertEquals("notion_disabled", assertThrows(NotionPublishException::class.java) { offline.status(week) }.code)
        val wrong = NotionWeeklyPublisher { _, _ -> reply("ready", original, week.plusWeeks(1)) }
        assertEquals("notion_week_mismatch", assertThrows(NotionPublishException::class.java) { wrong.status(week) }.code)
        val unknown = NotionWeeklyPublisher { _, _ -> reply("unknown", original) }
        assertEquals("notion_unknown", assertThrows(NotionPublishException::class.java) { unknown.status(week) }.code)
        val mismatched = NotionWeeklyPublisher { _, _ -> reply("published", original) }
        assertEquals("notion_unknown", assertThrows(NotionPublishException::class.java) {
            mismatched.publish(preview, NotionWeekStatus(baseline, original))
        }.code)
    }
}
