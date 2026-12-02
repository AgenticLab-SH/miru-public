package com.mysunrise.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.time.LocalDate

internal class FocusStore(context: Context) {
    private val file = context.filesDir.toPath().resolve("miru-focus-v1.json")

    fun read(): FocusState =
        if (Files.notExists(file)) FocusState() else decodeFocus(String(Files.readAllBytes(file), Charsets.UTF_8))

    fun write(state: FocusState) {
        val temp = Files.createTempFile(file.parent, "focus-", ".tmp")
        try {
            FileOutputStream(temp.toFile()).use { output ->
                output.write(encodeFocus(state).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }
}

internal fun decodeFocus(json: String?): FocusState {
    val data = json?.let(::JSONObject) ?: return FocusState()
    val goal = data.getInt("weeklyGoal")
    require(goal in 5..1200)
    val queue = data.getJSONArray("sessions")
    val sessions = List(queue.length()) { index ->
        val item = queue.getJSONObject(index)
        FocusSession(item.getString("id"), LocalDate.parse(item.getString("day")), item.getInt("minutes"))
    }
    val active = data.optJSONObject("active")?.let { item ->
        val session = FocusSession(item.getString("id"), LocalDate.parse(item.getString("day")), item.getInt("minutes"))
        FocusRun(session.id, session.day, session.minutes, Instant.parse(item.getString("deadline")))
    }
    require(sessions.distinctBy { it.id }.size == sessions.size && sessions.none { it.id == active?.id })
    return FocusState(goal, active, sessions)
}

internal fun encodeFocus(state: FocusState): String {
    val sessions = JSONArray()
    for (item in state.sessions) sessions.put(focusRow(item.id, item.day, item.minutes))
    val active = state.active?.let { focusRow(it.id, it.day, it.minutes).put("deadline", it.deadline.toString()) }
    return JSONObject().put("weeklyGoal", state.weeklyGoal).put("sessions", sessions).put("active", active).toString()
}

private fun focusRow(id: String, day: LocalDate, minutes: Int): JSONObject =
    JSONObject().put("id", id).put("day", day.toString()).put("minutes", minutes)
