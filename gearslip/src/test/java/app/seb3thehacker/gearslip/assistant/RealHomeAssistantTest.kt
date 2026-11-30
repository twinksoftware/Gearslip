package app.seb3thehacker.gearslip.assistant

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in with HA_TEST_CONFIG pointing to a mode-0600 file outside the repository. No secrets in reports. */
class RealHomeAssistantTest {
    @Test fun realDiscoveryRestContextAndPipelineAudio() = runBlocking {
        val path = System.getenv("HA_TEST_CONFIG")
        assumeTrue("Real server test is opt-in", path != null)
        val private = JSONObject(File(path!!).readText())
        val config = AssistantConfig(mode = AssistantMode.HOME_ASSISTANT, url = private.getString("url"), agent = private.getString("agent"), pipeline = private.getString("pipeline"))
        val token = private.getString("token")
        val backend = HomeAssistantBackend(config, token)
        val discovery = backend.discover()
        assertTrue(discovery.agents.any { it.id == config.agent })
        assertTrue(discovery.pipelines.any { it.id == config.pipeline })
        val first = backend.process("Harmless integration test: remember the test word amber. Briefly acknowledge. Do not control any devices.")
        assertTrue(first.text.isNotBlank()); assertNotNull(first.conversationId)
        val followUp = backend.process("What test word did I just ask you to remember? Do not control any devices.", first.conversationId)
        assertEquals(first.conversationId, followUp.conversationId); assertTrue(followUp.text.lowercase().contains("amber"))
        val spoken = HomeAssistantBackend(config.copy(voice = AssistantVoice.HOME_ASSISTANT),token)
            .process("Say a brief hello for an integration test. Do not control any devices.")
        assertTrue(spoken.text.isNotBlank()); assertNotNull(spoken.audio); assertTrue(spoken.audio!!.size > 100)
    }
}
