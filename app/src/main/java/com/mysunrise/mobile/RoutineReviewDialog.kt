package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun RoutineReviewDialog(
    days: List<LocalDate>,
    routines: List<Routine>,
    haptic: Boolean,
    reducedMotion: Boolean,
    restDays: Set<LocalDate>,
    scheduleExecution: ScheduleExecution?,
    onRestDay: (LocalDate) -> Unit,
    onSuggestion: (Routine) -> Unit,
    onHaptic: (Boolean) -> Unit,
    onMotion: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val today = LocalDate.now()
    val review = reviewRoutines(days, today, restDays, routines)
    val possible = review.possible
    val done = review.completed
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("루틴 기록 보기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${days.first()} ~ ${days.last()}")
                if (possible > 0) Text("완료 $done/${possible}회 · ${100 * done / possible}%")
                else Text("아직 완료한 루틴 기록이 없어요.")
                Text("휴식일은 루틴 완료율과 계획 대비 시간 비교에서 빼고, 기록은 보관해요.", style = MaterialTheme.typography.bodySmall)
                if (scheduleExecution != null) {
                    if (scheduleExecution.elapsed > 0) {
                        Text("지난 일정 ${scheduleExecution.elapsed}건 중 ${scheduleExecution.completed}건 완료 표시")
                    }
                    val actual = scheduleExecution.actualTime
                    Text("실제 소요시간", style = MaterialTheme.typography.titleSmall)
                    if (actual.measuredCount > 0) {
                        Text("시작·완료 기록 ${actual.measuredCount}건 · 합계 ${formatScheduleActualDuration(actual.total)}")
                    } else {
                        Text("아직 시작과 완료를 모두 기록한 소요시간이 없어요.")
                    }
                    if (actual.withoutDurationCount > 0) {
                        Text("완료는 기록했지만 소요시간을 알 수 없는 일정 ${actual.withoutDurationCount}건",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("완료를 누른 날짜 기준이에요. 시작부터 완료까지의 시간이며, 중간 휴식도 포함돼요.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("계획 대비 실제 시간", Modifier.fillMaxWidth().semantics { heading() },
                        style = MaterialTheme.typography.titleSmall)
                    Text(scheduleExecution.comparePlan(restDays).message, modifier = Modifier.fillMaxWidth())
                }
                for (day in days) {
                    val count = routines.count { day in it.completedDates }
                    val label = "${day.monthValue}월 ${day.dayOfMonth}일"
                    val status = when {
                        day in restDays -> "휴식일"
                        day > today -> "예정"
                        else -> "$count/${routines.size}회"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$label · $status", modifier = Modifier.weight(1f))
                        TextButton(onClick = { onRestDay(day) }, modifier = Modifier.semantics {
                            contentDescription = "$label 휴식일 ${if (day in restDays) "해제" else "지정"}"
                        }) { Text(if (day in restDays) "휴식 해제" else "휴식 지정") }
                    }
                }
                if (possible != 0 && done < possible) {
                    Text("놓친 날 뒤에는 오늘 가능한 루틴 한 가지부터 다시 시작해 보세요.")
                }
                review.suggestion?.let { routine ->
                    Text("다음 주에는 ‘${routine.title}’을 10분으로 줄여서 시작해 보세요.")
                    Text("저장하면 루틴의 시간이 바로 바뀌어요.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { onSuggestion(routine) }) { Text("제안 편집") }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("완료 햅틱", modifier = Modifier.weight(1f))
                    Switch(haptic, onHaptic, modifier = Modifier.widthIn(min = 56.dp)
                        .semantics { contentDescription = "완료 햅틱" })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("애니메이션 줄이기", modifier = Modifier.weight(1f))
                    Switch(reducedMotion, onMotion, modifier = Modifier.widthIn(min = 56.dp)
                        .semantics { contentDescription = "애니메이션 줄이기" })
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}
