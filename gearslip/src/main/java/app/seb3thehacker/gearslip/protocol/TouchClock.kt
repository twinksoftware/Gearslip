package app.seb3thehacker.gearslip.protocol

import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.ln

/**
 * Puts each car touch on the phone's clock at the moment the car saw it, from the timestamp in
 * its InputReport, rather than when it reached the phone.
 *
 * Touches cross USB or Wi-Fi in bursts: a drag's moves arrive bunched together, and the lift
 * after a gap. Stamped on arrival, a fast flick then looks like a finger that stopped before
 * lifting, and the list doesn't fling. The car's own times keep the real spacing.
 *
 * Cars count in nanoseconds, microseconds or milliseconds, from boot or from 1970, so the unit
 * is learned by comparing the car's clock with the phone's over a few seconds. Until it is
 * known, and for any time that comes out wrong, the arrival time stands in.
 */
internal class TouchClock {

    /** Car units per millisecond once learned: 1e6, 1e3 or 1. Zero while unknown. */
    private var perMs = 0.0
    private var firstCar = 0L
    private var firstPhone = 0L
    private var gestureCar = 0L
    private var gesturePhone = 0L
    private var last = 0L

    /** [carTime] is the report's timestamp; [down] is true for the press that starts a gesture. */
    fun stamp(carTime: Long, down: Boolean, now: Long = SystemClock.uptimeMillis()): Long {
        learn(carTime, now)
        if (down || gesturePhone == 0L) {
            gestureCar = carTime
            gesturePhone = now
        }
        var at = if (perMs > 0) gesturePhone + ((carTime - gestureCar) / perMs).toLong() else now
        // Never ahead of now, never behind the last event, and never far off the arrival time:
        // a car that resets its clock mid-drive falls back to arrival times rather than freezing.
        if (at > now || at < now - MAX_LAG_MS) {
            at = now
            gestureCar = carTime
            gesturePhone = now
        }
        if (at < last) at = last
        last = at
        return at
    }

    private fun learn(carTime: Long, now: Long) {
        if (perMs > 0) return
        if (firstPhone == 0L) {
            firstCar = carTime
            firstPhone = now
            return
        }
        val phoneSpan = now - firstPhone
        if (phoneSpan < LEARN_MS) return
        val ratio = (carTime - firstCar).toDouble() / phoneSpan
        if (ratio <= 0) {
            firstCar = carTime
            firstPhone = now
            return
        }
        // The nearest of the three units, if the ratio is plainly one of them.
        val unit = UNITS.minBy { abs(ln(ratio / it)) }
        if (abs(ln(ratio / unit)) < ln(1.5)) perMs = unit
        else {
            firstCar = carTime
            firstPhone = now
        }
    }

    private companion object {
        val UNITS = listOf(1e6, 1e3, 1.0)
        const val LEARN_MS = 2_000L
        const val MAX_LAG_MS = 400L
    }
}
