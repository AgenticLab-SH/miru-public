package com.mysunrise.mobile

import android.Manifest
import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {
    companion object { internal const val OPEN_WAKE = "com.mysunrise.mobile.OPEN_WAKE" }
    private var reminderScheduleId by mutableStateOf<String?>(null)
    private var openWake by mutableStateOf(false)

    private val askNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* user choice is respected; notification status appears in system settings */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readReminder(intent)
        else reminderScheduleId = savedInstanceState.getString("pendingReminder")
        openWake = savedInstanceState?.getBoolean("openWake") ?: (intent.action == OPEN_WAKE)
        setContent {
            var theme by remember { mutableStateOf(readMiruTheme(this)) }
            MiruTheme(theme) {
                RoutineHome(reminderScheduleId, onReminderHandled = { reminderScheduleId = null },
                    openWake = openWake, onWakeOpened = { openWake = false },
                    theme = theme, onTheme = {
                        miruAppearance(this).edit().putString("theme", it.name).apply()
                        theme = it
                    }) { lighting, editWake, onWakeEditorOpened, openLighting, openWakeSettings ->
                    SunriseScreen(
                        lighting = lighting, openLighting = openLighting, openWakeSettings = openWakeSettings,
                        editWake = editWake, onWakeEditorOpened = onWakeEditorOpened,
                        onNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onExactAlarmPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                val settings = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
                                try {
                                    startActivity(settings)
                                } catch (_: android.content.ActivityNotFoundException) {
                                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.data))
                                }
                            }
                        },
                        onPreview = { config ->
                            ContextCompat.startForegroundService(
                                this, Intent(this, SunriseService::class.java).setAction(SunriseService.PREVIEW)
                                    .putExtra(SunriseService.EXTRA_PREVIEW, config)
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readReminder(intent)
        if (intent.action == OPEN_WAKE) openWake = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingReminder", reminderScheduleId)
        outState.putBoolean("openWake", openWake)
    }

    private fun readReminder(intent: Intent) {
        val uri = intent.data ?: return
        if (intent.action == ScheduleReminder.OPEN_SCHEDULE && uri.scheme == "miru-schedule" && uri.authority == "reminder") {
            reminderScheduleId = uri.pathSegments.singleOrNull()
        }
    }

    override fun onResume() {
        super.onResume()
        if (AlarmScheduler.canSchedule(this) && ConfigStore.load(this).enabled) {
            try { AlarmScheduler.schedule(this) } catch (_: Exception) {}
        }
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { ExtraWakeScheduler.refresh(this@MainActivity) }
            runCatching { ScheduleReminder.refresh(this@MainActivity) }
            runCatching { LightPlanAlarm.schedule(this@MainActivity) }
        }
    }
}

@Composable
private fun SunriseScreen(
    lighting: Boolean,
    editWake: Boolean,
    onWakeEditorOpened: () -> Unit,
    openLighting: () -> Unit,
    openWakeSettings: () -> Unit,
    onNotifications: () -> Unit,
    onExactAlarmPermission: () -> Unit,
    onPreview: (SunriseConfig) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val wizClient = remember(context) { WizClient(context) }
    val wizKeys = remember(context) { WizKeyStore(context.applicationContext) }
    var saved by remember(context) { mutableStateOf(ConfigStore.load(context)) }
    var cfg by rememberSaveable { mutableStateOf(saved) }
    var editingWake by rememberSaveable { mutableStateOf(false) }
    var showWakeOptions by rememberSaveable { mutableStateOf(false) }
    var wakeStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var wakeLightStatus by remember { mutableStateOf<String?>(null) }
    // Connection readback, light commands and settings saves are different results.
    var status by remember { mutableStateOf("") }
    var connectionStatus by rememberSaveable { mutableStateOf("") }
    var draftReadStatus by remember { mutableStateOf("") }
    var draftCommandStatus by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var hasWizKey by remember { mutableStateOf(wizKeys.hasKey()) }
    val importWizKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { wizKeys.importHomeFile(uri) }
                    hasWizKey = true
                    wakeLightStatus = null
                    status = ""
                    draftReadStatus = ""
                    draftCommandStatus = ""
                    connectionStatus = "WiZ 연결 파일을 이 휴대폰에 저장했어요."
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { connectionStatus = "WiZ 연결 파일을 읽지 못했어요. WiZ에서 내보낸 파일을 선택해 주세요." }
                finally { busy = false }
            }
        }
    }
    var manualBrightness by rememberSaveable { mutableIntStateOf(30) }
    var lightPage by rememberSaveable { mutableStateOf<LightPlanPage?>(null) }
    var lightDetails by rememberSaveable { mutableStateOf(false) }
    var sunriseStatus by rememberSaveable { mutableStateOf("") }
    var manualKelvin by rememberSaveable { mutableIntStateOf(2700) }
    var showGptLight by rememberSaveable { mutableStateOf(false) }
    var gptLightFailed by rememberSaveable { mutableStateOf(false) }
    val wake = rememberWakeReadback(context)
    val wakeCard = remember { BringIntoViewRequester() }
    val bulbSettings = remember { BringIntoViewRequester() }
    fun openBulbSettings() {
        lightPage = null
        lightDetails = true
        scope.launch { bulbSettings.bringIntoView() }
    }
    fun editPrimary() {
        if (!editingWake) showWakeOptions = false
        editingWake = true
        wakeStatus = null
        scope.launch { wakeCard.bringIntoView() }
    }
    LaunchedEffect(lighting, editWake) {
        if (!lighting && editWake) {
            editPrimary()
            onWakeEditorOpened()
        }
    }
    val next = if (saved.enabled) wakeTimes(saved, wake.now, wake.zone) else null
    val reservation = wakeReservation(next, wake.canSchedule, wake.systemAlarm, context.packageName)
    val isLightRamping by SunriseService.isLightRamping.collectAsState()
    fun checkRegisteredBulb() {
        val address = saved.bulbIp
        if (busy || address.isBlank()) return
        busy = true
        wakeLightStatus = "전구 응답을 확인하는 중이에요."
        scope.launch {
            try {
                val result = wizConnectionReadback(wizClient.getState(address).opt("state"))
                if (saved.bulbIp == address) wakeLightStatus = result
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (saved.bulbIp == address) wakeLightStatus =
                    "연결 확인 불가. " + (e.message ?: "전구 전원과 같은 Wi-Fi 연결을 확인해 주세요.")
            } finally {
                busy = false
            }
        }
    }
    fun saveSettings(updated: SunriseConfig, success: String, showResult: (String) -> Unit): Boolean {
        if (saved.bulbIp != updated.bulbIp) {
            wakeLightStatus = null
            status = ""
            draftReadStatus = ""
            draftCommandStatus = ""
        }
        val changedAlarm = saved.asWakeAlarm() != updated.asWakeAlarm()
        if (saved.hour != updated.hour || saved.minute != updated.minute || saved.durationMinutes != updated.durationMinutes) {
            val changed = runCatching { syncSleepLightEnd(context, updated) }
            if (changed.isFailure) {
                showResult(changed.exceptionOrNull()?.message ?: "취침 조명 시간표를 확인해 주세요.")
                return false
            }
        }
        ConfigStore.save(context, updated)
        runCatching { LightPlanAlarm.schedule(context) }
        if (changedAlarm) runCatching { ExtraWakeScheduler.cancelDelay(context, PRIMARY_WAKE) }
        saved = ConfigStore.load(context)
        val message = if (saved.enabled && !AlarmScheduler.canSchedule(context)) {
            "설정을 저장했어요. 알람 권한을 허용하면 예약할 수 있어요."
        } else {
            try {
                AlarmScheduler.schedule(context, allowLateSunrise = true)
                success
            } catch (_: Exception) {
                "설정을 저장했어요. 예약을 다시 시도해 주세요."
            }
        }
        wake.refresh()
        showResult(message)
        return true
    }
    fun updatePrimary(updated: SunriseConfig, success: String) {
        ConfigStore.save(context, updated)
        saved = updated
        cfg = cfg.copy(skipWake = updated.skipWake, enabled = updated.enabled)
        wakeStatus = runCatching { ExtraWakeScheduler.cancelDelay(context, PRIMARY_WAKE); AlarmScheduler.schedule(context, allowLateSunrise = true) }
            .fold({ success },
                { "설정은 저장했어요. Android 예약을 다시 확인해 주세요." })
        wake.refresh()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().background(miruBackdrop()), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!lighting) {
            Text("알람", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            MiruGlassPanel(modifier = Modifier.bringIntoViewRequester(wakeCard)) {
                    Text("다음 기상", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(next?.let { formatWake(it.ringAt, wake.zone) } ?: "기상 알람 꺼짐",
                        style = MaterialTheme.typography.headlineMedium)
                    Text(when (reservation) {
                        WakeReservation.OFF -> "기상 시간을 정하고 알람을 켜면 예약할 수 있어요."
                        WakeReservation.PERMISSION_REQUIRED -> "휴대폰에서 미루의 알람 예약을 허용해 주세요."
                        WakeReservation.CONFIRMED -> "휴대폰에 소리 알람이 예약됐어요."
                        WakeReservation.OTHER_ALARM_FIRST -> "다른 알람이 먼저 표시돼 기본 기상 예약을 아직 확인할 수 없어요."
                        WakeReservation.UNCONFIRMED -> "휴대폰에서 미루의 기본 기상 예약을 확인하지 못했어요."
                    }, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium)
                    if (!editingWake) {
                        when (reservation) {
                            WakeReservation.PERMISSION_REQUIRED -> {
                                Button(onClick = onExactAlarmPermission, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("알람 권한 열기")
                                }
                                TextButton(onClick = ::editPrimary) { Text("기상 알람 변경") }
                            }
                            WakeReservation.OTHER_ALARM_FIRST -> {
                                Button(onClick = { wakeStatus = null; wake.refresh() },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                    Text("예약 상태 다시 확인")
                                }
                            }
                            WakeReservation.UNCONFIRMED -> {
                                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                                    wakeStatus = runCatching {
                                        val current = ConfigStore.load(context)
                                        val expected = if (current.enabled) wakeTimes(current, System.currentTimeMillis(), ZoneId.systemDefault()) else null
                                        val latest = wakeReservation(expected, AlarmScheduler.canSchedule(context),
                                            AlarmScheduler.systemNext(context), context.packageName)
                                        retryUnconfirmedWake(latest) { AlarmScheduler.schedule(context) }
                                    }.fold(
                                        { requested -> if (requested) "다시 예약을 요청했어요. 위 상태를 확인해 주세요." else null },
                                        { "예약 요청을 마치지 못했어요. 위 상태를 확인해 주세요." },
                                    )
                                    wake.refresh()
                                }) { Text("같은 설정으로 다시 예약") }
                                TextButton(onClick = ::editPrimary, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("기상 알람 변경")
                                }
                            }
                            else -> Button(onClick = ::editPrimary, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(if (next == null) "기상 알람 설정" else "기상 알람 변경")
                            }
                        }
                    }
                    if (next != null && !editingWake) {
                        Text(when {
                            saved.bulbIp.isBlank() -> "일출 조명 · 전구 연결 설정 필요"
                            next.sunriseAt > wake.now -> "일출 시작 · ${formatWake(next.sunriseAt, wake.zone)} · ${saved.durationMinutes}분"
                            isLightRamping && AlarmScheduler.lastSunriseRing(context) == next.ringAt -> "일출 조명이 실행 중이에요."
                            AlarmScheduler.lastSunriseRing(context) == next.ringAt -> "오늘 일출 조명을 이미 시작했어요."
                            AlarmScheduler.lateSunriseRing(context) == next.ringAt -> "남은 시간 동안 일출 조명을 시작하도록 예약했어요."
                            else -> "일출 예정 시각 ${formatWake(next.sunriseAt, wake.zone)}이 지났어요. 아래에서 남은 시간 동안 시작할 수 있어요."
                        }, style = MaterialTheme.typography.bodyMedium)
                        if (saved.bulbIp.isNotBlank() && wake.canSchedule && !isLightRamping && next.sunriseAt <= wake.now &&
                            AlarmScheduler.lastSunriseRing(context) != next.ringAt && AlarmScheduler.lateSunriseRing(context) != next.ringAt) {
                            MiruAction(onClick = {
                                wakeStatus = runCatching { AlarmScheduler.schedule(context, allowLateSunrise = true) }
                                    .fold({ "남은 시간에 맞춰 일출 조명을 요청했어요." }, { "일출을 시작하지 못했어요. 알람 권한을 확인해 주세요." })
                                wake.refresh()
                            }) { Text("남은 시간 동안 일출 시작") }
                        }
                        if (saved.bulbIp.isNotBlank()) {
                            wakeLightStatus?.let { Text("일출 전구 · $it", Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                            TextButton(onClick = openLighting, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("조명에서 전구 연결 확인")
                            }
                        } else {
                            TextButton(onClick = openLighting, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("WiZ 연결하기")
                            }
                        }
                        if (!wake.alarmAudible) {
                            Text("시스템 알람 볼륨을 확인해 주세요.", style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = {
                                context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
                            }) { Text("소리 설정 열기") }
                        }
                        if (!wake.notificationsEnabled) {
                            Text("알림이 꺼져 있어 잠금 화면에서 알람을 조작하기 어려울 수 있어요.",
                                style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = {
                                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                                        context, Manifest.permission.POST_NOTIFICATIONS,
                                    ) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                    onNotifications()
                                } else {
                                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                                }
                            }) { Text("알림 권한 확인") }
                        }
                    }
                    if (editingWake) {
                        HorizontalDivider()
                        MiruTextField(cfg.wakeName, { cfg = cfg.copy(wakeName = it.take(40)) }, "알람 이름")
                        OutlinedButton(onClick = {
                            TimePickerDialog(context, { _, h, m -> cfg = cfg.copy(hour = h, minute = m) },
                                cfg.hour, cfg.minute, true).show()
                        }) { Text("기상 시각 ${"%02d:%02d".format(cfg.hour, cfg.minute)} 변경") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("기상 알람 켜기", Modifier.weight(1f))
                            Switch(cfg.enabled, onCheckedChange = { cfg = cfg.copy(enabled = it) },
                                modifier = Modifier.semantics { contentDescription = "기상 알람 켜기" })
                        }
                        Text("반복 요일")
                        WakeDayPicker(cfg.asWakeAlarm().days) { cfg = cfg.copy(wakeDays = it, weekdaysOnly = it == WEEKDAYS) }
                        if (cfg.enabled) {
                            val proposed = wakeTimes(cfg, wake.now, wake.zone)
                            Text("저장 후 소리 알람 예정 · ${formatWake(proposed.ringAt, wake.zone)}",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedButton(onClick = { showWakeOptions = !showWakeOptions }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (showWakeOptions) "소리·진동·일출 설정 접기" else "소리·진동·일출 설정 열기")
                        }
                        if (showWakeOptions) {
                            Text("일출 조명 · 기상 ${cfg.durationMinutes}분 전", style = MaterialTheme.typography.labelLarge)
                            Text("조명을 몇 분에 걸쳐 밝힐지 정해요.", style = MaterialTheme.typography.bodySmall)
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (minutes in listOf(30, 50)) {
                                    FilterChip(selected = cfg.durationMinutes == minutes,
                                        onClick = { cfg = cfg.copy(durationMinutes = minutes) },
                                        label = { Text("${minutes}분") })
                                }
                            }
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MiruAction(enabled = cfg.durationMinutes > 5, onClick = {
                                    cfg = cfg.copy(durationMinutes = (cfg.durationMinutes - 5).coerceAtLeast(5))
                                }) { Text("5분 줄이기") }
                                MiruAction(enabled = cfg.durationMinutes < 60, onClick = {
                                    cfg = cfg.copy(durationMinutes = (cfg.durationMinutes + 5).coerceAtMost(60))
                                }) { Text("5분 늘리기") }
                            }
                            Slider(cfg.durationMinutes.toFloat(), { cfg = cfg.copy(durationMinutes = it.toInt().coerceIn(5, 60)) },
                                modifier = Modifier.semantics { contentDescription = "일출 조명 길이" }, valueRange = 5f..60f)
                            if (cfg.enabled && cfg.bulbIp.isNotBlank()) {
                                val proposed = wakeTimes(cfg, wake.now, wake.zone)
                                Text(if (proposed.sunriseAt <= wake.now) "저장하면 가능한 남은 시간 동안 일출 조명을 시작해요."
                                    else "저장 후 일출 시작 · ${formatWake(proposed.sunriseAt, wake.zone)}")
                            }
                            WakeBehaviorEditor(cfg.wakeBehavior) { cfg = cfg.copy(wakeBehavior = it) }
                            PriorityWakeSettings(cfg, onChange = { cfg = it }, onExactAlarmPermission = onExactAlarmPermission,
                                onNotifications = onNotifications)
                        }
                        Button(onClick = {
                            if (saveSettings(saved.withWakeSettings(cfg), "기상 알람 설정을 저장했어요.") { wakeStatus = it }) {
                                editingWake = false
                            }
                        }, enabled = !busy && cfg.wakeName.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()) { Text("기상 알람 설정 저장") }
                        TextButton(onClick = {
                            cfg = cfg.withWakeSettings(saved)
                            editingWake = false
                            wakeStatus = null
                        }) { Text("편집 취소") }
                    }
                    wakeStatus?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
            WakeAlarmList(saved.asWakeAlarm(), wake, onPrimaryEdit = ::editPrimary,
                onPrimaryToggle = { enabled ->
                    updatePrimary(saved.copy(enabled = enabled), if (enabled) "기상 알람을 켰어요." else "기상 알람을 껐어요.")
                },
                onPrimarySkip = { date ->
                    updatePrimary(saved.copy(skipWake = date),
                        if (date == null) "건너뛰기를 취소했어요." else "다음 기상 한 번을 건너뛰어요.")
                }, onExactAlarmPermission = onExactAlarmPermission)
            MiruGlassPanel {
                WakeTools(wake, onExactAlarmPermission, onNotifications,
                    saved.bulbIp, wakeLightStatus)
                MiruAction(onClick = openLighting) { Text("조명 설정으로 이동") }
            }
            } else {
            Text("조명", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            lightPage?.let { page ->
                key(page) {
                    LightPlanDialog(page, onClose = { lightPage = null }, onExactAlarmPermission,
                        onOpenConnection = ::openBulbSettings, onOpenSchedule = { lightPage = LightPlanPage.SCHEDULE }) { updated ->
                        updatePrimary(updated, "취침·기상 시간을 저장했어요.")
                        cfg = updated
                    }
                }
            }

            if (saved.bulbIp.isNotBlank()) MiruGlassPanel {
                Text("WiZ 연결 상태", style = MaterialTheme.typography.titleMedium)
                Text(wakeLightStatus ?: "전구 등록됨 · 연결 확인 전",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Text("전구 연결과 소리 알람은 별개예요.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = !busy, onClick = ::checkRegisteredBulb,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("전구 연결 확인") }
                TextButton(enabled = !busy, onClick = ::openBulbSettings,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("연결 설정") }
            }

            if (saved.bulbIp.isNotBlank()) MiruGlassPanel {
            Text("지금 조명 조절", style = MaterialTheme.typography.titleMedium)
            Text("밝기 $manualBrightness%", style = MaterialTheme.typography.labelLarge)
            Slider(value = manualBrightness.toFloat(), onValueChange = { manualBrightness = it.toInt() },
                enabled = !busy, valueRange = 10f..100f, steps = 17)
            val lightTone = when {
                manualKelvin <= 3000 -> "따뜻한 빛"
                manualKelvin <= 4500 -> "중간 빛"
                else -> "차가운 빛"
            }
            Text("빛 색 · $lightTone ($manualKelvin K)", style = MaterialTheme.typography.labelLarge)
            Slider(value = manualKelvin.toFloat(), onValueChange = { manualKelvin = it.toInt() },
                enabled = !busy, valueRange = 2200f..6500f, steps = 42)
            Button(
                enabled = !busy && saved.bulbIp.isNotBlank(),
                onClick = {
                    busy = true
                    val ip = saved.bulbIp
                    val brightness = manualBrightness
                    val kelvin = manualKelvin
                    wakeLightStatus = null
                    status = "밝기와 빛 색을 적용하는 중이에요."
                    scope.launch {
                        try {
                            val applied = wizClient.fadeWhiteLight(ip, brightness, kelvin, saved.fadeShape)
                            status = "적용 확인 · 밝기 $applied%, 빛 색 $kelvin K"
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            status = "조명 적용 확인 불가. " + (e.message ?: "전구 연결을 확인해 주세요.")
                        } finally {
                            busy = false
                        }
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("밝기와 빛 색 적용") }
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                val address = saved.bulbIp
                wakeLightStatus = null
                status = "전구 끄기를 확인하는 중이에요."
                scope.launch {
                    try { wizClient.switchOff(address); status = "전구 꺼짐 확인" }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) {
                        status = "꺼짐 확인 불가. " + (e.message ?: "전구 연결을 확인해 주세요.")
                    }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("조명 끄기") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status.isNotBlank()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }

            if (showGptLight) {
                GptDraftDialog(
                    title = "ChatGPT 조명 제안",
                    sharedInfo = "입력한 요청만 복사해요. 전구 주소와 연결 정보는 전송하지 않아요.",
                    promptFor = { request ->
                        """|조명 한 개의 제어 제안을 만들어 줘.
                           |요청: $request
                           |설명 없이 JSON 한 개만 답해. 켜기와 조정은 {"on":true,"brightness":30,"kelvin":2700}, 끄기는 {"on":false}.
                           |밝기는 10~100, 색온도는 2200~6500 정수야.
                        """.trimMargin()
                    },
                    parse = ::parseLightDraft, blockedReason = { null },
                    saveLabel = "조명 적용", saving = busy, saveFailed = gptLightFailed,
                    onClose = { showGptLight = false },
                    onApply = { draft ->
                        if (!busy) {
                            busy = true
                            val ip = saved.bulbIp
                            val shape = saved.fadeShape
                            wakeLightStatus = null
                            status = "조명 제안을 적용하는 중이에요."
                            scope.launch {
                                try {
                                    if (draft.on) wizClient.fadeWhiteLight(ip, checkNotNull(draft.brightness), checkNotNull(draft.kelvin), shape)
                                    else wizClient.switchOff(ip)
                                    status = "조명 제안 적용 확인"
                                    showGptLight = false
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) {
                                    status = "조명 제안 적용 확인 불가. " + (e.message ?: "현재 전구를 확인해 주세요.")
                                    gptLightFailed = true
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                ) { draft ->
                    Text(if (draft.on) "조명 켜기 · 밝기 ${draft.brightness}% · ${draft.kelvin} K" else "조명 끄기")
                }
            }

            val lightScheduleActions: @Composable () -> Unit = {
                MiruGlassPanel {
                    Text("시간표와 모드", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    MiruAction(onClick = { lightPage = LightPlanPage.SCHEDULE }, modifier = Modifier.fillMaxWidth()) { Text("조명 시간표") }
                    TextButton(onClick = { lightPage = LightPlanPage.SLEEP }, modifier = Modifier.heightIn(min = 48.dp)) { Text("취침·기상 조명") }
                    TextButton(onClick = { lightPage = LightPlanPage.MODES }, modifier = Modifier.heightIn(min = 48.dp)) { Text("조명 모드") }
                    if (saved.bulbIp.isNotBlank()) {
                        TextButton(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            gptLightFailed = false
                            showGptLight = true
                        }) { Text("ChatGPT 조명 제안") }
                    }
                }
            }
            if (saved.bulbIp.isNotBlank()) lightScheduleActions()

            MiruGlassPanel(modifier = Modifier.bringIntoViewRequester(bulbSettings)) {
            Text(if (saved.bulbIp.isBlank()) "WiZ 전구 연결하기" else "전구 연결",
                style = MaterialTheme.typography.titleLarge)
            if (saved.bulbIp.isNotBlank()) {
                TextButton(onClick = { lightDetails = !lightDetails }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (lightDetails) "연결과 일출 설정 접기" else "연결과 일출 설정 열기")
                }
            }
            if (lightDetails || saved.bulbIp.isBlank()) {
            if (saved.bulbIp.isBlank()) {
                Text("전구가 아직 등록되지 않았어요. 전구 없이도 소리 알람과 기존 시간표를 사용할 수 있어요.")
            }
            Text(
                "WiZ 앱에서 로컬 통신을 켜고, 휴대폰을 전구와 같은 Wi-Fi에 연결해 주세요.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            MiruTextField(cfg.bulbIp, {
                cfg = cfg.copy(bulbIp = it.trim())
                connectionStatus = ""
                draftReadStatus = ""
                draftCommandStatus = ""
            }, "전구 주소 (예: 192.168.0.42)")
            Text(if (hasWizKey) "WiZ 연결 파일 등록됨" else "WiZ에서 연결을 제한한 경우에는 WiZ 연결 파일을 불러오세요.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !busy, onClick = {
                importWizKey.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (hasWizKey) "WiZ 연결 파일 다시 불러오기" else "WiZ 연결 파일 불러오기")
            }

            OutlinedButton(
                enabled = !busy && cfg.bulbIp.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                onClick = {
                    val address = cfg.bulbIp
                    busy = true
                    draftReadStatus = "입력한 전구의 응답을 확인하는 중이에요."
                    scope.launch {
                        try {
                            val result = wizConnectionReadback(wizClient.getState(address).opt("state"))
                            if (cfg.bulbIp == address) draftReadStatus = result
                            if (saved.bulbIp == address) wakeLightStatus = result
                        } catch (failure: kotlinx.coroutines.CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            val message = "연결 확인 불가. " + (failure.message ?: "전구 전원과 같은 Wi-Fi를 확인해 주세요.")
                            if (cfg.bulbIp == address) draftReadStatus = message
                            if (saved.bulbIp == address) wakeLightStatus = message
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text("입력한 전구 연결 확인") }
            if (draftReadStatus.isNotBlank()) Text(draftReadStatus, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            OutlinedButton(
                enabled = !busy && cfg.bulbIp.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                onClick = {
                    val address = cfg.bulbIp
                    busy = true
                    draftReadStatus = ""
                    if (saved.bulbIp == address) {
                        wakeLightStatus = null
                        status = ""
                    }
                    draftCommandStatus = "켜기 시험 중이에요."
                    scope.launch {
                        try {
                            wizClient.adjustWhiteLight(address, 20, 2700)
                            if (cfg.bulbIp == address) draftCommandStatus = "켜기 시험 확인 · 밝기 20%"
                        } catch (failure: kotlinx.coroutines.CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            if (cfg.bulbIp == address) draftCommandStatus =
                                "켜기 시험 확인 불가. " + (failure.message ?: "전구 연결을 확인해 주세요.")
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text("켜기 시험") }
            if (draftCommandStatus.isNotBlank()) Text(draftCommandStatus, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Button(
                enabled = !busy && (cfg.bulbIp.isNotBlank() || saved.bulbIp.isNotBlank()),
                onClick = { saveSettings(saved.copy(bulbIp = cfg.bulbIp), "전구 설정을 저장했어요.") { connectionStatus = it } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("전구 설정 저장") }
            if (connectionStatus.isNotBlank()) Text(connectionStatus, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            }
            if (saved.bulbIp.isBlank()) lightScheduleActions()
            if (saved.bulbIp.isNotBlank() && lightDetails) MiruGlassPanel {
            HorizontalDivider()
            Text("일출 밝기와 변화", style = MaterialTheme.typography.titleMedium)
            Text("일출이 끝날 때 밝기 ${cfg.maxBrightness}%", fontWeight = FontWeight.SemiBold)
            Text("방에서 느끼는 밝기는 전구 위치와 주변 조명에 따라 달라요.", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = cfg.maxBrightness.toFloat(),
                onValueChange = { cfg = cfg.copy(maxBrightness = it.toInt().coerceIn(10, 100)) },
                valueRange = 10f..100f,
            )
            FadeSettings(config = cfg, onChange = { cfg = it })
            OutlinedButton(enabled = !busy, onClick = {
                saveSettings(saved.withFadeSettings(cfg), "일출 설정을 저장했어요.") { sunriseStatus = it }
            }) {
                Text("일출 설정 저장")
            }

            OutlinedButton(
                onClick = {
                    sunriseStatus = try {
                        onPreview(saved.withFadeSettings(cfg))
                        "45초 미리보기 뒤에 조명을 원래 상태로 돌려요."
                    } catch (e: Exception) { "미리보기 시작 실패: " + (e.message ?: "") }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("45초 일출 미리보기") }
            TextButton(onClick = {
                context.startService(Intent(context, SunriseService::class.java).setAction(SunriseService.STOP_LIGHT))
            }) { Text("실행 중인 일출 중지") }
            if (sunriseStatus.isNotBlank()) Text(sunriseStatus, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            TextButton(onClick = openWakeSettings) { Text("알람에서 기상 시각 변경") }
            }
            }
            Spacer(Modifier.height(12.dp))
        }
        }
    }
}

internal fun wizConnectionReadback(state: Any?): String = when (state) {
    true -> "마지막 응답 · 전구 켜짐"
    false -> "마지막 응답 · 전구 꺼짐"
    else -> "전구가 응답했지만 전원 상태를 확인하지 못했어요."
}

private val wakeDateFormat = DateTimeFormatter.ofPattern("M월 d일 (E) HH:mm", Locale.KOREAN)

internal fun formatWake(at: Long, zone: ZoneId): String =
    wakeDateFormat.format(Instant.ofEpochMilli(at).atZone(zone))

internal data class WakeReadback(
    val now: Long,
    val zone: ZoneId,
    val canSchedule: Boolean,
    val systemAlarm: SystemWakeAlarm?,
    val alarmAudible: Boolean,
    val notificationsEnabled: Boolean,
    val refresh: () -> Unit,
)

@Composable
internal fun rememberWakeReadback(context: Context): WakeReadback {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current = remember(context) { mutableStateOf<WakeReadback?>(null) }
    fun refresh() {
        val audio = context.getSystemService(AudioManager::class.java)
        current.value = WakeReadback(System.currentTimeMillis(), ZoneId.systemDefault(),
            AlarmScheduler.canSchedule(context), AlarmScheduler.systemNext(context),
            !audio.isStreamMute(AudioManager.STREAM_ALARM) && audio.getStreamVolume(AudioManager.STREAM_ALARM) > 0,
            androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled(), ::refresh)
    }
    val initial = current.value ?: run {
        refresh()
        checkNotNull(current.value)
    }
    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
    return initial
}
