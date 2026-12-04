package com.mysunrise.mobile

import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate

internal data class NotionWeekStatus(val version: String, val contentHash: String)
internal class NotionPublishException(val code: String) : IllegalStateException(code)

internal class NotionWeeklyPublisher(
    private val request: (String, JSONObject?) -> OraclePhoneReply,
) {
    fun status(week: LocalDate): NotionWeekStatus = read(request("GET", null), week)

    fun publish(preview: NotionWeeklyPreview, baseline: NotionWeekStatus): NotionWeekStatus {
        val body = JSONObject().put("week", preview.week.toString()).put("confirmed", true)
            .put("baseVersion", baseline.version).put("summary", preview.fields)
        val reply = try {
            request("PUT", body)
        } catch (_: Exception) {
            throw NotionPublishException("notion_unknown")
        }
        val confirmed = read(reply, preview.week, requirePublished = true)
        if (!matches(preview, confirmed)) throw NotionPublishException("notion_unknown")
        return confirmed
    }

    fun disconnect() {
        val reply = request("DELETE", null)
        if (reply.status == 403 && reply.body?.optString("error") == "notion_disconnected") return
        if (reply.status != 200 || reply.body?.optString("state") != "disconnected") {
            throw NotionPublishException("notion_disconnect_unconfirmed")
        }
    }

    fun contentHash(preview: NotionWeeklyPreview): String =
        MessageDigest.getInstance("SHA-256").digest(preview.text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun matches(preview: NotionWeeklyPreview, status: NotionWeekStatus): Boolean =
        contentHash(preview) == status.contentHash

    private fun read(reply: OraclePhoneReply, week: LocalDate, requirePublished: Boolean = false): NotionWeekStatus {
        val state = reply.body?.optString("state")
        if (reply.status == 202 || state == "unknown") throw NotionPublishException("notion_unknown")
        if (reply.status != 200) {
            val code = reply.body?.optString("error")
            throw NotionPublishException(when {
                reply.status == 404 -> "notion_disabled"
                reply.status == 401 -> "notion_unauthorized"
                code in setOf("notion_disabled", "notion_disconnected", "notion_revision_changed",
                    "notion_target_changed", "notion_pending_target_changed", "notion_read_unavailable", "notion_write_refused",
                    "invalid_weekly_summary") -> checkNotNull(code)
                requirePublished -> "notion_unknown"
                else -> "notion_unavailable"
            })
        }
        val data = reply.body
        if (data?.optString("week") != week.toString() || state !in setOf("ready", "published") ||
            (requirePublished && state != "published")) {
            throw NotionPublishException(if (requirePublished) "notion_unknown" else "notion_week_mismatch")
        }
        val version = data.optString("version")
        val hash = data.optString("contentHash")
        if (!hexHash.matches(version) || !hexHash.matches(hash)) {
            throw NotionPublishException(if (requirePublished) "notion_unknown" else "notion_unavailable")
        }
        return NotionWeekStatus(version, hash)
    }

    private companion object { val hexHash = Regex("[a-f0-9]{64}") }
}
