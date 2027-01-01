package app.seb3thehacker.gearslip.carplay.input

import app.seb3thehacker.gearslip.carplay.iap2.Iap2Csm

/**
 * Buttons a car sends as iAP2 HID reports: the steering wheel's next, previous, play and pause.
 * The car describes its buttons once (0x6800 StartHID), then reports which ones are down (0x6802),
 * often many times a second for as long as one is held.
 *
 * Nothing goes back to the car. A Honda whose button description matches the Bolt's sends its
 * presses with no answer to 0x6800, and 0x6801 is for reports the description says the car takes,
 * of which these have none.
 *
 * Not thread-safe: call it from the link's own lock.
 */
internal class HidMediaKeys(
    private val tag: String,
    private val log: (String) -> Unit,
    /** Hold a button this long to get another press, or null for one press however long it's held. */
    private val repeatAfterMillis: Long? = null,
    private val onNavKey: (Int) -> Unit = {},
    private val onMediaKey: (Int) -> Unit,
) {
    private var descriptor: ByteArray? = null
    private var held: Set<Int> = emptySet()
    private var heldSince = 0L
    private var reportsLogged = 0

    fun reset() {
        descriptor = null
        held = emptySet()
    }

    /** 0x6800 StartHID. */
    fun onStart(body: ByteArray) {
        val params = Iap2Csm.parseParams(body)
        val found = params.map { it.value }.firstOrNull { it.size > 8 }
        if (found == null) {
            log("$tag: car buttons: 0x6800 without a description, params=${params.map { it.id }}")
            return
        }
        descriptor = found
        val keys = ConsumerKeys.parseDescriptor(found)
        log(
            "$tag: car buttons: ${keys?.usages?.joinToString { ConsumerKeys.nameOf(it) } ?: "none for media"} " +
                "(description ${found.size}B ${hex(found)})",
        )
    }

    /** 0x6802 AccessoryHIDReport. */
    fun onReport(
        body: ByteArray,
        nowMillis: Long,
    ) {
        val params = Iap2Csm.parseParams(body)
        val report = reportOf(params)
        // A knob or four-way pad moves focus on the screen, rather than acting on the music.
        if (report != null && HidNavigation.isNavigationDevice(descriptor)) {
            val keys = HidNavigation.handle("iap2-hid", descriptor, report)
            if (keys.isNotEmpty()) log("$tag: knob: " + keys.joinToString("+") { HidNavigation.nameOf(it) })
            keys.forEach(onNavKey)
            return
        }
        val keys = descriptor?.let(ConsumerKeys::parseDescriptor)
        val down =
            when {
                report == null -> emptyList()
                keys != null -> keys.usagesFor(report)
                // No description: take the byte as the button itself.
                else -> listOf(report[0].toInt() and 0xFF).filter { it != 0 }
            }
        if (reportsLogged < REPORTS_LOGGED) {
            reportsLogged++
            log("$tag: car button report " + params.joinToString { "${it.id}=${hex(it.value)}" } + " down=${down.map(ConsumerKeys::nameOf)}")
        }
        press(down, nowMillis)
    }

    private fun press(
        down: List<Int>,
        now: Long,
    ) {
        val fresh = down.filter { it !in held }
        val repeats = fresh.isEmpty() && down.isNotEmpty() && repeatAfterMillis != null && now - heldSince >= repeatAfterMillis
        held = down.toSet()
        if (fresh.isEmpty() && !repeats) return
        heldSince = now
        for (usage in fresh.ifEmpty { down }) {
            val keyCode = ConsumerKeys.keyCodeFor(usage)
            log("$tag: car button ${ConsumerKeys.nameOf(usage)}" + if (keyCode == 0) " has no Android key" else "")
            if (keyCode != 0) onMediaKey(keyCode)
        }
    }

    companion object {
        private const val REPORTS_LOGGED = 8
        private const val REPORT_PARAM = 1

        /**
         * The report in a 0x6802. Param 0 names the component (`00 03` on a Honda, in every
         * message) and param 1 is the report; a car that sends one param sends only the report.
         */
        fun reportOf(params: List<Iap2Csm.Param>): ByteArray? =
            params.firstOrNull { it.id == REPORT_PARAM }?.value?.takeIf { it.isNotEmpty() }
                ?: params.lastOrNull { it.value.isNotEmpty() && it.value.size <= 8 }?.value

        private fun hex(bytes: ByteArray) = bytes.joinToString(" ") { "%02x".format(it) }
    }
}
