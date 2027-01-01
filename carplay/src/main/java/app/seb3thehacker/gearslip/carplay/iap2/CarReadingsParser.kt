package app.seb3thehacker.gearslip.carplay.iap2

import app.seb3thehacker.gearslip.carplay.CarReadings

/**
 * Reads what the car sends after the phone asks: NMEA sentences in 0xFFFB, and 0xA101 vehicle
 * status. Each message changes only what it carries.
 */
object CarReadingsParser {
    private val SENTENCE = Regex("\\\$[A-Z]{4,5},[^\$\\r\\n\u0000]*")
    private const val KNOT = 0.514444

    /** The sentence names in a 0xFFFB body, such as GPGGA: safe to log. */
    fun sentenceNames(body: ByteArray): List<String> = sentences(body).map { it.substring(1, it.indexOf(',')) }

    fun location(
        body: ByteArray,
        before: CarReadings,
    ): CarReadings = sentences(body).fold(before, ::sentence)

    /**
     * The speed in this one body, in metres per second, or null when it holds none. Takes the
     * faster of the wheels and the satellites, so one stuck at zero can't pass for standing still.
     */
    fun speed(body: ByteArray): Double? = location(body, CarReadings()).let { listOfNotNull(it.wheelSpeed, it.speed).maxOrNull() }

    fun vehicleStatus(
        body: ByteArray,
        before: CarReadings,
    ): CarReadings {
        val params = Iap2Csm.parseParams(body).associateBy { it.id }
        return before.copy(
            rangeKm = params[3]?.value?.takeIf { it.size == 2 }?.let { u16(it) } ?: before.rangeKm,
            outsideCelsius = params[4]?.value?.takeIf { it.size == 2 }?.let { u16(it).toShort().toInt() } ?: before.outsideCelsius,
            rangeWarning = params[6]?.value?.takeIf { it.size == 1 }?.let { it[0].toInt() != 0 } ?: before.rangeWarning,
        )
    }

    private fun u16(value: ByteArray) = ((value[0].toInt() and 0xFF) shl 8) or (value[1].toInt() and 0xFF)

    private fun sentences(body: ByteArray): List<String> = SENTENCE.findAll(String(body, Charsets.ISO_8859_1)).map { it.value }.filter(::intact).toList()

    /** A sentence with a checksum must match it. One without is taken as it is. */
    private fun intact(sentence: String): Boolean {
        val star = sentence.lastIndexOf('*')
        if (star < 0) return true
        val expected = sentence.substring(star + 1).trim().toIntOrNull(16) ?: return false
        return sentence.substring(1, star).fold(0) { sum, c -> sum xor c.code } == expected
    }

    private fun sentence(
        before: CarReadings,
        sentence: String,
    ): CarReadings {
        val fields = sentence.substringBefore('*').split(',')
        return when (fields[0].takeLast(3)) {
            "GGA" -> {
                if ((fields.getOrNull(6)?.toIntOrNull() ?: 0) == 0) return before
                before.copy(
                    latitude = degrees(fields.getOrNull(2), fields.getOrNull(3)) ?: before.latitude,
                    longitude = degrees(fields.getOrNull(4), fields.getOrNull(5)) ?: before.longitude,
                    satellites = fields.getOrNull(7)?.toIntOrNull() ?: before.satellites,
                    altitude = fields.getOrNull(9)?.toDoubleOrNull() ?: before.altitude,
                )
            }
            "RMC" -> {
                if (fields.getOrNull(2) != "A") return before
                before.copy(
                    latitude = degrees(fields.getOrNull(3), fields.getOrNull(4)) ?: before.latitude,
                    longitude = degrees(fields.getOrNull(5), fields.getOrNull(6)) ?: before.longitude,
                    speed = fields.getOrNull(7)?.toDoubleOrNull()?.times(KNOT) ?: before.speed,
                    heading = fields.getOrNull(8)?.toDoubleOrNull() ?: before.heading,
                )
            }
            // $PASCD,time,sensor,transmission,slip,count,{offset,speed}...: the newest sample is last.
            "SCD" -> {
                if (fields[0] != "\$PASCD") return before
                val count = fields.getOrNull(5)?.toIntOrNull() ?: return before
                if (count < 1) return before
                before.copy(wheelSpeed = fields.getOrNull(5 + count * 2)?.toDoubleOrNull() ?: before.wheelSpeed)
            }
            else -> before
        }
    }

    /** NMEA writes degrees and minutes as one number: 3732.5 is 37 degrees 32.5 minutes. */
    private fun degrees(
        value: String?,
        hemisphere: String?,
    ): Double? {
        val raw = value?.toDoubleOrNull() ?: return null
        val whole = (raw / 100).toInt()
        val degrees = whole + (raw - whole * 100) / 60
        return when (hemisphere) {
            "N", "E" -> degrees
            "S", "W" -> -degrees
            else -> null
        }
    }
}
