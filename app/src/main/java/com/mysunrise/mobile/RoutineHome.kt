package com.mysunrise.mobile

import android.Manifest
import android.app.TimePickerDialog
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

private val routineDateFormat = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)
private val weekDateFormat = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN)

@Composable
internal fun RoutineHome(
    reminderScheduleId: String?,
    onReminderHandled: () -> Unit,
    openWake: Boolean,
    onWakeOpened: () -> Unit,
    showAd: Boolean,
    hideAd: () -> Unit,
    openSettings: () -> Unit,
    sunrise: @Composable (showLighting: Boolean, openLighting: () -> Unit, openWake: () -> Unit) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf("today") }
    var pendingGoalTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingGoalReminder by rememberSaveable { mutableStateOf(false) }
    val screenState = rememberSaveableStateHolder()
    LaunchedEffect(reminderScheduleId) { if (reminderScheduleId != null) tab = "today" }
    LaunchedEffect(openWake) {
        if (openWake) {
            tab = "sunrise"
            onWakeOpened()
        }
    }
    BackHandler(tab != "today") { tab = "today" }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .97f)) {
                for (destination in MiruDestination.entries) {
                    NavigationBarItem(selected = tab == destination.key, onClick = { tab = destination.key },
                        icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                        label = { Text(destination.label) })
                }
            }
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().background(miruBackdrop()).padding(insets), contentAlignment = Alignment.TopCenter) {
            val destination = MiruDestination.entries.firstOrNull { it.key == tab } ?: MiruDestination.TODAY
            screenState.SaveableStateProvider(destination.key) {
                when (tab) {
                    "focus" -> FocusScreen(onPlanGoal = { title, reminder ->
                        pendingGoalTitle = title
                        pendingGoalReminder = reminder
                        tab = "today"
                    })
                    "sunrise", "light" -> sunrise(tab == "light", { tab = "light" }, { tab = "sunrise" })
                    else -> TodayRoutines(reminderScheduleId, onReminderHandled, { tab = "sunrise" }, showAd, hideAd, openSettings,
                        pendingGoalTitle, pendingGoalReminder, { pendingGoalTitle = null })
                }
            }
        }
    }
}

private enum class MiruDestination(val key: String, val label: String, val icon: Int) {
    TODAY("today", "오늘", R.drawable.nav_today),
    ALARMS("sunrise", "알람", R.drawable.nav_alarm),
    LIGHT("light", "조명", R.drawable.nav_light),
    FOCUS("focus", "집중", R.drawable.nav_focus),
}

@Composable
private fun TodayRoutines(reminderScheduleId: String?, onReminderHandled: () -> Unit,
    openWake: () -> Unit, showAd: Boolean, hideAd: () -> Unit, openSettings: () -> Unit,
    pendingGoalTitle: String?, pendingGoalReminder: Boolean, onGoalDraftOpened: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val store = remember(context) { RoutineStore(context) }
    val scheduleStore = remember(context) {
        DatedScheduleStore(context.filesDir.toPath().resolve("dated-schedules-v1.json"))
    }
    val feedbackPrefs = remember(context) { context.getSharedPreferences("miru_feedback", android.content.Context.MODE_PRIVATE) }
    val calendarPrefs = remember(context) { context.getSharedPreferences("miru_calendar", android.content.Context.MODE_PRIVATE) }
    var calendarLinked by remember(calendarPrefs) { mutableStateOf(calendarPrefs.getBoolean("phone_linked", false)) }
    fun setCalendarLinked(linked: Boolean) {
        calendarPrefs.edit().putBoolean("phone_linked", linked).apply()
        calendarLinked = linked
    }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) setCalendarLinked(true)
        else Toast.makeText(context, "미루에 캘린더 읽기 권한을 허용해 주세요.", Toast.LENGTH_LONG).show()
    }
    val calendarRevision = rememberPhoneCalendarRevision(calendarLinked)
    val hapticFeedback = LocalHapticFeedback.current
    var hapticOn by remember { mutableStateOf(feedbackPrefs.getBoolean("routine_haptic", true)) }
    var reducedMotion by remember { mutableStateOf(feedbackPrefs.getBoolean("reduced_motion", false)) }
    var restDays by remember(feedbackPrefs) {
        mutableStateOf(feedbackPrefs.getStringSet("routine_rest_days", emptySet()).orEmpty()
            .mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet())
    }
    var editingRoutineSuggestion by rememberSaveable { mutableStateOf(false) }
    var showReview by rememberSaveable { mutableStateOf(false) }
    var showGptRoutine by rememberSaveable { mutableStateOf(false) }
    var showArrivalPlan by rememberSaveable { mutableStateOf(false) }
    var showPlanningTools by rememberSaveable { mutableStateOf(false) }
    var showOracleSchedule by rememberSaveable { mutableStateOf(false) }
    var showNotion by rememberSaveable { mutableStateOf(false) }
    var savingRoutineDraft by remember { mutableStateOf(false) }
    var routineDraftFailed by remember { mutableStateOf(false) }
    var routines by remember(store) { mutableStateOf(runCatching { store.read() }.getOrNull()) }
    var schedules by remember(scheduleStore) { mutableStateOf<List<DatedSchedule>?>(null) }
    var scheduleLoadFailed by remember { mutableStateOf(false) }
    var scheduleReload by remember { mutableIntStateOf(0) }
    var now by remember { mutableStateOf(routineNow()) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var scheduleEditorId by rememberSaveable { mutableStateOf<String?>(null) }
    var goalDraftTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var goalDraftReminder by rememberSaveable { mutableStateOf(false) }
    var showGptProposal by rememberSaveable { mutableStateOf(false) }
    var chosenDate by rememberSaveable { mutableStateOf<String?>(null) }
    var showWeek by rememberSaveable { mutableStateOf(false) }
    var calendarPage by rememberSaveable { mutableStateOf<CalendarPage?>(null) }
    var savingSchedule by remember { mutableStateOf(false) }
    var scheduleSaveFailed by remember { mutableStateOf(false) }
    var appliedProposal by remember(scheduleStore) { mutableStateOf<List<ScheduleMove>?>(null) }
    var savedDraft by remember(scheduleStore) { mutableStateOf<DatedSchedule?>(null) }
    var draftUndoMessage by remember { mutableStateOf<String?>(null) }
    var showDelay by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(scheduleStore, scheduleReload) {
        val result = withContext(Dispatchers.IO) { runCatching { scheduleStore.readSnapshot() } }
        schedules = result.getOrNull()?.schedules
        savedDraft = result.getOrNull()?.undoDraft
        scheduleLoadFailed = result.isFailure
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = routineNow()
            delay(60_000L - Math.floorMod(System.currentTimeMillis(), 60_000L))
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) now = routineNow()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val items = remember(routines) { routines.orEmpty().sortedBy { it.start } }
    val today = now.toLocalDate()
    val date = chosenDate?.let(LocalDate::parse) ?: today
    val showingToday = date == today
    val phone = linkedCalendarWindow(date, date, calendarLinked, calendarRevision)
    val scheduleIds = remember(schedules) { schedules.orEmpty().mapTo(hashSetOf()) { it.id } }
    val external = remember(phone.events, scheduleIds) { phone.events.filterNot { it.id in scheduleIds } }
    val externalById = remember(external) { external.associateBy { it.id } }
    val fullDayEvents = remember(external, date) { external.filter { it.onClock(date) == null } }
    val datedItems = remember(schedules, date) {
        schedules.orEmpty().mapNotNull { schedule -> schedule.onDay(date)?.let { it to schedule } }
    }
    val scheduleByClockId = remember(datedItems) { datedItems.associate { (entry, schedule) -> entry.id to schedule } }
    val timeline = remember(items, datedItems, external, date) {
        (items + datedItems.map { it.first } + external.mapNotNull { it.onClock(date) }).sortedBy { it.start }
    }
    val minute = now.toLocalTime().minuteOfDay()
    val active = if (showingToday) items.filter { it.isActiveAt(minute) } else emptyList()
    val next = nextRoutine(items, minute)
    val completed = items.count { date in it.completedDates }
    val fraction = if (items.isEmpty()) 0f else completed.toFloat() / items.size
    val displayed = if (reducedMotion) fraction else animateFloatAsState(fraction, label = "루틴 완료율").value

    fun save(updated: List<Routine>) {
        store.write(updated)
        routines = updated
    }

    fun openSchedule(id: String) {
        goalDraftTitle = null
        scheduleSaveFailed = false
        showGptProposal = false
        showDelay = false
        scheduleEditorId = id
    }

    fun selectDay(picked: LocalDate) {
        chosenDate = picked.takeUnless { it == routineNow().toLocalDate() }?.toString()
    }

    LaunchedEffect(pendingGoalTitle, schedules, scheduleLoadFailed, savingSchedule, reminderScheduleId,
        scheduleEditorId, editorId) {
        val title = pendingGoalTitle ?: return@LaunchedEffect
        if (savingSchedule || schedules == null || scheduleLoadFailed || reminderScheduleId != null) return@LaunchedEffect
        if (scheduleEditorId != null || editorId != null) return@LaunchedEffect
        showWeek = false
        showPlanningTools = false
        selectDay(routineNow().toLocalDate())
        openSchedule("")
        goalDraftTitle = title
        goalDraftReminder = pendingGoalReminder
        onGoalDraftOpened()
    }

    LaunchedEffect(reminderScheduleId, schedules, scheduleLoadFailed, savingSchedule) {
        val id = reminderScheduleId ?: return@LaunchedEffect
        if (savingSchedule || schedules == null && !scheduleLoadFailed) return@LaunchedEffect
        val entry = schedules?.firstOrNull { it.id == id }
        if (entry != null) {
            editorId = null
            showWeek = false
            showReview = false
            showGptRoutine = false
            showArrivalPlan = false
            showPlanningTools = false
            showOracleSchedule = false
            calendarPage = null
            appliedProposal = null
            selectDay(entry.start.toLocalDate())
            openSchedule(entry.id)
        } else {
            val message = if (scheduleLoadFailed) "알림의 일정을 열 수 없어요. 일정을 다시 불러와 주세요."
                else "알림의 일정이 삭제됐어요."
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
        onReminderHandled()
    }

    suspend fun registerReminders(previous: List<DatedSchedule>) {
        val registered = withContext(Dispatchers.IO) { runCatching { ScheduleReminder.update(context, previous) }.isSuccess }
        if (!registered) Toast.makeText(context, "일정은 저장했어요. 알림 등록은 실패했어요.", Toast.LENGTH_LONG).show()
    }

    fun undoSavedDraft(draft: DatedSchedule) {
        if (savingSchedule) return
        savingSchedule = true
        draftUndoMessage = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { scheduleStore.undoDraft(draft) } }
            savingSchedule = false
            result.onSuccess {
                schedules = it
                savedDraft = null
                draftUndoMessage = "GPT로 추가한 일정을 되돌렸어요."
            }.onFailure { error ->
                if (error is ScheduleChangedException) {
                    schedules = error.schedules
                    savedDraft = null
                    draftUndoMessage = "일정이 변경되어 되돌릴 수 없어요."
                } else {
                    draftUndoMessage = "되돌리기를 저장하지 못했어요. 다시 시도해 주세요."
                }
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
        state = listState,
        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().fillMaxHeight(),
        contentPadding = PaddingValues(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 86.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "today-heading", contentType = "header") {
            MiruGlassPanel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showingToday) "오늘의 계획" else "하루 계획", style = MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.weight(1f).semantics { heading() })
                    MiruAction(onClick = openSettings) { Text("설정") }
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiruAction(onClick = { pickScheduleDate(context, date, ::selectDay) }) {
                        Text(routineDateFormat.format(date) + " 변경")
                    }
                    if (!showingToday) MiruAction(onClick = { chosenDate = null }) { Text("오늘로 이동") }
                }
                WeekDayPicker(date, today, ::selectDay)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MiruAction(enabled = schedules != null, onClick = { showWeek = true }) { Text("주간 일정") }
                    MiruAction(onClick = { showPlanningTools = true }) { Text("일정 도구") }
                }
            }
        }

        val undoable = savedDraft?.takeIf { it in schedules.orEmpty() }
        if (undoable != null || draftUndoMessage != null) item(key = "gpt-draft-undo") {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (undoable != null) {
                        Text("GPT로 추가한 일정", style = MaterialTheme.typography.titleSmall)
                        Text(undoable.title)
                        Text("${undoable.start.toLocalDate()} ${undoable.timeLabelOn(undoable.start.toLocalDate())}")
                        TextButton(enabled = !savingSchedule, onClick = { undoSavedDraft(undoable) }) {
                            Text(if (savingSchedule) "저장 중…" else "일정 추가 되돌리기")
                        }
                    }
                    draftUndoMessage?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
        }
        if (showingToday) item(key = "next-wake") { TodayWakeCard(openWake) }
        item(key = "progress") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (scheduleLoadFailed) {
                    Text("저장된 일정을 열 수 없어요.", color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = {
                        scheduleLoadFailed = false
                        scheduleReload++
                    }) { Text("일정 다시 불러오기") }
                } else if (schedules == null) {
                    Text("일정을 불러오는 중이에요.", style = MaterialTheme.typography.bodyMedium)
                }
                if (routines == null) {
                    Text("저장된 루틴을 열 수 없어요.", color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { routines = runCatching { store.read() }.getOrNull() }) {
                        Text("다시 불러오기")
                    }
                } else {
                    if (next != null) {
                        RoutineProgress(completed, items.size, active, next, minute, showingToday, displayed)
                    } else {
                        if (schedules != null && timeline.isEmpty() && fullDayEvents.isEmpty()) {
                            Text("이 날짜의 일정과 루틴이 비어 있어요.", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                phone.issue?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (showAd) item(key = "sample-ad") { SampleWakeAd(hideAd) }
        if (timeline.isNotEmpty()) {
            item(key = "clock") {
                RoutineClock(timeline, date, now.takeIf { showingToday }, scheduleByClockId.isNotEmpty() || external.isNotEmpty(), displayed) { id ->
                    val schedule = scheduleByClockId[id]
                    val event = externalById[id]
                    if (schedule != null) {
                        openSchedule(schedule.id)
                    } else if (event != null) {
                        openPhoneCalendarEvent(context, event)
                    } else {
                        val index = timeline.indexOfFirst { it.id == id }
                        if (index >= 0) {
                            selectedId = id
                            val firstRow = 4 + (if (showingToday) 1 else 0) +
                                (if (undoable != null || draftUndoMessage != null) 1 else 0) + (if (showAd) 1 else 0)
                            scope.launch { listState.animateScrollToItem(index + firstRow) }
                        }
                    }
                }
            }
            item(key = "list-heading") {
                Text("시간순 목록", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() })
            }
            items(timeline, key = { it.id }, contentType = {
                when (it.id) {
                    in scheduleByClockId -> "schedule"
                    in externalById -> "calendar"
                    else -> "routine"
                }
            }) { routine ->
                val schedule = scheduleByClockId[routine.id]
                val event = externalById[routine.id]
                if (schedule != null) {
                    DatedScheduleRow(schedule, date, showingToday && routine.isActiveAt(minute)) { openSchedule(schedule.id) }
                } else if (event != null) {
                    LinkedCalendarRow(event, date)
                } else {
                    RoutineRow(
                        routine,
                        completed = date in routine.completedDates,
                        active = showingToday && routine.isActiveAt(minute),
                        selected = routine.id == selectedId,
                        canComplete = showingToday,
                        onToggle = {
                            now = routineNow()
                            val actionDate = now.toLocalDate()
                            save(items.map { item ->
                                if (item.id == routine.id) item.withCompletionToggled(actionDate) else item
                            })
                            if (hapticOn && actionDate !in routine.completedDates) {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                            }
                        },
                        onEdit = { editorId = routine.id },
                    )
                }
            }
        }
        if (fullDayEvents.isNotEmpty()) {
            item(key = "calendar-full-day-heading") { Text("종일·하루를 채우는 일정", style = MaterialTheme.typography.titleMedium) }
            items(fullDayEvents, key = { it.id }, contentType = { "calendar" }) { event ->
                LinkedCalendarRow(event, date)
            }
        }
    }
        Surface(Modifier.align(Alignment.BottomCenter).padding(horizontal = 18.dp, vertical = 8.dp),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
            Row(Modifier.padding(horizontal = 7.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiruAction(enabled = routines != null, onClick = { editorId = "" }) { Text("루틴 추가") }
                Button(enabled = schedules != null, onClick = { openSchedule("") }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("일정 추가")
                }
            }
        }
    }

    if (showPlanningTools) {
        fun openTool(action: () -> Unit) { showPlanningTools = false; action() }
        AlertDialog(onDismissRequest = { showPlanningTools = false }, title = { Text("일정 도구") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MiruAction(enabled = schedules != null && routines != null, onClick = { openTool { showArrivalPlan = true } }, modifier = Modifier.fillMaxWidth()) { Text("도착 시각으로 계획") }
                MiruAction(enabled = schedules != null && routines != null,
                    onClick = { openTool { showOracleSchedule = true } }, modifier = Modifier.fillMaxWidth()) { Text("ChatGPT 일정 관리") }
                MiruAction(enabled = schedules != null, onClick = { openTool { openSchedule(""); showGptProposal = true } }, modifier = Modifier.fillMaxWidth()) { Text("ChatGPT 일정 · JSON으로 받기") }
                MiruAction(enabled = routines != null, onClick = { openTool { routineDraftFailed = false; showGptRoutine = true } }, modifier = Modifier.fillMaxWidth()) { Text("ChatGPT 루틴 제안") }
                MiruAction(onClick = { openTool { calendarPage = CalendarPage.MENU } }, modifier = Modifier.fillMaxWidth()) { Text("캘린더 연동") }
                MiruAction(enabled = routines != null, onClick = { openTool { showReview = true } }, modifier = Modifier.fillMaxWidth()) { Text("루틴 돌아보기") }
                MiruAction(onClick = { openTool { showNotion = true } },
                    modifier = Modifier.fillMaxWidth()) { Text("Notion 생활 대시보드") }
            }
        }, confirmButton = { TextButton(onClick = { showPlanningTools = false }) { Text("닫기") } })
    }

    if (showOracleSchedule) {
        OracleScheduleDialog(scheduleStore, store, calendarLinked, onChanged = { snapshot ->
            schedules = snapshot.schedules
            savedDraft = snapshot.undoDraft
        }, openJson = {
            showOracleSchedule = false
            openSchedule("")
            showGptProposal = true
        }, close = { showOracleSchedule = false })
    }

    if (showNotion) {
        val summary = "${date} 미루 요약\n미루 일정 ${datedItems.size}건\n루틴 ${completed}/${items.size} 완료"
        AlertDialog(onDismissRequest = { showNotion = false }, title = { Text("Notion 생활 대시보드") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("복사할 요약")
                Text(summary)
                Text("일정 제목과 구체적인 시각은 포함하지 않아요.", style = MaterialTheme.typography.bodySmall)
            } }, confirmButton = {
                TextButton(enabled = schedules != null && routines != null, onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("미루 요약", summary))
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://www.notion.so/"))) }
                        .onFailure { Toast.makeText(context, "요약을 복사했어요. 브라우저에서 대시보드를 열어 주세요.", Toast.LENGTH_LONG).show() }
                }) { Text("요약 복사하고 열기") }
            }, dismissButton = { TextButton(onClick = { showNotion = false }) { Text("닫기") } })
    }

    if (showArrivalPlan && schedules != null && routines != null) {
        ArrivalPlanDialog(date, now, schedules.orEmpty(), items, calendarLinked, calendarRevision) { showArrivalPlan = false }
    }
    if (showGptRoutine) {
        GptDraftDialog(
            title = "ChatGPT로 루틴 제안 받기",
            sharedInfo = "아래 요청만 복사합니다.",
            promptFor = { request ->
                """|매일 반복할 루틴 하나의 초안을 만들어 줘.
                   |요청: $request
                   |설명과 코드 블록 없이 JSON 한 개만 답해. 형식: {"title":"루틴 이름","start":"HH:mm","end":"HH:mm"}.
                   |시작과 종료는 다른 현지 시각이어야 해.
                """.trimMargin()
            },
            parse = ::parseRoutineDraft,
            blockedReason = { draft ->
                if (items.any { it.id == draft.id }) "이미 가져온 초안이에요." else null
            },
            saveLabel = "초안 저장",
            saving = savingRoutineDraft,
            saveFailed = routineDraftFailed,
            onClose = { showGptRoutine = false },
            onApply = { draft ->
                if (!savingRoutineDraft) {
                    savingRoutineDraft = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { store.addDraft(draft) } }
                        savingRoutineDraft = false
                        result.onSuccess { routines = it; showGptRoutine = false }
                            .onFailure { routineDraftFailed = true }
                    }
                }
            },
        ) { draft ->
            Text(draft.title, style = MaterialTheme.typography.titleSmall)
            Text("매일 ${draft.timeLabel()}")
        }
    }

    if (showReview) {
        RoutineReviewDialog(weekDates(date), items, hapticOn, reducedMotion, restDays,
            onRestDay = { day ->
                restDays = if (day in restDays) restDays - day else restDays + day
                feedbackPrefs.edit().putStringSet("routine_rest_days", restDays.mapTo(mutableSetOf()) { it.toString() }).apply()
            },
            onSuggestion = { routine ->
                showReview = false
                editingRoutineSuggestion = true
                editorId = routine.id
            },
            onHaptic = {
                hapticOn = it
                feedbackPrefs.edit().putBoolean("routine_haptic", it).apply()
            },
            onMotion = {
                reducedMotion = it
                feedbackPrefs.edit().putBoolean("reduced_motion", it).apply()
            }, onClose = { showReview = false })
    }

    val loadedSchedules = schedules
    if (loadedSchedules != null) {
        when (calendarPage) {
            CalendarPage.MENU -> CalendarTransferDialog(
                linked = calendarLinked && canReadPhoneCalendar(context),
                onLink = {
                    if (calendarLinked && canReadPhoneCalendar(context)) setCalendarLinked(false)
                    else if (canReadPhoneCalendar(context)) {
                        setCalendarLinked(true)
                        calendarPage = null
                    } else {
                        if (calendarLinked) setCalendarLinked(false)
                        calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                    }
                },
                onPhone = { calendarPage = CalendarPage.PHONE },
                onFile = { calendarPage = CalendarPage.FILE },
                onClose = { calendarPage = null },
            )
            CalendarPage.FILE -> ScheduleCalendarDialog(loadedSchedules, scheduleStore,
                onImported = { schedules = it }, onClose = { calendarPage = CalendarPage.MENU })
            CalendarPage.PHONE -> PhoneCalendarDialog(date, loadedSchedules, scheduleStore,
                onImported = { schedules = it }, onClose = { calendarPage = CalendarPage.MENU })
            null -> Unit
        }
    }

    if (showWeek) {
        WeekScheduleDialog(
            date = date,
            schedules = schedules.orEmpty(),
            loading = schedules == null && !scheduleLoadFailed,
            loadFailed = scheduleLoadFailed,
            phoneLinked = calendarLinked,
            phoneRevision = calendarRevision,
            onClose = { showWeek = false },
            onDay = { picked -> selectDay(picked); showWeek = false },
            onSchedule = { picked, id ->
                selectDay(picked)
                showWeek = false
                openSchedule(id)
            },
        )
    }

    val scheduleId = scheduleEditorId
    if (schedules != null && scheduleId != null) {
        val existing = schedules?.firstOrNull { it.id == scheduleId }
        if (scheduleId.isEmpty() || existing != null) key(scheduleId, goalDraftTitle) {
            fun commitSchedule(
                changed: DatedSchedule? = null,
                operation: () -> List<DatedSchedule>,
                onSaved: () -> Unit = {},
            ) {
                if (savingSchedule) return
                savingSchedule = true
                scheduleSaveFailed = false
                scope.launch {
                    val previous = schedules.orEmpty()
                    val result = withContext(Dispatchers.IO) {
                        runCatching(operation)
                    }
                    savingSchedule = false
                    result.onSuccess {
                        schedules = it
                        if (changed != null && changed.onDay(date) == null) {
                            selectDay(changed.start.toLocalDate())
                        }
                        showGptProposal = false
                        showDelay = false
                        scheduleEditorId = null
                        goalDraftTitle = null
                        onSaved()
                        if (previous.any { it.reminderMinutes != null } || it.any { schedule -> schedule.reminderMinutes != null }) {
                            registerReminders(previous)
                        }
                    }.onFailure { error ->
                        if (error is ScheduleChangedException) {
                            schedules = error.schedules
                            showGptProposal = false
                            showDelay = false
                            scheduleEditorId = null
                            goalDraftTitle = null
                            Toast.makeText(context, error.message, Toast.LENGTH_LONG).show()
                        } else if (error is LinkedCalendarCheckException) {
                            Toast.makeText(context, error.message, Toast.LENGTH_LONG).show()
                        } else {
                            scheduleSaveFailed = true
                        }
                    }
                }
            }
            fun applyMoves(moves: List<ScheduleMove>, checkRoutines: Boolean = false) {
                commitSchedule(moves.first().after, operation = {
                    if (checkRoutines) {
                        val latestRoutines = store.read()
                        check(moves.none { overlapsRoutine(it.after, latestRoutines) })
                        checkLinkedCalendar(context, calendarLinked, moves.map { it.after })
                    }
                    scheduleStore.applyMoves(moves)
                }) {
                    appliedProposal = moves
                }
            }
            if (showDelay && existing != null && !existing.fixed) {
                ScheduleDelayDialog(existing, schedules.orEmpty(), items, savingSchedule, scheduleSaveFailed,
                    onClose = { showDelay = false; scheduleSaveFailed = false },
                    onApply = { applyMoves(it, checkRoutines = true) })
            } else if (showGptProposal && existing == null) {
                GptScheduleDialog(null, schedules.orEmpty(), items, savingSchedule, scheduleSaveFailed,
                    onClose = { showGptProposal = false; scheduleSaveFailed = false; scheduleEditorId = null },
                    onApply = { draft ->
                        var undoDraft: DatedSchedule? = null
                        commitSchedule(draft, operation = {
                            check(!overlapsRoutine(draft, store.read()))
                            checkLinkedCalendar(context, calendarLinked, listOf(draft))
                            scheduleStore.saveDraft(draft).let {
                                undoDraft = it.undoDraft
                                it.schedules
                            }
                        }) {
                            savedDraft = undoDraft
                            draftUndoMessage = null
                            scope.launch { listState.scrollToItem(1) }
                        }
                    })
            } else if (showGptProposal && existing != null && !existing.fixed) {
                GptScheduleDialog(existing, schedules.orEmpty(), items, savingSchedule, scheduleSaveFailed,
                    onClose = { showGptProposal = false; scheduleSaveFailed = false },
                    onApply = { applyMoves(listOf(ScheduleMove(existing, it)), checkRoutines = true) })
            } else {
                val seriesMembers = existing?.series?.seriesId?.let { seriesId ->
                    schedules.orEmpty().filter { it.series?.seriesId == seriesId }
                }.orEmpty()
                DatedScheduleEditor(existing, date, savingSchedule, scheduleSaveFailed,
                    onClose = { scheduleEditorId = null; goalDraftTitle = null },
                    initialTitle = goalDraftTitle.orEmpty(),
                    initialReminderMinutes = 10.takeIf { goalDraftTitle != null && goalDraftReminder },
                    onSave = { updated, repeat, repeatLast, editSeries ->
                        commitSchedule(updated, operation = {
                            if (existing == null) scheduleStore.importNew(newScheduledOccurrences(updated, repeat, repeatLast))
                            else scheduleStore.edit(existing, updated, seriesMembers.takeIf { editSeries })
                        })
                    },
                    onAskGpt = if (existing != null && !existing.fixed) ({ showGptProposal = true }) else null,
                    onDelay = if (existing != null && !existing.fixed) ({ showDelay = true }) else null,
                    notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled(),
                    seriesEditableCount = seriesMembers.count { !it.isSeriesException },
                    seriesMembers = seriesMembers,
                    onSeriesEnd = existing?.let { selected ->
                        { last -> commitSchedule(operation = { scheduleStore.changeSeriesEnd(selected, seriesMembers, last) }) }
                    },
                    onDelete = existing?.let { current ->
                        { commitSchedule(operation = { scheduleStore.delete(current) }) }
                    })
            }
        }
    }

    appliedProposal?.let { moves ->
        val before = moves.first().before
        var undoSaveFailed by remember { mutableStateOf(false) }
        val byId = schedules.orEmpty().associateBy { it.id }
        val canUndo = moves.all { byId[it.after.id] == it.after }
        fun undoSchedule() {
            if (savingSchedule || !canUndo) return
            savingSchedule = true
            undoSaveFailed = false
            scope.launch {
                val previous = schedules.orEmpty()
                val result = withContext(Dispatchers.IO) {
                    runCatching { scheduleStore.undoMoves(moves) }
                }
                savingSchedule = false
                result.onSuccess {
                    schedules = it
                    if (before.onDay(date) == null) selectDay(before.start.toLocalDate())
                    appliedProposal = null
                    Toast.makeText(context, "일정을 되돌렸어요.", Toast.LENGTH_SHORT).show()
                    if (moves.any { it.before.reminderMinutes != null }) registerReminders(previous)
                }.onFailure { error ->
                    if (error is ScheduleChangedException) {
                        schedules = error.schedules
                    } else {
                        undoSaveFailed = true
                    }
                }
            }
        }

        AlertDialog(
            onDismissRequest = { if (!savingSchedule) appliedProposal = null },
            title = { Text("일정을 옮겼어요") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        !canUndo -> Text("일정이 다시 변경되어 되돌릴 수 없어요.")
                        else -> {
                            if (moves.size == 1) {
                                val originalDay = before.start.toLocalDate()
                                Text("이전 시간\n$originalDay ${before.timeLabelOn(originalDay)}")
                            } else Text("옮긴 일정 ${moves.size}건을 이전 시간으로 되돌릴 수 있어요.")
                            if (undoSaveFailed) {
                                Text("되돌리기를 저장하지 못했어요. 적용된 일정은 그대로예요. 다시 시도해 주세요.",
                                    color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (canUndo) {
                    TextButton(enabled = !savingSchedule, onClick = ::undoSchedule) {
                        Text(if (savingSchedule) "되돌리는 중…" else "실행 취소")
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !savingSchedule, onClick = { appliedProposal = null }) {
                    Text(if (canUndo) "그대로 두기" else "확인")
                }
            },
        )
    }

    val id = editorId
    if (routines != null && id != null) {
        val existing = items.firstOrNull { it.id == id }
        if (id.isEmpty() || existing != null) key(id) {
            RoutineEditor(existing, suggestedEnd = existing?.takeIf { editingRoutineSuggestion }?.let(::suggestedRoutineEnd),
                onClose = { editingRoutineSuggestion = false; editorId = null }, onSave = { updated ->
                val replacement = if (existing == null) items + updated else
                    items.map { if (it.id == updated.id) updated else it }
                save(replacement)
                editingRoutineSuggestion = false
                editorId = null
            }, onDelete = {
                save(items.filterNot { it.id == id })
                editingRoutineSuggestion = false
                if (selectedId == id) selectedId = null
                editorId = null
            })
        }
    }
}

private fun routineNow(): LocalDateTime = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)

@Composable
private fun WeekDayPicker(date: LocalDate, today: LocalDate, onSelect: (LocalDate) -> Unit) {
    val days = remember(date) { weekDates(date) }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 348.dp) 7 else 4
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${days.first().format(weekDateFormat)} – ${days.last().format(weekDateFormat)}",
                style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            for (weekRow in days.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (day in weekRow) {
                        val selected = day == date
                        val isToday = day == today
                        Surface(
                            modifier = Modifier.weight(1f)
                                .heightIn(min = 52.dp)
                                .selectable(selected, role = Role.Tab, onClick = { onSelect(day) })
                                .semantics {
                                    contentDescription = day.format(routineDateFormat) + if (isToday) ", 오늘" else ""
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) colors.primaryContainer else colors.surface,
                            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                            border = if (isToday && !selected) BorderStroke(1.dp, colors.primary) else null,
                        ) {
                            Column(Modifier.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center) {
                                Text(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.KOREAN),
                                    style = MaterialTheme.typography.labelSmall)
                                Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                    repeat(columns - weekRow.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun RoutineProgress(
    completed: Int, total: Int, active: List<Routine>, next: Routine, minute: Int, showingToday: Boolean, displayed: Float,
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (showingToday) "오늘의 리듬" else "그날의 루틴", style = MaterialTheme.typography.titleMedium)
            Text("$completed / $total 완료", style = MaterialTheme.typography.headlineSmall)
            LinearProgressIndicator(progress = { displayed }, modifier = Modifier.fillMaxWidth())
            if (!showingToday) {
                Text("완료 체크는 오늘 화면에서 할 수 있어요.", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            val current = active.firstOrNull()
            if (current != null) {
                val additional = if (active.size > 1) " 외 ${active.size - 1}개" else ""
                Text("지금  ${current.title}$additional", style = MaterialTheme.typography.bodyMedium)
            }
            val nextDay = if (next.startMinute <= minute) "내일 " else ""
            Text("다음  $nextDay${next.start.format(routineTimeFormat)}  ${next.title}",
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RoutineRow(
    routine: Routine,
    completed: Boolean,
    active: Boolean,
    selected: Boolean,
    canComplete: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val border = if (active || selected) BorderStroke(1.dp, colors.primary) else null
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), border = border,
        colors = CardDefaults.cardColors(containerColor = colors.surface)) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = completed, enabled = canComplete, onCheckedChange = { onToggle() },
                modifier = Modifier.semantics {
                    contentDescription = if (canComplete) "${routine.title} 완료" else "${routine.title} 완료 기록"
                })
            Column(Modifier.weight(1f).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(routine.timeLabel(), style = MaterialTheme.typography.bodySmall, color = colors.primary)
                Text(routine.title, style = MaterialTheme.typography.titleMedium)
                if (active) Text("진행 중", style = MaterialTheme.typography.labelMedium, color = colors.primary)
            }
            TextButton(onClick = onEdit,
                modifier = Modifier.semantics { contentDescription = "${routine.title} 편집" }) {
                Text("편집")
            }
        }
    }
}

@Composable
private fun DatedScheduleRow(schedule: DatedSchedule, date: LocalDate, active: Boolean, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        border = if (active) BorderStroke(1.dp, colors.primary) else null,
        colors = CardDefaults.cardColors(containerColor = colors.surface)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(schedule.timeLabelOn(date), style = MaterialTheme.typography.bodySmall, color = colors.primary)
                Text(schedule.title, style = MaterialTheme.typography.titleMedium)
                Text(if (schedule.fixed) "고정 일정" else "유연 일정", style = MaterialTheme.typography.labelMedium)
                if (schedule.checklist.isNotEmpty()) {
                    Text("체크리스트 ${schedule.checklist.count { it.done }}/${schedule.checklist.size}",
                        style = MaterialTheme.typography.labelMedium)
                }
                if (active) Text("진행 중", style = MaterialTheme.typography.labelMedium, color = colors.primary)
            }
            Text("상세", color = colors.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun LinkedCalendarRow(event: PhoneCalendarEvent, date: LocalDate) {
    val context = LocalContext.current
    OutlinedButton(onClick = { openPhoneCalendarEvent(context, event) }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(event.title, style = MaterialTheme.typography.titleSmall)
            Text("${event.timeLabel(date)} · 휴대폰 캘린더", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RoutineEditor(
    existing: Routine?, suggestedEnd: LocalTime?, onClose: () -> Unit, onSave: (Routine) -> Unit, onDelete: () -> Unit,
) {
    val context = LocalContext.current
    var title by rememberSaveable { mutableStateOf(existing?.title.orEmpty()) }
    var startText by rememberSaveable { mutableStateOf((existing?.start ?: LocalTime.of(7, 0)).format(routineTimeFormat)) }
    var endText by rememberSaveable {
        mutableStateOf(if (existing == null) "07:30" else (suggestedEnd ?: existing.end)?.format(routineTimeFormat).orEmpty())
    }
    var endPicked by rememberSaveable { mutableStateOf(existing != null) }
    var confirmDeletion by rememberSaveable { mutableStateOf(false) }
    val start = LocalTime.parse(startText)
    val end = endText.takeIf(String::isNotEmpty)?.let(LocalTime::parse)
    val sameTime = end == start

    fun pickTime(current: LocalTime, setTime: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, hour, minute -> setTime(LocalTime.of(hour, minute)) },
            current.hour, current.minute, true).show()
    }

    if (confirmDeletion) {
        AlertDialog(onDismissRequest = { confirmDeletion = false }, title = { Text("루틴 삭제") },
            text = { Text("${existing?.title.orEmpty()} 루틴을 삭제할까요?") },
            confirmButton = { TextButton(onClick = onDelete) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { confirmDeletion = false }) { Text("돌아가기") } })
        return
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) "루틴 추가" else "루틴 편집") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it.take(80) },
                    label = { Text("루틴 이름") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = {
                    pickTime(start) { picked ->
                        startText = picked.format(routineTimeFormat)
                        if (!endPicked) endText = picked.plusMinutes(30).format(routineTimeFormat)
                    }
                }) { Text("시작 시각 $startText") }
                OutlinedButton(onClick = {
                    pickTime(end ?: start.plusMinutes(30)) { picked ->
                        endPicked = true
                        endText = picked.format(routineTimeFormat)
                    }
                }) { Text(if (end == null) "종료 시각 설정" else "종료 시각 $endText") }
                when {
                    sameTime -> Text("시작과 종료 시각이 같아요. 종료 시각을 바꿔 주세요.",
                        color = MaterialTheme.colorScheme.error)
                    end != null && end < start -> Text("다음 날 ${endText}에 끝나는 루틴이에요.")
                    end == null -> Text("종료 시각을 설정하면 원형 시간표에 루틴 길이를 표시해요.")
                }
                Text("매일 표시돼요.", style = MaterialTheme.typography.bodySmall)
                if (existing != null) TextButton(onClick = { confirmDeletion = true }) { Text("루틴 삭제") }
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank() && !sameTime, onClick = {
                onSave(Routine(existing?.id ?: UUID.randomUUID().toString(), title.trim(), start, end,
                    existing?.completedDates.orEmpty()))
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}
