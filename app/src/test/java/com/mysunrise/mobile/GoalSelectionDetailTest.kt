package com.mysunrise.mobile

import com.mysunrise.mobile.goals.*
import org.junit.Test

class GoalSelectionDetailTest {
    @Test fun equalTypeAndProgressStillDistinguishBranchFromAction() {
        val root = GoalNode("root", null, "합성 목표", GoalType.LEARN, 0)
        val first = GoalNode("first", root.id, "행동 하나", GoalType.LEARN, 40)
        val second = GoalNode("second", root.id, "행동 둘", GoalType.LEARN, 40)
        val tree = GoalTree(listOf(root, first, second))
        check(goalSelectionDetail(tree, root) == "학습 · 40% · 묶음 · 하위 목표 2개")
        check(goalSelectionDetail(tree, first) == "학습 · 40% · 실행 행동")
        check(goalSelectionDetail(tree, second) == goalSelectionDetail(tree, first))
    }

    @Test fun labelsFollowCurrentTreeAndPreserveAllTypeNamesAndPercentages() {
        val root = GoalNode("root", null, "합성 목표", GoalType.LIFE, 15)
        val alone = GoalTree(listOf(root))
        check(goalSelectionDetail(alone, root) == "생활 · 15% · 실행 행동")
        val first = GoalNode("first", root.id, "행동", GoalType.WORK, 100)
        val second = GoalNode("second", root.id, "행동", GoalType.HEALTH, 0)
        val third = GoalNode("third", root.id, "행동", GoalType.LEARN, 50)
        val tree = alone.add(first).add(second).add(third)
        check(goalSelectionDetail(tree, root) == "생활 · 50% · 묶음 · 하위 목표 3개")
        check(goalSelectionDetail(tree, first) == "업무 · 100% · 실행 행동")
        check(goalSelectionDetail(tree, second) == "건강 · 0% · 실행 행동")
        check(goalSelectionDetail(tree, third) == "학습 · 50% · 실행 행동")
        val changed = tree.removeBranch(first.id)
        check(goalSelectionDetail(changed, root) == "생활 · 25% · 묶음 · 하위 목표 2개")
    }

    @Test fun readingPrivateDetailsDoesNotChangeApprovedPublicProjection() {
        val root = GoalNode("root", null, "비공개 실제 제목", GoalType.LIFE, share = ShareChoice(Visibility.PROGRESS, 12))
        val hidden = GoalNode("hidden", root.id, "숨긴 묶음", GoalType.WORK)
        val child = GoalNode("child", hidden.id, "가린 행동", GoalType.LEARN, 100,
            ShareChoice(Visibility.TITLE, 90, "가려진 공개 제목"))
        val visible = GoalNode("visible", root.id, "개인 이름", GoalType.HEALTH, 80,
            ShareChoice(Visibility.TITLE, 35, "허용한 공개 제목"))
        val tree = GoalTree(listOf(root, hidden, child, visible))
        val before = tree.snapshot()
        val exported = tree.publicJson()
        check(goalSelectionDetail(tree, hidden) == "업무 · 100% · 묶음 · 하위 목표 1개")
        check(goalSelectionDetail(tree, visible) == "건강 · 80% · 실행 행동")
        check(tree.snapshot() == before)
        check(tree.publicProjection() == listOf(PublicGoal(12), PublicGoal(35, "허용한 공개 제목")))
        check(tree.anonymousExport() == listOf(12, 35))
        check(tree.publicJson() == exported)
        check(listOf("업무", "건강", "하위 목표", "실행 행동", "가려진 공개 제목").none { it in exported })
    }
}
