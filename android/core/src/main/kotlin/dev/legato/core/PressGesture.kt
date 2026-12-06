package dev.legato.core

import kotlin.math.hypot

/**
 * What a finger on the floating bubble means. Holding it is push-to-talk, a quick tap toggles
 * hands-free recording, and moving it before the hold sets in drags the bubble somewhere else.
 *
 * Pure and deterministic: every input carries its own time, and the caller delivers [tick]
 * at [holdDeadline] so a still finger turns into a hold.
 */
class PressGesture(
    /** How long the finger must rest before the press counts as a hold. */
    val holdMs: Long = DEFAULT_HOLD_MS,
    /** How far the finger may wander, in pixels, before the press counts as a drag. */
    val slop: Float = DEFAULT_SLOP,
) {
    sealed interface Action {
        /** The finger rested past the threshold: push-to-talk recording starts. */
        data object StartHold : Action
        /** Released after a hold: stop and transcribe. */
        data object StopHold : Action
        /** A quick press and release: toggles hands-free recording. */
        data object Tap : Action
        /** The finger moved before the hold set in: the bubble is being repositioned. */
        data object DragStart : Action
        /** The finger's offset from where it first touched the bubble. */
        data class Drag(val dx: Float, val dy: Float) : Action
        data object DragEnd : Action
    }

    enum class State { IDLE, PRESSED, HOLDING, DRAGGING }

    var state: State = State.IDLE
        private set

    private var downAt = 0L
    private var downX = 0f
    private var downY = 0f

    /** When to call [tick] so a resting finger becomes a hold, or null when no press is waiting. */
    val holdDeadline: Long? get() = if (state == State.PRESSED) downAt + holdMs else null

    fun down(timeMs: Long, x: Float, y: Float): Action? {
        // A second finger, or a press whose release got lost: the first one stands.
        if (state != State.IDLE) return null
        state = State.PRESSED
        downAt = timeMs
        downX = x
        downY = y
        return null
    }

    /**
     * [busy] is true while a recording or a transcription is already going on, where a hold
     * cannot start another one. The press then stays a tap, so it still stops the recording.
     */
    fun move(timeMs: Long, x: Float, y: Float, busy: Boolean = false): Action? = when (state) {
        State.PRESSED -> {
            val dx = x - downX
            val dy = y - downY
            if (hypot(dx, dy) > slop) {
                state = State.DRAGGING
                Action.DragStart
            } else {
                // Moves can arrive ahead of the timer; a hold that is due starts here too.
                tick(timeMs, busy)
            }
        }
        State.DRAGGING -> Action.Drag(x - downX, y - downY)
        // Once recording, the finger can wander: it must not turn into a drag.
        State.HOLDING, State.IDLE -> null
    }

    fun tick(timeMs: Long, busy: Boolean = false): Action? {
        if (state != State.PRESSED || busy || timeMs - downAt < holdMs) return null
        state = State.HOLDING
        return Action.StartHold
    }

    fun up(timeMs: Long): Action? {
        val was = state
        state = State.IDLE
        return when (was) {
            // A late release without the hold having started is still a tap: a recording
            // that would begin and end at once is worth nothing.
            State.PRESSED -> Action.Tap
            State.HOLDING -> Action.StopHold
            State.DRAGGING -> Action.DragEnd
            State.IDLE -> null
        }
    }

    /** The system took the touch away. What was said during a hold is kept. */
    fun cancel(): Action? {
        val was = state
        state = State.IDLE
        return when (was) {
            State.HOLDING -> Action.StopHold
            State.DRAGGING -> Action.DragEnd
            State.PRESSED, State.IDLE -> null
        }
    }

    companion object {
        const val DEFAULT_HOLD_MS = 350L
        const val DEFAULT_SLOP = 24f
    }
}
