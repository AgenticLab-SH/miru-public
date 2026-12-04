package com.mysunrise.mobile

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID

internal enum class LightPlanPage(val title: String) {
    SCHEDULE("조명 시간표"), MODES("조명 모드"), SLEEP("취침·기상 조명")
}

@Composable
internal fun LightPlanDialog(page: LightPlanPage, onClose: () -> Unit, onExactAlarmPermission: () -> Unit,
    onOpenConnection: () -> Unit, onOpenSchedule: () -> Unit,
    onWakeChange: (SunriseConfig) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { LightPlanStore(context) }
    val scope = rememberCoroutineScope()
    var plan by remember(store) { mutableStateOf<LightPlan?>(runCatching { store.read() }.getOrNull()) }
    var status by remember(store) { mutableStateOf(store.status()) }
    var pending by remember(store) { mutableStateOf(runCatching { store.pending() }.getOrNull()?.optString("bulb")) }
    var running by remember { mutableStateOf<Job?>(null) }
    var preview by remember { mutableStateOf(false) }
    var chooseSlot by remember { mutableStateOf(false) }
    var dailySetup by remember { mutableStateOf(false) }
    var sleepSetup by remember { mutableStateOf(false) }
    var modeQuery by rememberSaveable { mutableStateOf("") }
    var slot by remember { mutableStateOf<LightSlot?>(null) }
    var preset by remember { mutableStateOf<LightPreset?>(null) }
    var bulbToName by remember { mutableStateOf<PlanBulb?>(null) }
    var chooseDevice by remember { mutableStateOf<LightPreset?>(null) }
    var applyPreset by remember { mutableStateOf<LightPreset?>(null) }
    var chooseTestBulb by remember { mutableStateOf(false) }
    var permission by remember { mutableStateOf(AlarmScheduler.canSchedule(context)) }
    var displayTime by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            displayTime = ZonedDateTime.now()
            delay(5_000)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                displayTime = ZonedDateTime.now()
                permission = AlarmScheduler.canSchedule(context)
                if (running == null) status = store.status() ?: status
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun operation(isPreview: Boolean = false, isLightingTest: Boolean = false, work: suspend () -> Unit) {
        if (running != null) return
        preview = isPreview || isLightingTest
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                work()
            } catch (cancelled: CancellationException) {
                status = if (isLightingTest) "시험을 중지했어요. 필요하면 조명을 직접 꺼 주세요."
                    else if (store.pending() == null) "미리보기를 중지하고 조명 상태를 확인했어요."
                    else "조명 상태 확인이 남았어요. Wi-Fi에 연결해 복구를 시도해 주세요."
                throw cancelled
            } catch (failure: Exception) {
                status = failure.message?.takeIf { it.any { character -> character in '가'..'힣' } }
                    ?: "조명 시간표를 변경하지 못했어요. 입력과 Wi-Fi를 확인해 주세요."
            } finally {
                pending = runCatching { store.pending() }.getOrNull()?.optString("bulb")
                preview = false
                running = null
            }
        }
        running = job
        job.start()
    }

    suspend fun persist(updated: LightPlan) {
        withContext(Dispatchers.IO) { store.save(updated) }
        plan = updated
        status = if (withContext(Dispatchers.IO) { runCatching { LightPlanAlarm.schedule(context) }.isSuccess })
            "조명 시간표를 저장했어요."
        else "시간표는 저장했어요. 자동 실행을 예약하지 못했으니 권한과 설정을 확인해 주세요."
    }

    val current = plan
    if (current != null) {
        if (sleepSetup) {
            val wakeConfig = ConfigStore.load(context)
            SleepLightEditor(current, wakeConfig, running != null, status, { sleepSetup = false }) { bed, wake ->
                operation {
                    check(AlarmScheduler.canSchedule(context)) { "알람 권한을 허용한 뒤 저장해 주세요." }
                    val address = wakeConfig.bulbIp
                    val observed = wifiWizClient(context, address).getState(address)
                    val mac = observed.bulbIdentity()
                    check(mac.isNotEmpty() && observed.opt("state") is Boolean) { "기상 설정의 전구에 연결하지 못했어요." }
                    val bulb = current.bulbs.firstOrNull { it.mac == mac }?.copy(address = address)
                        ?: PlanBulb(mac, "기상 WiZ 전구", address)
                    val prepared = current.copy(bulbs = current.bulbs.filterNot { it.mac == mac } + bulb)
                        .withSleepTimes(bulb, bed, wake, wakeConfig.durationMinutes)
                    persist(prepared)
                    onWakeChange(wakeConfig.copy(hour = wake.hour, minute = wake.minute, enabled = true,
                        fadeShape = FadeShape.NATURAL, maxBrightness = 100))
                    sleepSetup = false
                }
            }
            return
        }
        if (dailySetup) {
            DailyLightEditor(current, running != null, status, onClose = { dailySetup = false }) { draft ->
                operation {
                    persist(draft.addTo(current))
                    dailySetup = false
                }
            }
            return
        }
        val originalPreset = preset
        val edit = slot
        if (originalPreset != null) {
            LightPresetEditor(originalPreset, current.bulbs.map { it.scene }.filter { it > 0 }.distinct(),
                running != null, status, onClose = { preset = null }, onSave = { changed ->
                    operation {
                        persist(current.copy(presets = current.presets.filterNot { it.id == changed.id } + changed))
                        preset = null
                    }
                })
            return
        }
        if (chooseSlot) {
            LightSlotEditor(edit, current, running != null, status, onClose = { chooseSlot = false },
                onSave = { changed -> operation {
                    persist(current.copy(slots = current.slots.filterNot { it.id == changed.id } + changed))
                    chooseSlot = false
                } }, onDelete = edit?.let { removed -> {
                    operation {
                        persist(current.copy(slots = current.slots.filterNot { it.id == removed.id }))
                        chooseSlot = false
                    }
                } })
            return
        }
        bulbToName?.let { bulb ->
            var name by remember(bulb) { mutableStateOf(bulb.name) }
            AlertDialog(onDismissRequest = { if (running == null) bulbToName = null },
                title = { Text("시간표에 전구 추가") },
                text = { OutlinedTextField(name, { name = it.take(40) }, label = { Text("전구 이름") }) },
                confirmButton = { TextButton(enabled = name.isNotBlank() && running == null, onClick = {
                    operation {
                        persist(current.copy(bulbs = current.bulbs.filterNot { it.mac == bulb.mac } + bulb.copy(name = name.trim())))
                        bulbToName = null
                    }
                }) { Text("저장") } },
                dismissButton = { TextButton(enabled = running == null, onClick = { bulbToName = null }) { Text("취소") } })
            return
        }
        if (chooseTestBulb) {
            AlertDialog(onDismissRequest = { chooseTestBulb = false }, title = { Text("시험할 전구 선택") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("일출과 취침 조명을 각각 한 번 실행해요. 시험이 끝나면 불을 끈 상태로 둬요.")
                    current.bulbs.forEach { bulb ->
                        OutlinedButton(onClick = {
                            chooseTestBulb = false
                            operation(isLightingTest = true) {
                                status = "일출 조명을 시험하고 있어요."
                                LightPreview.testSunriseAndBedtime(context, bulb) { status = "취침 조명을 시험하고 있어요." }
                                status = "일출·취침 조명 시험을 마쳤어요. 전구가 꺼졌어요."
                            }
                        }) { Text(bulb.name) }
                    }
                } }, confirmButton = { TextButton(onClick = { chooseTestBulb = false }) { Text("취소") } })
            return
        }
        (chooseDevice ?: applyPreset)?.let { selected ->
            val apply = applyPreset != null
            fun closePicker() { chooseDevice = null; applyPreset = null }
            AlertDialog(onDismissRequest = ::closePicker, title = { Text(if (apply) "조명을 바꿀 전구" else "미리 볼 전구") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    current.bulbs.filter { selected.mode != LightMode.SCENE || selected.scene == it.scene }.forEach { bulb ->
                        OutlinedButton(onClick = {
                            closePicker()
                            operation(isPreview = !apply) {
                                if (apply) {
                                    LightPreview.applyNow(context, bulb, selected)
                                    status = "${selected.name} 조명을 적용하고 전구에서 확인했어요."
                                } else {
                                    status = "짧게 미리보고 원래 상태로 돌리는 중이에요."
                                    LightPreview.play(context, bulb, selected)
                                    status = "시험 전 조명 상태로 돌아왔어요."
                                }
                            }
                        }) { Text(bulb.name) }
                    }
                } }, confirmButton = { TextButton(onClick = ::closePicker) { Text("닫기") } })
            return
        }
    }

    AlertDialog(onDismissRequest = { if (running == null) onClose() },
        title = { Text(page.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (current == null) {
                    Text("저장된 조명 시간표를 읽지 못했어요.", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { plan = runCatching { store.read() }.getOrNull() }) { Text("다시 읽기") }
                } else {
                    val registered = ConfigStore.load(context).bulbIp
                    if (page == LightPlanPage.SLEEP) {
                        Text("취침 시각에는 불을 완전히 꺼요.")
                        if (!privateBulbAddress(registered)) {
                            Text("취침과 기상에 사용할 전구를 먼저 연결해 주세요.")
                            OutlinedButton(onClick = onOpenConnection) { Text("전구 연결하기") }
                        } else if (current.bulbs.isEmpty()) {
                            Text("미리보기에서 사용할 전구는 조명 시간표에 추가해 주세요.")
                            TextButton(onClick = onOpenSchedule) { Text("조명 시간표 열기") }
                        }
                        Button(enabled = privateBulbAddress(registered) && running == null, onClick = {
                            status = null
                            sleepSetup = true
                        }) { Text("취침·기상 시각 변경") }
                        if (current.bulbs.isNotEmpty()) {
                            MiruAction(enabled = running == null && pending == null, onClick = { chooseTestBulb = true }) {
                                Text("일출·취침 조명 함께 시험")
                            }
                            roomLightPresets().take(2).forEach { item ->
                                MiruAction(enabled = running == null && pending == null, onClick = { chooseDevice = item }) {
                                    Text(if (item.mode == LightMode.DAWN) "일출 조명 미리보기" else "취침 조명 미리보기")
                                }
                            }
                        }
                    }
                    if (page == LightPlanPage.SCHEDULE) {
                    Row {
                        Text("매일 자동 실행", Modifier.weight(1f).padding(top = 12.dp))
                        Switch(current.enabled, enabled = running == null && (current.enabled || (permission && current.slots.isNotEmpty())),
                            onCheckedChange = { enabled -> operation { persist(current.copy(enabled = enabled)) } })
                    }
                    if (!permission) {
                        Text("예약한 시간에 조명을 켜고 끄려면 휴대폰의 알람 권한이 필요해요. 시간표는 먼저 저장할 수 있어요.")
                        TextButton(onClick = onExactAlarmPermission) { Text("알람 권한 열기") }
                    }
                    val names = current.presets.associate { it.id to it.name }
                    val today = displayTime.toLocalDate()
                    val next = current.nextLight(displayTime.toInstant(), displayTime.zone)
                    when {
                        !current.enabled -> Text("다음 조명 · 자동 실행이 꺼져 있어요.")
                        !permission -> Text("다음 조명 · 알람 권한이 필요해요.")
                        next == null -> Text("다음 조명 · 조명 예약을 추가해 주세요.")
                        else -> {
                            val nextTime = next.at.atZone(displayTime.zone)
                            val day = if (nextTime.toLocalDate() == today) "오늘" else "내일"
                            Text("다음 조명 · $day ${nextTime.format(routineTimeFormat)}")
                            next.slots.forEach { item ->
                                Text("${current.bulbs.first { it.mac == item.bulb }.name} · ${names.getValue(item.preset)}",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    val skippedToday = current.skipDate == today
                    if (skippedToday) Text("오늘 시작하는 조명 예약을 건너뛰어요.")
                    if (current.slots.isNotEmpty()) OutlinedButton(enabled = running == null, onClick = {
                        operation { persist(current.copy(skipDate = if (skippedToday) null else today)) }
                    }) { Text(if (skippedToday) "오늘 건너뛰기 취소" else "오늘만 건너뛰기") }
                    OutlinedButton(enabled = current.bulbs.isNotEmpty() && running == null, onClick = {
                        status = null
                        dailySetup = true
                    }) { Text("하루 조명 계획 만들기") }
                    RoutineClock(current.slots.map { it.routine(names.getValue(it.preset)) },
                        today, displayTime.toLocalDateTime(), hasDatedSchedules = false, completion = 0f,
                        title = "조명 원형 시간표", instructions = "원이나 목록에서 시간을 눌러 예약을 바꿀 수 있어요.",
                        onSelect = { id -> if (running == null) { slot = current.slots.first { it.id == id }; chooseSlot = true } })
                    if (current.slots.isEmpty()) Text("전구와 조명 모드를 골라 첫 예약을 추가해 주세요.")
                    current.slots.sortedBy { it.start }.forEach { item ->
                        val label = item.routine(names.getValue(item.preset))
                        OutlinedButton(onClick = { slot = item; chooseSlot = true }, enabled = running == null,
                            modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(label.title)
                                Text(label.timeLabel() + " · " + current.bulbs.first { it.mac == item.bulb }.name)
                            }
                        }
                    }
                    OutlinedButton(enabled = current.bulbs.isNotEmpty() && current.slots.size < 64 && running == null,
                        onClick = { slot = null; chooseSlot = true }) { Text("조명 예약 추가") }
                    HorizontalDivider()
                    Text("전구", style = MaterialTheme.typography.titleMedium)
                    current.bulbs.forEach { Text(it.name) }
                    if (!privateBulbAddress(registered)) {
                        Text("예약에 사용할 WiZ 전구를 먼저 연결해 주세요.")
                        OutlinedButton(onClick = onOpenConnection) { Text("전구 연결하기") }
                    }
                    OutlinedButton(enabled = privateBulbAddress(registered) && running == null,
                        onClick = {
                            operation {
                                status = "등록된 전구를 확인하는 중이에요."
                                val state = wifiWizClient(context, registered).getState(registered)
                                val mac = state.bulbIdentity()
                                check(mac.isNotEmpty() && state.opt("state") is Boolean) { "WiZ 기기 응답을 확인하지 못했어요." }
                                val saved = current.bulbs.firstOrNull { it.mac == mac }
                                check(saved != null || current.bulbs.size < 8) { "전구를 8대까지 등록할 수 있어요." }
                                val scene = state.optInt("sceneId").takeIf { it in 1..255 } ?: saved?.scene ?: 0
                                bulbToName = PlanBulb(mac, saved?.name ?: "WiZ 전구 ${current.bulbs.size + 1}", registered, scene)
                            }
                        }) { Text("기상용 전구 가져오기") }
                    }
                    pending?.let { id ->
                        Text("이전 미리보기의 조명 상태 확인이 남았어요.")
                        TextButton(enabled = running == null, onClick = {
                            operation {
                                LightPreview.recover(context, current.bulbs.first { it.mac == id })
                                status = "시험 전 조명 상태를 확인했어요."
                            }
                        }) { Text("시험 전 조명으로 되돌리기") }
                        TextButton(enabled = running == null, onClick = {
                            operation {
                                withContext(Dispatchers.IO) { store.pending(null) }
                                status = "현재 조명 상태를 유지해요."
                            }
                        }) { Text("현재 상태 유지") }
                    }
                    if (page == LightPlanPage.MODES) {
                    if (current.bulbs.isEmpty()) {
                        Text("모드에 사용할 전구를 추가하면 이곳에서 조명을 켜거나 미리 볼 수 있어요.")
                        OutlinedButton(onClick = if (privateBulbAddress(registered)) onOpenSchedule else onOpenConnection) {
                            Text(if (privateBulbAddress(registered)) "조명 시간표 열기" else "전구 연결하기")
                        }
                    }
                    val work = current.presets.firstOrNull { it.id == WORK_LIGHT }
                        ?: roomLightPresets().first { it.id == WORK_LIGHT }
                    Button(enabled = current.bulbs.isNotEmpty() && running == null && pending == null,
                        onClick = { applyPreset = work }) { Text("집중 작업 조명 켜기") }
                    if (current.presets.none { it.id == WORK_LIGHT }) MiruAction(enabled = running == null, onClick = {
                        operation { persist(current.withRoomPresets()) }
                    }) { Text("기본 모드 30개 추가") }
                    OutlinedButton(enabled = current.presets.size < 40 && running == null, onClick = {
                        preset = LightPreset(UUID.randomUUID().toString(), "새 모드", LightMode.WHITE)
                    }) { Text("모드 추가") }
                    MiruTextField(modeQuery, { modeQuery = it }, "모드 이름 찾기")
                    val modes = current.presets.filter {
                        !it.id.startsWith("sleep-") && it.name.contains(modeQuery.trim(), ignoreCase = true)
                    }
                    if (modes.isEmpty() && modeQuery.isNotBlank()) Text("검색에 맞는 조명 모드가 없어요.")
                    modes.forEach { item ->
                        MiruGlassPanel {
                            Text(item.name, style = MaterialTheme.typography.titleMedium)
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MiruAction(enabled = running == null, onClick = { preset = item }) { Text("편집") }
                                if (current.bulbs.any { item.mode != LightMode.SCENE || item.scene == it.scene }) {
                                    MiruAction(enabled = running == null && pending == null, onClick = { chooseDevice = item }) { Text("미리보기") }
                                    if (item.mode !in listOf(LightMode.DAWN, LightMode.NIGHT)) {
                                        MiruAction(enabled = running == null && pending == null, onClick = { applyPreset = item }) {
                                            Text(if (item.mode == LightMode.OFF) "지금 끄기" else "이 조명 켜기")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        },
        confirmButton = {
            if (preview) TextButton(onClick = { running?.cancel() }) { Text("조명 시험 중지") }
            else TextButton(onClick = onClose, enabled = running == null) { Text("닫기") }
        })
}

@Composable
private fun SleepLightEditor(
    plan: LightPlan, config: SunriseConfig, busy: Boolean, status: String?,
    close: () -> Unit, save: (LocalTime, LocalTime) -> Unit,
) {
    val context = LocalContext.current
    val saved = plan.bulbs.firstOrNull { it.address == config.bulbIp }?.let { bulb ->
        plan.slots.firstOrNull { it.id == "sleep-${bulb.mac}-off" }
    }
    var bed by remember { mutableStateOf(saved?.start ?: defaultBedTime) }
    var wake by remember { mutableStateOf(if (saved == null) defaultWakeTime else LocalTime.of(config.hour, config.minute)) }
    fun pick(value: LocalTime, change: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, hours, minutes -> change(LocalTime.of(hours, minutes)) }, value.hour, value.minute, true).show()
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("취침·기상 설정") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy, onClick = { pick(bed) { bed = it } }) { Text("취침 $bed 변경") }
            OutlinedButton(enabled = !busy, onClick = { pick(wake) { wake = it } }) { Text("기상 $wake 변경") }
            Text("${bed.minusMinutes(20)}부터 서서히 어두워져요. ${bed}에 불을 완전히 꺼요.")
            Text("${wake.minusMinutes(config.durationMinutes.toLong())} 일출 시작 → $wake 소리 알람")
            Text("기존 기본 기상 알람의 시각을 바꿔요. 요일과 울림 설정은 유지해요.")
            status?.let { Text(it) }
        } }, confirmButton = { TextButton(enabled = !busy, onClick = { save(bed, wake) }) { Text("저장하고 예약") } },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("취소") } })
}

@Composable
private fun DailyLightEditor(plan: LightPlan, busy: Boolean, status: String?, onClose: () -> Unit,
    onApply: (DailyLightDraft) -> Unit) {
    val context = LocalContext.current
    val id = remember { UUID.randomUUID().toString() }
    var bulb by remember { mutableStateOf(plan.bulbs.first()) }
    var wake by remember { mutableStateOf(LocalTime.of(7, 0)) }
    var leave by remember { mutableStateOf(LocalTime.of(8, 30)) }
    var bed by remember { mutableStateOf(LocalTime.of(23, 0)) }
    val result = remember(plan, bulb, wake, leave, bed) { runCatching { draftDailyLights(plan, bulb, wake, leave, bed, id) } }
    val draft = result.getOrNull()
    val conflicts = draft?.conflicts(plan).orEmpty()
    val canAdd = draft != null && conflicts.isEmpty() && plan.slots.size + draft.slots.size <= 64 &&
        plan.presets.size + draft.presets.size <= 40
    val labels = listOf("일출 조명 · 10분", "외출할 때 끄기", "취침 전 서서히 끄기", "밤새 꺼두기")
    fun pick(current: LocalTime, onSelect: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, h, m -> onSelect(LocalTime.of(h, m)) }, current.hour, current.minute, true).show()
    }
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text("하루 조명 계획 만들기") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("전구")
            LightChoices(plan.bulbs.map { it.mac to it.name }, bulb.mac, busy) { mac -> bulb = plan.bulbs.first { it.mac == mac } }
            OutlinedButton(onClick = { pick(wake) { wake = it } }, enabled = !busy) { Text("일어나기 ${wake.format(routineTimeFormat)}") }
            OutlinedButton(onClick = { pick(leave) { leave = it } }, enabled = !busy) { Text("외출할 때 끄기 ${leave.format(routineTimeFormat)}") }
            OutlinedButton(onClick = { pick(bed) { bed = it } }, enabled = !busy) { Text("취침 ${bed.format(routineTimeFormat)}") }
            if (draft == null) {
                Text(result.exceptionOrNull()?.message.orEmpty(), color = MaterialTheme.colorScheme.error)
            } else {
                Text("추가할 조명 예약", style = MaterialTheme.typography.titleSmall)
                draft.slots.zip(labels).forEach { (slot, label) -> Text("$label · ${slot.routine(label).timeLabel()}") }
                if (conflicts.isNotEmpty()) {
                    Text("겹치는 기존 예약", color = MaterialTheme.colorScheme.error)
                    conflicts.forEach { slot ->
                        val name = plan.presets.first { it.id == slot.preset }.name
                        Text("$name · ${slot.routine(name).timeLabel()}")
                    }
                } else if (!canAdd) Text("시간대 또는 모드 한도에 도달했어요.", color = MaterialTheme.colorScheme.error)
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { TextButton(enabled = canAdd && !busy, onClick = { draft?.let(onApply) }) { Text("시간표에 한 번에 추가") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("취소") } })
}

@Composable
private fun LightSlotEditor(existing: LightSlot?, plan: LightPlan, busy: Boolean, status: String?,
    onClose: () -> Unit, onSave: (LightSlot) -> Unit, onDelete: (() -> Unit)?) {
    val context = LocalContext.current
    val id = remember { existing?.id ?: UUID.randomUUID().toString() }
    var bulb by remember { mutableStateOf(existing?.bulb ?: plan.bulbs.first().mac) }
    val device = plan.bulbs.first { it.mac == bulb }
    var selected by remember { mutableStateOf(existing?.preset ?: plan.presets.first().id) }
    var start by remember { mutableStateOf(existing?.start ?: LocalTime.of(7, 0)) }
    var end by remember { mutableStateOf(existing?.end ?: LocalTime.of(7, 10)) }
    val chosen = plan.presets.first { it.id == selected }
    val presetOptions = plan.presets.filter { it.mode != LightMode.SCENE || it.scene == device.scene }
    val valid = start != end && chosen in presetOptions
    fun pick(time: LocalTime, change: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, h, m -> change(LocalTime.of(h, m)) }, time.hour, time.minute, true).show()
    }
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text("조명 예약") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("전구")
            LightChoices(plan.bulbs.map { it.mac to it.name }, bulb, busy) { next ->
                bulb = next
                val nextDevice = plan.bulbs.first { it.mac == next }
                if (chosen.mode == LightMode.SCENE && chosen.scene != nextDevice.scene) {
                    selected = plan.presets.first { it.mode != LightMode.SCENE }.id
                }
            }
            Text("모드")
            LightChoices(presetOptions.map { it.id to it.name }, selected, busy) { selected = it }
            OutlinedButton(enabled = !busy, onClick = { pick(start) { start = it } }) { Text("시작 ${start.format(routineTimeFormat)}") }
            OutlinedButton(enabled = !busy, onClick = { pick(end) { end = it } }) {
                Text("종료 ${if (end < start) "다음 날 " else ""}${end.format(routineTimeFormat)}")
            }
            if (start == end) Text("시작과 종료 시간을 다르게 선택해 주세요.", color = MaterialTheme.colorScheme.error)
            Text("시작 시각에 선택한 조명으로 바뀌어요. 종료 시각에 바꾸려면 다음 예약을 추가하세요.",
                style = MaterialTheme.typography.bodySmall)
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (onDelete != null) TextButton(onClick = onDelete, enabled = !busy) { Text("이 예약 삭제") }
        } },
        confirmButton = { TextButton(enabled = !busy && valid, onClick = { onSave(LightSlot(id, bulb, selected, start, end)) }) { Text("저장") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("취소") } })
}

@Composable
private fun LightPresetEditor(preset: LightPreset, scenes: List<Int>, busy: Boolean, status: String?,
    onClose: () -> Unit, onSave: (LightPreset) -> Unit) {
    var name by remember { mutableStateOf(preset.name) }
    var mode by remember { mutableStateOf(preset.mode) }
    var brightness by remember { mutableIntStateOf(preset.brightness) }
    var color by remember { mutableStateOf("%06X".format(Locale.ROOT, preset.color)) }
    var kelvin by remember { mutableIntStateOf(preset.kelvin) }
    var scene by remember { mutableIntStateOf(preset.scene.takeIf { it > 0 } ?: scenes.firstOrNull() ?: 0) }
    var minutes by remember { mutableStateOf(preset.minutes.toString()) }
    val colorValue = color.toIntOrNull(16)?.takeIf { color.length == 6 && color.all { c -> c in '0'..'9' || c.lowercaseChar() in 'a'..'f' } }
    val duration = minutes.toIntOrNull()?.takeIf { it in 1..60 }
    val usesColor = mode == LightMode.RGB
    val timed = mode == LightMode.DAWN || mode == LightMode.NIGHT
    val valid = name.isNotBlank() && (!usesColor || colorValue != null) && (!timed || duration != null) &&
        (mode != LightMode.SCENE || scene in scenes)
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text("조명 모드 편집") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("모드 이름") }, enabled = !busy)
            LightChoices(LightMode.entries.filter { it != LightMode.SCENE || scenes.isNotEmpty() }.map { it.name to it.label },
                mode.name, busy) { mode = LightMode.valueOf(it) }
            if (mode !in listOf(LightMode.OFF, LightMode.NIGHT)) {
                Text("${if (mode == LightMode.DAWN) "일출이 끝났을 때 밝기" else "밝기"} $brightness%")
                Slider(brightness.toFloat(), { brightness = it.toInt() }, valueRange = 1f..100f, enabled = !busy)
            }
            if (usesColor) OutlinedTextField(color, { color = it.take(6) }, enabled = !busy, isError = colorValue == null,
                label = { Text("색상 코드 6자리") },
                supportingText = { Text("예: FF3830") })
            if (mode == LightMode.DAWN) Text("붉은빛에서 시작해 아래 밝기와 색온도까지 서서히 바뀌어요.")
            if (mode == LightMode.WHITE || mode == LightMode.DAWN) {
                Text("${if (mode == LightMode.DAWN) "일출이 끝났을 때 색온도" else "색온도"} ${kelvin}K")
                Slider(kelvin.toFloat(), { kelvin = it.toInt() }, valueRange = 2200f..6500f, enabled = !busy)
            }
            if (mode == LightMode.SCENE) LightChoices(scenes.map { it.toString() to "WiZ 효과 $it" },
                scene.toString(), busy) { scene = it.toInt() }
            if (timed) OutlinedTextField(minutes, { minutes = it.take(2) }, enabled = !busy, isError = duration == null,
                label = { Text("밝기가 바뀌는 시간(1~60분)") })
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { TextButton(enabled = !busy && valid, onClick = {
            onSave(LightPreset(preset.id, name.trim(), mode, brightness, colorValue ?: preset.color,
                kelvin, scene, duration ?: preset.minutes))
        }) { Text("저장") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("취소") } })
}

@Composable
private fun LightChoices(items: List<Pair<String, String>>, selected: String, busy: Boolean, onChoose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(enabled = !busy, onClick = { expanded = true }) {
            Text(items.firstOrNull { it.first == selected }?.second ?: "선택")
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            items.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onChoose(id) })
            }
        }
    }
}
