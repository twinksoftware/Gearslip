package app.seb3thehacker.gearslip.carplay.airplay

import app.seb3thehacker.gearslip.carplay.iap2.Iap2Csm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Wi-Fi iAP2 link against a stand-in for a 2023 Chevrolet Bolt, using what it declared on 2026-12-28. */
class AdapterIapLinkTest {
    private val boltReceives =
        intArrayOf(
            0x4C01, 0x4C04, 0x4E09, 0x4E0A, 0x4E0B, 0x4E0C, 0x4E0D, 0x4E0E, 0x5001, 0x5702, 0x6801,
            0xFFFA, 0xFFFC, 0x4155, 0x4158, 0xA100, 0xA102, 0xEA00, 0xEA01,
        )

    private fun checksum(bytes: List<Int>) = -bytes.sum() and 0xFF

    private fun frame(
        control: Int,
        sequence: Int,
        acknowledged: Int,
        session: Int = 0,
        payload: ByteArray = ByteArray(0),
    ): ByteArray {
        val length = 9 + if (payload.isEmpty()) 0 else payload.size + 1
        val head = listOf(0xFF, 0x5A, length shr 8, length and 0xFF, control, sequence, acknowledged, session)
        val body = payload.map { it.toInt() and 0xFF }
        val all = head + checksum(head) + body + if (body.isEmpty()) emptyList() else listOf(checksum(body))
        return all.map { it.toByte() }.toByteArray()
    }

    /** Authenticates, acknowledging everything, and returns the messages the phone sent, by ID. */
    private fun phoneMessages(
        wirelessAdapter: Boolean,
        receives: IntArray = boltReceives,
    ): List<Iap2Csm.Frame> {
        val outbox = ArrayDeque<ByteArray>()
        var now = 0L
        val link =
            AdapterIapLink(
                log = {},
                post = { outbox += it },
                bluetoothId = { "00:11:22:33:44:55" },
                transportId = { "000081500123456789ABCDEF" },
                alive = { false },
                nowMillis = { now },
                language = "en",
                deviceName = "Lee Know's phone",
                wirelessAdapter = wirelessAdapter,
            )
        val sent = ArrayList<Iap2Csm.Frame>()
        var carSequence = 9

        fun reply(phoneSequence: Int, id: Int, body: ByteArray) {
            carSequence++
            link.onCarBytes(frame(0x40, carSequence, phoneSequence, 1, Iap2Csm.encode(id, body)))
        }
        val syn = "0105ffff07d000161e03010002020102030201".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        link.onCarBytes(byteArrayOf(-1, 0x55, 2, 0, 0xEE.toByte(), 0x10))
        link.onCarBytes(frame(0x80, 9, 0, 0, syn))
        while (outbox.isNotEmpty()) {
            now += 10
            val bytes = outbox.removeFirst()
            var offset = 0
            while (offset + 9 <= bytes.size && bytes[offset + 1] == 0x5A.toByte()) {
                val length = ((bytes[offset + 2].toInt() and 0xFF) shl 8) or (bytes[offset + 3].toInt() and 0xFF)
                val control = bytes[offset + 4].toInt() and 0xFF
                val sequence = bytes[offset + 5].toInt() and 0xFF
                val payload = if (length > 9) bytes.copyOfRange(offset + 9, offset + length - 1) else ByteArray(0)
                offset += length
                if (payload.isEmpty()) continue
                link.onCarBytes(frame(0x40, carSequence, sequence))
                if (control and 0x80 != 0) continue
                for (message in Iap2Csm.Parser().offer(payload)) {
                    sent += message
                    when (message.messageId) {
                        0x1D00 -> reply(sequence, 0x1D01, Iap2Csm.string(0, "Chevrolet") + Iap2Csm.u16List(7, receives))
                        0xAA00 -> reply(sequence, 0xAA01, Iap2Csm.param(0, ByteArray(64)))
                        0xAA02 -> reply(sequence, 0xAA03, Iap2Csm.param(0, ByteArray(128)))
                    }
                }
            }
        }
        return sent
    }

    private fun List<Iap2Csm.Frame>.afterAuthentication() = map { it.messageId }.dropWhile { it != 0xAA05 }.drop(1)

    @Test
    fun aCarLearnsWhoThePhoneIs() {
        val sent = phoneMessages(wirelessAdapter = false)
        assertEquals(listOf(0x4E0D, 0x4E0A, 0x4E09, 0x4E0B, 0x4E0C, 0x4E0E), sent.afterAuthentication())
        val clock = Iap2Csm.parseParams(sent.single { it.messageId == 0x4E0B }.body)
        assertEquals(listOf(8, 2, 1), clock.map { it.value.size })
    }

    @Test
    fun aCarGetsOnlyWhatItTakes() {
        val sent = phoneMessages(wirelessAdapter = false, receives = intArrayOf(0x4E0A, 0x4E0E))
        assertEquals(listOf(0x4E0A, 0x4E0E), sent.afterAuthentication())
    }

    @Test
    fun aWirelessAdapterKeepsItsOrder() {
        val sent = phoneMessages(wirelessAdapter = true)
        assertEquals(listOf(0x4E0A, 0x4E0B, 0x5702), sent.afterAuthentication())
        assertTrue(sent.none { it.messageId == 0x4E0E })
    }
}
