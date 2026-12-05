package com.mysunrise.mobile

import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val PREFS = "miru_schedule_notifications"
private const val QUIET_HOURS = "quiet_hours"
private const val ACTION_PROMPT = "action_prompt"

internal fun readScheduleActionPromptMode(context: Context): ScheduleActionPromptMode =
    ScheduleActionPromptMode.decode(runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ACTION_PROMPT, null)
    }.getOrNull())

// Read the existing routine rest-day preference without modifying it.
internal fun isSchedulePromptRestDay(context: Context, date: LocalDate): Boolean =
    runCatching {
        date.toString() in context.getSharedPreferences("miru_feedback", Context.MODE_PRIVATE)
            .getStringSet("routine_rest_days", emptySet()).orEmpty()
    }.getOrDefault(true)

private fun saveScheduleActionPromptMode(context: Context, mode: ScheduleActionPromptMode): Boolean =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(ACTION_PROMPT, mode.name).commit()

internal fun readScheduleQuietHours(context: Context): ScheduleQuietHours =
    ScheduleQuietHours.decode(runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(QUIET_HOURS, null)
    }.getOrNull())

private fun saveScheduleQuietHours(context: Context, hours: ScheduleQuietHours): Boolean =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(QUIET_HOURS, hours.encode()).commit()

@Composable
internal fun ScheduleQuietHoursSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember(context) { mutableStateOf(readScheduleQuietHours(context)) }
    var enabled by rememberSaveable { mutableStateOf(saved.enabled) }
    var start by rememberSaveable { mutableIntStateOf(saved.startMinute) }
    var end by rememberSaveable { mutableIntStateOf(saved.endMinute) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val draft = ScheduleQuietHours(enabled, start, end)

    fun pickTime(minute: Int, update: (Int) -> Unit) {
        TimePickerDialog(context, { _, hour, mins ->
            update(hour * 60 + mins)
            notice = null
        }, minute / 60, minute % 60, true).show()
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("일정 알림", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("조용한 시간", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = enabled, onCheckedChange = { enabled = it; notice = null }, enabled = !saving,
                modifier = Modifier.semantics { contentDescription = "일정 알림 조용한 시간" })
        }
        Text("매일 이 시간에는 일정 알림의 소리와 진동 없이 알림을 표시해요. 시작·5분 뒤 알림·완료는 그대로 사용할 수 있어요.")
        Text("기상 알람, 선택 연락, 조명에는 적용되지 않아요.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = !saving, onClick = { pickTime(start) { start = it } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("시작 ${draft.start}")
        }
        OutlinedButton(enabled = !saving, onClick = { pickTime(end) { end = it } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("종료 ${draft.end}")
        }
        if (!draft.canSave) {
            Text("시작과 종료를 다른 시각으로 정해 주세요.", color = MaterialTheme.colorScheme.error)
        } else if (end < start) {
            Text("다음 날 ${draft.end}에 끝나요.", style = MaterialTheme.typography.bodySmall)
        }
        Text(if (saved.enabled) "저장된 설정: ${saved.start} ~ ${if (saved.endMinute < saved.startMinute) "다음 날 " else ""}${saved.end}"
            else "저장된 설정: 꺼짐", style = MaterialTheme.typography.bodySmall)
        Button(enabled = !saving && draft.canSave && draft != saved,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                val requested = draft
                saving = true
                notice = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { saveScheduleQuietHours(context, requested) }.getOrDefault(false)
                    }
                    if (ok) saved = requested
                    notice = if (ok) "저장했어요." else "저장을 확인하지 못했어요. 다시 시도해 주세요."
                    saving = false
                }
            }) { Text(if (saving) "저장 중…" else "조용한 시간 저장") }
        notice?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        Text("새로 표시되는 알림부터 적용돼요. 휴대폰에서 차단한 일정 알림은 표시되지 않아요.",
            style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        ScheduleActionPromptSettings()
    }
}

@Composable
private fun ScheduleActionPromptSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember(context) { mutableStateOf(readScheduleActionPromptMode(context)) }
    var selected by rememberSaveable { mutableStateOf(saved.name) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val mode = ScheduleActionPromptMode.decode(selected)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("행동 문구", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Text("일정 알림을 펼쳤을 때 첫 행동을 제안해요. 끄기는 문구만 끄며 일정 알림과 시작·미루기·완료는 유지돼요.")
        Column(Modifier.selectableGroup()) {
            for (choice in ScheduleActionPromptMode.entries) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                    selected = mode == choice, enabled = !saving, role = Role.RadioButton,
                    onClick = { selected = choice.name; notice = null }
                ), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == choice, onClick = null, enabled = !saving)
                    Spacer(Modifier.width(8.dp))
                    Text(choice.label)
                }
            }
        }
        Text("펼친 알림 미리보기", style = MaterialTheme.typography.labelLarge)
        Text(mode.prompt ?: "추가 행동 문구 없음")
        Text("조용한 시간, 휴식일, 다시 알림, 이미 시작한 일정에는 문구를 표시하지 않아요.",
            style = MaterialTheme.typography.bodySmall)
        Text("저장된 설정: ${saved.label}", style = MaterialTheme.typography.bodySmall)
        Button(enabled = !saving && mode != saved, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = {
                val requested = mode
                saving = true
                notice = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { saveScheduleActionPromptMode(context, requested) }.getOrDefault(false)
                    }
                    if (ok) saved = requested
                    notice = if (ok) "저장했어요." else "저장을 확인하지 못했어요. 다시 시도해 주세요."
                    saving = false
                }
            }) { Text(if (saving) "저장 중…" else "행동 문구 저장") }
        notice?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        Text("저장하면 새로 표시되는 일정 알림부터 적용돼요.", style = MaterialTheme.typography.bodySmall)
    }
}
