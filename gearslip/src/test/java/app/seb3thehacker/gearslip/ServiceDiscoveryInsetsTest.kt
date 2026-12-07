package app.seb3thehacker.gearslip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServiceDiscoveryInsetsTest {

    private fun videoConfig(widthMargin: Int, heightMargin: Int, additional: ByteArray? = null): ByteArray {
        val config = Protobuf.varintField(1, 3) +
            Protobuf.varintField(2, 1) +
            Protobuf.varintField(3, widthMargin.toLong()) +
            Protobuf.varintField(4, heightMargin.toLong()) +
            Protobuf.varintField(5, 240)
        val withAdditional = if (additional == null) config else config + Protobuf.bytesField(11, additional)
        val sink = Protobuf.varintField(1, 3) + Protobuf.bytesField(4, withAdditional)
        return Protobuf.bytesField(1, Protobuf.varintField(1, 7) + Protobuf.bytesField(3, sink))
    }

    @Test
    fun `explicit display insets preserve their asymmetric sides`() {
        val insets = Protobuf.varintField(1, 0) +
            Protobuf.varintField(2, 388) +
            Protobuf.varintField(3, 0) +
            Protobuf.varintField(4, 108)
        val response = videoConfig(108, 388, Protobuf.bytesField(1, insets))

        val config = ServiceDiscovery.findVideoService(response)!!.configs.single()

        assertEquals(Insets(top = 0, bottom = 388, left = 0, right = 108), config.displayInsets)
        assertEquals(config.displayInsets, config.marginInsets())
        assertEquals(1812 to 692, config.visibleSize())
    }

    @Test
    fun `legacy margins remain symmetric without display insets`() {
        val config = ServiceDiscovery.findVideoService(videoConfig(107, 387))!!.configs.single()

        assertNull(config.displayInsets)
        assertEquals(Insets(top = 193, bottom = 194, left = 53, right = 54), config.marginInsets())
        assertEquals(1813 to 693, config.visibleSize())
    }
}
