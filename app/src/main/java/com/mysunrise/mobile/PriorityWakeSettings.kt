package com.mysunrise.mobile

import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.LocalTime
import kotlin.math.roundToInt

@Composable
internal fun PriorityWakeSettings(
    config: SunriseConfig,
    onChange: (SunriseConfig) -> Unit,
    onExactAlarmPermission: () -> Unit,
    onNotifications: () -> Unit,
) {
    var show by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { show = !show }, modifier = Modifier.fillMaxWidth()) {
        Text(if (show) "중요 알람 설정 닫기" else "중요 알람과 수면 중 연락")
    }
    if (!show) return

    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var permissionRefresh by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) permissionRefresh++ }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val canExact = remember(permissionRefresh) { AlarmScheduler.canSchedule(context) }
    val listener = remember(permissionRefresh) { NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName) }
    val notifications = remember(permissionRefresh) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val callsSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    var rule by remember(context) { mutableStateOf(WakeRuleStore.read(context)) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var testing by rememberSaveable { mutableStateOf(false) }
    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        val contact = runCatching {
            context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0).orEmpty() to it.getString(1).orEmpty() else null
            }
        }.getOrNull()
        if (contact == null || contact.second.isBlank()) notice = "전화번호가 있는 연락처를 선택해 주세요."
        else { rule = rule.copy(contactName = contact.first, number = contact.second); notice = null }
    }

    fun pickTime(time: LocalTime, onPick: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, hour, minute -> onPick(LocalTime.of(hour, minute)) },
            time.hour, time.minute, true).show()
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WakeSwitch("예약 알람에 기상 확인 사용", config.persistentWake) { onChange(config.copy(persistentWake = it)) }
        WakeSwitch("중요 알람에 느린 조명 신호", config.pulseLight) { onChange(config.copy(pulseLight = it)) }
        Text("12초 울리고 8초 쉬어요. 일어나면 ‘일어났어요’를 누르세요. 급할 땐 ‘지금 알람 끄기’를 누르세요.",
            style = MaterialTheme.typography.bodySmall)
        Text("최대 ${config.wakeLimitMinutes}분")
        Slider(value = config.wakeLimitMinutes.toFloat(), onValueChange = { onChange(config.copy(wakeLimitMinutes = it.roundToInt())) },
            valueRange = 2f..10f, steps = 7)
        Text("위 알람 동작은 ‘기상 알람 설정 저장’을 눌러 적용해요.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { testing = true }) { Text("소리·진동 시험") }
        if (testing) {
            AlertDialog(
                onDismissRequest = { testing = false },
                title = { Text("중요 알람 시험") },
                text = { Text("지금 소리와 진동을 최대 25초간 시험해요. 화면에서 바로 중지할 수 있어요.") },
                confirmButton = {
                    TextButton(onClick = {
                        testing = false
                        runCatching {
                            ContextCompat.startForegroundService(context,
                                Intent(context, SunriseService::class.java).setAction(SunriseService.PRIORITY_PREVIEW))
                            context.startActivity(Intent(context, RingActivity::class.java)
                                .putExtra(SunriseService.EXTRA_CHECK, true))
                        }.onFailure { notice = "중요 알람 시험을 열지 못했어요." }
                    }) { Text("시험 시작") }
                },
                dismissButton = { TextButton(onClick = { testing = false }) { Text("취소") } },
            )
        }

        HorizontalDivider()
        WakeSwitch("수면 시간 중 선택한 연락으로 깨우기", rule.enabled) { rule = rule.copy(enabled = it) }
        OutlinedButton(onClick = { pickTime(rule.from) { rule = rule.copy(from = it) } }) {
            Text("수면 시작 ${rule.from}")
        }
        OutlinedButton(onClick = { pickTime(rule.until) { rule = rule.copy(until = it) } }) {
            Text("수면 종료 ${rule.until}")
        }
        if (rule.from == rule.until) Text("시작과 종료를 다르게 지정해 주세요.", color = MaterialTheme.colorScheme.error)
        if (rule.from > rule.until) Text("종료 시각은 다음 날이에요.", style = MaterialTheme.typography.bodySmall)
        Text(if (rule.number.isBlank()) "선택한 연락처 없음" else "선택한 연락처 ${rule.contactName.ifBlank { rule.number }}")
        OutlinedButton(onClick = {
            runCatching { contactPicker.launch(Intent(Intent.ACTION_PICK, Phone.CONTENT_URI)) }
                .onFailure { notice = "휴대폰 연락처 선택기를 열지 못했어요." }
        }) { Text("연락처에서 번호 선택") }
        if (rule.number.isNotBlank()) TextButton(onClick = { rule = rule.copy(contactName = "", number = "", calls = false, sms = false) }) {
            Text("선택한 연락처 지우기")
        }
        WakeSwitch("선택한 사람의 수신 전화 알림", rule.calls, callsSupported && rule.number.isNotBlank()) {
            rule = rule.copy(calls = it)
        }
        if (!callsSupported || rule.calls) Text(
            if (callsSupported) "전화 앱이 수신 알림에 보낸 번호나 연락처 이름이 일치하면 깨워요. 실제 전화로 한 번 확인해 주세요."
            else "수신 전화 알림 감지는 Android 14부터 쓸 수 있어요.",
            style = MaterialTheme.typography.bodySmall,
        )
        WakeSwitch("선택한 사람의 문자 알림", rule.sms, rule.number.isNotBlank()) { rule = rule.copy(sms = it) }
        OutlinedTextField(rule.kakaoTitle, { rule = rule.copy(kakaoTitle = it.take(100)) },
            label = { Text("카카오톡 알림에 표시되는 이름") },
            supportingText = { Text("알림 제목과 정확히 일치할 때만 반응해요. 비우면 끕니다.") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        val hasSource = (callsSupported && rule.calls || rule.sms) && rule.number.isNotBlank() ||
            rule.kakaoTitle.isNotBlank()
        if (hasSource && !listener) {
            Text("선택한 알림과 대조하려면 미루에 Android 알림 접근을 허용해 주세요.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    .onFailure { notice = "Android 설정에서 알림 접근 메뉴를 열어 주세요." }
            }) { Text("알림 접근 설정 열기") }
        }
        if (rule.enabled && !canExact) OutlinedButton(onClick = onExactAlarmPermission) { Text("알람 권한 열기") }
        if (rule.enabled && !notifications) OutlinedButton(onClick = onNotifications) { Text("미루 알림 권한 설정") }
        TextButton(enabled = !rule.enabled || rule.from != rule.until && hasSource, onClick = {
            rule = rule.copy(kakaoTitle = rule.kakaoTitle.trim())
            WakeRuleStore.save(context, rule)
            val missing = !canExact || !notifications || !listener
            notice = if (rule.enabled && missing) "규칙을 저장했어요. 위 권한이 허용된 경로만 사용할 수 있어요."
                else if (rule.enabled) "수면 중 연락 규칙을 저장했어요." else "수면 중 연락으로 깨우기를 껐어요."
        }) { Text("수면 중 연락 규칙 저장") }
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun WakeSwitch(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
    }
}
