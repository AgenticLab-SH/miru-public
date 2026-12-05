package com.mysunrise.mobile.goals

// Private goal selector only. Match the drawing's outline (branch) and fill (leaf)
// with words; neither color, opacity nor rotation is needed to read this metadata.
internal fun goalSelectionDetail(tree: GoalTree, node: GoalNode): String {
    val children = tree.childrenOf(node.id).size
    val role = if (children == 0) "실행 행동" else "묶음 · 하위 목표 ${children}개"
    return "${node.type.label} · ${tree.percent(node.id)}% · $role"
}
