package app.seb3thehacker.gearslip.protocol

/**
 * Turns the car's touches into gestures Android accepts. Android only treats a touch as a press
 * when it starts with ACTION_DOWN, and some head units never send one: a 2020 Subaru (Harman,
 * issue #81) starts each press with POINTER_DOWN, sends quick taps as a bare UP, and lifts the
 * last of two fingers with UP twice. Nothing on the screen reacted to its taps. This keeps track
 * of which fingers are down and rewrites, or adds, the actions a well-formed gesture needs. A car
 * that already sends proper gestures passes through unchanged.
 */
internal class TouchSequence {
    private val down = mutableSetOf<Int>()

    /** How many touches this drive needed fixing, for the log. */
    var fixed = 0
        private set

    /** The touches to hand on, in order: usually [touch] alone, sometimes a press added before it. */
    fun next(touch: InputProtocol.Touch): List<InputProtocol.Touch> {
        val one = touch.points.size == 1
        val out = when (touch.action) {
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
        if (out.size != 1 || out[0].action != touch.action) fixed++
        out.forEach(::track)
        return out
    }

    private fun track(touch: InputProtocol.Touch) {
        val id = touch.points[touch.actionIndex].id
        when (touch.action) {
            DOWN -> { down.clear(); down += touch.points.map { it.id } }
            POINTER_DOWN -> down += id
            POINTER_UP -> down -= id
            UP -> down.clear()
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
