package ai.lifemanager.escalator.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineBeaconStoreTest {
    @Test
    fun animatesWhenSameDayBeaconAdvancesDownToNextTaskOrExtinguishes() {
        val visible = listOf("t1", "t2", "t3")
        val previous = TimelineBeaconStore.Snapshot(dateIso = "2026-11-27", taskId = "t1")

        val moved = TimelineBeaconStore.resolveTransition(
            previous = previous,
            todayDateIso = "2026-11-27",
            currentBeaconTaskId = "t2",
            visibleTaskIds = visible
        )
        assertTrue(moved.shouldAnimate)
        assertEquals("t1", moved.fromTaskId)
        assertEquals("t2", moved.toTaskId)

        val finishedLast = TimelineBeaconStore.resolveTransition(
            previous = TimelineBeaconStore.Snapshot(dateIso = "2026-11-27", taskId = "t3"),
            todayDateIso = "2026-11-27",
            currentBeaconTaskId = null,
            visibleTaskIds = visible
        )
        assertTrue(finishedLast.shouldAnimate)
        assertEquals("t3", finishedLast.fromTaskId)
        assertNull(finishedLast.toTaskId)
    }

    @Test
    fun snapsCleanlyWhenUnchangedDayRolledOverOrPreviousHidden() {
        val visible = listOf("t1", "t2")

        val unchanged = TimelineBeaconStore.resolveTransition(
            previous = TimelineBeaconStore.Snapshot(dateIso = "2026-11-27", taskId = "t1"),
            todayDateIso = "2026-11-27",
            currentBeaconTaskId = "t1",
            visibleTaskIds = visible
        )
        assertFalse(unchanged.shouldAnimate)
        assertEquals("t1", unchanged.fromTaskId)

        val dayChanged = TimelineBeaconStore.resolveTransition(
            previous = TimelineBeaconStore.Snapshot(dateIso = "2026-11-26", taskId = "t0"),
            todayDateIso = "2026-11-27",
            currentBeaconTaskId = "t1",
            visibleTaskIds = visible
        )
        assertFalse(dayChanged.shouldAnimate)
        assertEquals("t1", dayChanged.fromTaskId)

        val hiddenOld = TimelineBeaconStore.resolveTransition(
            previous = TimelineBeaconStore.Snapshot(dateIso = "2026-11-27", taskId = "missing"),
            todayDateIso = "2026-11-27",
            currentBeaconTaskId = "t1",
            visibleTaskIds = visible
        )
        assertFalse(hiddenOld.shouldAnimate)
        assertEquals("t1", hiddenOld.fromTaskId)
    }
}
