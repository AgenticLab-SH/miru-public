package com.mysunrise.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId

internal const val MIRU_SCHEDULE_CHAT = "https://chatgpt.com/"

@Composable
internal fun GptScheduleDialog(
    original: DatedSchedule?,
    schedules: List<DatedSchedule>,
    routines: List<Routine>,
    saving: Boolean,
    saveFailed: Boolean,
    onClose: () -> Unit,
    onApply: (DatedSchedule) -> Unit,
) {
    val creating = original == null
    GptDraftDialog(
        title = if (creating) "ChatGPT 일정 · JSON으로 받기" else "ChatGPT로 일정 옮기기",
        sharedInfo = if (creating) "아래 요청만 복사합니다."
            else "복사하는 내용은 아래 요청과 선택한 일정의 날짜·시간입니다.",
        chatUrl = MIRU_SCHEDULE_CHAT,
        promptFor = { request ->
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            if (original == null) """유연 일정 하나의 초안을 만들어 줘.
                |오늘 날짜: $today, 시간대: $zone. 상대 날짜는 이 기준으로 계산해.
                |요청: $request
                |설명과 코드 블록 없이 JSON 한 개만 답해. 형식: {"title":"일정 이름","date":"YYYY-MM-DD","start":"HH:mm","end":"HH:mm"}.
                |날짜와 시각은 현지 기준이야. 종료가 시작보다 이르면 다음 날 종료야.
            """.trimMargin() else """선택한 일정 하나의 이동안을 만들어 줘.
                |오늘 날짜: $today, 시간대: $zone.
                |현재 시작 ${original.start}, 종료 ${original.end} (현지 날짜와 시각).
                |요청: $request
                |설명과 코드 블록 없이 JSON 한 개만 답해. 형식: {"date":"YYYY-MM-DD","start":"HH:mm","end":"HH:mm"}.
                |종료가 시작보다 이르면 다음 날 종료야. 시작과 종료는 달라야 해.
            """.trimMargin()
        },
        parse = { if (original == null) parseScheduleDraft(it) else parseScheduleProposal(it, original) },
        blockedReason = { proposal ->
            when {
                creating && schedules.any { it.id == proposal.id } -> "이미 이 제안을 저장했어요."
                conflictingSchedule(proposal, schedules) != null -> "다른 일정과 겹쳐요."
                overlapsRoutine(proposal, routines) -> "기존 루틴과 겹쳐요."
                proposal == original -> "시작·종료 시각이 기존 일정과 같아요."
                else -> null
            }
        },
        saveLabel = if (creating) "일정 저장" else "변경 적용",
        saving = saving,
        saveFailed = saveFailed,
        onClose = onClose,
        onApply = onApply,
        alternative = { proposal ->
            fitScheduleAfterConflicts(proposal, schedules, routines)?.takeIf {
                it != original && (!creating || schedules.none { saved -> saved.id == proposal.id })
            }
        },
    ) { proposal ->
        if (original != null) Text("기존 ${original.start.toLocalDate()} ${original.timeLabelOn(original.start.toLocalDate())}")
        else Text(proposal.title, style = MaterialTheme.typography.titleSmall)
        Text("${proposal.start.toLocalDate()} ${proposal.timeLabelOn(proposal.start.toLocalDate())}")
    }
}

@Composable
internal fun <T : Any> GptDraftDialog(
    title: String,
    sharedInfo: String,
    promptFor: (String) -> String,
    parse: (String) -> T,
    blockedReason: (T) -> String?,
    saveLabel: String,
    saving: Boolean,
    saveFailed: Boolean,
    onClose: () -> Unit,
    onApply: (T) -> Unit,
    alternative: ((T) -> T?)? = null,
    chatUrl: String = "https://chatgpt.com/",
    preview: @Composable (T) -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var request by rememberSaveable { mutableStateOf("") }
    var answer by rememberSaveable { mutableStateOf("") }
    var answerTooLong by rememberSaveable { mutableStateOf(false) }
    var reviewed by rememberSaveable { mutableStateOf(false) }
    var openFailed by rememberSaveable { mutableStateOf(false) }
    var help by remember { mutableStateOf<String?>(null) }
    var chosenAlternative by remember(answer, reviewed) { mutableStateOf<T?>(null) }
    val originalProposal = if (reviewed) runCatching { parse(answer) }.getOrNull() else null
    val proposal = chosenAlternative ?: originalProposal
    val blocked = proposal?.let(blockedReason)
    val next = if (blocked != null && chosenAlternative == null) originalProposal?.let { alternative?.invoke(it) } else null

    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("요청을 ChatGPT에 보내고, 받은 답변을 복사해 아래에 붙여넣으세요.")
                Text(sharedInfo, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(request, { request = it.take(400) }, enabled = !saving,
                    label = { Text("ChatGPT에 보낼 요청") },
                    minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedButton(enabled = request.isNotBlank() && !saving, onClick = {
                    val prompt = promptFor(request.trim())
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(title, prompt).apply {
                        description.extras = android.os.PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    })
                    openFailed = runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(chatUrl)))
                    }.isFailure
                }) { Text("요청 복사하고 ChatGPT 열기") }
                if (openFailed) Text("요청을 복사했어요. 브라우저에서 ChatGPT를 직접 열어 주세요.")
                if (proposal == null) {
                    TextButton(enabled = !saving, onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val draft = clipboard.primaryClip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.toString()
                        if (draft.isNullOrBlank()) {
                            help = "ChatGPT가 답한 JSON을 먼저 복사해 주세요."
                        } else {
                            help = null
                            answerTooLong = draft.length > 1024
                            if (!answerTooLong) answer = draft
                            chosenAlternative = null
                            reviewed = !answerTooLong
                        }
                    }) { Text("답변 붙여넣고 확인") }
                    help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    OutlinedTextField(answer, {
                        answerTooLong = it.length > 1024
                        answer = if (answerTooLong) "" else it
                        reviewed = false
                    }, enabled = !saving,
                        label = { Text("ChatGPT 답변") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
                if (answerTooLong) Text("ChatGPT 답변에서 제안 부분 한 개만 복사해 주세요.", color = MaterialTheme.colorScheme.error)
                if (proposal == null) {
                    OutlinedButton(enabled = answer.isNotBlank() && !saving, onClick = {
                        focus.clearFocus()
                        keyboard?.hide()
                        reviewed = true
                    }) {
                        Text("변경 미리보기")
                    }
                } else {
                    TextButton(enabled = !saving, onClick = { reviewed = false }) { Text("답변 편집") }
                }
                when {
                    reviewed && proposal == null -> Text("제안을 읽지 못했어요. ChatGPT 답변을 빠뜨린 부분 없이 다시 복사해 주세요.",
                        color = MaterialTheme.colorScheme.error)
                    proposal != null -> preview(proposal)
                }
                if (blocked != null) Text(blocked, color = MaterialTheme.colorScheme.error)
                if (next != null) {
                    Text("같은 길이로 이날의 다음 빈 시간에 놓을 수 있어요.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(enabled = !saving, onClick = { chosenAlternative = next }) { Text("다음 빈 시간 미리보기") }
                }
                if (chosenAlternative != null) {
                    Text("다음 빈 시간으로 옮긴 제안이에요.", style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = !saving, onClick = { chosenAlternative = null }) { Text("ChatGPT가 제안한 시각 보기") }
                }
                if (saveFailed) Text("저장하지 못했어요. 현재 데이터를 확인한 뒤 다시 열어 주세요.",
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = proposal != null && blocked == null && !saving && !saveFailed,
                onClick = { proposal?.let(onApply) }) {
                Text(if (saving) "저장 중…" else saveLabel)
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onClose) { Text("돌아가기") } },
    )
}
