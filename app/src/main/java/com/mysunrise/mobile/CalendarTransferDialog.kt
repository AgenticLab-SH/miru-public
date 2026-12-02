package com.mysunrise.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal enum class CalendarPage { MENU, PHONE, FILE }

@Composable
internal fun CalendarTransferDialog(linked: Boolean, onLink: () -> Unit, onPhone: () -> Unit, onFile: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("캘린더 연동") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (linked) "휴대폰 캘린더 연결됨" else "Google 등 휴대폰 캘린더의 일정을 오늘·주간 일정에서 바로 봐요.")
                OutlinedButton(onClick = onLink, modifier = Modifier.fillMaxWidth()) {
                    Text(if (linked) "휴대폰 캘린더 연결 해제" else "휴대폰 캘린더 전체 연결")
                }
                OutlinedButton(onClick = onPhone, modifier = Modifier.fillMaxWidth()) {
                    Text("선택한 일정을 미루에 복사")
                }
                OutlinedButton(onClick = onFile, modifier = Modifier.fillMaxWidth()) {
                    Text("캘린더 파일 가져오기·내보내기")
                }
                Text("파일에서 일정을 가져오거나 미루에 저장된 일정을 골라 파일로 내보내요.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}
