package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.time.LocalDate

private data class ChallengeScore(val alias: String, val minutes: Int)

private fun localChallengeRequest(method: String, membership: String, body: JSONObject? = null): JSONObject? {
    val connection = URL("http://localhost:8786/challenge").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try {
        connection.requestMethod = method
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 2000
        connection.readTimeout = 2000
        connection.setRequestProperty("Authorization", "Bearer $membership")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        return when (connection.responseCode) {
            HttpURLConnection.HTTP_OK -> connection.inputStream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            HttpURLConnection.HTTP_UNAUTHORIZED -> null
            else -> error("Local challenge request failed")
        }
    } finally {
        connection.disconnect()
    }
}

@Composable
internal fun LocalChallengeDialog(total: Int, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var alias by rememberSaveable { mutableStateOf("") }
    var joined by rememberSaveable { mutableStateOf(false) }
    val membership = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var scores by remember { mutableStateOf<List<ChallengeScore>>(emptyList()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val week = weekDates(LocalDate.now()).first()
    val validAlias = remember(alias) { Regex("^[\\p{L}\\p{N} _-]{1,24}$").matches(alias.trim()) }

    fun transfer(method: String) {
        if (busy) return
        val payload = if (method == "POST") JSONObject().put("alias", alias.trim()).put("minutes", total)
            .put("week", week.toString()) else null
        busy = true
        notice = null
        scope.launch {
            val response = withContext(Dispatchers.IO) {
                runCatching { localChallengeRequest(method, membership, payload) }
            }
            response.onSuccess { data ->
                when {
                    data == null -> {
                        joined = false
                        scores = emptyList()
                        notice = "시험 서버가 초기화됐어요. 다시 참가할 수 있어요."
                    }
                    method == "DELETE" -> {
                        joined = false
                        scores = emptyList()
                        notice = "탈퇴했고 공유 점수를 지웠어요."
                    }
                    method == "POST" -> {
                        joined = true
                        notice = "별명과 이번 주 집중 시간만 공유했어요."
                    }
                    else -> {
                        val rows = data.getJSONArray("scores")
                        scores = List(rows.length()) { index ->
                            rows.getJSONObject(index).let { ChallengeScore(it.getString("alias"), it.getInt("minutes")) }
                        }
                    }
                }
            }.onFailure { notice = "로컬 시험 서버에 연결하지 못했어요." }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy && !joined) onClose() },
        title = { Text("주간 집중 도전 · 로컬 시험") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("별명과 이번 주 완료한 집중 시간 ${total}분을 이 PC의 시험 서버에 공유할 수 있어요.")
                if (!joined) {
                    OutlinedTextField(alias, { alias = it.take(24) }, enabled = !busy, label = { Text("공유 별명") },
                        supportingText = { Text("글자, 숫자, 공백, 밑줄, 하이픈") }, singleLine = true)
                } else {
                    OutlinedButton(enabled = !busy, onClick = { transfer("GET") }) { Text("이번 주 점수 보기") }
                    for (score in scores) Text("${score.alias} · ${score.minutes}분")
                }
                if (busy) Text("처리 중이에요.")
                notice?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && validAlias, onClick = { transfer("POST") }) {
                Text(if (!joined) "동의하고 참가" else "점수 다시 공유")
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = {
                if (!joined) onClose() else transfer("DELETE")
            }) { Text(if (!joined) "닫기" else "탈퇴") }
        },
    )
}
