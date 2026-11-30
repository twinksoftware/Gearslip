package app.seb3thehacker.gearslip.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.seb3thehacker.gearslip.car.*
import org.json.JSONObject
import java.io.File
import org.junit.Assume.assumeTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssistantDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun keystoreCredentialAndConfigSurviveReload() = runBlocking {
        AssistantSettings.init(context)
        val config = AssistantConfig(mode = AssistantMode.HYBRID, url = "https://example.com", agent = "conversation.test", prefix = "Test Name")
        AssistantSettings.save(config, "synthetic-device-test-secret")
        AssistantSettings.init(context)
        assertEquals(config, AssistantSettings.config.value)
        assertEquals("synthetic-device-test-secret", AssistantSettings.token())
        val prefs = context.getSharedPreferences("home_assistant", 0)
        assertFalse(prefs.all.toString().contains("synthetic-device-test-secret"))
        assertFalse(prefs.all.toString().contains("Bearer"))
        assertEquals(config, AssistantSettings.config.value)
        AssistantSettings.save(config.copy(language = "ro"), null)
        assertEquals("synthetic-device-test-secret", AssistantSettings.token())
        prefs.edit().putString("credential", "corrupt-ciphertext").commit()
        try { AssistantSettings.token(); fail("Corrupted ciphertext must fail closed") } catch (e: AssistantFailure) {
            assertFalse(e.message.orEmpty().contains("corrupt-ciphertext"))
        }
        AssistantSettings.save(AssistantConfig(), "")
        assertEquals("", AssistantSettings.token())
    }

    @Test fun dictationCancelsAssistantAndNeverCreatesConversationCommand() {
        instrumentation.runOnMainSync {
            CarAssistant.init(context)
            CarAssistant.cancel()
            CarAssistant.dictate(onPartial = {}, onResult = {}, onError = {}, cue = false)
            assertNull(CarAssistant.pendingCommand.value)
            assertEquals(CarAssistant.Phase.IDLE, CarAssistant.state.value.phase)
            CarAssistant.cancel()
        }
    }

    @Test fun cancellationClearsPendingAndPlaybackState() {
        instrumentation.runOnMainSync {
            CarAssistant.init(context)
            CarAssistant.carScreens = 1
            assertTrue(CarAssistant.runCommand("help"))
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            assertNotNull(CarAssistant.pendingCommand.value)
            val pending = CarAssistant.pendingCommand.value!!
            assertTrue(CarAssistant.claim(pending))
            assertFalse(CarAssistant.claim(pending))
            CarAssistant.cancel()
            assertNull(CarAssistant.pendingCommand.value)
            assertEquals(CarAssistant.Phase.IDLE, CarAssistant.state.value.phase)
            CarAssistant.carScreens = 0
        }
    }
    @Test fun textOnlyResponseStaysVisible() = runBlocking {
        AssistantSettings.init(context)
        AssistantSettings.save(AssistantConfig(mode = AssistantMode.HOME_ASSISTANT, voice = AssistantVoice.TEXT_ONLY), null)
        instrumentation.runOnMainSync {
            CarAssistant.reply(ConversationReply("Visible response"))
            assertEquals(CarAssistant.Phase.RESPONSE, CarAssistant.state.value.phase)
            assertEquals("Visible response", CarAssistant.state.value.reply)
            CarAssistant.cancel()
        }
        AssistantSettings.save(AssistantConfig(), null)
    }

    @Test fun fullHybridRoutingDoesNotStealSmartHomeQuestions() = runBlocking {
        CarSettings.init(context)
        val navigator = CarNavigator("home")
        for (text in listOf("Show me the next weather forecast", "Stop the bedroom fan", "Start the washing machine", "Open the garage door", "What are my thermostat settings?")) {
            val result = AssistantCommands.handleLocal(context, navigator, CarEnvironment.Frame(800,480,160),text,strict=true)
            assertEquals(text,AssistantCommands.LocalResult.Unrecognized,result)
            assertEquals(CarScreen.Home,navigator.current)
        }
    }

    @Test fun realServerAndRemoteAudioPlayback() = runBlocking {
        val file = File(context.filesDir, "ha-test-private.json")
        assumeTrue("Real server test requires a private local test credential", file.exists())
        val private = JSONObject(file.readText())
        val config = AssistantConfig(mode = AssistantMode.HOME_ASSISTANT, url = private.getString("url"),agent = private.getString("agent"),pipeline = private.getString("pipeline"),voice = AssistantVoice.HOME_ASSISTANT)
        AssistantSettings.init(context)
        AssistantSettings.save(config,private.getString("token"))
        try {
            val backend = HomeAssistantBackend(config,AssistantSettings.token())
            assertTrue(backend.discover().agents.any { it.id == config.agent })
            val answer = backend.process("Say a very brief hello for an Android integration test. Do not control any devices.", null)
            assertTrue(answer.text.isNotBlank()); assertNotNull(answer.audio)
            instrumentation.runOnMainSync { CarAssistant.init(context); CarAssistant.reply(answer) }
            withTimeout(90_000) { while (CarAssistant.state.value.phase == CarAssistant.Phase.SPEAKING) delay(100) }
            assertEquals(CarAssistant.Phase.IDLE,CarAssistant.state.value.phase)
            instrumentation.runOnMainSync { CarAssistant.reply(answer); CarAssistant.cancel() }
            withTimeout(5_000) {
                while (context.cacheDir.listFiles().orEmpty().any { it.name.startsWith("assistant-") && it.name.endsWith(".audio") }) delay(50)
            }
            assertEquals(CarAssistant.Phase.IDLE,CarAssistant.state.value.phase)
        } finally {
            instrumentation.runOnMainSync { CarAssistant.cancel() }
            AssistantSettings.save(AssistantConfig(), "")
            file.delete()
        }
    }

}
