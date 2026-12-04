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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class CalendarPage { MENU, PHONE, FILE }

@Composable
internal fun CalendarTransferDialog(
    linked: Boolean,
    permissionUnavailable: Boolean,
    scheduleToolsAvailable: Boolean,
    onLink: () -> Unit,
    onPermissionSettings: () -> Unit,
    onPhone: () -> Unit,
    onFile: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("휴대폰 캘린더") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (linked) "휴대폰 캘린더를 오늘과 주간 일정에 표시하고 있어요."
                    else "휴대폰에 추가된 Google·삼성 등의 일정을 미루에 함께 표시해요. 원래 캘린더의 일정은 그대로예요.")
                OutlinedButton(onClick = onLink, modifier = Modifier.fillMaxWidth()) {
                    Text(if (linked) "휴대폰 캘린더 연결 해제" else "휴대폰 캘린더 전체 연결")
                }
                if (permissionUnavailable) {
                    Text("캘린더를 보려면 미루의 읽기 권한을 허용해 주세요.",
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    TextButton(onClick = onPermissionSettings) { Text("미루의 휴대폰 설정 열기") }
                }
                OutlinedButton(onClick = onPhone, enabled = scheduleToolsAvailable, modifier = Modifier.fillMaxWidth()) {
                    Text("선택한 일정을 미루에 복사")
                }
                OutlinedButton(onClick = onFile, enabled = scheduleToolsAvailable, modifier = Modifier.fillMaxWidth()) {
                    Text("캘린더 파일 가져오기·내보내기")
                }
                Text(if (scheduleToolsAvailable) "파일에서 일정을 가져오거나 미루에 저장된 일정을 골라 파일로 내보내요."
                    else "복사와 파일 기능은 미루 일정을 불러온 뒤 사용할 수 있어요. 오늘 화면에서 일정 상태를 확인해 주세요.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}
