package com.mysunrise.mobile.goals

import kotlin.math.roundToInt

internal enum class GoalType(val label: String, val color: String, val mark: String) {
    HEALTH("건강", "#009E73", "○"), LEARN("학습", "#56B4E9", "◇"),
    WORK("업무", "#E69F00", "□"), LIFE("생활", "#CC79A7", "△")
}
internal enum class Visibility { HIDDEN, PROGRESS, TITLE }
internal fun validTitle(value: String) = value.isNotBlank() && value.length <= 80 &&
    value.none { it.code < 32 || it.code == 127 || it.code in 0x202A..0x202E || it.code in 0x2066..0x2069 }

// Explicitly approved snapshot. Never calculated from private descendants.
internal data class ShareChoice(val visibility: Visibility = Visibility.HIDDEN,
    val progress: Int? = null, val title: String? = null) {
    init {
        when (visibility) {
            Visibility.HIDDEN -> require(progress == null && title == null)
            Visibility.PROGRESS -> require(progress != null && progress in 0..100 && title == null)
            Visibility.TITLE -> require(progress != null && progress in 0..100 && title != null && validTitle(title))
        }
    }
}
internal data class GoalNode(val id: String, val parentId: String?, val title: String,
    val type: GoalType, val ownProgress: Int = 0, val share: ShareChoice = ShareChoice()) {
    init {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(validTitle(title) && ownProgress in 0..100)
    }
}
// Only this DTO may reach public preview/serialization; no private identifiers or topology.
internal data class PublicGoal(val progress: Int, val title: String? = null) {
    init { require(progress in 0..100 && (title == null || validTitle(title))) }
}
internal class GoalTree(input: List<GoalNode>) {
    companion object { const val MAX_NODES = 81; const val MAX_DEPTH = 5; const val MAX_CHILDREN = 3 }
    private val nodes = input.toList()
    private val byId = nodes.associateBy { it.id }
    private val children = nodes.groupBy { it.parentId }
    val root: GoalNode
    init {
        require(nodes.size in 1..MAX_NODES && byId.size == nodes.size)
        root = requireNotNull(children[null]?.singleOrNull())
        require(nodes.all { it.parentId == null || it.parentId in byId })
        val visited = mutableSetOf<String>()
        fun walk(node: GoalNode, depth: Int) {
            require(depth <= MAX_DEPTH && visited.add(node.id))
            val kids = children[node.id].orEmpty()
            require(kids.size <= MAX_CHILDREN)
            kids.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
        require(visited.size == nodes.size) // cycles / disconnected components
    }
    fun snapshot(): List<GoalNode> = nodes.toList()
    fun action(id: String): GoalNode? = byId[id]?.takeIf { children[it.id].isNullOrEmpty() }
    fun childrenOf(id: String): List<GoalNode> { require(id in byId); return children[id].orEmpty().toList() }
    fun canAddChild(id: String): Boolean {
        var parent = requireNotNull(byId[id]).parentId
        var depth = 0
        while (parent != null) {
            depth++
            parent = byId.getValue(parent).parentId
        }
        return nodes.size < MAX_NODES && depth < MAX_DEPTH && childrenOf(id).size < MAX_CHILDREN
    }
    fun privateProgress(id: String): Double {
        fun actions(node: GoalNode): List<Int> {
            val kids = childrenOf(node.id)
            return if (kids.isEmpty()) listOf(node.ownProgress) else kids.flatMap(::actions)
        }
        return actions(requireNotNull(byId[id])).average()
    }
    fun percent(id: String): Int = privateProgress(id).roundToInt()
    fun nextAction(): GoalNode? {
        fun firstOpen(node: GoalNode): GoalNode? {
            val branches = children[node.id].orEmpty()
            if (branches.isEmpty()) return node.takeIf { it.ownProgress < 100 }
            return branches.firstNotNullOfOrNull(::firstOpen)
        }
        return firstOpen(root)
    }
    fun update(node: GoalNode): GoalTree {
        require(node.id in byId)
        return GoalTree(nodes.map { if (it.id == node.id) node else it })
    }
    fun add(node: GoalNode): GoalTree {
        require(node.parentId != null && node.id !in byId)
        return GoalTree(nodes + node)
    }
    fun removeBranch(id: String): GoalTree {
        require(id in byId && id != root.id)
        val removed = mutableSetOf<String>()
        fun walk(key: String) { removed.add(key); children[key].orEmpty().forEach { walk(it.id) } }
        walk(id); return GoalTree(nodes.filterNot { it.id in removed })
    }
    fun hiddenShareAncestor(id: String): GoalNode? =
        generateSequence(byId.getValue(id).parentId) { byId.getValue(it).parentId }
            .map(byId::getValue).lastOrNull { it.share.visibility == Visibility.HIDDEN }

    fun publicProjection(): List<PublicGoal> = nodes.mapNotNull { node ->
        val s = node.share
        if (s.visibility == Visibility.HIDDEN || hiddenShareAncestor(node.id) != null) null
        else PublicGoal(requireNotNull(s.progress), s.title)
    }.sortedWith(compareBy<PublicGoal> { it.title ?: "" }.thenBy { it.progress })
    fun anonymousExport(): List<Int> = publicProjection().map { it.progress }.sorted()
    fun publicJson(): String = publicProjection().joinToString(",", "{\"items\":[", "]}") { item ->
        val title = item.title?.let { ",\"title\":" + jsonString(it) }.orEmpty()
        "{\"progress\":${item.progress}$title}"
    }
}

// JSON allowlist writer; escape every non-ASCII UTF-16 unit as well as quotes/backslash.
private fun jsonString(value: String): String = buildString {
    append('"')
    value.forEach { ch ->
        when (ch) {
            '"', '\\' -> { append('\\'); append(ch) }
            in ' '..'~' -> append(ch)
            else -> { append("\\u"); append(ch.code.toString(16).padStart(4, '0')) }
        }
    }
    append('"')
}
