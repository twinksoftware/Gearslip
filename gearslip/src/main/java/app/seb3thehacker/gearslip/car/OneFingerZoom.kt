package app.seb3thehacker.gearslip.car

import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.host.CarAppConnection
import kotlin.math.pow

internal class OneFingerZoomState {
    /** The touch now on the map is a double tap's second one. */
    var zooming = false
}

/**
 * Zoom for cars whose touch screen reports one finger, as many CarPlay cars do, so a pinch never
 * arrives. A double tap zooms in on that spot; holding its second tap and dragging zooms smoothly,
 * down for in and up for out. A single tap reaches the app once no second one has followed.
 *
 * Does nothing unless [enabled]. It reads touches before the other gesture detectors and consumes
 * a double tap's second one, so the map doesn't pan while it zooms.
 */
internal fun Modifier.oneFingerZoom(
    connection: CarAppConnection,
    state: OneFingerZoomState,
    enabled: () -> Boolean,
): Modifier = pointerInput(connection) {
    awaitEachGesture {
        var down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        state.zooming = false
        if (!enabled()) return@awaitEachGesture
        while (true) {
            // A drag is the other detectors' to handle.
            val tap = awaitTap(down) ?: return@awaitEachGesture
            val second = withTimeoutOrNull(SECOND_TAP_MS) {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            }
            if (second == null) {
                log.i("one tap, no second within $SECOND_TAP_MS ms")
                connection.surfaceClick(tap.x, tap.y)
                return@awaitEachGesture
            }
            if ((second.position - tap).getDistance() <= SAME_SPOT.toPx()) {
                down = second
                break
            }
            // Too far off to be a double tap: two taps of their own.
            log.i("second tap ${(second.position - tap).getDistance().toInt()} px away - not a double tap")
            connection.surfaceClick(tap.x, tap.y)
            down = second
        }

        state.zooming = true
        down.consume()
        val focus = down.position
        var lastY = focus.y
        var dragging = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!dragging && (change.position - focus).getDistance() > viewConfiguration.touchSlop) dragging = true
            if (dragging && change.position.y != lastY) {
                val perDoubling = size.height * DRAG_PER_DOUBLING
                connection.surfaceScale(focus.x, focus.y, 2f.pow((change.position.y - lastY) / perDoubling))
                lastY = change.position.y
            }
            if (!change.pressed) break
        }
        log.i(if (dragging) "zoomed by dragging" else "zoomed by double tap")
        if (!dragging) connection.surfaceScale(focus.x, focus.y, DOUBLE_TAP_ZOOM)
    }
}

/** Where the finger came down, or null once it has moved far enough to be a drag. */
private suspend fun AwaitPointerEventScope.awaitTap(down: PointerInputChange): Offset? {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == down.id } ?: return null
        if ((change.position - down.position).getDistance() > TAP_SLOP.toPx()) {
            // Quick ones may have been meant as taps, and the log is all there is to tell from.
            val after = change.uptimeMillis - down.uptimeMillis
            if (after < SECOND_TAP_MS) log.i("touch slid past ${TAP_SLOP.toPx().toInt()} px in $after ms - a drag, not a tap")
            return null
        }
        if (!change.pressed) return down.position
    }
}

/** Android's own factor for a double tap, which map apps recognise. */
private const val DOUBLE_TAP_ZOOM = 2f

/** How far a drag goes, as a share of the map's height, to double or halve the scale. */
private const val DRAG_PER_DOUBLING = 0.25f

/** A second tap farther than this from the first is a tap somewhere else. */
private val SAME_SPOT = 96.dp

/**
 * How far a finger may slide and still tap. A car's screen is an arm's length away, so taps on it
 * slide more than the 8 dp Android allows on a phone.
 */
private val TAP_SLOP = 20.dp

/** How long to wait for the second tap. Android's 300 ms is tight at arm's length. */
private const val SECOND_TAP_MS = 400L

private val log = GearslipLog.tagged("zoom")
