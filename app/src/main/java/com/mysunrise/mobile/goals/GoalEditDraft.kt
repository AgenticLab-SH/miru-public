package com.mysunrise.mobile.goals

// A local, unsaved editor snapshot. Sharing always reads GoalTree, never this draft.
internal data class GoalEditDraft(
    val original: GoalNode,
    val progress: Int = original.ownProgress,
    val visibility: Visibility = original.share.visibility,
    val publicProgress: String = original.share.progress?.toString().orEmpty(),
    val publicTitle: String = original.share.title.orEmpty(),
) {
    fun updatedNode(): GoalNode? {
        if (progress !in 0..100) return null
        val publicPercent = publicProgress.toIntOrNull()?.takeIf { it in 0..100 }
        val choice = when (visibility) {
            Visibility.HIDDEN -> ShareChoice()
            Visibility.PROGRESS -> publicPercent?.let { ShareChoice(visibility, it) }
            Visibility.TITLE -> publicPercent?.takeIf { validTitle(publicTitle.trim()) }
                ?.let { ShareChoice(visibility, it, publicTitle.trim()) }
        } ?: return null
        return original.copy(ownProgress = progress, share = choice)
    }
}
