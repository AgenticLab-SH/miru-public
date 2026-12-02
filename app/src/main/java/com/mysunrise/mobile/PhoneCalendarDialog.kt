package com.mysunrise.mobile

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun PhoneCalendarDialog(
    day: LocalDate,
    schedules: List<DatedSchedule>,
    store: DatedScheduleStore,
    onImported: (List<DatedSchedule>) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var monday by remember(day) { mutableStateOf(weekDates(day).first()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var calendars by remember { mutableStateOf<List<PhoneCalendar>?>(null) }
    var source by remember { mutableStateOf<PhoneCalendar?>(null) }
    var preview by remember { mutableStateOf<CalendarFilePreview?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }

    fun readCalendars() {
        busy = true
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { phoneCalendars(context.contentResolver) } }
            result.onSuccess { calendars = it }
                .onFailure { message = "휴대폰 캘린더를 읽지 못했어요. 캘린더 권한을 확인해 주세요." }
            busy = false
        }
    }

    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) readCalendars() else message = "캘린더 읽기 권한을 허용해야 가져올 수 있어요."
    }
    fun readWeek(calendar: PhoneCalendar, weekStart: LocalDate = monday) {
        source = calendar
        monday = weekStart
        preview = null
        selected = emptySet()
        busy = true
        message = null
        val zone = ZoneId.systemDefault()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { phoneCalendarWeek(context.contentResolver, calendar, weekStart, zone) }
            }
            result.onSuccess { preview = it }
                .onFailure { message = "일정을 읽지 못했어요. 연결된 캘린더와 권한을 확인해 주세요." }
            busy = false
        }
    }

    val existing = remember(schedules) { schedules.mapTo(mutableSetOf()) { it.id } }
    val currentSource = source
    val currentPreview = preview
    val available = currentPreview?.schedules.orEmpty().filterNot { it.id in existing }
    val chosen = available.filter { it.id in selected }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("휴대폰 캘린더") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("$monday ~ ${monday.plusDays(6)}")
                    if (currentSource == null) Text("Google 캘린더 등 휴대폰에 표시 중인 캘린더를 선택해 주세요.")
                    Text("선택한 일정만 미루에 복사해요. 이후 변경은 자동으로 동기화되지 않아요.",
                        style = MaterialTheme.typography.bodySmall)
                    if (busy) Text("처리 중이에요.")
                    message?.let { Text(it) }
                }
                val aliases = calendars
                if (aliases == null) {
                    item {
                        OutlinedButton(enabled = !busy, onClick = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
                                readCalendars()
                            } else requestPermission.launch(Manifest.permission.READ_CALENDAR)
                        }) { Text("연결된 캘린더 보기") }
                    }
                } else if (currentSource == null) {
                    if (aliases.isEmpty()) item { Text("휴대폰 캘린더 앱에서 캘린더를 표시한 뒤 다시 열어 주세요.") }
                    items(aliases, key = { it.id }) { calendar ->
                        OutlinedButton(enabled = !busy, onClick = { readWeek(calendar) }) { Text(calendar.name) }
                    }
                } else {
                    item {
                        Text(currentSource.name, style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = !busy, onClick = { readWeek(currentSource, monday.minusWeeks(1)) }) {
                                Text("이전 주")
                            }
                            TextButton(enabled = !busy, onClick = { readWeek(currentSource, monday.plusWeeks(1)) }) {
                                Text("다음 주")
                            }
                        }
                        if (currentPreview != null) {
                            val importedCount = currentPreview.schedules.size - available.size
                            Text(if (available.isEmpty()) "이 주에 새로 가져올 일정이 없어요." else
                                "새 일정 ${available.size}건 중 가져올 항목을 골라 주세요.")
                            if (importedCount > 0) Text("이미 가져온 일정 ${importedCount}건", style = MaterialTheme.typography.bodySmall)
                            if (currentPreview.skipped > 0) Text(
                                "지원 범위에 맞지 않는 일정 ${currentPreview.skipped}건은 제외했어요. 시작·종료 시각이 있고 24시간보다 짧은 일정을 가져올 수 있어요.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else if (!busy) {
                            TextButton(onClick = { readWeek(currentSource) }) { Text("다시 읽기") }
                        }
                    }
                    items(available, key = { it.id }) { schedule ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                            value = schedule.id in selected, enabled = !busy, role = Role.Checkbox,
                            onValueChange = { selected = if (it) selected + schedule.id else selected - schedule.id },
                        ), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(schedule.id in selected, onCheckedChange = null, enabled = !busy)
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(schedule.title)
                                Text("${schedule.start.toLocalDate()} ${schedule.timeLabelOn(schedule.start.toLocalDate())}",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (available.isNotEmpty()) TextButton(enabled = !busy && chosen.isNotEmpty(), onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { store.importNew(chosen) } }
                    result.onSuccess { onImported(it); selected = emptySet(); message = "선택한 일정을 미루에 저장했어요." }
                        .onFailure { message = "일정을 저장하지 못했어요. 선택을 유지했어요. 다시 시도해 주세요." }
                    busy = false
                }
            }) { Text(if (chosen.isEmpty()) "가져오기" else "${chosen.size}건 가져오기") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = {
                if (currentSource == null) onClose() else { preview = null; source = null; message = null }
            }) { Text(if (currentSource == null) "닫기" else "다른 캘린더") }
        },
    )
}
