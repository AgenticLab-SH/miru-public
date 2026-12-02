package com.mysunrise.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class FocusSessionTest {
    @Test fun anExpiredRunSettlesOnceAfterReopening() {
        val now = Instant.parse("2026-11-23T14:50:00Z")
        val day = LocalDate.parse("2026-11-23")
        val run = FocusRun("run-1", day, 25, now.plusSeconds(25 * 60L))
        val state = FocusState(75, run)
        assertEquals(1500L, run.remainingSeconds(now))
        assertEquals(state, state.settled(now))
        val reopened = decodeFocus(encodeFocus(state))
        assertEquals(state, reopened)

        val settled = reopened.settled(run.deadline)
        assertNull(settled.active)
        assertEquals(listOf(FocusSession(run.id, day, 25)), settled.sessions)
        assertEquals(75, settled.weeklyGoal)
        assertEquals(settled, decodeFocus(encodeFocus(settled)).settled(run.deadline.plusSeconds(60)))
    }
}
