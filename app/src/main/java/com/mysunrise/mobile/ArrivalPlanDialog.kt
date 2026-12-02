package com.mysunrise.mobile

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val arrivalTime = DateTimeFormatter.ofPattern("M월 d일 HH:mm")

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ArrivalPlanDialog(
    initialDate: LocalDate,
    now: LocalDateTime,
    schedules: List<DatedSchedule>,
    routines: List<Routine>,
    calendarLinked: Boolean,
    calendarRevision: Int,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val sunrise = remember(context) { ConfigStore.load(context).durationMinutes }
    val firstDay = maxOf(initialDate, now.toLocalDate().plusDays(1))
    var dateString by rememberSaveable { mutableStateOf(firstDay.toString()) }
    val date = LocalDate.parse(dateString)
    var hour by rememberSaveable { mutableIntStateOf(9) }
    var minute by rememberSaveable { mutableIntStateOf(0) }
    var travel by rememberSaveable { mutableStateOf("") }
    var buffer by rememberSaveable { mutableStateOf("10") }
    var prepare by rememberSaveable { mutableStateOf("30") }
    var showPreview by rememberSaveable { mutableStateOf(false) }
    var sourceMode by remember { mutableStateOf<String?>(null) }
    var sourceWeather by remember { mutableStateOf<String?>(null) }
    var sourceMessage by remember { mutableStateOf<String?>(null) }
    val arrive = date.atTime(LocalTime.of(hour, minute))
    val travelMinutes = travel.toIntOrNull()?.takeIf { it in 1..1440 }
    val bufferMinutes = buffer.toIntOrNull()?.takeIf { it in 0..1440 }
    val prepareMinutes = prepare.toIntOrNull()?.takeIf { it in 0..1440 }
    val plan = if (showPreview && travelMinutes != null && bufferMinutes != null && prepareMinutes != null)
        planArrival(arrive, travelMinutes, bufferMinutes, prepareMinutes, sunrise) else null
    val phone = linkedCalendarWindow(plan?.sunrise?.toLocalDate() ?: date, date,
        calendarLinked && plan != null, calendarRevision)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("도착 시각으로 계획하기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (plan == null) {
                    Text("예상 이동·준비 시간을 직접 입력하면 기상·일출·출발 시각을 계산해요.")
                    OutlinedButton(onClick = {
                        DatePickerDialog(context, { _, y, m, d -> dateString = LocalDate.of(y, m + 1, d).toString() },
                            date.year, date.monthValue - 1, date.dayOfMonth).show()
                    }) { Text("도착 날짜 · $date") }
                    OutlinedButton(onClick = {
                        TimePickerDialog(context, { _, h, m -> hour = h; minute = m }, hour, minute, true).show()
                    }) { Text("도착 마감 · %02d:%02d".format(hour, minute)) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://weather.agenticfabworks.com/depart")))
                            } catch (_: ActivityNotFoundException) {
                                sourceMessage = "브라우저에서 출발의 요정을 열어 주세요."
                            }
                        }) { Text("날씨·경로 조회") }
                        OutlinedButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val text = clipboard.primaryClip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text
                            val result = text?.let { parseDepartureShare(it.toString()) }
                            if (result == null) {
                                sourceMessage = "출발의 요정에서 경로 요약을 복사한 뒤 붙여넣어 주세요."
                            } else {
                                travel = result.minutes.toString()
                                sourceMode = result.mode
                                sourceWeather = result.weather
                                sourceMessage = null
                            }
                        }) { Text("경로 요약 붙여넣기") }
                    }
                    sourceMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    ArrivalMinutes("예상 이동", travel, travel.isNotEmpty() && travelMinutes == null) {
                        travel = it
                        sourceMode = null
                        sourceWeather = null
                        sourceMessage = null
                    }
                    sourceMode?.let { mode ->
                        Text("출발의 요정 · $mode 약 ${travel}분", style = MaterialTheme.typography.bodySmall)
                    }
                    sourceWeather?.let { Text("도착 예보 · $it", style = MaterialTheme.typography.bodySmall) }
                    ArrivalMinutes("이동 여유", buffer, bufferMinutes == null) { buffer = it }
                    ArrivalMinutes("기상 후 준비", prepare, prepareMinutes == null) { prepare = it }
                    Text("일출 조명이 켜지는 시간 ${sunrise}분")
                    if (arrive <= now) Text("미래의 도착 시각을 선택해 주세요.", color = MaterialTheme.colorScheme.error)
                    if (listOf(travelMinutes, bufferMinutes, prepareMinutes).any { it == null } && travel.isNotEmpty()) {
                        Text("이동 1~1440분, 여유·준비 0~1440분을 입력해 주세요.", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text("일출 · ${arrivalTime.format(plan.sunrise)}")
                    Text("기상 · ${arrivalTime.format(plan.wake)}")
                    Text("출발 · ${arrivalTime.format(plan.leaveBy)}")
                    Text("도착 마감 · ${arrivalTime.format(plan.arrive)}")
                    sourceMode?.let { Text("이동 · $it 약 ${travel}분") }
                    sourceWeather?.let { Text("도착 예보 · $it. 출발 전에 다시 확인하세요.") }
                    if (plan.sunrise <= now) Text("이미 지난 구간이 있어요. 도착 시각이나 소요 시간을 조정해 주세요.",
                        color = MaterialTheme.colorScheme.error)
                    val conflicts = plan.phases.map { phase ->
                        phase to (phase.conflictLabels(schedules, routines) + phone.events.filter {
                            it.blocksTime && it.start < it.finish && it.start < phase.end && phase.start < it.finish
                        }.map { "휴대폰 캘린더 · ${it.title}" }).distinct()
                    }
                        .filter { it.second.isNotEmpty() }
                    if (conflicts.isEmpty() && !phone.loading && phone.issue == null) Text("기존 일정·루틴과 겹치는 구간이 없어요.")
                    if (conflicts.isNotEmpty()) {
                        Text("겹치는 구간", style = MaterialTheme.typography.titleSmall)
                        conflicts.forEach { (phase, labels) ->
                            Text("${phase.label} · ${labels.joinToString(", ")}")
                        }
                    }
                    if (phone.loading) Text("휴대폰 캘린더를 확인하는 중이에요.")
                    phone.issue?.let { Text(it) }
                    Text("입력한 예상 시간으로 계산했어요. 일정과 기상 예약은 자동으로 바뀌지 않아요.")
                }
            }
        },
        confirmButton = {
            if (plan == null) TextButton(
                enabled = arrive > now && travelMinutes != null && bufferMinutes != null && prepareMinutes != null,
                onClick = { focus.clearFocus(); keyboard?.hide(); showPreview = true },
            ) { Text("계획 미리보기") }
            else TextButton(onClick = { showPreview = false }) { Text("이동·준비 시간 수정") }
        },
        dismissButton = { TextButton(onClick = close) { Text("닫기") } },
    )
}

@Composable
private fun ArrivalMinutes(label: String, text: String, invalid: Boolean, change: (String) -> Unit) {
    OutlinedTextField(text, { value -> change(value.filter { it in '0'..'9' }.take(4)) },
        label = { Text("$label (분)") }, isError = invalid, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
}
