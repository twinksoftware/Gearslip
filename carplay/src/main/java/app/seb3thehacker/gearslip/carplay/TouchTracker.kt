package app.seb3thehacker.gearslip.carplay

import app.seb3thehacker.gearslip.carplay.input.TouchReports

/**
 * Turns the car's HID touch reports (a snapshot of every contact slot, down or not) into the
 * pointer events Android uses: DOWN for the first finger, POINTER_DOWN and POINTER_UP for the
 * others, MOVE, and UP for the last one. Each event carries every finger that is down, with the
 * one the event is about at actionIndex, as a MotionEvent would.
 *
 * Written for Gearslip.
 */
internal class TouchTracker {
    private class State(
        var x: Float,
        var y: Float,
    )

    /** Fingers down right now, by slot, in the order they went down. */
    private val down = LinkedHashMap<Int, State>()

    @Synchronized
    fun reset() {
        down.clear()
    }

    @Synchronized
    fun update(
        contacts: List<TouchReports.Contact>,
        emit: (action: Int, actionIndex: Int, points: List<CarPlaySession.Finger>) -> Unit,
    ) {
        // Fingers lifted: a slot reported up, or a slot missing from a report that names others.
        val reported = contacts.associateBy { it.slot }
        for (slot in down.keys.toList()) {
            val contact = reported[slot]
            if (contact == null || !contact.down) {
                val index = down.keys.indexOf(slot)
                contact?.let { down[slot]?.apply { x = it.xPixels.toFloat(); y = it.yPixels.toFloat() } }
                val action = if (down.size == 1) ACTION_UP else ACTION_POINTER_UP
                emit(action, index, points())
                down.remove(slot)
            }
        }
        // Fingers that moved.
        var moved = false
        for (contact in contacts) {
            if (!contact.down) continue
            val state = down[contact.slot] ?: continue
            val x = contact.xPixels.toFloat()
            val y = contact.yPixels.toFloat()
            if (state.x != x || state.y != y) {
                state.x = x
                state.y = y
                moved = true
            }
        }
        if (moved) emit(ACTION_MOVE, 0, points())
        // Fingers that went down.
        for (contact in contacts) {
            if (!contact.down || contact.slot in down) continue
            down[contact.slot] = State(contact.xPixels.toFloat(), contact.yPixels.toFloat())
            val action = if (down.size == 1) ACTION_DOWN else ACTION_POINTER_DOWN
            emit(action, down.size - 1, points())
        }
    }

    private fun points(): List<CarPlaySession.Finger> =
        down.map { (slot, state) -> CarPlaySession.Finger(slot, state.x, state.y) }

    private companion object {
        // MotionEvent's values, which Gearslip's Projection.onTouch takes.
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_POINTER_UP = 6
    }
}
