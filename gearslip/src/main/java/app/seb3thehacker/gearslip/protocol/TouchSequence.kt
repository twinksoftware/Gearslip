package app.seb3thehacker.gearslip.protocol

import app.seb3thehacker.gearslip.TouchPoint

/**
 * Turns the car's touches into gestures Android accepts. Android only treats a touch as a press
 * when it starts with ACTION_DOWN, and some head units never send one: a 2020 Subaru (Harman,
 * issue #81) starts each press with POINTER_DOWN, sends quick taps as a bare UP, and lifts the
 * last of two fingers with UP twice. Nothing on the screen reacted to its taps. This keeps track
 * of which fingers are down and rewrites, or adds, the actions a well-formed gesture needs. A car
 * that already sends proper gestures passes through unchanged.
 *
 * It also stands in for positions the car garbled ([InputProtocol.Touch.unknown]): such a finger
 * keeps the last position it had, so a lift lands where the finger was. A touch with a garbled
 * finger that has no position yet is dropped; the gesture repair above starts the press on the
 * next good one.
 */
internal class TouchSequence {
    private val down = mutableSetOf<Int>()
    private val last = mutableMapOf<Int, TouchPoint>()

    /** How many touches this drive needed fixing, for the log. */
    var fixed = 0
        private set

    /** How many touches this drive came with a garbled position, for the log. */
    var garbled = 0
        private set

    /** No finger is down: the next touch starts a gesture. */
    val idle: Boolean get() = down.isEmpty()

    /** The touches to hand on, in order: usually [touch] alone, sometimes a press added before it, or none. */
    fun next(touch: InputProtocol.Touch): List<InputProtocol.Touch> {
        val known = known(touch) ?: return emptyList()
        val out = repair(known)
        if (out.size != 1 || out[0].action != known.action) fixed++
        out.forEach(::track)
        return out
    }

    /** [touch] with each garbled finger at its last position; null if one has none. */
    private fun known(touch: InputProtocol.Touch): InputProtocol.Touch? {
        if (touch.unknown.isEmpty()) return touch
        garbled++
        val points = touch.points.map { point ->
            if (point.id in touch.unknown) last[point.id] ?: return null else point
        }
        return touch.copy(points = points, unknown = emptySet())
    }

    private fun repair(touch: InputProtocol.Touch): List<InputProtocol.Touch> {
        val one = touch.points.size == 1
        return when (touch.action) {
            DOWN -> listOf(touch)
            POINTER_DOWN -> if (down.isEmpty() && one) listOf(touch.copy(action = DOWN)) else listOf(touch)
            MOVE -> if (down.isEmpty() && one) listOf(touch.copy(action = DOWN), touch) else listOf(touch)
            UP -> when {
                !one -> listOf(touch.copy(action = POINTER_UP))
                down.isEmpty() -> listOf(touch.copy(action = DOWN), touch)
                else -> listOf(touch)
            }
            POINTER_UP -> if (one) listOf(touch.copy(action = UP)) else listOf(touch)
            else -> listOf(touch)
        }
    }

    private fun track(touch: InputProtocol.Touch) {
        touch.points.forEach { last[it.id] = it }
        val id = touch.points[touch.actionIndex].id
        when (touch.action) {
            DOWN -> {
                down.clear()
                down += touch.points.map { it.id }
                last.keys.retainAll(down)
            }
            POINTER_DOWN -> down += id
            POINTER_UP -> { down -= id; last -= id }
            UP -> { down.clear(); last.clear() }
        }
    }

    private companion object {
        const val DOWN = 0
        const val UP = 1
        const val MOVE = 2
        const val POINTER_DOWN = 5
        const val POINTER_UP = 6
    }
}
