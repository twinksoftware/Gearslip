package app.seb3thehacker.gearslip.car

import app.seb3thehacker.gearslip.car.VoiceCommand.Companion.candidates
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandTest {

    private fun means(expected: VoiceCommand?, vararg phrases: String) {
        for (phrase in phrases) assertEquals(phrase, expected, candidates(phrase).firstOrNull())
    }

    @Test
    fun media() {
        means(
            VoiceCommand.Pause,
            "pause", "Pause the music.", "pause it", "stop", "stop the music", "stop playing", "stop this song",
            "be quiet", "shut up", "hey, can you pause the video please",
        )
        means(
            VoiceCommand.Resume,
            "resume", "unpause", "resume the music", "play", "play music", "play some music", "keep playing", "continue",
        )
        means(
            VoiceCommand.Next,
            "next", "next song", "skip", "skip this song", "skip it", "play the next song", "skip to the next track",
            "change the song",
        )
        means(
            VoiceCommand.Previous,
            "previous", "previous song", "last song", "go back a song", "play that again", "replay", "play the last song",
        )
        means(
            VoiceCommand.NowPlaying,
            "what's playing", "what song is this", "what's this song", "who sings this", "who is singing",
        )
        means(VoiceCommand.Play("maniac by stray kids"), "play Maniac by Stray Kids")
        means(VoiceCommand.Play("stray kids"), "put on some Stray Kids", "listen to stray kids")
    }

    @Test
    fun screens() {
        means(VoiceCommand.Back, "back", "go back")
        means(VoiceCommand.Exit, "exit", "quit gearslip", "open exit")
        means(VoiceCommand.Home, "home", "home screen")
        means(VoiceCommand.Apps, "apps", "open apps", "show me all my apps", "app list")
        means(VoiceCommand.Settings, "settings", "open settings", "open the settings")
        means(VoiceCommand.VehicleData, "vehicle data", "show me the car data")
        // "go to" tries a place first; the screen is what's left when that declines.
        assertEquals(true, VoiceCommand.Settings in candidates("go to settings"))
    }

    @Test
    fun info() {
        means(VoiceCommand.Time, "time", "what time is it", "what's the time", "can you tell me the time")
        means(
            VoiceCommand.Weather,
            "weather", "what's the weather", "what's the weather like today", "is it going to rain",
            "how cold is it outside", "temperature outside", "what's the temperature",
        )
        means(VoiceCommand.Help, "help", "what can I say")
    }

    @Test
    fun calls() {
        means(VoiceCommand.Call("felix"), "call Felix", "give Felix a call", "call Felix on their mobile")
        means(VoiceCommand.Call("hyunjin"), "please phone Hyunjin")
    }

    @Test
    fun places() {
        means(VoiceCommand.Navigate("home", null, goTo = false), "take me home", "go home")
        means(VoiceCommand.Navigate("seoul tower", null, goTo = false), "navigate to Seoul Tower")
        means(VoiceCommand.Navigate("settings", null, goTo = true), "go to settings")
        means(
            VoiceCommand.Navigate("the airport", "organic maps", goTo = false),
            "use Organic Maps to get to the airport",
        )
    }

    @Test
    fun appsToOpen() {
        means(VoiceCommand.Open("browser"), "open the browser", "launch browser app")
        means(VoiceCommand.Open("garage door"), "open the garage door")
        means(VoiceCommand.Open("vacuum"), "start the vacuum")
        means(VoiceCommand.Open("front door camera"), "show me the front door camera")
    }

    /** Nothing of Gearslip's, so an assistant gets them. */
    @Test
    fun otherQuestionsAreLeftAlone() {
        means(
            null,
            "what's next on my calendar", "skip the next meeting", "pause the vacuum", "stop the sprinklers",
            "who was the last person at the door", "turn on the porch lights", "are my notification settings right",
            "change the thermostat settings", "what time does the Stray Kids show start",
            "what's the weather in Seoul tomorrow", "add apps to my shopping list",
        )
    }
}
