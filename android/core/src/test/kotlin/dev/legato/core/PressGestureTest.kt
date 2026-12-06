package dev.legato.core

import dev.legato.core.PressGesture.Action
import dev.legato.core.PressGesture.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PressGestureTest {
    private val gesture = PressGesture(holdMs = 350, slop = 10f)

    @Test fun holdRecordsUntilRelease() {
        assertNull(gesture.down(0, 100f, 100f))
        assertEquals(350L, gesture.holdDeadline)
        assertNull(gesture.tick(200))
        assertEquals(Action.StartHold, gesture.tick(350))
        assertNull(gesture.holdDeadline)
        assertNull(gesture.tick(400))
        // Once recording, a wandering finger does not drag the bubble.
        assertNull(gesture.move(900, 300f, 300f))
        assertEquals(State.HOLDING, gesture.state)
        assertEquals(Action.StopHold, gesture.up(2000))
        assertEquals(State.IDLE, gesture.state)
    }

    @Test fun quickPressIsATap() {
        gesture.down(1000, 0f, 0f)
        assertNull(gesture.move(1050, 3f, -4f))
        assertEquals(Action.Tap, gesture.up(1100))
        assertEquals(State.IDLE, gesture.state)
        assertNull(gesture.tick(2000))
    }

    @Test fun movingBeforeTheHoldDragsAndNeverRecords() {
        gesture.down(0, 50f, 50f)
        assertNull(gesture.move(20, 55f, 55f))
        assertEquals(Action.DragStart, gesture.move(40, 50f, 70f))
        assertNull(gesture.holdDeadline)
        assertNull(gesture.tick(500))
        assertEquals(Action.Drag(10f, 40f), gesture.move(600, 60f, 90f))
        assertEquals(Action.Drag(0f, 0f), gesture.move(700, 50f, 50f))
        assertEquals(Action.DragEnd, gesture.up(800))
        assertEquals(State.IDLE, gesture.state)
    }

    @Test fun aLateMoveStartsTheHoldTheTimerMissed() {
        gesture.down(0, 0f, 0f)
        assertEquals(Action.StartHold, gesture.move(360, 2f, 2f))
        assertEquals(Action.StopHold, gesture.up(900))
    }

    @Test fun aLateReleaseWithoutAHoldIsStillATap() {
        gesture.down(0, 0f, 0f)
        assertEquals(Action.Tap, gesture.up(5000))
    }

    @Test fun holdingWhileBusyStaysATap() {
        gesture.down(0, 0f, 0f)
        assertNull(gesture.tick(400, busy = true))
        assertNull(gesture.move(500, 1f, 1f, busy = true))
        assertEquals(State.PRESSED, gesture.state)
        assertEquals(Action.Tap, gesture.up(600))
    }

    @Test fun cancelKeepsAHoldAndDropsAPress() {
        gesture.down(0, 0f, 0f)
        assertNull(gesture.cancel())
        assertEquals(State.IDLE, gesture.state)

        gesture.down(1000, 0f, 0f)
        gesture.tick(1350)
        assertEquals(Action.StopHold, gesture.cancel())

        gesture.down(2000, 0f, 0f)
        gesture.move(2010, 40f, 0f)
        assertEquals(Action.DragEnd, gesture.cancel())
        assertNull(gesture.cancel())
    }

    @Test fun strayEventsAreIgnored() {
        assertNull(gesture.up(0))
        assertNull(gesture.move(0, 5f, 5f))
        assertNull(gesture.tick(1000))
        gesture.down(0, 0f, 0f)
        // A second press before the first ends does not restart the clock.
        assertNull(gesture.down(300, 90f, 90f))
        assertEquals(Action.StartHold, gesture.tick(350))
    }

    @Test fun defaults() {
        assertEquals(350L, PressGesture().holdMs)
        assertEquals(350L, PressGesture.DEFAULT_HOLD_MS)
    }
}
