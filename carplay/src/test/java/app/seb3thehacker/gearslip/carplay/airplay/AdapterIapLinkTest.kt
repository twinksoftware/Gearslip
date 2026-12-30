package app.seb3thehacker.gearslip.carplay.airplay

import android.view.KeyEvent
import app.seb3thehacker.gearslip.carplay.NowPlayingInfo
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
    ): List<Iap2Csm.Frame> = Car(wirelessAdapter, receives).sent

    /** A car that has just authenticated the phone. */
    private inner class Car(
        wirelessAdapter: Boolean,
        private val receives: IntArray = boltReceives,
    ) {
        private val outbox = ArrayDeque<ByteArray>()
        var now = 0L
        val pressed = ArrayList<Int>()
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
        private var carSequence = 9
        private var lastPhoneSequence = 0

        init {
            link.onMediaKey = { pressed += it }
            val syn = "0105ffff07d000161e03010002020102030201".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            link.onCarBytes(byteArrayOf(-1, 0x55, 2, 0, 0xEE.toByte(), 0x10))
            link.onCarBytes(frame(0x80, 9, 0, 0, syn))
            exchange()
        }

        private fun reply(phoneSequence: Int, id: Int, body: ByteArray) {
            carSequence++
            link.onCarBytes(frame(0x40, carSequence, phoneSequence, 1, Iap2Csm.encode(id, body)))
        }

        /** Sends [body] and returns what the phone sent back. */
        fun send(id: Int, body: ByteArray): List<Iap2Csm.Frame> {
            val before = sent.size
            reply(lastPhoneSequence, id, body)
            exchange()
            return sent.drop(before)
        }

        fun play(info: NowPlayingInfo): List<Iap2Csm.Frame> {
            val before = sent.size
            link.setNowPlaying(info)
            exchange()
            return sent.drop(before)
        }

        private fun exchange() {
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
                    lastPhoneSequence = sequence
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
        }
    }

    private fun List<Iap2Csm.Frame>.afterAuthentication() = map { it.messageId }.dropWhile { it != 0xAA05 }.drop(1)

    @Test
    fun aCarLearnsWhoThePhoneIs() {
        val sent = phoneMessages(wirelessAdapter = false)
        assertEquals(listOf(0x4E0D, 0x4E0A, 0x4E09, 0x4E0B, 0x4E0C, 0x4E0E, 0xFFFA, 0xA100), sent.afterAuthentication())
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

    /** A subscription as the Bolt sends one: groups 0 and 1, holding the empty fields it wants. */
    private fun subscription(track: List<Int>, playback: List<Int>) =
        Iap2Csm.group(0, *track.map { Iap2Csm.param(it, ByteArray(0)) }.toTypedArray()) +
            Iap2Csm.group(1, *playback.map { Iap2Csm.param(it, ByteArray(0)) }.toTypedArray())

    private fun List<Iap2Csm.Frame>.fields(group: Int): Map<Int, ByteArray>? {
        val update = single()
        assertEquals(0x5001, update.messageId)
        return Iap2Csm.parseParams(update.body).firstOrNull { it.id == group }
            ?.let { found -> Iap2Csm.parseParams(found.value).associate { it.id to it.value } }
    }

    private fun ByteArray.text() = decodeToString().trimEnd('\u0000')

    private fun ByteArray.number() = fold(0L) { sum, byte -> (sum shl 8) or (byte.toLong() and 0xFF) }

    private val song =
        NowPlayingInfo(NowPlayingInfo.State.PLAYING, "MANIAC", "Stray Kids", "ODDINARY", 182_000, 5_000, "Music")
    private val wanted = subscription(listOf(1, 4, 6, 12), listOf(0, 1, 7))

    @Test
    fun aSubscribedCarGetsTheTrackAndItsChanges() {
        val car = Car(wirelessAdapter = false)
        assertTrue("nothing before the car asks", car.play(song).isEmpty())

        val first = car.send(0x5000, wanted)
        val track = first.fields(0)!!
        assertEquals(listOf("MANIAC", "ODDINARY", "Stray Kids"), listOf(1, 6, 12).map { track.getValue(it).text() })
        assertEquals(182_000L, track.getValue(4).number())
        val playback = first.fields(1)!!
        assertEquals(listOf(1L, 5_000L), listOf(0, 1).map { playback.getValue(it).number() })
        assertEquals("Music", playback.getValue(7).text())

        car.now += 10_000
        assertTrue("moving along with the music is no news", car.play(song.copy(positionMs = 15_000)).isEmpty())

        val paused = car.play(song.copy(state = NowPlayingInfo.State.PAUSED, positionMs = 15_000))
        assertEquals(null, paused.fields(0))
        assertEquals(2L, paused.fields(1)!!.getValue(0).number())

        assertEquals(90_000L, car.play(song.copy(positionMs = 90_000)).fields(1)!!.getValue(1).number())
        assertEquals("CASE 143", car.play(song.copy(title = "CASE 143", positionMs = 0)).fields(0)!!.getValue(1).text())

        assertTrue(car.send(0x5002, ByteArray(0)).isEmpty())
        assertTrue("nothing once the car stops asking", car.play(song).isEmpty())
    }

    @Test
    fun aCarGetsOnlyTheFieldsItAskedFor() {
        val car = Car(wirelessAdapter = false)
        car.play(song)
        val update = car.send(0x5000, subscription(listOf(1), listOf(0)))
        assertEquals(setOf(1), update.fields(0)!!.keys)
        assertEquals(setOf(0), update.fields(1)!!.keys)
    }

    @Test
    fun theCarGetsAnEmptyLibraryThatIsComplete() {
        val car = Car(wirelessAdapter = false)
        val offered = car.send(0x4C00, ByteArray(0)).single()
        assertEquals(0x4C01, offered.messageId)
        val library = Iap2Csm.parseParams(Iap2Csm.parseParams(offered.body).single().value).associate { it.id to it.value }
        assertEquals("Lee Know's phone", library.getValue(0).text())

        val update = car.send(0x4C03, Iap2Csm.param(0, library.getValue(1))).single()
        assertEquals(0x4C04, update.messageId)
        val fields = Iap2Csm.parseParams(update.body).associate { it.id to it.value }
        assertEquals(library.getValue(1).text(), fields.getValue(0).text())
        assertEquals(100L, fields.getValue(7).number())
    }

    @Test
    fun aCarThatTakesNoLibraryGetsNone() {
        val car = Car(wirelessAdapter = false, receives = intArrayOf(0x4E0A))
        assertTrue(car.send(0x4C00, ByteArray(0)).isEmpty())
    }

    /** The log holds the first 48 bytes of the Bolt's 0x6800; the last 7 are the usual end, padding to a byte. */
    private val boltButtons =
        (
            "000600000001" + "0006000105ac" + "00060002023c" +
                "00250004050c0901a1011500250175019505" + "09b009b109b509b609b98102" + "750395018103c0"
        ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun report(buttons: Int) = Iap2Csm.u16(0, 1) + Iap2Csm.u8(1, buttons)

    @Test
    fun eachPressOfACarButtonActsOnce() {
        assertEquals(55, boltButtons.size)
        val car = Car(wirelessAdapter = false)
        assertTrue("0x6800 needs no answer", car.send(0x6800, boltButtons).isEmpty())
        // Next, held for two seconds, then let go; then previous, play and pause.
        for (buttons in listOf(0x04, 0x04, 0x00, 0x08, 0x00, 0x01, 0x00, 0x02, 0x00)) {
            car.send(0x6802, report(buttons))
            car.now += 2_000
        }
        assertEquals(
            listOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE),
            car.pressed,
        )
    }
}
