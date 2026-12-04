package com.mysunrise.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mysunrise.mobile.goals.GoalScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

@Composable
internal fun FocusScreen(onPlanGoal: (String, String) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { FocusStore(context) }
    val scope = rememberCoroutineScope()
    var state by remember(store) { mutableStateOf<FocusState?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var now by remember { mutableStateOf(Instant.now()) }
    var duration by rememberSaveable { mutableStateOf("25") }
    var goalInput by rememberSaveable { mutableStateOf("") }
    var editingGoal by rememberSaveable { mutableStateOf(false) }
    var openGoals by rememberSaveable { mutableStateOf(false) }
    var customDuration by rememberSaveable { mutableStateOf(false) }

    fun save(updated: FocusState, onSaved: () -> Unit = {}) {
        if (saving) return
        saving = true
        saveFailed = false
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.write(updated) } }
            result.onSuccess {
                state = updated
                onSaved()
            }
            saveFailed = result.isFailure
            saving = false
        }
    }

    LaunchedEffect(store, reload) {
        val result = withContext(Dispatchers.IO) { runCatching { store.read() } }
        state = result.getOrNull()
        loadFailed = result.isFailure
    }
    val run = state?.active
    LaunchedEffect(run) {
        while (true) {
            now = Instant.now()
            delay(if (run == null) 60_000 else 1_000)
        }
    }
    val current = state
    val remaining = run?.remainingSeconds(now)
    LaunchedEffect(current, remaining, saving) {
        if (current != null && remaining == 0L && !saving && !saveFailed) {
            val settled = current.settled(now)
            if (settled != current) save(settled)
        }
    }

    if (openGoals) {
        GoalScreen(onBack = { openGoals = false }, onPlanGoal = onPlanGoal)
        return
    }

    Column(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("집중", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        when {
            loadFailed -> {
                Text("집중 기록을 열지 못했어요.", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { loadFailed = false; reload++ }) { Text("다시 열기") }
            }
            current == null -> Text("집중 기록을 불러오는 중이에요.")
            else -> MiruGlassPanel {
                if (run == null) {
                    Text("집중 시간", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (preset in listOf(5, 15, 25)) {
                            FilterChip(selected = !customDuration && duration == preset.toString(), enabled = !saving,
                                onClick = { duration = preset.toString(); customDuration = false }, label = { Text("${preset}분") },
                                modifier = Modifier.heightIn(min = 48.dp))
                        }
                        FilterChip(selected = customDuration, enabled = !saving, onClick = { customDuration = true },
                            label = { Text("직접 입력") }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                    val minutes = duration.toIntOrNull()?.takeIf { it in 1..120 }
                    if (customDuration) {
                        OutlinedTextField(duration, { duration = it.filter { digit -> digit in '0'..'9' }.take(3) },
                            enabled = !saving, label = { Text("집중 시간(분)") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            isError = duration.isNotEmpty() && minutes == null,
                            supportingText = { Text("1~120분으로 입력해 주세요.") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                    Button(enabled = !saving && minutes != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                        if (minutes != null) {
                            now = Instant.now()
                            save(current.copy(active = FocusRun(UUID.randomUUID().toString(), LocalDate.now(),
                                minutes, now.plusSeconds(minutes * 60L))))
                        }
                    }) { Text(minutes?.let { "${it}분 집중 시작" } ?: "집중 시작") }
                } else {
                    Text("집중 중", style = MaterialTheme.typography.titleMedium)
                    val seconds = remaining ?: 0
                    Text(String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60),
                        style = MaterialTheme.typography.displayMedium)
                    if (seconds > 0) {
                        OutlinedButton(enabled = !saving, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            val ended = current.settled(Instant.now())
                            save(if (ended == current) current.copy(active = null) else ended)
                        }) { Text("집중 취소") }
                    } else if (saveFailed) {
                        OutlinedButton(enabled = !saving, modifier = Modifier.heightIn(min = 48.dp),
                            onClick = { save(current.settled(Instant.now())) }) {
                            Text("완료 기록 다시 저장")
                        }
                    }
                }
                if (saveFailed) Text("집중 기록을 저장하지 못했어요. 다시 시도해 주세요.",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error)
                if (saving) Text("저장 중이에요.")
            }
        }
        OutlinedButton(onClick = { openGoals = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("내 목표 열기") }
        if (current != null) {
            MiruGlassPanel {
                Text("이번 주 집중", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                val week = weekDates(LocalDate.now()).toSet()
                val sessions = current.sessions.filter { it.day in week }
                val total = sessions.sumOf { it.minutes }
                if (sessions.isEmpty()) {
                    Text("이번 주 집중 기록이 아직 없어요.")
                    Text("주간 목표 ${current.weeklyGoal}분", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("${sessions.size}회 · ${total}분 / 목표 ${current.weeklyGoal}분")
                    LinearProgressIndicator(progress = { (total.toFloat() / current.weeklyGoal).coerceAtMost(1f) },
                        modifier = Modifier.fillMaxWidth())
                }
                if (editingGoal) {
                    val goal = goalInput.toIntOrNull()?.takeIf { it in 5..1200 }
                    OutlinedTextField(goalInput, { goalInput = it.filter { digit -> digit in '0'..'9' }.take(4) },
                        enabled = !saving, label = { Text("주간 목표(분)") }, modifier = Modifier.fillMaxWidth(),
                        singleLine = true, supportingText = { Text("5~1,200분") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    TextButton(enabled = !saving && goal != null && goal != current.weeklyGoal, onClick = {
                        if (goal != null) save(current.settled(Instant.now()).copy(weeklyGoal = goal)) {
                            editingGoal = false
                        }
                    }) { Text("주간 목표 저장") }
                    TextButton(onClick = { editingGoal = false }) { Text("닫기") }
                } else {
                    TextButton(onClick = {
                        goalInput = current.weeklyGoal.toString()
                        editingGoal = true
                    }) { Text("주간 목표 바꾸기") }
                }
            }
        }
    }
}
