package com.mysunrise.mobile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun ScheduleCalendarDialog(
    schedules: List<DatedSchedule>,
    store: DatedScheduleStore,
    onImported: (List<DatedSchedule>) -> Unit,
    onClose: () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<CalendarFilePreview?>(null) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val importable = preview?.let { data ->
        val existing = schedules.mapTo(mutableSetOf()) { it.id }
        data.schedules.filter { existing.add(it.id) }
    }
    val entries = importable ?: schedules.sortedBy { it.start }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        checkNotNull(resolver.openInputStream(uri)).use { readCalendarFile(it, ZoneId.systemDefault()) }
                    }
                }
                busy = false
                result.onSuccess {
                    preview = it
                    selected = arrayListOf()
                    notice = null
                    failed = false
                }.onFailure {
                    notice = "ICS 파일을 읽지 못했어요. 파일 형식과 크기를 확인해 주세요."
                    failed = true
                }
            }
        }
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        if (uri != null) {
            val chosen = schedules.filter { it.id in selected }
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val content = writeCalendarFile(chosen, Instant.now()).toByteArray(Charsets.UTF_8)
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(content) }
                    }
                }
                busy = false
                failed = result.isFailure
                notice = if (result.isSuccess) "일정 ${chosen.size}건을 내보냈어요."
                    else "파일에 쓰지 못했어요. 다른 저장 위치를 골라 주세요."
            }
        }
    }
    val saveMcp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val chosen = schedules.filter { it.id in selected }
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val content = writeMcpScheduleSnapshot(chosen, Instant.now(), ZoneId.systemDefault())
                        val bytes = content.toByteArray(Charsets.UTF_8)
                        require(bytes.size <= 512_000)
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    }
                }
                busy = false
                failed = result.isFailure
                notice = if (result.isSuccess) "선택한 일정 ${chosen.size}건을 ChatGPT 연결용 파일로 저장했어요."
                    else "일정 파일을 저장하지 못했어요. 저장 위치와 한국 시간대 설정을 확인해 주세요."
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (preview == null) "캘린더 파일" else "가져올 일정 고르기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val data = preview
                if (data == null) {
                    OutlinedButton(enabled = !busy, onClick = {
                        openFile.launch(arrayOf("text/calendar", "text/plain", "application/octet-stream"))
                    }) { Text("캘린더 파일 열기(.ics)") }
                    Text("내보낼 일정을 고르세요. 파일에는 날짜, 시간, 이름과 고정 여부가 들어가요.")
                    if (selected.isNotEmpty()) {
                        MiruAction(enabled = !busy, onClick = { saveMcp.launch("miru-schedules.json") }) {
                            Text("ChatGPT 연결용 일정 파일 저장")
                        }
                        Text("선택한 일정만 파일에 담아요. 파일을 저장해도 자동으로 전송되지는 않아요.", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text("가져올 수 있는 일정 ${entries.size}건 · 같은 ID ${data.schedules.size - entries.size}건 · 지원하지 않는 일정 ${data.skipped}건")
                    Text("종일·반복 일정과 파일에 정의된 시간대는 건너뛰어요. UTC와 표준 시간대는 이 휴대폰 시간으로 표시해요.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (busy) Text("파일을 처리하는 중이에요.")
                notice?.let { Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                if (entries.isEmpty()) Text(if (data == null) "저장된 일정이 없어요." else "가져올 새 일정이 없어요.")
                for (entry in entries) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                            value = entry.id in selected, enabled = !busy, role = Role.Checkbox,
                            onValueChange = { selected = ArrayList(if (it) selected + entry.id else selected - entry.id) },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(entry.id in selected, onCheckedChange = null, enabled = !busy)
                        Column(Modifier.padding(start = 8.dp)) {
                            val day = entry.start.toLocalDate()
                            Text(entry.title)
                            Text("$day ${entry.timeLabelOn(day)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && selected.isNotEmpty(), onClick = {
                if (preview == null) {
                    saveFile.launch("miru-calendar.ics")
                } else {
                    val chosen = entries.filter { it.id in selected }
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { store.importNew(chosen) } }
                        busy = false
                        failed = result.isFailure
                        result.onSuccess { updated ->
                            val newCount = updated.size - schedules.size
                            onImported(updated)
                            preview = null
                            selected = arrayListOf()
                            notice = if (newCount > 0) "일정 ${newCount}건을 가져왔어요." else "추가할 새 일정이 없어요."
                        }.onFailure { notice = "일정을 저장하지 못했어요. 선택을 유지했어요. 다시 시도해 주세요." }
                    }
                }
            }) { Text(if (preview == null) "내보내기" else "가져오기") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = {
                if (preview == null) onClose() else {
                    preview = null
                    selected = arrayListOf()
                    notice = null
                }
            }) { Text(if (preview == null) "닫기" else "돌아가기") }
        },
    )
}
