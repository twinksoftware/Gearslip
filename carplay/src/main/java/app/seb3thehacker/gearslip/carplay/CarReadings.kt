package app.seb3thehacker.gearslip.carplay

/**
 * What the car has told the phone about itself over CarPlay. Every field is null until the car
 * sends it, and many cars send only some. Never log the position.
 */
data class CarReadings(
    /** Degrees, north and east positive. */
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Metres above sea level. */
    val altitude: Double? = null,
    /** From the car's satellite receiver, in metres per second. */
    val speed: Double? = null,
    /** Degrees clockwise from true north. */
    val heading: Double? = null,
    val satellites: Int? = null,
    /** From the car's own speed sensor, in metres per second. */
    val wheelSpeed: Double? = null,
    val rangeKm: Int? = null,
    val outsideCelsius: Int? = null,
    val rangeWarning: Boolean? = null,
)
