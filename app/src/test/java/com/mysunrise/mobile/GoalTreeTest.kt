package com.mysunrise.mobile

import com.mysunrise.mobile.goals.*
import org.junit.Assert.*
import org.junit.Test

class GoalTreeTest {
    private val root = GoalNode("root", null, "내 아침", GoalType.LIFE)
    private val group = GoalNode("group", "root", "개인 그룹", GoalType.HEALTH)
    private val first = GoalNode("first", "group", "걷기", GoalType.HEALTH, 100)
    private val second = GoalNode("second", "group", "물", GoalType.LIFE, 20)
    private val third = GoalNode("third", "root", "읽기", GoalType.LEARN, 0)

    @Test fun progressCountsEachLeafOnceAndDefaultsToPrivate() {
        val tree = GoalTree(listOf(root, group, first, second, third))
        assertEquals(40, tree.percent(root.id))
        assertEquals(60, tree.percent(group.id))
        assertTrue(tree.publicProjection().isEmpty())
    }

    @Test fun persistingExplicitPublicSnapshotNeverExportsPrivateHierarchy() {
        val shared = first.copy(share = ShareChoice(Visibility.TITLE, 60, "공개 제목"))
        val tree = GoalTree(listOf(root, group, shared, second, third))
        val reopened = decodeGoals(encodeGoals(tree))
        assertEquals(tree.snapshot(), reopened.snapshot())
        val changed = reopened.update(second.copy(title = "새 비공개 제목", ownProgress = 0))
        assertEquals(reopened.publicJson(), changed.publicJson())
        assertEquals(listOf(PublicGoal(60, "공개 제목")), changed.publicProjection())
        assertFalse(changed.publicJson().contains("group"))
        assertTrue(changed.update(shared.copy(share = ShareChoice())).publicProjection().isEmpty())
    }

    @Test fun invalidStorageCannotBeReadAsAnEmptyGoalList() {
        assertThrows(IllegalArgumentException::class.java) { decodeGoals("""{"version":7,"goals":[]}""") }
        assertThrows(IllegalArgumentException::class.java) { GoalTree(listOf(root, third.copy(parentId = "missing"))) }
    }
}
