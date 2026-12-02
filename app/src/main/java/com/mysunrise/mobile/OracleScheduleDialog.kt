package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OracleScheduleDialog(scheduleStore: DatedScheduleStore, routineStore: RoutineStore,
    calendarLinked: Boolean, onChanged: (DatedScheduleSnapshot) -> Unit, openJson: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val oracle = remember(context) { OracleSchedule(context) }
    var connection by remember { mutableStateOf(oracle.connection()) }
    var endpoint by remember { mutableStateOf(connection?.endpoint ?: "") }
    var key by remember { mutableStateOf("") }
    var inbox by remember { mutableStateOf<OracleInbox?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var autoAdd by remember { mutableStateOf(oracle.autoAdd()) }
    var confirm by remember { mutableStateOf<OracleProposal?>(null) }
    val scope = rememberCoroutineScope()
    fun timeLabel(proposal: OracleProposal) =
        "${proposal.start().toLocalDate()} ${proposal.start().toLocalTime()} ~ " +
            if (proposal.start().toLocalDate() == proposal.end().toLocalDate()) proposal.end().toLocalTime().toString()
            else "${proposal.end().toLocalDate()} ${proposal.end().toLocalTime()}"
    fun refresh(action: suspend () -> OracleInbox, success: String) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try {
                inbox = withContext(Dispatchers.IO) { action() }
                connection = oracle.connection()
                key = ""
                status = success
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message?.takeIf { text -> text.any { it in '가'..'힣' } }
                    ?: "서버에 연결하지 못했어요. 주소와 인터넷 연결을 확인해 주세요."
            } finally { busy = false }
        }
    }
    val connected = connection
    val proposal = confirm
    suspend fun receive(saved: OracleConnection): OracleInbox {
        val current = oracle.inbox(saved)
        if (!oracle.autoAdd()) return current
        for (item in current.proposals.filter { it.before == null }) {
            val candidate = runCatching { item.edits(emptyList()).second }.getOrNull() ?: continue
            val schedules = scheduleStore.read()
            if (schedules.any { it.id == candidate.id && it != candidate }) continue
            if (candidate !in schedules) {
                if (candidate.start <= java.time.LocalDateTime.now() || conflictingSchedule(candidate, schedules) != null ||
                    overlapsRoutine(candidate, routineStore.read())) continue
                try {
                    checkLinkedCalendar(context, calendarLinked, listOf(candidate))
                } catch (_: LinkedCalendarCheckException) {
                    continue
                }
            }
            val snapshot = try {
                scheduleStore.saveDraft(candidate, rejectChanged = true)
            } catch (_: ScheduleChangedException) {
                continue
            }
            withContext(Dispatchers.Main) { onChanged(snapshot) }
            try {
                oracle.publish(saved, snapshot.schedules)
                return oracle.acknowledge(saved, item.id, "applied")
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                error("폰에 저장했어요. 서버 확인은 아직 끝나지 않았어요. 받은 제안을 다시 확인해 주세요.")
            }
        }
        return current
    }
    LaunchedEffect(connection) {
        connection?.let { saved -> if (inbox == null) refresh({ receive(saved) }, "") }
    }
    if (proposal != null && connected != null) {
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("일정 변경 확인") },
            text = { Text("${proposal.title()}\n${timeLabel(proposal)}") },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("취소") } },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    refresh({
                        // Check it is still pending before any change to the phone.
                        val pending = oracle.inbox(connected).proposals.any { it.id == proposal.id }
                        check(pending) { "이미 처리되었거나 만료된 제안이에요." }
                        val current = scheduleStore.read()
                        val (before, after) = proposal.edits(current)
                        val snapshot = if (before == null) {
                            if (after !in current) {
                                check(!overlapsRoutine(after, routineStore.read())) { "기존 루틴과 겹쳐요." }
                                checkLinkedCalendar(context, calendarLinked, listOf(after))
                            }
                            scheduleStore.saveDraft(after, rejectChanged = true)
                        } else {
                            if (before != after) {
                                check(!overlapsRoutine(after, routineStore.read())) { "기존 루틴과 겹쳐요." }
                                checkLinkedCalendar(context, calendarLinked, listOf(after))
                                scheduleStore.applyProposal(before, after)
                            }
                            if (after.reminderMinutes != null) {
                                // A retry can reach here after the move was saved but its reminder was not refreshed.
                                try {
                                    ScheduleReminder.update(context, current)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    withContext(Dispatchers.Main) { onChanged(scheduleStore.readSnapshot()) }
                                    error("폰에 일정을 저장했어요. 알림 등록이 끝나지 않았으니 제안을 다시 확인해 주세요.")
                                }
                            }
                            scheduleStore.readSnapshot()
                        }
                        withContext(Dispatchers.Main) { onChanged(snapshot) }
                        try {
                            oracle.publish(connected, snapshot.schedules)
                            oracle.acknowledge(connected, proposal.id, "applied")
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (_: Exception) {
                            error("폰에 저장했어요. 서버 반영을 확인하지 못했으니 연결 후 다시 확인해 주세요.")
                        }
                    }, "일정을 저장했고 ChatGPT 일정 서버에도 반영했어요.")
                }) { Text("폰에 저장") }
            })
        return
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("ChatGPT 일정 연결") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (connected == null) {
                    Text("미루 일정의 이름·시간·고정 여부를 ChatGPT 일정 서버에 보낼 수 있어요.")
                    MiruTextField(endpoint, { endpoint = it.take(250) }, "서버 HTTPS 주소")
                    OutlinedTextField(key, { key = it.take(64) }, label = { Text("폰 연결 키") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    MiruAction(enabled = !busy && endpoint.isNotBlank() && key.length == 64, onClick = {
                        refresh({
                            val candidate = OracleConnection(endpoint.trim(), key.trim())
                            val current = oracle.inbox(candidate)
                            oracle.save(candidate)
                            current
                        }, "ChatGPT 일정 서버에 연결했어요. ‘미루 일정 보내기’로 일정을 보낼 수 있어요.")
                    }) { Text("연결") }
                } else {
                    Text("ChatGPT에서 미루 플러그인으로 보낸 제안을 받아요. 처음에는 미루 일정을 보내서 연결된 ChatGPT가 조회할 수 있게 해 주세요.")
                    MiruAction(enabled = !busy, onClick = {
                        if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MIRU_SCHEDULE_CHAT))) }.isFailure) {
                            status = "브라우저에서 기존 일정관리 대화를 열어 주세요."
                        }
                    }) { Text("ChatGPT 일정관리 열기") }
                    MiruAction(enabled = !busy, onClick = {
                        refresh({ oracle.publish(connected, scheduleStore.read()) }, "폰 일정을 동기화했어요.")
                    }) { Text("미루 일정 보내기") }
                    MiruAction(enabled = !busy, onClick = {
                        refresh({ receive(connected) }, "받은 제안을 확인했어요.")
                    }) { Text("받은 제안 확인") }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("빈 시간의 새 일정 자동 저장", Modifier.weight(1f))
                        Switch(checked = autoAdd, enabled = !busy, onCheckedChange = { value ->
                            runCatching { oracle.setAutoAdd(value) }.onSuccess { autoAdd = value }
                                .onFailure { status = "자동 저장 설정을 바꾸지 못했어요." }
                        })
                    }
                    Text("이 화면을 열거나 새로고침할 때 한 건씩 저장해요. 겹치는 일정과 기존 일정 변경은 직접 확인해 주세요.",
                        style = MaterialTheme.typography.bodySmall)
                    inbox?.let { current ->
                        if (current.proposals.isEmpty()) Text("받은 일정 제안이 없어요.")
                        current.proposals.forEach { item ->
                            MiruGlassPanel {
                                Text(item.title(), style = MaterialTheme.typography.titleMedium)
                                Text(timeLabel(item))
                                MiruAction(enabled = !busy, onClick = { confirm = item }) { Text("검토") }
                                TextButton(enabled = !busy, onClick = {
                                    refresh({ oracle.acknowledge(connected, item.id, "dismissed") }, "제안을 보관했어요.")
                                }) { Text("받지 않기") }
                            }
                        }
                    }
                    TextButton(enabled = !busy, onClick = {
                        runCatching { oracle.disconnect() }.onSuccess {
                            connection = null
                            inbox = null
                            status = "이 폰에서 연결을 해제했어요."
                        }.onFailure { status = "연결을 해제하지 못했어요." }
                    }) { Text("이 폰에서 연결 해제") }
                }
                TextButton(enabled = !busy, onClick = openJson) { Text("JSON으로 일정 받기") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status)
            }
        }, confirmButton = { TextButton(onClick = close, enabled = !busy) { Text("닫기") } })
}
