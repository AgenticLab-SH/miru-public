package com.mysunrise.mobile

import com.mysunrise.mobile.goals.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoalTreeTest {
    @get:Rule val files = TemporaryFolder()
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
        val publicRoot = root.copy(share = ShareChoice(Visibility.PROGRESS, 24))
        val publicGroup = group.copy(share = ShareChoice(Visibility.PROGRESS, 30))
        val tree = GoalTree(listOf(publicRoot, publicGroup, shared, second, third))
        val reopened = decodeGoals(encodeGoals(tree))
        assertEquals(tree.snapshot(), reopened.snapshot())
        val changed = reopened.update(second.copy(title = "새 비공개 제목", ownProgress = 0))
        assertEquals(reopened.publicJson(), changed.publicJson())
        assertEquals(listOf(PublicGoal(24), PublicGoal(30), PublicGoal(60, "공개 제목")), changed.publicProjection())
        assertFalse(changed.publicJson().contains("group"))
        assertEquals(listOf(PublicGoal(24), PublicGoal(30)),
            changed.update(shared.copy(share = ShareChoice())).publicProjection())
    }

    @Test fun invalidStorageCannotBeReadAsAnEmptyGoalList() {
        assertThrows(IllegalArgumentException::class.java) { decodeGoals("""{"version":7,"goals":[]}""") }
        assertThrows(IllegalArgumentException::class.java) { GoalTree(listOf(root, third.copy(parentId = "missing"))) }
    }

    @Test fun nextActionFollowsTreeOrderAndSkipsCompletedLeavesAfterReopening() {
        val tree = GoalTree(listOf(root, group, first, third, second))
        val reopened = decodeGoals(encodeGoals(tree))
        assertEquals(second.id, reopened.nextAction()?.id)
        val remaining = reopened.update(second.copy(ownProgress = 100))
        assertEquals(third.id, remaining.nextAction()?.id)
        assertNull(remaining.update(third.copy(ownProgress = 100)).nextAction())
        assertEquals(root.id, GoalTree(listOf(root)).nextAction()?.id)
    }

    @Test fun completingScheduledActionIsIdempotentAndKeepsOtherGoalsAndPublicSnapshot() {
        val path = files.root.toPath().resolve("goals.json")
        val firstStore = GoalStore(path)
        val shared = second.copy(share = ShareChoice(Visibility.PROGRESS, 20))
        val before = GoalTree(listOf(root.copy(share = ShareChoice(Visibility.PROGRESS, 10)),
            group.copy(share = ShareChoice(Visibility.PROGRESS, 15)), first, shared, third))
        firstStore.write(null, before)
        val reopened = GoalStore(path)
        assertFalse(reopened.completeAction(group.id))
        assertFalse(reopened.completeAction("missing"))
        assertTrue(reopened.completeAction(shared.id))
        assertTrue(reopened.completeAction(shared.id))
        assertThrows(IllegalStateException::class.java) { firstStore.write(before, before.update(third.copy(ownProgress = 50))) }
        val after = checkNotNull(firstStore.read())
        assertEquals(before.update(shared.copy(ownProgress = 100)).snapshot(), after.snapshot())
        assertEquals(before.publicJson(), after.publicJson())
        assertTrue(PublicGoal(20) in after.publicProjection())
    }

    @Test fun privateAncestorHidesSavedChildFromAllExportsAfterReopeningAndCompletingItsSchedule() {
        val path = files.root.toPath().resolve("goals-private-parent.json")
        val goalStore = GoalStore(path)
        val publicRoot = root.copy(share = ShareChoice(Visibility.PROGRESS, 24))
        val publicGroup = group.copy(share = ShareChoice(Visibility.PROGRESS, 42))
        val sharedChild = second.copy(share = ShareChoice(Visibility.TITLE, 73, "산책"))
        val publicSibling = third.copy(share = ShareChoice(Visibility.TITLE, 55, "독서"))
        val before = GoalTree(listOf(publicRoot, publicGroup, first, sharedChild, publicSibling))
        goalStore.write(null, before)
        assertTrue(PublicGoal(73, "산책") in before.publicProjection())
        goalStore.write(before, before.update(group))
        val schedules = DatedScheduleStore(files.root.toPath().resolve("schedules-private-parent.json"))
        val start = java.time.LocalDateTime.parse("2026-12-04T17:00")
        val schedule = DatedSchedule("sample", "개인 일정", start, start.plusMinutes(30),
            fixed = false, goalActionId = sharedChild.id)
        schedules.save(schedule)
        val reopened = GoalStore(path)
        assertEquals(ScheduleActionResult.DONE,
            ScheduleReminderActions(schedules, reopened).recordProgress(schedule, ReminderAction.COMPLETE))
        val after = checkNotNull(reopened.read())
        assertEquals(100, after.percent(sharedChild.id))
        assertEquals(ScheduleProgress.DONE, schedules.read().single().progress)
        assertEquals(sharedChild.share, after.action(sharedChild.id)?.share)
        assertEquals(group.id, after.hiddenShareAncestor(sharedChild.id)?.id)
        assertEquals(listOf(PublicGoal(24), PublicGoal(55, "독서")), after.publicProjection())
        assertEquals(listOf(24, 55), after.anonymousExport())
        assertEquals("{\"items\":[{\"progress\":24},{\"progress\":55,\"title\":\"\\ub3c5\\uc11c\"}]}", after.publicJson())
        val privateRoot = after.update(publicRoot.copy(share = ShareChoice()))
        assertTrue(privateRoot.publicProjection().isEmpty())
        assertTrue(privateRoot.anonymousExport().isEmpty())
    }
}
