package com.mysunrise.mobile

import android.app.DatePickerDialog
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID

private val wakeDayLabels = listOf("월", "화", "수", "목", "금", "토", "일")
private val wakeDayFullLabels = listOf("월요일", "화요일", "수요일", "목요일", "금요일", "토요일", "일요일")

private fun dayLabel(alarm: WakeAlarm): String = when {
    alarm.date != null -> "${alarm.date} 한 번"
    alarm.days == EVERY_DAY -> "매일"
    alarm.days == WEEKDAYS -> "평일"
    else -> wakeDayFullLabels.filterIndexed { index, _ -> alarm.days and (1 shl index) != 0 }.joinToString(", ")
}

@Composable
internal fun TodayWakeCard(open: (edit: Boolean) -> Unit) {
    val context = LocalContext.current
    val wake = rememberWakeReadback(context)
    val primary = ConfigStore.load(context).asWakeAlarm()
    val earliest = nextWakeForUi(context, primary, wake.now, wake.zone)
    Surface(onClick = { open(earliest == null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (earliest == null) "기상 알람 설정" else "다음 기상 · ${formatWake(earliest.second, wake.zone)}",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
            if (earliest == null) return@Column
            val registered = wake.systemAlarm?.at == earliest.second &&
                wake.systemAlarm.owner == context.packageName && wake.systemAlarm.id == earliest.first.id
            Text(when {
                !wake.canSchedule -> "정확한 알람 권한 필요"
                registered -> "${earliest.first.name} · 휴대폰에 예약됨"
                else -> "${earliest.first.name} · 예약 확인 필요"
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun nextWakeForUi(context: Context, primary: WakeAlarm, now: Long, zone: ZoneId): Pair<WakeAlarm, Long>? {
    val store = WakeAlarmStore(context)
    val alarms = listOf(primary) + runCatching { store.alarms() }.getOrDefault(emptyList())
    val regular = alarms.mapNotNull { alarm -> alarm.nextAt(now, zone)?.let { alarm to it } }
    val delayed = runCatching { store.delays() }.getOrDefault(emptyList()).mapNotNull { item ->
        alarms.firstOrNull { it.id == item.id && it.enabled }?.takeIf { item.at > now }?.let { it to item.at }
    }
    return (regular + delayed).minByOrNull { it.second }
}

@Composable
internal fun WakeAlarmList(
    primary: WakeAlarm, wake: WakeReadback, onPrimaryEdit: () -> Unit, onPrimaryToggle: (Boolean) -> Unit,
    onPrimarySkip: (LocalDate?) -> Unit, onExactAlarmPermission: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { WakeAlarmStore(context) }
    var rows by remember(store) { mutableStateOf(runCatching { store.alarms() }.getOrNull()) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var activeGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var newInGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf("") }
    val current = rows
    fun save(alarm: WakeAlarm) {
        try {
            store.update(alarm)
        } catch (_: Exception) {
            status = "알람을 저장하지 못했어요. 이전 알람을 유지했어요."
            return
        }
        editing = null
        rows = store.alarms()
        status = runCatching {
            ExtraWakeScheduler.cancelDelay(context, alarm.id)
            ExtraWakeScheduler.refresh(context)
            if (alarm.enabled && !AlarmScheduler.canSchedule(context)) "저장했어요. 알람 권한을 확인해 주세요."
            else "알람을 저장했어요."
        }.getOrDefault("알람은 저장했어요. 예약을 다시 확인해 주세요.")
        wake.refresh()
    }
    Text("알람 목록", style = MaterialTheme.typography.titleLarge)
    if (current != null) {
        MiruAction(onClick = { newInGroup = null; editing = "" }, enabled = current.size < 32) {
            Text("알람 추가")
        }
        if (current.size >= 32) Text("알람은 최대 32개까지 추가할 수 있어요.")
    }
    val primaryNext = primary.nextAt(wake.now, wake.zone)
    val delayed = runCatching { store.delays() }.getOrDefault(emptyList()).filter { it.at > wake.now }.associateBy { it.id }
    WakeListRow(primary, primaryNext, delayed[primary.id], wake, onPrimaryEdit, onPrimaryToggle, {
        onPrimarySkip(if (primary.skip != null) null else primaryNext?.let {
            Instant.ofEpochMilli(it).atZone(wake.zone).toLocalDate()
        })
    })
    if (current == null) {
        Text("저장된 추가 알람을 열 수 없어요.")
        TextButton(onClick = { rows = runCatching { store.alarms() }.getOrNull() }) { Text("다시 읽기") }
    } else {
        val groups = current.filter { it.group.isNotBlank() }.groupBy { it.group }.toSortedMap()
        groups.forEach { (name, alarms) ->
            MiruGlassPanel(onClick = { activeGroup = name }) {
                Text(name, style = MaterialTheme.typography.titleLarge)
                Text("알람 ${alarms.size}개 · ${alarms.count { it.enabled }}개 켜짐", style = MaterialTheme.typography.bodyMedium)
                Text("그룹 열기", color = MaterialTheme.colorScheme.primary)
            }
        }
        @Composable fun AlarmRow(alarm: WakeAlarm) {
            val next = alarm.nextAt(wake.now, wake.zone)
            WakeListRow(alarm, next, delayed[alarm.id], wake, { editing = alarm.id }, {
                val updated = alarm.copy(enabled = it)
                if (it && updated.nextAt(wake.now, wake.zone) == null) editing = alarm.id
                else save(updated)
            },
                if (alarm.date != null) null else {
                    {
                        val skip = if (alarm.skip != null) null else next?.let {
                            Instant.ofEpochMilli(it).atZone(wake.zone).toLocalDate()
                        }
                        save(alarm.copy(skip = skip))
                    }
                })
        }
        current.filter { it.group.isBlank() }.sortedWith(compareBy<WakeAlarm> { it.nextAt(wake.now, wake.zone) ?: Long.MAX_VALUE }
            .thenBy { it.hour * 60 + it.minute }).forEach { AlarmRow(it) }
        if (current.isEmpty()) Text("추가한 소리 알람이 없어요.")
        val group = activeGroup
        if (group != null && editing == null) {
            val members = groups[group].orEmpty().sortedBy { it.hour * 60 + it.minute }
            fun setGroup(enabled: Boolean) {
                val now = System.currentTimeMillis()
                val changed = runCatching { store.setGroupEnabled(group, enabled, now, wake.zone) }.getOrElse {
                    status = "그룹 설정을 저장하지 못했어요."
                    return
                }
                rows = changed
                status = runCatching {
                    ExtraWakeScheduler.refresh(context)
                    when {
                        enabled && !AlarmScheduler.canSchedule(context) -> "저장했어요. 알람 권한을 허용해 주세요."
                        enabled && changed.any { it.group == group && !it.enabled } -> "예약 가능한 알람을 켰어요. 날짜가 지난 알람은 그대로 뒀어요."
                        enabled -> "그룹의 알람을 모두 켰어요."
                        else -> "그룹의 알람을 모두 껐어요."
                    }
                }.getOrDefault("그룹은 저장했어요. 알람 예약을 다시 확인해 주세요.")
                wake.refresh()
            }
            AlertDialog(onDismissRequest = { activeGroup = null }, title = { Text(group) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (members.isEmpty()) Text("이 그룹에 알람이 없어요.")
                    OutlinedButton(onClick = { setGroup(true) }, enabled = members.any { !it.enabled }) { Text("모두 켜기") }
                    OutlinedButton(onClick = { setGroup(false) }, enabled = members.any { it.enabled }) { Text("모두 끄기") }
                    status.takeIf(String::isNotBlank)?.let { Text(it) }
                    members.forEach { AlarmRow(it) }
                    Button(enabled = current.size < 32, onClick = { newInGroup = group; editing = "" }) { Text("그룹에 알람 추가") }
                }
            }, confirmButton = { TextButton(onClick = { activeGroup = null }) { Text("닫기") } })
        }
    }
    if (status.isNotBlank()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    editing?.let { id ->
        val localTime = Instant.ofEpochMilli(wake.now).atZone(wake.zone).plusMinutes(10)
        val newId = remember(id) { UUID.randomUUID().toString() }
        val alarm = if (id.isEmpty()) WakeAlarm(newId, "기상 알람", localTime.hour, localTime.minute, group = newInGroup.orEmpty())
        else current?.firstOrNull { it.id == id }
        if (alarm != null) WakeAlarmEditor(alarm, wake, current.orEmpty().map { it.group }.filter(String::isNotBlank).distinct(), ::save, {
            if (runCatching { ExtraWakeScheduler.remove(context, id); store.remove(id) }.isSuccess) {
                rows = store.alarms()
                editing = null
                status = "알람을 삭제했어요."
                wake.refresh()
            } else status = "알람을 삭제하지 못했어요. 다시 확인해 주세요."
        }.takeIf { id.isNotEmpty() }, onClose = { editing = null }, onExactAlarmPermission = onExactAlarmPermission,
            isNew = id.isEmpty(), status = status)
    }
}

@Composable
private fun WakeListRow(
    alarm: WakeAlarm, next: Long?, delayed: WakeDelay?, wake: WakeReadback, onEdit: () -> Unit,
    onToggle: ((Boolean) -> Unit)?, onSkip: (() -> Unit)?,
) {
    val context = LocalContext.current
    MiruGlassPanel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("%02d:%02d".format(alarm.hour, alarm.minute), style = MaterialTheme.typography.headlineSmall)
                    Text(alarm.name)
                }
                if (onToggle != null) Switch(alarm.enabled, onToggle,
                    modifier = Modifier.semantics { contentDescription = "${alarm.name} 켜기" })
            }
            Text(dayLabel(alarm), style = MaterialTheme.typography.bodyMedium)
            val earliest = listOfNotNull(next, delayed?.at).minOrNull()
            Text(when {
                !alarm.enabled -> "꺼짐"
                earliest == null -> "남은 회차 없음"
                !wake.canSchedule -> "알람 권한 필요"
                wake.systemAlarm?.at == earliest && wake.systemAlarm.owner == context.packageName &&
                    wake.systemAlarm.id == alarm.id ->
                    "Android 다음 예약 · ${formatWake(earliest, wake.zone)}"
                else -> "다음 예정 · ${formatWake(earliest, wake.zone)}"
            }, style = MaterialTheme.typography.bodyMedium)
            if (delayed != null) Text("미루기 · ${formatWake(delayed.at, wake.zone)}")
            if (alarm.skip != null) Text("${alarm.skip} 회차 건너뜀")
            if (alarm.id == PRIMARY_WAKE) Text("WiZ 일출 연결")
            MiruAction(onClick = onEdit) { Text("알람 편집") }
            if (onSkip != null && alarm.enabled && (next != null || alarm.skip != null))
                TextButton(onClick = onSkip) { Text(if (alarm.skip == null) "다음 한 번 건너뛰기" else "건너뛰기 취소") }
    }
}

@Composable
private fun WakeAlarmEditor(
    initial: WakeAlarm, wake: WakeReadback, groups: List<String>, onSave: (WakeAlarm) -> Unit,
    onDelete: (() -> Unit)?, onClose: () -> Unit, onExactAlarmPermission: () -> Unit,
    isNew: Boolean, status: String,
) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var group by rememberSaveable { mutableStateOf(initial.group) }
    var hour by rememberSaveable { mutableIntStateOf(initial.hour) }
    var minute by rememberSaveable { mutableIntStateOf(initial.minute) }
    var days by rememberSaveable { mutableIntStateOf(initial.days) }
    var date by rememberSaveable { mutableStateOf(initial.date?.toString()) }
    var enabled by rememberSaveable { mutableStateOf(initial.enabled) }
    var behavior by rememberSaveable { mutableStateOf(initial.behavior) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var showBehavior by rememberSaveable { mutableStateOf(false) }
    var showGroup by rememberSaveable { mutableStateOf(false) }
    val draft = initial.copy(name = name.trim(), hour = hour, minute = minute, days = days,
        date = date?.let(LocalDate::parse), enabled = enabled, behavior = behavior, group = group.trim())
    val nowDate = Instant.ofEpochMilli(wake.now).atZone(wake.zone).toLocalDate()
    AlertDialog(onDismissRequest = onClose, title = { Text(if (isNew) "알람 추가" else "알람 편집") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                TimePickerDialog(context, { _, h, m -> hour = h; minute = m }, hour, minute, true).show()
            }) { Text("시각 %02d:%02d 변경".format(hour, minute)) }
            MiruTextField(name, { name = it.take(40) }, "알람 이름")
            WakeOption("반복", if (date == null) "요일 반복" else "한 번",
                listOf("요일 반복", "한 번"), { it }) {
                date = if (it == "한 번") nowDate.toString() else null
            }
            if (date == null) WakeDayPicker(days) { days = it } else {
                TextButton(onClick = {
                    val value = date?.let(LocalDate::parse) ?: nowDate
                    DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d).toString() },
                        value.year, value.monthValue - 1, value.dayOfMonth).show()
                }) { Text("${date.orEmpty()} 날짜 변경") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("알람 켜기", Modifier.weight(1f))
                Switch(enabled, { enabled = it }, modifier = Modifier.semantics { contentDescription = "알람 켜기" })
            }
            val scheduled = draft.nextAt(wake.now, wake.zone)
            if (enabled) Text(scheduled?.let { "다음 예정 · ${formatWake(it, wake.zone)}" } ?: "미래 날짜나 시각을 선택해 주세요.")
            if (enabled && !wake.canSchedule) {
                Text("설정을 저장할 수 있어요. 지정한 시각에 울리려면 알람 권한을 허용해 주세요.")
                TextButton(onClick = onExactAlarmPermission) { Text("알람 권한 열기") }
            }
            OutlinedButton(onClick = { showBehavior = !showBehavior }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showBehavior) "소리·진동 접기" else "${behavior.tone.label} · 소리·진동 설정")
            }
            if (showBehavior) WakeBehaviorEditor(behavior) { behavior = it }
            OutlinedButton(onClick = { showGroup = !showGroup }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showGroup) "그룹 접기" else group.ifBlank { "그룹 설정" })
            }
            if (showGroup) {
                MiruTextField(group, { group = it.take(28) }, "그룹 이름 · 선택")
                if (groups.isNotEmpty()) WakeOption("기존 그룹", group.takeIf { it in groups }.orEmpty(),
                    listOf("") + groups, { it.ifBlank { "그룹 없음" } }) { group = it }
                Text("같은 그룹의 알람을 한꺼번에 켜거나 끌 수 있어요.", style = MaterialTheme.typography.bodySmall)
            }
            if (onDelete != null) TextButton(onClick = { confirmDelete = true }) { Text("이 알람 삭제") }
            if (status.isNotBlank()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }, confirmButton = {
        TextButton(enabled = name.isNotBlank() && (!enabled || draft.nextAt(wake.now, wake.zone) != null),
            onClick = { onSave(draft) }) { Text("저장") }
    }, dismissButton = { TextButton(onClick = onClose) { Text("취소") } })
    if (confirmDelete && onDelete != null) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("알람을 삭제할까요?") }, confirmButton = {
            TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("삭제") }
        }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WakeDayPicker(days: Int, onChange: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        wakeDayLabels.forEachIndexed { index, short ->
            val mark = 1 shl index
            FilterChip(selected = days and mark != 0, onClick = {
                val changed = days xor mark
                if (changed != 0) onChange(changed)
            }, label = { Text(short) }, modifier = Modifier.semantics { contentDescription = wakeDayFullLabels[index] })
        }
    }
}

@Composable
internal fun <T> WakeOption(
    title: String, selected: T, options: List<T>, label: (T) -> String,
    enabled: Boolean = true, onChange: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Box {
            MiruAction(onClick = { expanded = true }, enabled = enabled) { Text(label(selected)) }
            DropdownMenu(expanded && enabled, { expanded = false }) {
                for (option in options) DropdownMenuItem(text = { Text(label(option)) }, onClick = {
                    expanded = false
                    onChange(option)
                })
            }
        }
    }
}

@Composable
internal fun WakeBehaviorEditor(behavior: WakeBehavior, onChange: (WakeBehavior) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var sound by remember { mutableStateOf<MediaPlayer?>(null) }
    var stopJob by remember { mutableStateOf<Job?>(null) }
    var feedback by remember { mutableStateOf("") }
    fun stop() {
        stopJob?.cancel()
        sound?.release()
        sound = null
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) stop() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); stop() }
    }
    HorizontalDivider()
    WakeOption("알람 등급", behavior.level, WakeLevel.entries, WakeLevel::label) {
        onChange(behavior.copy(level = it, fade = it.fadeSeconds,
            vibration = if (it.vibration) WakeVibration.STRONG else WakeVibration.OFF))
    }
    WakeOption("알람음", behavior.tone, WakeTone.entries, WakeTone::label) { stop(); onChange(behavior.copy(tone = it)) }
    TextButton(onClick = {
        if (sound != null) stop() else try {
            feedback = ""
            val player = wakePlayer(context, behavior.tone, loop = true) { candidate ->
                if (sound === candidate) {
                    candidate.start()
                }
            }
            sound = player
            stopJob = scope.launch { delay(2_000); stop() }
        } catch (_: Exception) { feedback = "알람음을 미리 듣지 못했어요." }
    }) { Text(if (sound == null) "알람음 2초 미리 듣기" else "미리 듣기 중지") }
    if (feedback.isNotBlank()) Text(feedback)
    WakeOption("소리 서서히 키우기", behavior.fade, listOf(0, 10, 30, 60),
        { if (it == 0) "끄기" else "${it}초" }) { onChange(behavior.copy(fade = it)) }
    WakeOption("진동", behavior.vibration, WakeVibration.entries, WakeVibration::label) {
        onChange(behavior.copy(vibration = it))
    }
    WakeOption("알람 미루기", behavior.snoozeMinutes, listOf(0, 3, 5, 10, 15, 20),
        { if (it == 0) "끄기" else "${it}분" }) {
        onChange(behavior.copy(snoozeMinutes = it, snoozeLimit = if (it == 0) 0 else behavior.snoozeLimit.coerceAtLeast(1)))
    }
    if (behavior.snoozeMinutes > 0) WakeOption("미루기 횟수", behavior.snoozeLimit, (1..5).toList(), { "${it}회" }) {
        onChange(behavior.copy(snoozeLimit = it))
    }
    WakeOption("산수 미션", behavior.math, (0..3).toList(), { if (it == 0) "사용 안 함" else "${it}문제" }) {
        onChange(behavior.copy(math = it))
    }
}

@Composable
internal fun WakeTools(wake: WakeReadback, exact: () -> Unit, notifications: () -> Unit,
    bulbAddress: String, lightStatus: String?) {
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    if (dialog == "ready") WakeReadiness(wake, exact, notifications, bulbAddress, lightStatus) { dialog = null }
    if (dialog == "report") WeeklyWakeReport { dialog = null }
    Text("알람 점검과 기록", style = MaterialTheme.typography.titleLarge)
    MiruAction(onClick = { dialog = "ready" }) { Text("알람 권한·소리 점검") }
    MiruAction(onClick = { dialog = "report" }) { Text("주간 기상 기록") }
}

@Composable
private fun WakeReadiness(wake: WakeReadback, exact: () -> Unit, notifications: () -> Unit,
    bulbAddress: String, lightStatus: String?, close: () -> Unit) {
    val context = LocalContext.current
    val audio = context.getSystemService(AudioManager::class.java)
    val manager = context.getSystemService(NotificationManager::class.java)
    val energy = context.getSystemService(PowerManager::class.java)
    val policy = manager.currentInterruptionFilter
    val battery = energy.isIgnoringBatteryOptimizations(context.packageName)
    val fullScreen = Build.VERSION.SDK_INT < 34 || manager.canUseFullScreenIntent()
    val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val external = outputs.any {
        it.type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET) ||
            Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }
    val alarmChannelBlocked = manager.getNotificationChannel(SunriseService.CHANNEL_ALARM)?.importance == NotificationManager.IMPORTANCE_NONE
    fun open(action: String, packageUri: Boolean = false) {
        val intent = Intent(action, if (packageUri) "package:${context.packageName}".toUri() else null)
        try { context.startActivity(intent) }
        catch (_: android.content.ActivityNotFoundException) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("알람 권한·소리 점검") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("다음 Android 알람 · " + (wake.systemAlarm?.let { formatWake(it.at, wake.zone) } ?: "없음"))
            Text("WiZ 일출 · " + when {
                bulbAddress.isBlank() -> "전구 연결 설정 필요"
                lightStatus != null -> lightStatus
                else -> "다음 기상 카드에서 전구 연결을 확인할 수 있어요."
            })
            Text("정해진 시각에 울리기 · ${if (wake.canSchedule) "허용됨" else "권한 필요"}")
            if (!wake.canSchedule) TextButton(onClick = exact) { Text("알람 권한 열기") }
            Text("기상 알림 · ${if (wake.notificationsEnabled && !alarmChannelBlocked) "켜짐" else "꺼짐"}")
            if (!wake.notificationsEnabled) TextButton(onClick = notifications) { Text("알림 허용") }
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text("알림 분류 설정 열기") }
            Text("잠금 화면 알람 · ${if (fullScreen) "허용됨" else "허용해야 해요"}")
            if (!fullScreen) TextButton(onClick = {
                open(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, true)
            }) { Text("잠금 화면 알람 설정 열기") }
            Text("알람 볼륨 ${audio.getStreamVolume(AudioManager.STREAM_ALARM)} / ${audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)}")
            if (!wake.alarmAudible) Text("알람이 음소거되어 있거나 볼륨이 0이에요.")
            Text(if (external) "외부 오디오 기기가 연결돼 있어요. 실제 출력은 미리 듣기로 확인해 주세요."
                else "외부 오디오 기기 연결이 감지되지 않았어요.")
            TextButton(onClick = { open(Settings.ACTION_SOUND_SETTINGS) }) { Text("시스템 소리·출력 설정") }
            Text(when (policy) {
                NotificationManager.INTERRUPTION_FILTER_ALL -> "방해 금지 · 꺼짐"
                NotificationManager.INTERRUPTION_FILTER_ALARMS -> "방해 금지 · 알람 허용"
                NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> "방해 금지 · 확인할 수 없음"
                else -> "방해 금지 · 알람 허용 여부를 확인해 주세요."
            })
            TextButton(onClick = { open("android.settings.ZEN_MODE_SETTINGS") }) { Text("방해 금지 설정") }
            Text("배터리 최적화 · ${if (battery) "미루 제외됨" else "기기 기본 적용"}")
            TextButton(onClick = { open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }) { Text("배터리 최적화 설정") }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("닫기") } })
}
@Composable
private fun WeeklyWakeReport(close: () -> Unit) {
    val context = LocalContext.current
    var week by rememberSaveable { mutableIntStateOf(0) }
    val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(week.toLong())
    val records = runCatching { WakeAlarmStore(context).records() }.getOrNull()
    val sunrise = runCatching { SunriseOutcomeStore(context).latest() }
    val rows = records?.forWakeWeek(monday).orEmpty()
    val complete = rows.filter { it.finishedAt != null }
    AlertDialog(onDismissRequest = close, title = { Text("주간 기상 기록") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("$monday ~ ${monday.plusDays(6)}")
            Row {
                TextButton(onClick = { week-- }) { Text("지난 주") }
                TextButton(enabled = week < 0, onClick = { week++ }) { Text("다음 주") }
            }
            if (week == 0) {
                Text("최근 일출 조명", style = MaterialTheme.typography.titleMedium)
                val outcome = sunrise.getOrNull()
                if (outcome != null) {
                    Text(formatWake(outcome.observedAt, ZoneId.systemDefault()))
                    Text(outcome.result.label)
                } else {
                    Text(if (sunrise.isFailure) "일출 기록을 읽지 못했어요." else "저장된 일출 결과가 아직 없어요.")
                }
            }
            if (records == null) Text("기상 기록을 열지 못했어요.")
            else if (rows.isEmpty()) Text("이번 주에 기록된 기상 알람이 없어요.")
            else {
                Text("Android가 전달한 알람 ${rows.size}건")
                Text("사용자가 종료한 알람 ${complete.size}건")
                if (complete.isNotEmpty()) {
                    val minutes = complete.map { ((checkNotNull(it.finishedAt) - it.at).coerceAtLeast(0)) / 60000.0 }.average()
                    Text("종료까지 평균 %.1f분".format(minutes))
                }
                repeat(7) { index ->
                    val date = monday.plusDays(index.toLong())
                    val day = rows.filter { it.day == date }
                    Text("${wakeDayFullLabels[index]} ${date.dayOfMonth}일 · 수신 ${day.size}건 · 종료 ${day.count { it.finishedAt != null }}건")
                    if (day.isNotEmpty()) {
                        val formatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                        val endTimes = day.mapNotNull { it.finishedAt }.map {
                            formatter.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
                        }
                        if (endTimes.isNotEmpty()) Text("종료 시각 ${endTimes.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("닫기") } })
}
