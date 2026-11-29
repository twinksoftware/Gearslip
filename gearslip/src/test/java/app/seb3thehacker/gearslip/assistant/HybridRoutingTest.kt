package app.seb3thehacker.gearslip.assistant

import app.seb3thehacker.gearslip.car.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HybridRoutingTest {
    @Test fun explicitPrefixesPreservePunctuationCaseAndUnicode() {
        assertEquals("What's the temperature in Zürich?", HybridRouting.externalText("GLaDOS, What's the temperature in Zürich?", "GLaDOS"))
        assertEquals("Turn on Desk Lamp!", HybridRouting.externalText("home assistant: Turn on Desk Lamp!", "Home Assistant"))
        assertNull(HybridRouting.externalText("GLaDOStuff", "GLaDOS"))
        assertNull(HybridRouting.externalText("Hello", ""))
        assertNull(HybridRouting.externalText("Ask GLaDOS to stop", "GLaDOS"))
    }

    @Test fun broadKeywordsInRemoteQueriesAreNotLocalCommands() = runBlocking {
        val context = InMemoryContext()
        val navigator = CarNavigator("home")
        for (text in listOf("What happens next in my schedule?", "Stop the bedroom fan", "What are the thermostat settings?", "What's the weather in Tokyo?", "How hot is my server?", "Please pause the washing machine")) {
            val result = AssistantCommands.handleLocal(context, navigator, CarEnvironment.Frame(800,480,160), text, strict = true)
            assertEquals(text, AssistantCommands.LocalResult.Unrecognized, result)
            assertEquals(CarScreen.Home, navigator.current)
        }
    }

    @Test fun automotiveUiAndEasterEggsStillWorkLocally() = runBlocking {
        val context = InMemoryContext()
        val navigator = CarNavigator("home")
        val frame = CarEnvironment.Frame(800,480,160)
        assertTrue(AssistantCommands.handleLocal(context,navigator,frame,"Please open settings",strict=true) is AssistantCommands.LocalResult.Handled)
        assertEquals(CarScreen.Settings,navigator.current)
        assertTrue(AssistantCommands.handleLocal(context,navigator,frame,"go back",strict=true) is AssistantCommands.LocalResult.Handled)
        assertEquals(CarScreen.Home,navigator.current)
        assertEquals(AssistantCommands.LocalResult.Handled("Fuck you too."),AssistantCommands.handleLocal(context,navigator,frame,"Fuck you!",strict=true))
    }

    @Test fun commonMediaPhrasesAreExplicitlyCovered() {
        for (text in listOf("pause", "stop", "next", "previous song", "what song is playing", "resume music")) assertTrue(text, text in HybridRouting.media)
    }
}
