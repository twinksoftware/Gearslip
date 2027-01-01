package app.seb3thehacker.gearslip.car

import app.seb3thehacker.gearslip.car.Assistant.Answer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTest {

    private class Fake(val answer: Answer, override val mayCall: Boolean = false) : Assistant {
        val heard = mutableListOf<Pair<String, Boolean>>()
        override suspend fun ask(heard: String, isReply: Boolean): Answer = answer.also { this.heard += heard to isReply }
    }

    private fun say(text: String, assistant: Assistant?, isReply: Boolean = false, fromApp: Boolean = false) = runBlocking {
        AssistantCommands.handle(
            InMemoryContext(), CarNavigator(""), CarEnvironment.frame.value, text, fromApp, isReply, assistant,
        )
    }

    @Test
    fun readsWords() {
        assertEquals(
            AssistantAnswer(Answer.Say("Which Stray Kids song?", expectsReply = true), "c1"),
            AssistantAnswer.parse("""{"protocol":1,"say":" Which Stray Kids song? ","conversationId":"c1","expectsReply":true}"""),
        )
        // Without a question there's no conversation to go on with.
        assertEquals(AssistantAnswer(Answer.Say("Done."), null), AssistantAnswer.parse("""{"say":"Done.","conversationId":"c1"}"""))
    }

    @Test
    fun readsACommand() {
        assertEquals(
            AssistantAnswer(Answer.Run("play maniac"), null),
            AssistantAnswer.parse("""{"run":" play\n maniac ","expectsReply":true}"""),
        )
    }

    @Test
    fun refusesAnswersItCantUse() {
        listOf(
            null, "", "not json", "[]", "{}", """{"say":"  "}""", """{"say":null}""", """{"say":5}""",
            """{"say":"Hi","run":"next"}""", """{"run":"${"a".repeat(201)}"}""", """{"say":"${"a".repeat(40_000)}"}""",
        ).forEach { assertNull(it?.take(40), AssistantAnswer.parse(it)) }
    }

    @Test
    fun cutsLongAnswers() {
        fun words(text: String) = (AssistantAnswer.parse("""{"say":"$text"}""")!!.answer as Answer.Say).text
        assertEquals("word ".repeat(200).trim(), words("word ".repeat(400)))
        assertEquals(AssistantAnswer.MAX_SAY, words("あ".repeat(3000)).length)
        assertNull(AssistantAnswer.parse("""{"say":"Hi","expectsReply":true,"conversationId":"${"c".repeat(201)}"}""")!!.conversationId)
    }

    @Test
    fun anAssistantAppNeverPlacesACall() {
        for (phrase in listOf("call Felix", "phone Felix", "dial Felix", "give Felix a call", "hey, can you call Felix please")) {
            val reply = say("ask for something odd", Fake(Answer.Run(phrase)))
            assertEquals(phrase, "Calls can't be started from another app.", reply.text)
        }
    }

    @Test
    fun onlyTheDriversOwnServerMayCall() {
        assertTrue(ServerAssistant.mayCall)
        // Not even through the server, when another app sent the phrase.
        val reply = say("ask for something odd", Fake(Answer.Run("call Felix"), mayCall = true), fromApp = true)
        assertEquals("Calls can't be started from another app.", reply.text)
    }

    @Test
    fun aCommandRunsOnceAndNeverGoesBack() {
        val assistant = Fake(Answer.Run("water the plants"))
        assertEquals("I don't know how to do that yet.", say("ask for something odd", assistant).text)
        assertEquals(1, assistant.heard.size)
    }

    @Test
    fun theAssistantHearsOnlyWhatGearslipCantDo() {
        val assistant = Fake(Answer.Say("Which one?", expectsReply = true))
        assertEquals("Here's what you can say.", say("help", assistant).text)
        assertTrue(assistant.heard.isEmpty())
        assertTrue(say("Is the garage open?", assistant).expectsReply)
        say("the left one", assistant, isReply = true)
        assertEquals(listOf("Is the garage open?" to false, "the left one" to true), assistant.heard)
    }

    @Test
    fun remembersTheChoice() {
        val app = AssistantChoice.App("com.example.home/.Assistant", "ab12", "Home | Pro")
        listOf(AssistantChoice.None, AssistantChoice.Server, app).forEach { assertEquals(it, AssistantChoice.decode(it.encode())) }
        listOf("", "app|", "app|a|b", "app|||x", "other").forEach { assertNull(it, AssistantChoice.decode(it)) }
    }

    @Test
    fun anAiServerSetUpEarlierStaysOn() {
        val context = InMemoryContext()
        CarSettings.init(context)
        assertEquals(AssistantChoice.None, CarSettings.voiceAssistant.value)
        context.stored["ai_server_url"] = "http://192.168.1.20:11434"
        CarSettings.init(context)
        assertEquals(AssistantChoice.Server, CarSettings.voiceAssistant.value)
        CarSettings.setVoiceAssistant(AssistantChoice.None)
        CarSettings.init(context)
        assertEquals(AssistantChoice.None, CarSettings.voiceAssistant.value)
    }
}
