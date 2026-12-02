package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun ScheduleDelayDialog(
    original: DatedSchedule,
    schedules: List<DatedSchedule>,
    routines: List<Routine>,
    saving: Boolean,
    failed: Boolean,
    onClose: () -> Unit,
    onApply: (List<ScheduleMove>) -> Unit,
) {
    var minutes by rememberSaveable { mutableStateOf("15") }
    var moveFollowing by rememberSaveable { mutableStateOf(false) }
    val delay = minutes.toLongOrNull()?.takeIf { it in 1..360 }
    val proposal = remember(original, schedules, routines, delay, moveFollowing) {
        delay?.let {
            if (moveFollowing) suggestScheduleCascade(original, it, schedules, routines)
            else suggestScheduleDelay(original, it, schedules, routines)?.let { after -> listOf(ScheduleMove(original, after)) }
        }
    }
    val date = original.start.toLocalDate()
    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text("일정 늦추기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (moveFollowing) "겹치는 일정도 순서대로 늦춰요. 고정 일정이나 루틴과 겹치면 멈춰요."
                    else "다음 빈 시간을 찾아요. 다른 일정과 루틴은 그대로 유지해요.")
                Text("현재 ${original.timeLabelOn(date)}")
                OutlinedTextField(minutes, { minutes = it.filter { digit -> digit in '0'..'9' }.take(3) },
                    enabled = !saving, label = { Text("늦출 시간(분)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                TextButton(enabled = !saving, onClick = { moveFollowing = !moveFollowing }) {
                    Text(if (moveFollowing) "이 일정만 옮기기" else "뒤 일정도 함께 옮기기")
                }
                when {
                    delay == null -> Text("1~360분 사이로 입력해 주세요.")
                    proposal == null -> Text("고정 일정과 루틴을 유지하면서 이날 안에 옮길 시간을 찾지 못했어요.")
                    else -> for (move in proposal) {
                        Text("${move.after.title} · ${move.before.timeLabelOn(date)} → ${move.after.timeLabelOn(date)}")
                    }
                }
                if (failed) Text("적용하지 못했어요. 상세를 다시 열어 현재 일정을 확인해 주세요.",
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = proposal != null && !saving && !failed, onClick = { proposal?.let(onApply) }) {
                Text(if (saving) "적용 중…" else "변경 적용")
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onClose) { Text("돌아가기") } },
    )
}
