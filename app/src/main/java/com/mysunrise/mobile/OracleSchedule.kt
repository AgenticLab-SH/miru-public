package com.mysunrise.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.HttpsURLConnection

internal data class OracleConnection(val endpoint: String, val token: String) {
    init {
        val uri = URI(endpoint)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.rawPath in listOf("", "/") && uri.rawQuery == null && uri.rawFragment == null &&
            uri.port in listOf(-1, 443)) { "서버 주소는 경로가 없는 HTTPS 주소여야 해요." }
        require(token.matches(Regex("[a-f0-9]{64}"))) { "연결 키 64자리를 확인해 주세요." }
    }
}

internal data class OracleProposal(val id: String, val before: JSONObject?, val after: JSONObject,
    val draft: JSONObject) {
    fun start(): LocalDateTime = LocalDateTime.parse(after.getString("start"))
    fun end(): LocalDateTime = LocalDateTime.parse(after.getString("end"))
    fun title(): String = after.getString("title")

    fun edits(schedules: List<DatedSchedule>): Pair<DatedSchedule?, DatedSchedule> {
        val original = before ?: return null to parseScheduleDraft(draft.toString())
        val current = schedules.firstOrNull { it.id == original.getString("id") }
            ?: error("원래 일정이 없어졌어요.")
        require(!current.fixed && current.series == null) { "고정 일정과 반복 일정은 직접 편집해 주세요." }
        require(current.title == original.getString("title")) { "원래 일정이 바뀌었어요." }
        if (current.start == start() && current.end == end()) return current to current
        require(current.start == LocalDateTime.parse(original.getString("start")) &&
            current.end == LocalDateTime.parse(original.getString("end"))) { "원래 일정이 바뀌었어요." }
        return current to parseScheduleProposal(draft.toString(), current)
    }
}

internal data class OracleInbox(val revision: Long, val proposals: List<OracleProposal>)

internal class OracleSchedule(context: Context) {
    private val prefs = context.getSharedPreferences("miru_oracle_schedule", Context.MODE_PRIVATE)

    fun connection(): OracleConnection? = runCatching {
        OracleConnection(prefs.getString("endpoint", "").orEmpty(), prefs.getString("token", "").orEmpty())
    }.getOrNull()

    fun save(connection: OracleConnection) {
        if (connection == connection()) return
        check(prefs.edit().clear().putString("endpoint", connection.endpoint)
            .putString("token", connection.token).commit())
    }

    fun disconnect() { check(prefs.edit().clear().commit()) }

    fun autoAdd(): Boolean = prefs.getBoolean("auto_add", false)

    fun setAutoAdd(enabled: Boolean) { check(prefs.edit().putBoolean("auto_add", enabled).commit()) }

    fun inbox(connection: OracleConnection): OracleInbox = request(connection, "/phone/inbox", "GET")

    fun publish(connection: OracleConnection, schedules: List<DatedSchedule>): OracleInbox {
        val revision = prefs.getLong("revision", 0L)
        val rows = JSONArray()
        for (row in schedules) rows.put(JSONObject().put("id", row.id).put("title", row.title)
            .put("start", row.start.format(oracleLocalTime)).put("end", row.end.format(oracleLocalTime))
            .put("fixed", row.fixed || row.series != null))
        val snapshot = JSONObject().put("version", 1).put("zone", "Asia/Seoul")
            .put("exportedAt", Instant.now().toString()).put("schedules", rows)
        val result = request(connection, "/phone/publish", "PUT",
            JSONObject().put("baseRevision", revision).put("snapshot", snapshot))
        if (this.connection() == connection) check(prefs.edit().putLong("revision", result.revision).commit())
        return result
    }

    fun acknowledge(connection: OracleConnection, id: String, decision: String): OracleInbox =
        request(connection, "/phone/ack", "POST", JSONObject().put("id", id).put("decision", decision))

    private fun request(connection: OracleConnection, route: String, method: String,
        body: JSONObject? = null): OracleInbox {
        val reply = oraclePhoneRequest(connection, route, method, body)
        when (reply.status) {
            200 -> Unit
            401 -> error("연결 키가 맞지 않아요.")
            409 -> error("서버 일정이나 제안 상태가 바뀌었어요. 기존 일정은 덮어쓰지 않았어요.")
            else -> error("Oracle 응답을 확인하지 못했어요. 잠시 뒤 다시 시도해 주세요.")
        }
        val data = checkNotNull(reply.body)
        val rows = data.getJSONArray("proposals")
        return OracleInbox(data.getLong("revision"), List(rows.length()) { index ->
            val item = rows.getJSONObject(index)
            OracleProposal(item.getString("id"), item.optJSONObject("before"),
                item.getJSONObject("after"), item.getJSONObject("phoneProposal"))
        })
    }
}

internal data class OraclePhoneReply(val status: Int, val body: JSONObject?)

internal fun oraclePhoneRequest(
    connection: OracleConnection, route: String, method: String, body: JSONObject?,
): OraclePhoneReply {
    val http = URI(connection.endpoint.trimEnd('/') + route).toURL().openConnection() as HttpsURLConnection
    try {
        http.requestMethod = method
        http.instanceFollowRedirects = false
        http.connectTimeout = 7_000
        http.readTimeout = 13_000
        http.setRequestProperty("Authorization", "Bearer ${connection.token}")
        if (body != null) {
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            require(bytes.size <= 512_000) { "한 번에 보낼 수 있는 데이터 크기를 넘었어요." }
            http.doOutput = true
            http.setRequestProperty("Content-Type", "application/json")
            http.setFixedLengthStreamingMode(bytes.size)
            http.outputStream.use { it.write(bytes) }
        }
        val status = http.responseCode
        val stream = if (status in 200..299) http.inputStream else http.errorStream
        val data = stream?.use {
            val bytes = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4_096)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                check(bytes.size() + count <= 512_000)
                bytes.write(buffer, 0, count)
            }
            runCatching { JSONObject(bytes.toString(Charsets.UTF_8.name())) }.getOrNull()
        }
        return OraclePhoneReply(status, data)
    } finally {
        http.disconnect()
    }
}

private val oracleLocalTime = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm", java.util.Locale.ROOT)
