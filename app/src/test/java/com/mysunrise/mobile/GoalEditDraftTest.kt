package com.mysunrise.mobile

import com.mysunrise.mobile.goals.*
import org.junit.Test

class GoalEditDraftTest {
    private val root = GoalNode("root", null, "root", GoalType.LIFE, share = ShareChoice(Visibility.PROGRESS, 10))
    private val first = GoalNode("first", root.id, "first", GoalType.LEARN, 20,
        ShareChoice(Visibility.TITLE, 30, "saved title"))
    private val second = GoalNode("second", root.id, "second", GoalType.WORK, 55)

    @Test fun unsavedDraftDoesNotChangeEitherSavedExport() {
        val model = GoalTree(listOf(root, first, second))
        val draft = GoalEditDraft(first).copy(progress = 90, publicProgress = "70", publicTitle = "draft title")
        check(model.action(first.id) == first)
        check(model.publicProjection() == listOf(PublicGoal(10), PublicGoal(30, "saved title")))
        check(model.anonymousExport() == listOf(10, 30))
        check(draft.updatedNode() == first.copy(ownProgress = 90, share = ShareChoice(Visibility.TITLE, 70, "draft title")))
        check(draft.publicTitle == "draft title")
    }

    @Test fun changingGoalOrReopeningSavedNodeStartsFromThatNodeOnly() {
        val draft = GoalEditDraft(first).copy(progress = 99, publicTitle = "unsaved")
        val otherDraft = GoalEditDraft(second)
        check(otherDraft.original == second && otherDraft.progress == 55)
        check(otherDraft.visibility == Visibility.HIDDEN && otherDraft.publicTitle.isEmpty())
        check(GoalEditDraft(first).publicTitle == "saved title")
        val saved = checkNotNull(draft.updatedNode())
        val reopened = GoalEditDraft(saved)
        check(reopened.progress == 99 && reopened.publicTitle == "unsaved")
        check(reopened.updatedNode() == saved)
        check(GoalEditDraft(first.copy(ownProgress = 100)).progress == 100)
    }

    @Test fun invalidTextSurvivesAsDraftButCannotBecomeSavedPublicData() {
        val invalid = GoalEditDraft(first).copy(publicProgress = "101", publicTitle = "")
        check(invalid.updatedNode() == null)
        check(invalid.publicProgress == "101" && invalid.publicTitle.isEmpty())
        check(invalid.copy(publicProgress = "40").updatedNode() == null)
        val progressOnly = invalid.copy(visibility = Visibility.PROGRESS, publicProgress = "40")
        check(progressOnly.updatedNode()?.share == ShareChoice(Visibility.PROGRESS, 40))
        check(invalid.copy(visibility = Visibility.HIDDEN).updatedNode()?.share == ShareChoice())
    }

    @Test fun savingChildDraftCannotExposeItUnderHiddenAncestor() {
        val model = GoalTree(listOf(root.copy(share = ShareChoice()), first, second))
        val draft = GoalEditDraft(first).copy(publicProgress = "77", publicTitle = "visible when parent allows")
        val saved = model.update(checkNotNull(draft.updatedNode()))
        check(saved.publicProjection().isEmpty())
        check(saved.anonymousExport().isEmpty())
        check(saved.update(root).publicProjection() ==
            listOf(PublicGoal(10), PublicGoal(77, "visible when parent allows")))
    }
}
