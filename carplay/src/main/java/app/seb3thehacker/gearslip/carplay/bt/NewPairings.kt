package app.seb3thehacker.gearslip.carplay.bt

/**
 * Picks out a car that has just been paired and offers CarPlay. Android reports the pairing first
 * and the car's services up to several seconds later, so the two are matched here, once a pairing.
 */
class NewPairings(
    private val now: () -> Long,
) {
    private val pairedAt = HashMap<String, Long>()

    /** The phone and the device at [address] have just paired. */
    @Synchronized
    fun paired(address: String) {
        pairedAt[address] = now()
    }

    /** The device's services are known. True when it's a CarPlay car paired moments ago. */
    @Synchronized
    fun isNewCar(
        address: String,
        offersCarPlay: Boolean,
    ): Boolean {
        val at = pairedAt[address] ?: return false
        if (now() - at > RECENT_MILLIS) {
            pairedAt.remove(address)
            return false
        }
        // An early report can be incomplete, so a later one may still say yes.
        if (!offersCarPlay) return false
        pairedAt.remove(address)
        return true
    }

    @Synchronized
    fun unpaired(address: String) {
        pairedAt.remove(address)
    }

    companion object {
        const val RECENT_MILLIS = 60_000L
    }
}
