package app.seb3thehacker.gearslip

import app.seb3thehacker.gearslip.car.ServerAssistant
import org.junit.Assert.assertEquals
import org.junit.Test

class OwnServerTest {
    private val speech = listOf("/transcriptions", "/inference")

    @Test fun `a bare address gets the call's path and http`() {
        assertEquals(
            "http://192.168.1.20:8080/v1/audio/transcriptions",
            OwnServer.endpoint("192.168.1.20:8080/", "/v1/audio/transcriptions", speech).toString(),
        )
    }

    @Test fun `a bare public address gets https`() {
        assertEquals(
            "https://ai.example.org/v1/audio/transcriptions",
            OwnServer.endpoint("ai.example.org", "/v1/audio/transcriptions", speech).toString(),
        )
    }

    @Test fun `only the local network may use plain http`() {
        listOf("localhost", "pc", "nas.local", "127.0.0.1", "10.1.2.3", "172.20.0.5", "192.168.1.20", "169.254.1.1", "::1", "fd12::1")
            .forEach { assertEquals(it, true, OwnServer.isLocalHost(it)) }
        listOf("ai.example.org", "8.8.8.8", "172.32.0.1", "192.169.0.1", "2001:db8::1", "")
            .forEach { assertEquals(it, false, OwnServer.isLocalHost(it)) }
    }

    @Test fun `an address ending in v1 doesn't get a second one`() {
        assertEquals(
            "https://ai.example.org/v1/chat/completions",
            OwnServer.endpoint("https://ai.example.org/v1", "/v1/chat/completions", listOf("/chat/completions")).toString(),
        )
    }

    @Test fun `a full path the driver typed is kept`() {
        assertEquals(
            "http://pc:8080/inference",
            OwnServer.endpoint("http://pc:8080/inference", "/v1/audio/transcriptions", speech).toString(),
        )
    }

    @Test fun `a DO line is a command and anything else is said`() {
        assertEquals(ServerAssistant.Answer.Run("navigate to the beach"), ServerAssistant.parse("DO: navigate to the beach."))
        assertEquals(
            ServerAssistant.Answer.Run("play jazz"),
            ServerAssistant.parse("<think>they want music</think>\nSure.\ndo: play jazz"),
        )
        assertEquals(ServerAssistant.Answer.Say("Paris is the capital."), ServerAssistant.parse("**Paris** is the capital."))
    }
}
