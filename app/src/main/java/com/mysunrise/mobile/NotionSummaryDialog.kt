package com.mysunrise.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
internal fun NotionSummaryDialog(
    today: LocalDate,
    daySummary: String?,
    review: RoutineReview?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val oracle = remember(context) { OracleSchedule(context) }
    val connection = oracle.connection()
    val pendingStore = remember(context) { context.getSharedPreferences("miru_notion_weekly", android.content.Context.MODE_PRIVATE) }
    var weekly by rememberSaveable { mutableStateOf(true) }
    val heading = notionWeeklyHeading(today)
    var chosen by rememberSaveable(heading) { mutableIntStateOf(0) }
    var focusResult by remember { mutableStateOf<Result<FocusState>?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var remote by remember(heading, connection) { mutableStateOf<NotionWeekStatus?>(null) }
    var remoteNotice by remember(heading, connection) { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<NotionWeeklyPreview, NotionWeekStatus>?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    val week = weekDates(today).first()
    val pendingKey = connection?.let { "${it.endpoint.trimEnd('/')}/$week" }
    var unresolved by remember(pendingKey) {
        mutableStateOf(pendingKey?.let { pendingStore.getString(it, null) })
    }
    val publisher = connection?.let { saved ->
        NotionWeeklyPublisher { method, body ->
            check(oracle.connection() == saved)
            oraclePhoneRequest(saved, "/phone/notion/weekly", method, body)
        }
    }
    LaunchedEffect(context, retry, weekly) {
        if (weekly) {
            focusResult = null
            focusResult = withContext(Dispatchers.IO) { runCatching { FocusStore(context).read() } }
        }
    }
    val focus = focusResult?.getOrNull()
    val selected = NotionWeeklyItem.entries.filterTo(mutableSetOf()) { chosen and (1 shl it.ordinal) != 0 }
    val draft = if (weekly) notionWeeklyDraft(today, selected, focus, review) else null
    val preview = if (weekly) draft?.text else daySummary
    fun failureNotice(error: Throwable) = when ((error as? NotionPublishException)?.code) {
        "notion_disabled", "notion_disconnected", "notion_unauthorized", "notion_week_mismatch" ->
            "이번 주 온라인 게시 연결을 사용할 수 없어요. 요약을 복사해서 대시보드에 붙여넣을 수 있어요."
        "notion_revision_changed", "notion_target_changed", "notion_pending_target_changed" ->
            "대시보드 상태가 바뀌었어요. 게시 상태를 다시 확인해 주세요."
        "notion_unknown" -> "게시 결과를 확인 중이에요. 다시 보내기 전에 게시 상태를 확인해 주세요."
        else -> "게시 상태를 확인하지 못했어요. 연결을 확인한 뒤 다시 조회해 주세요."
    }
    fun lookup() {
        val client = publisher ?: return
        if (checking) return
        checking = true
        remote = null
        remoteNotice = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.status(week) } }
            result.onSuccess { status ->
                if (unresolved == null || unresolved == status.contentHash) {
                    if (unresolved != null && pendingKey != null) pendingStore.edit().remove(pendingKey).apply()
                    unresolved = null
                    remote = status
                    remoteNotice = "이번 주 게시 상태를 확인했어요."
                } else {
                    remoteNotice = "이전 요청이 반영됐는지 확인하지 못했어요. 대시보드에서 내용을 확인해 주세요."
                }
            }.onFailure { remoteNotice = failureNotice(it) }
            checking = false
        }
    }
    fun disconnect() {
        val client = publisher ?: return
        if (checking) return
        checking = true
        remote = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.disconnect() } }
            remoteNotice = if (result.isSuccess) "Notion 게시 연결을 해제했어요."
                else "연결 해제를 확인하지 못했어요. 게시 상태를 다시 확인해 주세요."
            checking = false
        }
    }
    fun publish(selectedDraft: NotionWeeklyPreview, baseline: NotionWeekStatus) {
        val client = publisher ?: return
        if (checking || unresolved != null || pendingKey == null ||
            selectedDraft.week != week || selectedDraft.text != draft?.text) return
        checking = true
        remote = null
        val hash = client.contentHash(selectedDraft)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                if (!pendingStore.edit().putString(pendingKey, hash).commit()) {
                    Result.failure(NotionPublishException("notion_local_save_failed"))
                } else runCatching { client.publish(selectedDraft, baseline) }
            }
            val code = (result.exceptionOrNull() as? NotionPublishException)?.code
            if (code == "notion_unknown") {
                unresolved = hash
            } else {
                pendingStore.edit().remove(pendingKey).apply()
            }
            result.onSuccess {
                remote = it
                remoteNotice = "이번 주 요약을 게시했어요."
            }.onFailure {
                remoteNotice = if (code == "notion_local_save_failed") "휴대폰에 게시 상태를 저장하지 못했어요. 다시 시도해 주세요."
                else failureNotice(it)
            }
            checking = false
        }
    }
    fun openDashboard(): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NOTION_DASHBOARD_URL)))
    }.isSuccess
    AlertDialog(
        onDismissRequest = { if (!checking) onClose() },
        title = { Text("Notion에 보낼 요약") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("미루 · 생활 대시보드", style = MaterialTheme.typography.titleSmall)
                TextButton(enabled = !checking, onClick = { weekly = !weekly; notice = null }) {
                    Text(if (weekly) "하루 요약 보기" else "주간 요약 보기")
                }
                if (weekly) {
                    Text("주간 요약에 넣을 항목을 선택해 주세요.")
                    for (item in NotionWeeklyItem.entries) {
                        val bit = 1 shl item.ordinal
                        val available = !checking && if (item == NotionWeeklyItem.GOAL) focus != null else review != null
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(item in selected, enabled = available,
                            role = Role.Checkbox, onValueChange = { chosen = chosen xor bit; notice = null }),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Checkbox(item in selected, onCheckedChange = null, enabled = available)
                            Text(item.label)
                        }
                    }
                    if (focusResult == null) Text("집중 목표를 불러오는 중이에요.")
                    if (focusResult?.isFailure == true) {
                        Text("집중 목표를 읽지 못했어요.")
                        TextButton(onClick = { retry++ }) { Text("다시 불러오기") }
                    }
                    if (review == null) Text("루틴 기록을 읽지 못했어요. 오늘 화면에서 루틴을 다시 불러와 주세요.")
                }
                if (preview == null) {
                    if (!weekly) Text("하루 요약을 읽지 못했어요. 오늘 화면으로 돌아가 기록을 확인해 주세요.")
                } else {
                    Text("선택한 요약", style = MaterialTheme.typography.titleSmall)
                    Text(preview)
                    Text(if (weekly) "대시보드의 ‘이번 주’에서 같은 제목을 찾아, 있으면 요약을 교체해 주세요."
                        else "요약을 복사한 뒤 대시보드의 ‘오늘’에 붙여넣어 주세요.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (weekly) {
                    if (publisher == null) {
                        Text("게시 연결이 없어요. 요약을 복사해서 붙여넣을 수 있어요.")
                    } else {
                        TextButton(enabled = !checking, onClick = ::lookup) {
                            Text(if (checking) "게시 상태 확인 중…" else "게시 상태 확인")
                        }
                        val status = remote
                        if (draft != null && status != null && unresolved == null) {
                            if (publisher.matches(draft, status)) {
                                Text("선택한 요약이 이번 주 대시보드에 반영되어 있어요.")
                            } else {
                                TextButton(enabled = !checking, onClick = { confirm = draft to status }) {
                                    Text("Notion에 게시하기")
                                }
                            }
                        }
                        if (unresolved != null && remoteNotice == null) {
                            Text("이전 게시 결과가 남아 있어요. 게시 상태를 확인해 주세요.")
                        }
                        if (unresolved != null) {
                            TextButton(enabled = !checking, onClick = {
                                if (!openDashboard()) notice = "브라우저에서 생활 대시보드를 열어 주세요."
                            }) { Text("대시보드 열기") }
                        }
                        if (status != null) {
                            TextButton(enabled = !checking, onClick = { confirmDisconnect = true }) {
                                Text("Notion 게시 연결 해제")
                            }
                        }
                        remoteNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = preview != null && !checking && (!weekly || unresolved == null), onClick = {
                val value = preview ?: return@TextButton
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("미루 요약", value))
                val opened = openDashboard()
                notice = if (opened) "요약을 복사했어요." else "요약을 복사했어요. 브라우저에서 생활 대시보드를 열어 주세요."
                if (!opened) Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
            }) { Text("요약 복사하고 열기") }
        },
        dismissButton = { TextButton(enabled = !checking, onClick = onClose) { Text("닫기") } },
    )
    confirm?.let { (selectedDraft, baseline) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("이번 주 요약 게시") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("미루 · 생활 대시보드의 같은 주 요약을 아래 내용으로 교체해요.")
                    Text(selectedDraft.text)
                }
            },
            confirmButton = { TextButton(onClick = { confirm = null; publish(selectedDraft, baseline) }) { Text("게시 확인") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("취소") } })
    }
    if (confirmDisconnect) {
        AlertDialog(onDismissRequest = { confirmDisconnect = false }, title = { Text("Notion 게시 연결 해제") },
            text = { Text("이후 미루의 Notion 게시를 중지해요. 이미 게시한 요약은 대시보드에 남아요.") },
            confirmButton = { TextButton(onClick = { confirmDisconnect = false; disconnect() }) { Text("연결 해제") } },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("취소") } })
    }
}
