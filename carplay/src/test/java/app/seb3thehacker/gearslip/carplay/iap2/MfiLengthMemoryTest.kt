package app.seb3thehacker.gearslip.carplay.iap2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MfiLengthMemoryTest {
    private val baseline = listOf(32, 20, 16)
    private val rsaOid = bytes("06092a864886f70d010101")
    private val ecOid = bytes("06072a8648ce3d0201")

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun keyTypeGivesTheLength() {
        val padding = ByteArray(5)
        assertEquals(20, MfiLengthMemory.lengthForCertificate(padding + rsaOid + padding))
        assertEquals(32, MfiLengthMemory.lengthForCertificate(padding + ecOid + padding))
        assertNull(MfiLengthMemory.lengthForCertificate(padding))
        assertNull(MfiLengthMemory.lengthForCertificate(rsaOid + ecOid))
    }

    @Test
    fun certificateLengthGoesFirstEvenAfterSilence() {
        val allSilent = MfiLengthMemory.Entry(silent = setOf(16, 20, 32))
        assertEquals(listOf(20, 32, 16), MfiLengthMemory.orderAttempts(baseline, allSilent, 20))
    }

    @Test
    fun aLengthThatWorkedStaysFirst() {
        val entry = MfiLengthMemory.Entry(succeeded = 32)
        assertEquals(listOf(32, 20, 16), MfiLengthMemory.orderAttempts(baseline, entry, 20))
    }

    @Test
    fun aRefusedCertificateLengthGoesLast() {
        val entry = MfiLengthMemory.Entry(rejected = setOf(20))
        assertEquals(listOf(32, 16, 20), MfiLengthMemory.orderAttempts(baseline, entry, 20))
    }

    @Test
    fun noCertificateLengthKeepsTheOldOrder() {
        assertEquals(baseline, MfiLengthMemory.orderAttempts(baseline, MfiLengthMemory.Entry()))
    }
}
