package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MIRU_CONNECTED_SCHEDULE_CHAT = "https://chatgpt.com/"
private val proposalDayFormat = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)

private fun proposalTimeLabel(start: LocalDateTime, end: LocalDateTime): String =
    "${start.format(proposalDayFormat)} ${start.toLocalTime()} – " +
        if (start.toLocalDate() == end.toLocalDate()) end.toLocalTime().toString()
        else "${end.format(proposalDayFormat)} ${end.toLocalTime()}"

@Composable
internal fun OracleScheduleDialog(scheduleStore: DatedScheduleStore, routineStore: RoutineStore,
    calendarLinked: Boolean, onChanged: (DatedScheduleSnapshot) -> Unit, openJson: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val oracle = remember(context) { OracleSchedule(context) }
    var connection by remember { mutableStateOf(oracle.connection()) }
    var endpoint by remember { mutableStateOf(connection?.endpoint ?: "https://miru.agenticfabworks.com") }
    var key by remember { mutableStateOf("") }
    var inbox by remember { mutableStateOf<OracleInbox?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var autoAdd by remember { mutableStateOf(oracle.autoAdd()) }
    var showOptions by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<OracleProposal?>(null) }
    val scope = rememberCoroutineScope()
    fun timeLabel(proposal: OracleProposal) = proposalTimeLabel(proposal.start(), proposal.end())
    fun refresh(action: suspend () -> OracleInbox, success: String) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try {
                inbox = withContext(Dispatchers.IO) { action() }
                val currentConnection = oracle.connection()
                if (currentConnection != connection) showOptions = false
                connection = currentConnection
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
                if (candidate.start <= LocalDateTime.now() || conflictingSchedule(candidate, schedules) != null ||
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
        val previous = proposal.before?.let { before ->
            runCatching {
                proposalTimeLabel(LocalDateTime.parse(before.getString("start")), LocalDateTime.parse(before.getString("end")))
            }.getOrNull()
        }
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(if (proposal.before == null) "새 일정 추가" else "일정 시간 변경") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(proposal.title(), style = MaterialTheme.typography.titleMedium)
                    if (previous != null) {
                        Text("이전 시각", style = MaterialTheme.typography.labelLarge)
                        Text(previous)
                        Text("제안 시각", style = MaterialTheme.typography.labelLarge)
                    }
                    Text(timeLabel(proposal))
                }
            },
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
                }) { Text(if (proposal.before == null) "일정 추가" else "변경 저장") }
            })
        return
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("ChatGPT로 일정 만들기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (connected == null) {
                    Text("ChatGPT에 할 일을 말하고, 받은 답변을 미루에서 확인한 뒤 일정으로 저장해요.")
                    Button(enabled = !busy, onClick = openJson, modifier = Modifier.fillMaxWidth()) {
                        Text("답변 복사해서 일정 만들기")
                    }
                    TextButton(enabled = !busy, onClick = { showOptions = !showOptions }) {
                        Text(if (showOptions) "연결 설정 접기" else "연결 키로 제안 받기")
                    }
                    if (showOptions) {
                        Text("연결하면 ChatGPT가 보낸 제안을 이 화면에서 볼 수 있어요.")
                        MiruTextField(endpoint, { endpoint = it.take(250) }, "미루 연결 주소")
                        OutlinedTextField(key, { key = it.take(64) }, label = { Text("연결 키 64자리") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                        MiruAction(enabled = !busy && endpoint.isNotBlank() && key.length == 64, onClick = {
                            refresh({
                                val candidate = OracleConnection(endpoint.trim(), key.trim())
                                val current = oracle.inbox(candidate)
                                oracle.save(candidate)
                                current
                            }, "연결했어요. 이제 ChatGPT에서 보낸 제안을 받을 수 있어요.")
                        }) { Text("연결하기") }
                    }
                } else {
                    Text("받은 일정 제안", style = MaterialTheme.typography.titleMedium)
                    Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        refresh({ receive(connected) }, "받은 제안을 확인했어요.")
                    }) { Text("새 제안 확인") }
                    OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MIRU_CONNECTED_SCHEDULE_CHAT))) }.isFailure) {
                            status = "브라우저에서 기존 일정관리 대화를 열어 주세요."
                        }
                    }) { Text("ChatGPT 열기") }
                    inbox?.let { current ->
                        if (current.proposals.isEmpty()) Text("받은 일정 제안이 없어요.")
                        current.proposals.forEach { item ->
                            MiruGlassPanel {
                                Text(item.title(), style = MaterialTheme.typography.titleMedium)
                                Text(if (item.before == null) "새 일정" else "시간 변경",
                                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                Text(timeLabel(item))
                                MiruAction(enabled = !busy, onClick = { confirm = item }) { Text("검토") }
                                TextButton(enabled = !busy, onClick = {
                                    refresh({ oracle.acknowledge(connected, item.id, "dismissed") }, "제안을 보관했어요.")
                                }) { Text("받지 않기") }
                            }
                        }
                    }
                    HorizontalDivider()
                    TextButton(enabled = !busy, onClick = { showOptions = !showOptions }) {
                        Text(if (showOptions) "연결 설정 접기" else "연결 설정")
                    }
                    if (showOptions) {
                        Text("미루 일정의 이름·시각·고정 여부를 연결된 ChatGPT에 보낼 수 있어요.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled = !busy, onClick = {
                            refresh({ oracle.publish(connected, scheduleStore.read()) }, "폰 일정을 동기화했어요.")
                        }) { Text("미루 일정 보내기") }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("빈 시간의 새 일정 자동 저장", Modifier.weight(1f))
                            Switch(checked = autoAdd, enabled = !busy, onCheckedChange = { value ->
                                runCatching { oracle.setAutoAdd(value) }.onSuccess { autoAdd = value }
                                    .onFailure { status = "자동 저장 설정을 바꾸지 못했어요." }
                            })
                        }
                        Text("이 화면을 열거나 새 제안을 확인할 때 한 건씩 저장해요. 기존 일정 변경은 직접 확인해 주세요.",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(enabled = !busy, onClick = {
                            runCatching { oracle.disconnect() }.onSuccess {
                                connection = null
                                inbox = null
                                showOptions = false
                                status = "이 폰에서 연결을 해제했어요."
                            }.onFailure { status = "연결을 해제하지 못했어요." }
                        }) { Text("이 폰에서 연결 해제") }
                    }
                    TextButton(enabled = !busy, onClick = openJson) { Text("답변 복사해서 일정 만들기") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }, confirmButton = { TextButton(onClick = close, enabled = !busy) { Text("닫기") } })
}
