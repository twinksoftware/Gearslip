package app.seb3thehacker.gearslip.protocol

import app.seb3thehacker.gearslip.TouchPoint
import app.seb3thehacker.gearslip.Wire

/** Decodes the touch coordinates and pointer index carried by an InputReport. */
internal object InputProtocol {
    /**
     * [unknown] holds the ids of pointers whose position the car garbled (see [sane]); their points
     * carry no real position until [TouchSequence] gives them their last one.
     */
    data class Touch(
        val action: Int,
        val actionIndex: Int,
        val points: List<TouchPoint>,
        val unknown: Set<Int> = emptySet(),
    )

    /**
     * Whether [value] can be a position on a screen [limit] pixels across. A car may report a little
     * past its edge, which is clamped, but a 2024 Buick sent y=6206557 on an 810-high panel; clamped,
     * that moved the finger to the bottom of the frame before it lifted, and the tap was lost.
     */
    fun sane(value: Int, limit: Int?): Boolean =
        limit == null || limit <= 0 || value in -limit until 2 * limit

    /**
     * The touch's points, each scaled by [scaleX] and [scaleY] (for a car that reports in its touch
     * panel's size), shifted by [shiftX] and [shiftY] (the margin the car crops off before
     * measuring), and clamped to [size]. A point the car sent far outside [limit] (the larger of its
     * panel and our picture, in the car's own units) is listed in [Touch.unknown].
     */
    fun touch(
        body: ByteArray,
        size: Pair<Int, Int>?,
        shiftX: Int = 0,
        shiftY: Int = 0,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        limit: Pair<Int, Int>? = null,
    ): Touch? {
        val fields = Wire.fields(body)
        val action = Wire.varint(fields, 3)?.toInt() ?: 0
        if (action !in setOf(0, 1, 2, 5, 6)) return null
        val pointers = Wire.allBytes(fields, 1)
        if (pointers.isEmpty() || pointers.size > 32) return null
        val actionIndex = Wire.varint(fields, 2)?.toInt() ?: 0
        if (actionIndex !in pointers.indices) return null
        val unknown = mutableSetOf<Int>()
        val points = pointers.map { pointer ->
            val values = Wire.fields(pointer)
            val x = Wire.varint(values, 1)?.toInt() ?: return null
            val y = Wire.varint(values, 2)?.toInt() ?: return null
            val id = Wire.varint(values, 3) ?: return null
            if (id !in 0L..31L) return null
            if (!sane(x, limit?.first) || !sane(y, limit?.second)) unknown += id.toInt()
            TouchPoint(
                id.toInt(),
                clamp(Math.round(x * scaleX) + shiftX, size?.first),
                clamp(Math.round(y * scaleY) + shiftY, size?.second),
            )
        }
        if (points.map { it.id }.toSet().size != points.size) return null
        return Touch(action, actionIndex, points, unknown)
    }

    /**
     * The furthest right and down any point of the touch reaches, as the car sent it. Points that
     * are not a [sane] position within [limit] are left out; null if no point is left.
     */
    fun extent(body: ByteArray, limit: Pair<Int, Int>? = null): Pair<Int, Int>? {
        val pointers = Wire.allBytes(Wire.fields(body), 1)
        var reach: Pair<Int, Int>? = null
        for (pointer in pointers) {
            val values = Wire.fields(pointer)
            val x = Wire.varint(values, 1)?.toInt() ?: continue
            val y = Wire.varint(values, 2)?.toInt() ?: continue
            if (!sane(x, limit?.first) || !sane(y, limit?.second)) continue
            reach = maxOf(reach?.first ?: 0, x) to maxOf(reach?.second ?: 0, y)
        }
        return reach
    }

    private fun clamp(value: Int, limit: Int?): Float = when {
        limit == null -> value.toFloat()
        limit <= 0 -> 0f
        else -> value.coerceIn(0, limit - 1).toFloat()
    }
}
