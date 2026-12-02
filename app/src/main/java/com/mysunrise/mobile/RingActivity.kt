package com.mysunrise.mobile

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        val confirm = intent.getBooleanExtra(SunriseService.EXTRA_CHECK, false)
        lifecycleScope.launch {
            val started = withTimeoutOrNull(2500) { SunriseService.isAlarmRunning.first { it } } != null
            if (started) SunriseService.isAlarmRunning.first { !it }
            finish()
        }
        setContent {
            val session by SunriseService.currentWake.collectAsState()
            val snoozeFailed by SunriseService.snoozeFailed.collectAsState()
            MiruTheme(readMiruTheme(this)) {
                RingScreen(confirm, session, snoozeFailed) { action ->
                    startService(Intent(this, SunriseService::class.java).setAction(action)
                        .putExtra(EXTRA_WAKE_TOKEN, session?.token))
                }
            }
        }
    }
}

@Composable
private fun RingScreen(confirm: Boolean, wake: RingWake?, snoozeFailed: Boolean, finishWake: (String) -> Unit) {
    val behavior = wake?.alarm?.behavior
    val total = behavior?.math ?: 0
    var inMission by rememberSaveable(wake?.token) { mutableStateOf(false) }
    var solved by rememberSaveable(wake?.token) { mutableIntStateOf(0) }
    var feedback by rememberSaveable(wake?.token) { mutableStateOf("") }
    val remaining = (behavior?.snoozeLimit ?: 0) - (wake?.delayed ?: 0)
    val remainingMinutes = behavior?.snoozeMinutes ?: 0
    val time = wake?.let { DateTimeFormatter.ofPattern("HH:mm").format(
        Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault())) }
    val done = total > 0 && solved >= total
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            time?.let { Text(it, style = MaterialTheme.typography.displayLarge) }
            Text(wake?.alarm?.name ?: "좋은 아침입니다", style = MaterialTheme.typography.headlineMedium)
            if ((wake?.delayed ?: 0) > 0) Text("미룬 알람")
            if (inMission && !done) {
                val question = wakeMath(checkNotNull(wake).at, solved)
                Text("문제 ${solved + 1} / $total")
                Text("${question.left} + ${question.right} = ?", style = MaterialTheme.typography.headlineLarge)
                for (answer in question.answers) {
                    OutlinedButton(onClick = {
                        if (question.correct(answer)) {
                            solved++
                            feedback = if (solved == total) "모든 문제를 풀었어요." else "맞았어요. 다음 문제예요."
                        } else feedback = "다시 계산해 보세요."
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(answer.toString()) }
                }
            } else {
                Button(onClick = {
                    if (total > 0 && !done) inMission = true else finishWake(SunriseService.ACKNOWLEDGE)
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(when {
                        total > 0 && !done -> "산수 미션 시작"
                        confirm || done -> "일어났어요"
                        else -> "알람 끄기"
                    })
                }
            }
            if (feedback.isNotBlank()) Text(feedback,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (inMission && !done) TextButton(onClick = { inMission = false }) { Text("알람 화면으로") }
            if (remaining > 0 && remainingMinutes > 0 && !done) {
                OutlinedButton(onClick = { finishWake(SunriseService.SNOOZE) }, modifier = Modifier.fillMaxWidth()) {
                    Text("${remainingMinutes}분 미루기 · ${remaining}회 남음")
                }
            }
            if (snoozeFailed) Text("미루기를 예약하지 못했어요. 알람은 계속 울려요.",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (confirm || total > 0 || remaining > 0 && remainingMinutes > 0) {
                OutlinedButton(onClick = { finishWake(SunriseService.STOP) }, modifier = Modifier.fillMaxWidth()) {
                    Text("지금 알람 끄기")
                }
            }
        }
    }
}
