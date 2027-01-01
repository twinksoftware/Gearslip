package app.seb3thehacker.gearslip.carplay.iap2

/**
 * Keeps the car's Wi-Fi password out of the log, which drivers attach to public bug reports. Two
 * messages carry it: [Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION] and
 * [Iap2MessageIds.CARPLAY_START_SESSION].
 */
object WifiSecrets {
    private const val HIDDEN = "(Wi-Fi details, not shown)"

    fun carriedBy(messageId: Int): Boolean =
        messageId == Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION || messageId == Iap2MessageIds.CARPLAY_START_SESSION

    /** [bytes] of a [messageId] message as hex for the log, or a note in place of the password. */
    fun hex(
        messageId: Int,
        bytes: ByteArray,
    ): String = if (carriedBy(messageId)) HIDDEN else bytes.joinToString(" ") { "%02x".format(it) }

    /**
     * Raw bytes as hex, with the body of those messages as "**". It follows the stream from one
     * read to the next, since a message can arrive in pieces.
     */
    class RawDump {
        /** The last six bytes: 40 40, the message's length, and its id. */
        private var last = 0L
        private var hiding = 0

        fun hex(bytes: ByteArray): String = bytes.joinToString(" ", transform = ::next)

        private fun next(byte: Byte): String {
            if (hiding > 0) {
                hiding--
                last = 0
                return "**"
            }
            last = (last shl 8 or (byte.toLong() and 0xFF)) and 0xFFFF_FFFF_FFFFL
            if (last ushr 32 == START && carriedBy((last and 0xFFFF).toInt())) {
                // The length counts the six header bytes too.
                hiding = ((last ushr 16 and 0xFFFF).toInt() - HEADER_BYTES).coerceAtLeast(0)
            }
            return "%02x".format(byte)
        }

        private companion object {
            const val START = 0x4040L
            const val HEADER_BYTES = 6
        }
    }
}
