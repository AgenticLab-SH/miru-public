package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val weekHeadingFormat = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)
private val rangeFormatter = DateTimeFormatter.ofPattern("yyyy년 M월 d일", Locale.KOREAN)

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun WeekScheduleDialog(
    date: LocalDate,
    schedules: List<DatedSchedule>,
    loading: Boolean,
    loadFailed: Boolean,
    phoneLinked: Boolean,
    phoneRevision: Int,
    onClose: () -> Unit,
    onDay: (LocalDate) -> Unit,
    onSchedule: (LocalDate, String) -> Unit,
) {
    var weekOffset by rememberSaveable(date.toString()) { mutableLongStateOf(0) }
    val browsingDate = date.plusWeeks(weekOffset)
    val dates = remember(browsingDate) { weekDates(browsingDate) }
    val phone = linkedCalendarWindow(dates.first(), dates.last(), phoneLinked, phoneRevision)
    val days = remember(browsingDate, schedules) { scheduleWeek(browsingDate, schedules) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("주간 일정") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${days.keys.first().format(rangeFormatter)} ~ ${days.keys.last().format(rangeFormatter)}")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { weekOffset-- }) { Text("이전 주") }
                        TextButton(enabled = weekOffset != 0L, onClick = { weekOffset = 0 }) { Text("선택한 주") }
                        TextButton(onClick = { weekOffset++ }) { Text("다음 주") }
                    }
                    HorizontalDivider()
                    if (loading) Text("미루 일정을 불러오는 중이에요.")
                    if (loadFailed) Text("미루 일정을 열지 못했어요. 오늘 화면에서 다시 불러와 주세요.")
                    if (phone.loading) Text("휴대폰 캘린더를 불러오는 중이에요.")
                    phone.issue?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    key(weekOffset) {
                        WeekScheduleDays(days, phone.events, showEmpty = !loading && !loadFailed && !phone.loading && phone.issue == null,
                            onDay = onDay, onSchedule = onSchedule)
                    }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}

@Composable
private fun WeekScheduleDays(
    days: Map<LocalDate, List<DatedSchedule>>,
    external: List<PhoneCalendarEvent>,
    showEmpty: Boolean,
    onDay: (LocalDate) -> Unit,
    onSchedule: (LocalDate, String) -> Unit,
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((day, entries) in days) {
            val ids = entries.mapTo(hashSetOf()) { it.id }
            val linked = external.filter { it.id !in ids && it.showsOn(day) }
            item(key = day.toString()) {
                TextButton(onClick = { onDay(day) }) {
                    Text(day.format(weekHeadingFormat), modifier = Modifier.semantics { heading() })
                }
            }
            if (showEmpty && entries.isEmpty() && linked.isEmpty()) item {
                Text("등록된 일정 없음", style = MaterialTheme.typography.bodySmall)
            }
            items(entries, key = { schedule -> "$day:${schedule.id}" }) { schedule ->
                OutlinedButton(onClick = { onSchedule(day, schedule.id) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(schedule.title, style = MaterialTheme.typography.labelLarge)
                        Text("${schedule.timeLabelOn(day)}  ·  ${if (schedule.fixed) "고정" else "유연"}",
                            style = MaterialTheme.typography.bodySmall)
                        schedule.progressLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            items(linked, key = { event -> "$day:${event.id}" }) { event -> LinkedCalendarRow(event, day) }
        }
    }
}
