package app.seb3thehacker.gearslip.car

/**
 * What a phrase asks for, worked out from the words alone, so it can be tested without a phone or
 * a car. [AssistantCommands] does the acting.
 *
 * The short commands have to be the whole phrase: "next" skips the song, "what's next on my
 * calendar" is somebody else's question and must be left for the assistant.
 */
internal sealed interface VoiceCommand {
    data object Help : VoiceCommand
    data object Insult : VoiceCommand

    data object Pause : VoiceCommand
    data object Resume : VoiceCommand
    data object Next : VoiceCommand
    data object Previous : VoiceCommand
    data object NowPlaying : VoiceCommand

    /** [goTo] is "go to X", which may mean an app or a screen rather than a place. */
    data class Navigate(val destination: String, val app: String?, val goTo: Boolean) : VoiceCommand
    data class Play(val query: String) : VoiceCommand

    data object Back : VoiceCommand
    data object Exit : VoiceCommand
    data object Home : VoiceCommand
    data object Apps : VoiceCommand
    data object Settings : VoiceCommand
    data object VehicleData : VoiceCommand

    data object Time : VoiceCommand
    data object Weather : VoiceCommand

    data class Call(val name: String) : VoiceCommand
    data class Open(val name: String) : VoiceCommand

    companion object {
        /**
         * Every reading of [raw], best first. More than one when the first may turn out not to
         * apply: "go to Spotify" is a place unless there's an app by that name.
         */
        fun candidates(raw: String): List<VoiceCommand> {
            val heard = natural(raw)
            if (heard in HELP_WORDS || heard.startsWith("what can i say") || heard.startsWith("what can you do")) {
                return listOf(Help)
            }
            if (INSULT.matches(heard)) return listOf(Insult)
            return listOfNotNull(
                media(heard), navigate(heard), play(heard), screen(heard), info(heard), call(heard), open(heard),
            )
        }

        /**
         * What was said, minus the padding people wrap a command in: "hey", "can you", "I want to",
         * "please", "thanks". Each command then only has to know its own words.
         */
        private fun natural(raw: String): String {
            var t = raw.lowercase().replace('’', '\'').replace(Regex("[.,!?]"), " ").replace(Regex("\\s+"), " ").trim()
            var changed = true
            while (changed) {
                changed = false
                for (lead in LEAD_FILLERS) if (t.startsWith("$lead ")) { t = t.removePrefix("$lead ").trim(); changed = true }
                for (tail in TAIL_FILLERS) if (t.endsWith(" $tail")) { t = t.removeSuffix(" $tail").trim(); changed = true }
            }
            return t
        }

        /** The part after the first of [triggers] that [text] starts with, or null. */
        private fun after(text: String, triggers: List<String>): String? =
            triggers.firstOrNull { text.startsWith(it) }?.let { text.removePrefix(it).trim() }

        private fun media(heard: String): VoiceCommand? = when {
            PAUSE.matches(heard) -> Pause
            RESUME.matches(heard) -> Resume
            NEXT.matches(heard) -> Next
            PREVIOUS.matches(heard) -> Previous
            NOW_PLAYING.matches(heard) -> NowPlaying
            else -> null
        }

        private fun navigate(heard: String): Navigate? {
            // "take me home", "go home": no "to", so no trigger would catch them.
            var text = if (GO_HOME.matches(heard)) "navigate to home" else heard
            // "use Organic Maps to get to X", "open OsmAnd and navigate to X": the app comes first.
            var app: String? = null
            APP_FIRST.find(text)?.let { m ->
                if (after(m.groupValues[2], NAVIGATE_TRIGGERS) != null) {
                    app = m.groupValues[1]
                    text = m.groupValues[2]
                }
            }
            val destination = after(text, NAVIGATE_TRIGGERS) ?: return null
            return Navigate(destination, app, goTo = text.startsWith("go to "))
        }

        /** "play X" with something after it. A bare "play", or "play music", is [Resume]. */
        private fun play(heard: String): Play? {
            if (media(heard) != null) return null
            val query = after(heard, PLAY_TRIGGERS)?.removePrefix("some ")?.trim() ?: return null
            return if (query.isEmpty() || query in RESUME_WORDS) null else Play(query)
        }

        private fun screen(heard: String): VoiceCommand? = when {
            heard == "go back" || heard == "back" -> Back
            heard in EXIT_WORDS -> Exit
            HOME_SCREEN.matches(heard) -> Home
            APPS.matches(heard) -> Apps
            SETTINGS.matches(heard) -> Settings
            VEHICLE_DATA.matches(heard) -> VehicleData
            else -> null
        }

        private fun info(heard: String): VoiceCommand? = when {
            TIME.any { it.matches(heard) } -> Time
            WEATHER.any { it.matches(heard) } -> Weather
            else -> null
        }

        private fun call(heard: String): Call? {
            val name = after(heard, CALL_TRIGGERS) ?: GIVE_A_CALL.find(heard)?.groupValues?.get(1) ?: return null
            return Call(name.replace(PHONE_KIND, "").trim())
        }

        private fun open(heard: String): Open? {
            val name = (after(heard, OPEN_TRIGGERS) ?: return null)
                .removePrefix("the ").removePrefix("my ").removeSuffix(" app").trim()
            return if (name.isBlank()) null else Open(name)
        }

        /** Screens "go to X" means rather than a place. */
        val SCREEN_WORDS = setOf("settings", "home", "the home screen", "home screen", "apps", "my apps", "all apps")

        private val HELP_WORDS = setOf("help", "commands", "voice commands", "list commands", "show commands")
        private val INSULT = Regex("(fuck|f\\*+) (you|off)( too)?")

        // "the music", "this song", "it": what a media command may be said about.
        private const val THING =
            "(?: it| this| that)?(?: the| my)?(?: current)?(?: music| song| track| video| podcast| episode| audiobook| audio| radio| media| playback| one)?"

        private val PAUSE = Regex("(?:(?:pause|stop)(?: playing)?$THING|(?:be )?quiet|shut up)")
        private val RESUME = Regex(
            "(?:(?:resume|unpause)(?: playing)?$THING|play(?: some)?(?: music| the music| my music| something| it| that| again)?|" +
                "keep playing|keep going|continue(?: playing)?|start the music|music on|turn the music back on)",
        )
        private val NEXT = Regex(
            "(?:(?:(?:play|go to|skip to) )?(?:the )?next(?: song| track| one| episode| video)?|" +
                "skip(?: ahead| forward)?$THING|change (?:the |this )?(?:song|track))",
        )
        private val PREVIOUS = Regex(
            "(?:(?:(?:play|go to|skip to) )?(?:the )?(?:previous|last)(?: song| track| one| episode| video)|previous|" +
                "back song|(?:go|skip) back (?:a|one) (?:song|track)|skip back|" +
                "(?:play|replay) (?:it|that|this)(?: song| track)? again|replay$THING)",
        )
        private val NOW_PLAYING = Regex(
            "(?:(?:what|what's|what is)(?: song| music)?(?: is)?(?: currently)? playing|" +
                "what song is (?:this|that|it)|what(?:'s| is) (?:this|that) song|" +
                "(?:who sings|who's singing|who is singing)(?: this| that| it)?(?: song)?|" +
                "what(?:'s| is) the name of (?:this|that) song)",
        )

        private const val SHOW = "(?:(?:open|show|show me|go to|bring up|pull up|launch) )?"
        private val HOME_SCREEN = Regex("$SHOW(?:the )?home(?: screen)?")
        private val APPS = Regex("$SHOW(?:the )?(?:all )?(?:my )?(?:apps|app list)")
        private val SETTINGS = Regex("$SHOW(?:the |my )?(?:gearslip )?settings")
        private val VEHICLE_DATA = Regex("$SHOW(?:the |my )?(?:vehicle|car) data")

        private val TIME = listOf(
            Regex("(?:(?:what's|what is|tell me|give me|do you have|do you know) )?(?:the )?(?:current )?time(?: is it)?"),
            Regex("(?:(?:tell me|do you know) )?what time (?:is it|it is)"),
        )
        private const val HERE = "(?: today| outside| out| here)*"
        private val WEATHER = listOf(
            Regex("(?:(?:what's|what is|how's|how is|show me|tell me|check) )?(?:the )?weather(?: report| forecast)?(?: like)?$HERE"),
            Regex("(?:is it )?(?:going to|gonna) rain$HERE"),
            Regex("how (?:hot|cold|warm) is it$HERE"),
            Regex("(?:(?:what's|what is) )?(?:the )?(?:outside )?temperature$HERE"),
        )

        private val GO_HOME = Regex("(?:(?:take|bring|get|drive) me|go|drive|head|get|directions|go back|head back) home")
        private val APP_FIRST = Regex("^(?:use|using|with|open|in|on) (.+?) (?:to |and )(.+)$")

        private val NAVIGATE_TRIGGERS = listOf(
            "navigate to ", "navigate me to ", "directions to ", "get directions to ", "give me directions to ",
            "take me to ", "drive to ", "drive me to ", "get me to ", "go to ", "head to ", "route to ",
            "how do i get to ", "show me the way to ", "find a route to ", "navigation to ", "get to ",
            // Last, so "navigate to" wins: the recognizer sometimes drops the "to".
            "navigate me ", "navigate ", "find me the nearest ", "find the nearest ", "find the closest ",
        )

        private val PLAY_TRIGGERS = listOf("play me ", "play ", "put on ", "listen to ", "i want to hear ", "shuffle ")
        private val RESUME_WORDS = setOf("music", "the music", "some music", "something", "it", "again", "that", "my music")

        private val EXIT_WORDS = setOf("exit", "exit gearslip", "close gearslip", "quit", "quit gearslip", "open exit")

        private val GIVE_A_CALL = Regex("^give (.+) a (?:call|ring)$")
        private val CALL_TRIGGERS = listOf("call ", "phone ", "dial ", "ring ", "make a call to ", "place a call to ", "start a call with ")
        private val PHONE_KIND = Regex(" (?:on|at) (?:their |his |her )?(?:mobile|cell|phone|home|work)$")

        private val OPEN_TRIGGERS = listOf("open ", "launch ", "start ", "go to ", "switch to ", "show me ", "bring up ", "pull up ")

        /** Padding stripped from the front of a command, longest first where they overlap. */
        private val LEAD_FILLERS = listOf(
            "hey gearslip", "ok gearslip", "okay gearslip", "gearslip", "hey", "ok", "okay", "um", "uh", "so",
            "please", "can you please", "can you", "could you", "would you", "will you", "can i", "could i",
            "i want you to", "i want to", "i'd like to", "i would like to", "i wanna", "i need to", "i need you to",
            "let's", "lets", "go ahead and", "just", "now", "quickly",
        )

        /** Longest first, so "right now" goes whole rather than leaving "right". */
        private val TAIL_FILLERS = listOf("thank you very much", "thank you", "right now", "for me", "please", "thanks", "now")
    }
}
