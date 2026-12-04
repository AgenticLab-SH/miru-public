package com.mysunrise.mobile.goals

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mysunrise.mobile.MiruGlassPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private data class GoalPiece(val node: GoalNode, val center: Offset, val radius: Float, val depth: Float)

@Composable
internal fun GoalScreen(onBack: () -> Unit, onPlanGoal: (String, String) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { GoalStore(context) }
    val scope = rememberCoroutineScope()
    var tree by remember { mutableStateOf<GoalTree?>(null) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var shared by rememberSaveable { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var treeShape by rememberSaveable { mutableStateOf(false) }
    var pixels by rememberSaveable { mutableStateOf(false) }
    var rotation by rememberSaveable { mutableFloatStateOf(0.4f) }
    var showArtwork by rememberSaveable { mutableStateOf(false) }
    val goalScroll = rememberScrollState()
    val shareScroll = rememberScrollState()
    BackHandler(enabled = saving || shared || adding) {
        if (!saving) {
            if (shared) shared = false else adding = false
        }
    }
    BackHandler(enabled = !saving && !shared && !adding, onBack = onBack)

    LaunchedEffect(store, retry) {
        loading = true
        val result = withContext(Dispatchers.IO) { runCatching { store.read() } }
        tree = result.getOrNull()
        selected = selected?.takeIf { id -> tree?.snapshot()?.any { it.id == id } == true } ?: tree?.root?.id
        loadFailed = result.isFailure
        loading = false
    }

    fun save(updated: GoalTree, nextId: String?) {
        if (saving) return
        saving = true
        notice = null
        val previous = tree
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.write(previous, updated) } }
            result.onSuccess {
                tree = updated
                selected = nextId
                adding = false
                notice = "저장했어요."
            }
            if (result.isFailure) notice = "저장하지 못했어요. 다시 시도해 주세요."
            saving = false
        }
    }

    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(if (shared) shareScroll else goalScroll).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(enabled = !saving, onClick = { if (shared) shared = false else onBack() }) {
            Text(if (shared) "목표로 돌아가기" else "집중으로 돌아가기")
        }
        Text(if (shared) "공유 미리보기" else "내 목표", Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium)
        val model = tree
        when {
            loading -> Text("목표를 불러오는 중이에요.")
            loadFailed -> MiruGlassPanel {
                Text("저장된 목표를 열지 못했어요. 다시 열어보세요.")
                TextButton(onClick = { retry++ }) { Text("다시 열기") }
            }
            model == null -> MiruGlassPanel {
                Text("이루고 싶은 목표 하나를 적어보세요.")
                GoalNameForm(saving, "첫 목표 만들기") { label, type ->
                    val node = GoalNode(UUID.randomUUID().toString(), null, label, type)
                    save(GoalTree(listOf(node)), node.id)
                }
            }
            shared -> MiruGlassPanel {
                val projection = model.publicProjection()
                if (projection.isEmpty()) {
                    Text("공유할 목표가 아직 없어요. 내 목표에서 공유할 목표와 상위 목표의 공개 범위를 확인해 주세요.")
                    TextButton(onClick = { shared = false }) { Text("공개 범위 확인하기") }
                } else {
                    val progressOnly = remember(model) { model.anonymousExport() }
                    val card = remember(progressOnly) { goalShareBitmap(progressOnly) }
                    Text("공개하기로 선택한 내용만 들어가요. 받은 사람이 보관한 사본은 회수할 수 없어요.")
                    Image(card.asImageBitmap(), contentDescription = "공개한 진행률 카드",
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                    Text("이미지에는 공개한 진행률만 들어가요.")
                    Button(enabled = !exporting, onClick = {
                        exporting = true
                        notice = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { goalImageIntent(context, card) } }
                            val opened = result.mapCatching { context.startActivity(Intent.createChooser(it, "목표 이미지 공유")) }
                            if (opened.isFailure) notice = "공유 창을 열지 못했어요. 다시 시도해 주세요."
                            exporting = false
                        }
                    }) { Text(if (exporting) "이미지 만드는 중" else "이미지 공유") }
                    HorizontalDivider()
                    projection.forEach { item -> Text("${item.title ?: "공개 목표"} · ${item.progress}%") }
                    TextButton(enabled = !exporting, onClick = {
                        val text = projection.joinToString("\n") { "${it.title ?: "공개 목표"} · ${it.progress}%" }
                        if (runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "목표 공유")) }.isFailure) {
                            notice = "공유 창을 열지 못했어요. 다시 시도해 주세요."
                        }
                    }) { Text("공개 내용 텍스트 공유") }
                }
            }
            else -> {
                val node = model.snapshot().firstOrNull { it.id == selected } ?: model.root
                val next = remember(model) { model.nextAction() }
                MiruGlassPanel {
                    val progress = model.percent(model.root.id)
                    Text(model.root.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    Text("전체 진행률 $progress%", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    if (next == null) {
                        Text("지금까지 정한 행동을 모두 마쳤어요.")
                    } else {
                        Text("다음 행동", style = MaterialTheme.typography.labelLarge)
                        Text(next.title, style = MaterialTheme.typography.bodyLarge)
                        Button(enabled = !saving && !adding, modifier = Modifier.heightIn(min = 48.dp),
                            onClick = { onPlanGoal(next.id, next.title) }) {
                            Text("오늘 일정에 넣기")
                        }
                    }
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { showArtwork = !showArtwork }) {
                            Text(if (showArtwork) "목표 그림 접기" else "목표 그림 보기")
                        }
                        TextButton(enabled = !saving && !adding, onClick = {
                            notice = null
                            scope.launch {
                                shareScroll.scrollTo(0)
                                shared = true
                            }
                        }) { Text("공유 미리보기") }
                    }
                    if (showArtwork) {
                        GoalDrawing(model, rotation, treeShape, pixels) { delta -> rotation += delta }
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { rotation -= .32f }) { Text("왼쪽으로 돌리기") }
                            TextButton(onClick = { rotation += .32f }) { Text("오른쪽으로 돌리기") }
                        }
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(treeShape, { treeShape = !treeShape }, label = { Text("트리 모양") })
                            FilterChip(pixels, { pixels = !pixels }, label = { Text("픽셀아트") })
                        }
                    }
                }
                MiruGlassPanel {
                    Text("목표 선택", style = MaterialTheme.typography.titleLarge)
                    fun rows(parent: GoalNode, depth: Int): List<Pair<GoalNode,Int>> =
                        listOf(parent to depth) + model.childrenOf(parent.id).flatMap { rows(it, depth + 1) }
                    rows(model.root, 0).forEach { (item, depth) ->
                        FilterChip(selected = item.id == node.id, onClick = { selected = item.id; adding = false },
                            modifier = Modifier.padding(start = (depth * 8).dp),
                            label = { Text("${item.title} · ${item.type.label} · ${model.percent(item.id)}%") })
                    }
                }
                MiruGlassPanel {
                    val isAction = model.childrenOf(node.id).isEmpty()
                    if (isAction && node.id != next?.id && model.percent(node.id) < 100) {
                        OutlinedButton(enabled = !saving && !adding, onClick = { onPlanGoal(node.id, node.title) }) {
                            Text("선택한 목표를 일정에 넣기")
                        }
                    }
                    key(node.id, node.ownProgress, node.share) {
                        val hiddenAncestor = model.hiddenShareAncestor(node.id)
                        GoalEdit(node, model.percent(node.id), isAction, saving, hiddenAncestor,
                            onOpenAncestor = { ancestor ->
                                selected = ancestor.id
                                adding = false
                            }) { updated ->
                            save(model.update(updated), node.id)
                        }
                    }
                    if (adding) {
                        GoalNameForm(saving, "작은 목표 저장") { label, type ->
                            val child = GoalNode(UUID.randomUUID().toString(), node.id, label, type)
                            runCatching { model.add(child) }
                                .onSuccess { save(it, child.id) }
                                .onFailure { notice = "이 목표에는 작은 목표를 더 추가할 수 없어요." }
                        }
                        TextButton(enabled = !saving, onClick = { adding = false }) { Text("추가 취소") }
                    } else {
                        val canAdd = model.canAddChild(node.id)
                        TextButton(enabled = !saving && canAdd, onClick = { adding = true }) { Text("작은 목표 추가") }
                        if (!canAdd) Text("다른 상위 목표를 선택해 추가해 보세요.")
                    }
                }
            }
        }
        notice?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

@Composable
private fun GoalNameForm(saving: Boolean, action: String, onSave: (String, GoalType) -> Unit) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(GoalType.LIFE) }
    OutlinedTextField(name, { name = it.take(80) }, label = { Text("목표 이름") }, singleLine = true,
        enabled = !saving, modifier = Modifier.fillMaxWidth())
    Column {
        GoalType.entries.forEach { choice ->
            FilterChip(selected = type == choice, onClick = { type = choice }, enabled = !saving,
                label = { Text(choice.label) })
        }
    }
    Button(enabled = !saving && validTitle(name.trim()), onClick = { onSave(name.trim(), type) }) { Text(action) }
}

@Composable
private fun GoalEdit(
    node: GoalNode, percent: Int, leaf: Boolean, saving: Boolean, hiddenAncestor: GoalNode?,
    onOpenAncestor: (GoalNode) -> Unit, onSave: (GoalNode) -> Unit,
) {
    var progress by remember { mutableIntStateOf(node.ownProgress) }
    var visibility by remember { mutableStateOf(node.share.visibility) }
    var publicProgress by remember { mutableStateOf(node.share.progress?.toString().orEmpty()) }
    var publicTitle by remember { mutableStateOf(node.share.title.orEmpty()) }
    val currentPercent = if (leaf) progress else percent
    val publicPercent = publicProgress.toIntOrNull()?.takeIf { it in 0..100 }
    val choice = when (visibility) {
        Visibility.HIDDEN -> ShareChoice()
        Visibility.PROGRESS -> publicPercent?.let { ShareChoice(visibility, it) }
        Visibility.TITLE -> publicPercent?.takeIf { validTitle(publicTitle.trim()) }
            ?.let { ShareChoice(visibility, it, publicTitle.trim()) }
    }
    Text(node.title, style = MaterialTheme.typography.titleLarge)
    Text("진행률 ${currentPercent}%")
    if (leaf) {
        Slider(progress.toFloat(), { progress = it.roundToInt() }, valueRange = 0f..100f, enabled = !saving)
        TextButton(enabled = !saving && progress < 100, onClick = { progress = 100 }) { Text("완료로 표시") }
    }
    Text("공개 범위")
    if (hiddenAncestor != null) {
        Text("상위 목표 ‘${hiddenAncestor.title}’가 나만 보기라서 이 목표도 공유에서 가려져요.")
        TextButton(enabled = !saving, onClick = { onOpenAncestor(hiddenAncestor) }) { Text("상위 목표 확인") }
    } else if (!leaf) {
        Text("이 목표를 나만 보기로 두면 아래 목표도 공유에서 가려져요.")
    }
    listOf(Visibility.HIDDEN to "나만 보기", Visibility.PROGRESS to "진행만 공개", Visibility.TITLE to "제목도 공개").forEach { (choice, label) ->
        FilterChip(visibility == choice, { visibility = choice }, enabled = !saving, label = { Text(label) })
    }
    if (visibility != Visibility.HIDDEN) {
        Text("공유할 값을 따로 정해요. 내 진행률이 바뀌어도 공유한 값은 그대로예요.")
        OutlinedTextField(publicProgress, { publicProgress = it.filter { ch -> ch in '0'..'9' }.take(3) },
            label = { Text("공유할 진행률(0~100%)") }, singleLine = true, enabled = !saving,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        if (visibility == Visibility.TITLE) {
            OutlinedTextField(publicTitle, { publicTitle = it.take(80) },
                label = { Text("공유할 제목") }, singleLine = true, enabled = !saving)
        }
    }
    Button(enabled = !saving && choice != null && (progress != node.ownProgress || choice != node.share),
        onClick = { if (choice != null) onSave(node.copy(ownProgress = progress, share = choice)) }) {
        Text("목표 변경 저장")
    }
}

@Composable
private fun GoalDrawing(tree: GoalTree, rotation: Float, treeShape: Boolean, pixels: Boolean, onRotate: (Float) -> Unit) {
    val rotate by rememberUpdatedState(onRotate)
    Canvas(Modifier.fillMaxWidth().aspectRatio(1.25f).pointerInput(Unit) {
        detectHorizontalDragGestures { change, amount ->
            change.consume()
            rotate(amount / size.width.coerceAtLeast(1) * (Math.PI * 2).toFloat())
        }
    }) {
        val scale = size.minDimension / 3.8f
        val origin = center.copy(y = center.y - scale * .46f)
        val pieces = mutableListOf<GoalPiece>()
        fun layout(node: GoalNode, from: Offset, radius: Float, ring: Int, start: Float, span: Float) {
            val phase = rotation + start + span / 2
            val spread = scale * ring * .27f
            val depth = sin(phase) * spread
            pieces += if (treeShape) GoalPiece(node,
                origin + Offset(cos(phase) * spread, (ring - 1) * scale * .35f + depth * .2f),
                scale / (2.4f + ring * .65f), depth)
            else GoalPiece(node, from, radius, ring.toFloat())
            val children = tree.childrenOf(node.id)
            children.forEachIndexed { index, child ->
                val angle = rotation + index * (Math.PI * 2 / 3).toFloat()
                val relative = Offset(cos(angle) * radius * .81f, sin(angle) * radius * .81f)
                val part = span / children.size
                layout(child, from + relative, radius * .46f, ring + 1, start + index * part, part)
            }
        }
        layout(tree.root, origin, scale, 0, 0f, (Math.PI * 2).toFloat())
        val grid = if (pixels) 5.dp.toPx() else 1f
        fun point(value: Float): Float = if (pixels) (value / grid).roundToInt() * grid else value
        pieces.sortedBy { it.depth }.forEach { piece ->
            val node = piece.node
            val corners = if (node.type == GoalType.LEARN || node.type == GoalType.WORK) 4 else 3
            val path = Path()
            repeat(corners) { index ->
                val a = rotation + index * Math.PI * 2 / corners
                val x = point(piece.center.x + cos(a).toFloat() * piece.radius)
                val y = point(piece.center.y + sin(a).toFloat() * piece.radius)
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            val alpha = .2f + tree.percent(node.id) * .008f
            val color = Color(android.graphics.Color.parseColor(node.type.color)).copy(alpha = alpha)
            if (tree.childrenOf(node.id).isEmpty()) drawPath(path, color) else drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
        }
    }
}
