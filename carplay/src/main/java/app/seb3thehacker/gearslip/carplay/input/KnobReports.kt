package app.seb3thehacker.gearslip.carplay.input

import kotlin.math.abs

/**
 * Reads a car's rotary knob, whose turns, presses, and nudges arrive as HID reports. The device's
 * descriptor says where each of them sits in a report, so nothing here depends on the car.
 */
class KnobReports private constructor(
    private val fields: Map<Int, Field>,
) {
    private class Field(
        val bit: Int,
        val bits: Int,
        val signed: Boolean,
    )

    enum class Button { PRESS, BACK, UP, DOWN, LEFT, RIGHT }

    sealed interface Event {
        /** Clicks of the knob, positive for clockwise. */
        data class Turn(
            val steps: Int,
        ) : Event

        data class Key(
            val button: Button,
            val down: Boolean,
        ) : Event
    }

    private var held = emptySet<Button>()

    /** What changed since the last report. A turn counts in every report that carries one. */
    @Synchronized
    fun read(report: ByteArray): List<Event> {
        val x = value(report, X)
        val y = value(report, Y)
        val now =
            buildSet {
                if (value(report, SELECT) != 0) add(Button.PRESS)
                if (value(report, AC_BACK) != 0) add(Button.BACK)
                // A knob pushed off-centre counts in the direction it's pushed the most.
                if (maxOf(abs(x), abs(y)) >= NUDGE) {
                    add(
                        when {
                            abs(x) >= abs(y) -> if (x > 0) Button.RIGHT else Button.LEFT
                            y > 0 -> Button.DOWN
                            else -> Button.UP
                        },
                    )
                }
            }
        val events =
            buildList {
                (held - now).forEach { add(Event.Key(it, down = false)) }
                (now - held).forEach { add(Event.Key(it, down = true)) }
                value(report, WHEEL).takeIf { it != 0 }?.let { add(Event.Turn(it)) }
            }
        held = now
        return events
    }

    private fun value(
        report: ByteArray,
        usage: Int,
    ): Int {
        val field = fields[usage] ?: return 0
        if (field.bit + field.bits > report.size * 8) return 0
        var value = 0
        for (i in 0 until field.bits) {
            val at = field.bit + i
            value = value or (((report[at / 8].toInt() shr (at % 8)) and 1) shl i)
        }
        val negative = field.signed && value shr (field.bits - 1) and 1 == 1
        return if (negative) value - (1 shl field.bits) else value
    }

    companion object {
        // HID usages: the page in the upper 16 bits, the usage in the lower.
        private const val X = 0x0001_0030
        private const val Y = 0x0001_0031
        private const val WHEEL = 0x0001_0038
        private const val SELECT = 0x0009_0001
        private const val AC_BACK = 0x000C_0224

        /** Half of the 127 a knob reports when pushed all the way. */
        private const val NUDGE = 64

        /** The knob [descriptor] describes, or null when the device has no wheel to turn. */
        fun fromDescriptor(descriptor: ByteArray): KnobReports? {
            val fields = HashMap<Int, Field>()
            val usages = ArrayList<Int>()
            var page = 0
            var minimum = 0
            var size = 0
            var count = 0
            var bit = 0
            var index = 0
            while (index < descriptor.size) {
                val prefix = descriptor[index].toInt() and 0xFF
                val bytes = intArrayOf(0, 1, 2, 4)[prefix and 3]
                if (index + 1 + bytes > descriptor.size) break
                var data = 0
                for (i in 0 until bytes) data = data or ((descriptor[index + 1 + i].toInt() and 0xFF) shl (8 * i))
                index += 1 + bytes
                when (prefix and 0xFC) {
                    0x04 -> page = data
                    0x14 -> minimum = if (bytes == 1) data.toByte().toInt() else if (bytes == 2) data.toShort().toInt() else data
                    0x74 -> size = data
                    0x94 -> count = data
                    // More than one report layout: the first byte would be its number. No car seen does this.
                    0x84 -> return null
                    0x08 -> usages += if (bytes == 4) data else (page shl 16) or data
                    0x80 -> {
                        if (size !in 1..16 || count !in 0..64) return null
                        val constant = data and 1 != 0
                        for (i in 0 until count) {
                            val usage = usages.getOrNull(i) ?: usages.lastOrNull()
                            if (!constant && usage != null) fields.putIfAbsent(usage, Field(bit, size, minimum < 0))
                            bit += size
                        }
                        usages.clear()
                    }
                    0x90, 0xB0, 0xA0, 0xC0 -> usages.clear()
                }
            }
            return if (WHEEL in fields) KnobReports(fields) else null
        }
    }
}
