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
import java.time.LocalDateTime
import java.time.LocalDate

@Composable
internal fun ScheduleDelayDialog(
    original: DatedSchedule,
    schedules: List<DatedSchedule>,
    routines: List<Routine>,
    now: LocalDateTime,
    restDays: Set<LocalDate>,
    saving: Boolean,
    failed: Boolean,
    onClose: () -> Unit,
    onApply: (List<ScheduleMove>) -> Unit,
) {
    var minutes by rememberSaveable { mutableStateOf("15") }
    var moveFollowing by rememberSaveable { mutableStateOf(false) }
    var recordedStart by rememberSaveable { mutableStateOf<String?>(null) }
    val useRecordedSuggestion = recordedStart != null
    val missed = original.end <= now
    val recorded = remember(original, now, schedules, routines, restDays) {
        suggestFromScheduleExecution(original, now, schedules, routines, restDays)
    }
    val delay = minutes.toLongOrNull()?.takeIf { it in 1..360 }
    val manualProposal = remember(original, schedules, routines, delay, moveFollowing, missed, now) {
        delay?.let {
            if (moveFollowing && !missed) suggestScheduleCascade(original, it, schedules, routines)
            else suggestScheduleDelay(original, it, schedules, routines, now)?.let { after -> listOf(ScheduleMove(original, after)) }
        }?.takeIf { moves -> moves.all { it.after.start > now } }
    }
    val selectedSuggestion = recorded?.takeIf { it.move.after.start.toString() == recordedStart }
    val proposal = if (useRecordedSuggestion) selectedSuggestion?.let { listOf(it.move) } else manualProposal
    val date = original.start.toLocalDate()
    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text("일정 늦추기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when {
                    missed -> "지금부터 기다릴 시간을 정하면 오늘 남은 빈 시간을 찾아요. 이 일정만 옮겨요."
                    moveFollowing -> "겹치는 일정도 순서대로 늦춰요. 고정 일정이나 루틴과 겹치면 멈춰요."
                    else -> "다음 빈 시간을 찾아요. 다른 일정과 루틴은 그대로 유지해요."
                })
                Text("현재 ${original.timeLabelOn(date)}")
                if (missed) {
                    if (recorded != null && (!useRecordedSuggestion || selectedSuggestion != null)) {
                        Text("이번 주 ${recorded.timeOfDay.label} 유연 일정에서 ${recorded.execution.elapsed}건 중 " +
                            "${recorded.execution.completed}건을 완료로 표시했어요. 이 시간대의 빈 시간을 제안해요.")
                        TextButton(enabled = !saving, onClick = {
                            recordedStart = if (useRecordedSuggestion) null else recorded.move.after.start.toString()
                        }) {
                            Text(if (useRecordedSuggestion) "직접 시간 정하기" else "기록 기반 시간 보기")
                        }
                    } else {
                        Text(if (useRecordedSuggestion) "제안할 시간이 바뀌었어요. 시간을 다시 골라 주세요."
                            else "기록으로 제안할 시간이 없어요. 기본 15분은 직접 바꿀 수 있어요.")
                        if (useRecordedSuggestion) {
                            TextButton(enabled = !saving, onClick = { recordedStart = null }) { Text("시간 다시 고르기") }
                        }
                    }
                }
                if (!useRecordedSuggestion) {
                    OutlinedTextField(minutes, { minutes = it.filter { digit -> digit in '0'..'9' }.take(3) },
                        enabled = !saving, label = { Text("늦출 시간(분)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (!missed) {
                    TextButton(enabled = !saving, onClick = { moveFollowing = !moveFollowing }) {
                        Text(if (moveFollowing) "이 일정만 옮기기" else "뒤 일정도 함께 옮기기")
                    }
                }
                when {
                    !useRecordedSuggestion && delay == null -> Text("1~360분 사이로 입력해 주세요.")
                    proposal == null -> Text("이날 남은 시간에 옮길 곳이 없어요. 상세에서 다른 날짜나 시각을 골라 주세요.")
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
