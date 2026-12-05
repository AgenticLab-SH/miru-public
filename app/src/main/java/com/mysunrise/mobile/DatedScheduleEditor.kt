package com.mysunrise.mobile

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private val scheduleDateFormat = DateTimeFormatter.ofPattern("yyyy년 M월 d일", Locale.KOREAN)

internal fun pickScheduleDate(context: Context, initial: LocalDate, onPicked: (LocalDate) -> Unit) {
    DatePickerDialog(context, { _, year, month, day -> onPicked(LocalDate.of(year, month + 1, day)) },
        initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
}

@Composable
internal fun DatedScheduleEditor(
    existing: DatedSchedule?,
    initialDate: LocalDate,
    saving: Boolean,
    saveFailed: Boolean,
    onClose: () -> Unit,
    onSave: (DatedSchedule, ScheduleRepeat, LocalDate?, Boolean) -> Unit,
    onAskGpt: (() -> Unit)? = null,
    onDelay: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    notificationsAllowed: Boolean,
    seriesEditableCount: Int = 0,
    seriesMembers: List<DatedSchedule> = emptyList(),
    onSeriesEnd: ((LocalDate) -> Unit)? = null,
    initialTitle: String = "",
    initialGoalActionId: String? = null,
    readGoalProgress: suspend (String) -> Int?,
    completeGoal: suspend (String) -> Boolean,
    actionMessage: String? = null,
    onProgress: ((ReminderAction) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = rememberSaveable { existing?.id ?: UUID.randomUUID().toString() }
    var title by rememberSaveable { mutableStateOf(existing?.title ?: initialTitle) }
    val firstStart = remember(existing, initialDate) { existing?.start ?: defaultScheduleStart(initialDate, LocalDateTime.now()) }
    var dateText by rememberSaveable { mutableStateOf(firstStart.toLocalDate().toString()) }
    var startText by rememberSaveable { mutableStateOf(firstStart.format(routineTimeFormat)) }
    var endText by rememberSaveable { mutableStateOf((existing?.end ?: firstStart.plusMinutes(30)).format(routineTimeFormat)) }
    var endPicked by rememberSaveable { mutableStateOf(existing != null) }
    var fixed by rememberSaveable { mutableStateOf(existing?.fixed ?: false) }
    var repeat by rememberSaveable { mutableStateOf(ScheduleRepeat.ONCE) }
    var repeatLastText by rememberSaveable { mutableStateOf<String?>(null) }
    var editSeries by rememberSaveable { mutableStateOf(false) }
    var reminderMinutes by rememberSaveable { mutableStateOf(existing?.reminderMinutes) }
    var checklist by rememberSaveable(
        stateSaver = listSaver<List<ScheduleChecklistItem>, Any>(
            save = { items -> items.flatMap { listOf(it.text, it.done) } },
            restore = { values -> values.chunked(2).map { ScheduleChecklistItem(it[0] as String, it[1] as Boolean) } },
        ),
    ) { mutableStateOf(existing?.checklist.orEmpty()) }
    var newStep by rememberSaveable { mutableStateOf("") }
    var confirmDeletion by rememberSaveable { mutableStateOf(false) }
    var calendarDraftFailed by rememberSaveable { mutableStateOf(false) }
    var editSeriesEnd by rememberSaveable { mutableStateOf(false) }
    var seriesEndText by rememberSaveable { mutableStateOf<String?>(null) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showChecklist by rememberSaveable { mutableStateOf(false) }
    var completingGoal by remember { mutableStateOf(false) }
    var goalProgress by remember { mutableStateOf<Int?>(null) }
    var goalStatus by remember { mutableStateOf<String?>(null) }
    val linkedGoalId = existing?.goalActionId
    LaunchedEffect(linkedGoalId, existing?.progress) {
        val goalId = linkedGoalId ?: return@LaunchedEffect
        try {
            goalProgress = readGoalProgress(goalId)
            goalStatus = if (goalProgress == null) "이 목표가 바뀌었어요. 내 목표에서 확인해 주세요." else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            goalStatus = "목표를 불러오지 못했어요. 일정을 다시 열어 주세요."
        }
    }
    val date = LocalDate.parse(dateText)
    val start = LocalTime.parse(startText)
    val end = LocalTime.parse(endText)
    val repeatLast = repeatLastText?.let(LocalDate::parse)
    val repeatCount = repeat.countThrough(date, repeatLast)
    val unchanged = existing?.let {
        title == it.title && date.atTime(start) == it.start && datedScheduleEnd(date, start, end) == it.end &&
            fixed == it.fixed && checklist == it.checklist && newStep.isBlank() && reminderMinutes == it.reminderMinutes
    } ?: false
    val seriesRange = remember(seriesMembers) { editableSeriesRange(seriesMembers) }

    if (editSeriesEnd && existing != null && seriesRange != null && onSeriesEnd != null) {
        val last = seriesEndText?.let(LocalDate::parse) ?: seriesRange.last
        val change = remember(seriesMembers, existing, seriesRange, last) {
            runCatching { planSeriesRangeChange(seriesMembers, existing, seriesRange, last) }.getOrNull()
        }
        AlertDialog(
            onDismissRequest = { if (!saving) editSeriesEnd = false },
            title = { Text("반복 끝 날짜 변경") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !saving, onClick = {
                        pickScheduleDate(context, last) { seriesEndText = it.toString() }
                    }) { Text(last.format(scheduleDateFormat)) }
                    if (seriesRange.legacy) {
                        Text("기존 묶음은 확인된 끝 날짜까지 줄일 수 있어요.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (last != seriesRange.last) {
                        if (change == null) {
                            val message = when {
                                last < seriesRange.first -> "반복 끝 날짜를 첫 시작 날짜 이후로 골라 주세요."
                                seriesRange.legacy && last > seriesRange.last -> "이 묶음에서 확인된 끝 날짜보다 앞선 날짜를 골라 주세요."
                                !seriesRange.allows(last) -> "한 묶음에 최대 ${MAX_SCHEDULE_OCCURRENCES}회까지 만들 수 있어요."
                                else -> "묶음으로 편집 가능한 회차가 하나 이상 남아야 해요."
                            }
                            Text(message,
                                color = MaterialTheme.colorScheme.error)
                        } else {
                            Text("추가 ${change.added.size}회 · 제외 ${change.removedIds.size}회")
                            Text("개별 수정하거나 시작한 회차와 체크리스트에 완료 항목이 있는 회차는 유지해요.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (saveFailed) Text("저장하지 못했어요. 다시 시도해 주세요.", color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = !saving && last != seriesRange.last && change != null, onClick = { onSeriesEnd(last) }) {
                    Text(if (saving) "저장 중…" else "끝 날짜 저장")
                }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = { editSeriesEnd = false }) { Text("취소") } },
        )
        return
    }

    fun pickTime(initial: LocalTime, onPicked: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, hour, minute -> onPicked(LocalTime.of(hour, minute)) },
            initial.hour, initial.minute, true).show()
    }

    if (confirmDeletion && onDelete != null) {
        AlertDialog(
            onDismissRequest = { if (!saving) confirmDeletion = false },
            title = { Text("일정 삭제") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("‘${existing?.title.orEmpty()}’ 일정을 삭제할까요?")
                    if (saveFailed) Text("삭제하지 못했어요. 다시 시도하거나 상세로 돌아가 주세요.",
                        color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = !saving, onClick = onDelete) {
                    Text(if (saving) "삭제 중…" else "삭제")
                }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { confirmDeletion = false }) { Text("돌아가기") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text(if (existing == null) "일정 추가" else "일정 상세") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(80) }, enabled = !saving, label = { Text("일정 이름") },
                    maxLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedButton(enabled = !saving, onClick = {
                    pickScheduleDate(context, date) { dateText = it.toString() }
                }) { Text("시작 날짜 ${date.format(scheduleDateFormat)}") }
                OutlinedButton(enabled = !saving, onClick = {
                    pickTime(start) { picked ->
                        startText = picked.format(routineTimeFormat)
                        if (!endPicked) endText = picked.plusMinutes(30).format(routineTimeFormat)
                    }
                }) { Text("시작 시각 $startText") }
                OutlinedButton(enabled = !saving, onClick = {
                    pickTime(end) { picked ->
                        endText = picked.format(routineTimeFormat)
                        endPicked = true
                    }
                }) { Text("종료 시각 $endText") }
                when {
                    end == start -> Text("시작과 종료 시각을 다르게 정해 주세요.", color = MaterialTheme.colorScheme.error)
                    end < start -> Text("다음 날 ${endText}에 끝나요.")
                }
                if (existing != null && onProgress != null) {
                    existing.progressLabel?.let { Text(it) }
                    if (!existing.isComplete) {
                        if (existing.progress == null) {
                            TextButton(enabled = !saving, onClick = { onProgress(ReminderAction.START) }) { Text("시작") }
                        }
                        TextButton(enabled = !saving, onClick = { onProgress(ReminderAction.COMPLETE) }) { Text("일정 완료") }
                    } else if (existing.progress == ScheduleProgress.GOAL_PENDING) {
                        TextButton(enabled = !saving, onClick = { onProgress(ReminderAction.COMPLETE) }) { Text("목표 반영 다시 시도") }
                    }
                    actionMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                linkedGoalId?.let { goalId ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("연결한 목표", style = MaterialTheme.typography.labelLarge)
                            val progress = goalProgress
                            if (progress == 100) Text("완료 · 100%")
                            if (progress != null && progress < 100) OutlinedButton(enabled = !saving && !completingGoal, onClick = {
                                completingGoal = true
                                goalStatus = null
                                scope.launch {
                                    try {
                                        val completed = completeGoal(goalId)
                                        goalProgress = if (completed) 100 else null
                                        goalStatus = if (completed) "목표를 완료했어요."
                                            else "이 목표가 바뀌었어요. 내 목표에서 확인해 주세요."
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        goalStatus = "목표를 저장하지 못했어요. 다시 시도해 주세요."
                                    } finally {
                                        completingGoal = false
                                    }
                                }
                            }) { Text(if (completingGoal) "저장 중…" else "목표 완료로 표시") }
                            if (progress == null && goalStatus == null) Text("목표를 불러오는 중이에요.")
                            goalStatus?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                        }
                    }
                }
                val optionLabels = listOf(
                    if (fixed) "고정" else "유연",
                    if (existing?.series != null) "반복 일정" else repeat.label,
                    when (val minutes = reminderMinutes) {
                        null -> "알림 없음"
                        0 -> "시작할 때 알림"
                        else -> "${minutes}분 전 알림"
                    },
                )
                ScheduleSection("반복·알림·일정 유형", optionLabels.joinToString(" · "), showOptions, !saving) {
                    showOptions = !showOptions
                }
                if (start != end && repeatCount != null) {
                    ScheduleReminderPreviewLine(existing, date.atTime(start),
                        datedScheduleEnd(date, start, end), reminderMinutes, repeat)
                }
                if (showOptions || repeatCount == null) {
                    Text("시간이 정해진 약속은 고정, 옮길 수 있는 할 일은 유연을 선택해요.",
                        style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.selectableGroup()) {
                        listOf(false to "유연 일정", true to "고정 일정").forEach { (option, label) ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = fixed == option, enabled = !saving, role = Role.RadioButton,
                                onClick = { fixed = option },
                            ), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = fixed == option, onClick = null, enabled = !saving)
                                Spacer(Modifier.width(8.dp))
                                Text(label)
                            }
                        }
                    }
                    if (existing == null) {
                        Text("반복", style = MaterialTheme.typography.titleSmall)
                        Column(Modifier.selectableGroup()) {
                            for (option in ScheduleRepeat.entries) {
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                        selected = repeat == option, enabled = !saving, role = Role.RadioButton,
                                        onClick = {
                                            if (repeat != option) {
                                                repeat = option
                                                repeatLastText = null
                                            }
                                        },
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = repeat == option, onClick = null, enabled = !saving)
                                    Spacer(Modifier.width(8.dp))
                                    Text(option.label)
                                }
                            }
                        }
                        if (repeat != ScheduleRepeat.ONCE) {
                            val lastDate = repeatLast ?: repeat.defaultLastDate(date)
                            OutlinedButton(enabled = !saving, onClick = {
                                pickScheduleDate(context, maxOf(lastDate, date)) { repeatLastText = it.toString() }
                            }) { Text("반복 끝 날짜 ${lastDate.format(scheduleDateFormat)}") }
                            when {
                                lastDate < date -> Text("반복 끝 날짜는 시작 날짜와 같거나 그 이후여야 해요.",
                                    color = MaterialTheme.colorScheme.error)
                                repeatCount == null -> Text("한 묶음에 최대 ${MAX_SCHEDULE_OCCURRENCES}회까지 만들 수 있어요. 끝 날짜를 앞당겨 주세요.",
                                    color = MaterialTheme.colorScheme.error)
                                else -> {
                                    val lastStart = date.plusDays((repeatCount - 1) * repeat.interval)
                                    Text("총 ${repeatCount}회 · 마지막 시작 ${lastStart.format(scheduleDateFormat)}",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    } else if (existing.series != null) {
                        Text("반복 일정", style = MaterialTheme.typography.titleSmall)
                        if (existing.isSeriesException) {
                            Text("따로 편집한 회차예요. 묶음을 바꿔도 이 회차는 유지돼요.", style = MaterialTheme.typography.bodySmall)
                        } else if (seriesEditableCount > 1) {
                            Column(Modifier.selectableGroup()) {
                                for ((wholeSeries, label) in listOf(
                                    false to "이 회차만 수정",
                                    true to "반복 묶음 수정 (${seriesEditableCount}회)",
                                )) {
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                            selected = editSeries == wholeSeries, enabled = !saving, role = Role.RadioButton,
                                            onClick = { editSeries = wholeSeries },
                                        ), verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = editSeries == wholeSeries, onClick = null, enabled = !saving)
                                        Spacer(Modifier.width(8.dp))
                                        Text(label)
                                    }
                                }
                            }
                            if (editSeries) Text("이름·날짜·시각·고정 여부·알림의 변경만 반영해요. 체크리스트와 삭제는 이 회차에만 적용돼요.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (!existing.isSeriesException && onSeriesEnd != null && seriesRange != null) {
                            OutlinedButton(enabled = !saving && unchanged, onClick = {
                                seriesEndText = seriesRange.last.toString()
                                editSeriesEnd = true
                            }) { Text("반복 끝 날짜 ${seriesRange.last.format(scheduleDateFormat)} 변경") }
                            if (!unchanged) Text("끝 날짜를 바꾸려면 편집한 내용을 먼저 저장해 주세요.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("일정 알림", style = MaterialTheme.typography.titleSmall)
                    val recommendation = remember(title, fixed) { recommendScheduleReminder(title, fixed) }
                    Text("기기 내 규칙 추천 · ${recommendation.level.label} · ${recommendation.minutes}분 전",
                        style = MaterialTheme.typography.labelLarge)
                    Text(recommendation.reason, style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = !saving && reminderMinutes != recommendation.minutes,
                        onClick = { reminderMinutes = recommendation.minutes },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("추천 시간 선택") }
                    val times = (listOf(0, 5, 10, 15, 20, 30, 60) + listOfNotNull(reminderMinutes)).distinct().sorted()
                    WakeOption<Int?>("내 알림 시간", reminderMinutes, listOf(null) + times,
                        { minutes -> when (minutes) {
                            null -> "알림 없음"
                            0 -> "시작할 때"
                            else -> "${minutes}분 전"
                        } }, enabled = !saving) { reminderMinutes = it }
                    if (reminderMinutes != null) {
                        if (!notificationsAllowed) Text("알림을 받으려면 휴대폰 설정에서 미루의 알림을 허용해 주세요.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                val checkedSteps = checklist.count { it.done }
                val stepSummary = when {
                    newStep.isNotBlank() -> "입력한 항목은 일정과 함께 저장돼요"
                    checklist.isEmpty() -> "등록한 항목 없음"
                    else -> "${checkedSteps}/${checklist.size} 완료"
                }
                ScheduleSection("체크리스트", stepSummary, showChecklist, !saving) { showChecklist = !showChecklist }
                if (showChecklist) {
                    checklist.forEachIndexed { index, step ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).heightIn(min = 48.dp).toggleable(
                                    value = step.done, enabled = !saving, role = Role.Checkbox,
                                    onValueChange = { checked ->
                                        checklist = checklist.toMutableList().apply { set(index, step.copy(done = checked)) }
                                    },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = step.done, onCheckedChange = null, enabled = !saving)
                                Spacer(Modifier.width(8.dp))
                                Text(step.text)
                            }
                            TextButton(enabled = !saving, onClick = {
                                checklist = checklist.toMutableList().apply { removeAt(index) }
                            }, modifier = Modifier.semantics { contentDescription = "${step.text} 항목 제거" }) {
                                Text("제거")
                            }
                        }
                    }
                    if (checklist.size < 20) {
                        OutlinedTextField(newStep, { newStep = it.take(100) }, enabled = !saving,
                            label = { Text("새 항목") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        TextButton(enabled = !saving && newStep.isNotBlank(), onClick = {
                            checklist = checklist + ScheduleChecklistItem(newStep.trim(), false)
                            newStep = ""
                        }) { Text("항목 추가") }
                    } else {
                        Text("체크리스트는 20개까지 추가할 수 있어요.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (onAskGpt != null || onDelay != null) {
                    if (onDelay != null) {
                        OutlinedButton(enabled = unchanged && !saving, onClick = onDelay) { Text("일정 늦추기") }
                    }
                    if (onAskGpt != null) {
                        OutlinedButton(enabled = unchanged && !saving, onClick = onAskGpt) { Text("ChatGPT로 일정 옮기기") }
                    }
                    if (!unchanged) Text("편집한 내용을 먼저 저장해 주세요.", style = MaterialTheme.typography.bodySmall)
                }
                if (saveFailed) Text("일정을 저장하지 못했어요. 입력 내용은 남아 있어요. 다시 저장해 보세요.",
                    color = MaterialTheme.colorScheme.error)
                if (onDelete != null) {
                    TextButton(enabled = !saving, onClick = { confirmDeletion = true }) { Text("일정 삭제") }
                }
                if (existing != null) {
                    TextButton(enabled = !saving, onClick = {
                        calendarDraftFailed = runCatching {
                            context.startActivity(phoneCalendarDraft(existing, ZoneId.systemDefault()))
                        }.isFailure
                    }) { Text("휴대폰 캘린더에서 작성 화면 열기") }
                    if (calendarDraftFailed) Text("일정을 받을 캘린더 앱을 열지 못했어요.", color = MaterialTheme.colorScheme.error)
                    Text("열린 캘린더 앱에서 저장할 캘린더를 고르고 저장해 주세요.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && title.isNotBlank() && start != end && repeatCount != null, onClick = {
                val steps = if (newStep.isBlank()) checklist else checklist + ScheduleChecklistItem(newStep.trim(), false)
                onSave(DatedSchedule(id, title.trim(), date.atTime(start), datedScheduleEnd(date, start, end),
                    fixed, steps, reminderMinutes, goalActionId = existing?.goalActionId ?: initialGoalActionId),
                    repeat, repeatLast, editSeries && seriesEditableCount > 1 && existing?.isSeriesException == false)
            }) { Text(if (saving) "저장 중…" else if (editSeries && seriesEditableCount > 1) "묶음 저장" else "저장") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onClose) { Text("취소") } },
    )
}

@Composable
private fun ScheduleReminderPreviewLine(
    existing: DatedSchedule?, start: LocalDateTime, end: LocalDateTime,
    reminderMinutes: Int?, repeat: ScheduleRepeat,
) {
    val draft = remember(existing, start, end, reminderMinutes) {
        scheduleReminderPreviewDraft(existing, start, end, reminderMinutes)
    }
    val zone = ZoneId.systemDefault()
    var now by remember(draft, zone) { mutableStateOf(Instant.now()) }
    val preview = scheduleReminderPreview(draft, repeat, now, zone)
    // Refresh only at a relevant time boundary while this editor is composed.
    // No alarm, worker or notification is registered by the preview.
    LaunchedEffect(draft, zone, preview.refreshAt) {
        val boundary = preview.refreshAt ?: return@LaunchedEffect
        do {
            delay(Duration.between(Instant.now(), boundary).toMillis().coerceAtLeast(0L) + 1L)
            now = Instant.now()
        } while (now < boundary)
    }
    Text(preview.text, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ScheduleSection(title: String, summary: String, expanded: Boolean, enabled: Boolean, toggle: () -> Unit) {
    OutlinedButton(
        onClick = toggle,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
            stateDescription = if (expanded) "펼쳐짐" else "접힘"
        },
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        Text(if (expanded) "접기" else "열기")
    }
}
