package com.mysunrise.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun MiruSettingsDialog(
    mode: MiruThemeMode,
    onTheme: (MiruThemeMode) -> Unit,
    close: () -> Unit,
    openAlarms: () -> Unit,
    openLights: () -> Unit,
    addSchedule: (() -> Unit)?,
    openCalendar: () -> Unit,
    openChatGpt: (() -> Unit)?,
    openFocus: () -> Unit,
    openReview: (() -> Unit)?,
    openNotion: () -> Unit,
    openArrival: (() -> Unit)?,
) {
    var showGuide by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text("설정과 사용법") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryTabRow(selectedTabIndex = if (showGuide) 1 else 0) {
                Tab(selected = !showGuide, onClick = { showGuide = false }, text = { Text("설정") })
                Tab(selected = showGuide, onClick = { showGuide = true }, text = { Text("사용법") })
            }
            if (showGuide) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GuideStep("기상", "알람에서 기상 시각과 요일을 저장한 뒤 다음 예약을 확인해요. 권한 안내가 뜨면 알람 및 리마인더와 알림을 허용해 주세요.", close,
                        "알람 열기" to openAlarms)
                    GuideStep("일출 조명", "조명에서 WiZ 전구를 연결해요. 응답이 없으면 전구 전원과 같은 Wi-Fi인지 확인한 뒤 다시 확인해 주세요.", close,
                        "조명 열기" to openLights)
                    GuideStep("계획", "날짜와 시간을 골라 일정을 저장해요. 휴대폰 캘린더는 읽기 권한이 필요해요. 연결이 안 되면 캘린더 화면에서 휴대폰 설정을 열어 주세요.", close,
                        "일정 추가" to addSchedule, "휴대폰 캘린더" to openCalendar)
                    GuideStep("ChatGPT 일정 제안", "ChatGPT 답변을 복사해 미루에서 미리본 뒤 저장해요. 제안함에 연결되지 않아도 답변 복사를 쓸 수 있어요.", close,
                        "ChatGPT로 일정 만들기" to openChatGpt)
                    GuideStep("실행", "집중에서 시간을 골라 시작해요. 일정 알림을 받으려면 일정에 알림을 정하고 휴대폰에서 미루 알림을 허용해 주세요. 설정 탭의 조용한 시간은 일정 알림 소리와 진동만 줄여요.", close,
                        "집중 열기" to openFocus)
                    GuideStep("회고", "루틴 기록에서 완료율과 휴식일을 확인해요. Notion 요약은 고른 항목을 미리보고 복사해 생활 대시보드에 붙여넣어요.", close,
                        "루틴 기록 보기" to openReview, "Notion에 보낼 요약" to openNotion)
                    GuideStep("다음 계획", "집중의 내 목표에서 다음 행동을 일정에 넣어요. 도착 시각을 정했다면 이동·준비 시간을 입력해 출발 시각을 확인해요.", close,
                        "집중과 내 목표 열기" to openFocus, "도착 시간에 맞춰 출발 계획" to openArrival)
                }
            } else {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    WakeOption("화면 테마", mode, MiruThemeMode.entries, MiruThemeMode::label, onChange = onTheme)
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    ScheduleQuietHoursSettings()
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("닫기") } })
}

@Composable
private fun GuideStep(
    title: String,
    instructions: String,
    close: () -> Unit,
    vararg links: Pair<String, (() -> Unit)?>,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Text(instructions)
        for ((label, open) in links) {
            MiruAction(enabled = open != null, onClick = { open?.let { close(); it() } }) { Text(label) }
        }
        if (links.any { it.second == null }) Text("오늘에서 일정과 루틴을 불러온 뒤 열 수 있어요.",
            style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
    }
}
