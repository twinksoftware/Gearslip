package app.seb3thehacker.gearslip.car

import android.content.Context
import app.seb3thehacker.gearslip.media.CarMedia
import app.seb3thehacker.gearslip.speech.VoiceFocus
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turns what [CarAssistant] heard into an action plus something to say back.
 *
 * Deliberately small and keyword-matched rather than run through any NLU or bundled model: a
 * fixed set of things a driver actually wants hands-free (media, calling, opening an app,
 * getting back Home), covering the same ground the rest of the car UI already does rather than
 * trying to be a general assistant.
 */
object AssistantCommands {

    /**
     * [fromApp] is a command another app sent ([AssistantLink]): those never place a call, since
     * that would let any app on the phone dial out without the phone permission. [isReply] is the
     * driver answering the assistant's question; a command of ours still wins over it.
     */
    suspend fun handle(
        context: Context,
        navigator: CarNavigator,
        frame: CarEnvironment.Frame,
        heardRaw: String,
        fromApp: Boolean = false,
        isReply: Boolean = false,
    ): Assistant.Answer.Say =
        handle(context, navigator, frame, heardRaw, fromApp, isReply, Assistant.current(context))

    internal suspend fun handle(
        context: Context,
        navigator: CarNavigator,
        frame: CarEnvironment.Frame,
        heardRaw: String,
        fromApp: Boolean,
        isReply: Boolean,
        assistant: Assistant?,
    ): Assistant.Answer.Say {
        VoiceHelp.hide()
        for (command in VoiceCommand.candidates(heardRaw)) {
            val reply = when (command) {
                VoiceCommand.Help -> {
                    VoiceHelp.show()
                    "Here's what you can say."
                }
                VoiceCommand.Insult -> "Fuck you too."
                VoiceCommand.Pause, VoiceCommand.Resume, VoiceCommand.Next, VoiceCommand.Previous,
                VoiceCommand.NowPlaying -> mediaCommand(command)
                is VoiceCommand.Navigate -> navigateCommand(context, navigator, frame, command)
                is VoiceCommand.Play -> playSearchCommand(context, navigator, command.query)
                VoiceCommand.Back, VoiceCommand.Exit, VoiceCommand.Home, VoiceCommand.Apps,
                VoiceCommand.Settings, VoiceCommand.VehicleData -> screenCommand(navigator, command)
                VoiceCommand.Time, VoiceCommand.Weather -> infoCommand(command)
                is VoiceCommand.Call ->
                    if (fromApp) "Calls can't be started from another app." else callCommand(context, command.name)
                // With an assistant, "open the garage door" is its business, not a missing app.
                is VoiceCommand.Open -> openAppCommand(context, navigator, frame, command.name)
                    ?: if (assistant == null) "I couldn't find an app called ${command.name}." else null
            }
            if (reply != null) return Assistant.Answer.Say(reply)
        }

        // Not one of ours: the assistant, when there is one, gets a go. A command it hands back
        // runs once, and isn't sent back to it, so the two can't bounce forever. One from another
        // app counts as that app's, so it can't place a call.
        if (assistant != null) {
            return when (val answer = assistant.ask(heardRaw, isReply)) {
                is Assistant.Answer.Say -> answer
                is Assistant.Answer.Run -> handle(
                    context, navigator, frame, answer.command,
                    fromApp = fromApp || !assistant.mayCall, isReply = false, assistant = null,
                )
            }
        }
        return Assistant.Answer.Say("I don't know how to do that yet.")
    }

    private suspend fun allEntries(context: Context): List<Entry> {
        val vehicleData = CarSettings.experimentalFeaturesEnabled.value && CarSettings.carSensorsEnabled.value
        val builtIn = BuiltInApps.entries(LauncherMode.active.value, LauncherMode.canCall(context)).filter { it.builtIn !== BuiltInApps.VehicleData || vehicleData }
        return builtIn + (LauncherCache.entries ?: withContext(Dispatchers.IO) { LauncherCache.load(context) })
    }

    /**
     * Best label match: exact, then a label starting with [name], then one containing it. Spaces
     * and punctuation don't count, since the recognizer may hear "MapQuest" as "map quest".
     */
    private fun <T> bestMatch(items: List<T>, name: String, label: (T) -> String): T? {
        val n = squash(name.removePrefix("the ").removePrefix("my ").removeSuffix(" app"))
        if (n.isEmpty()) return null
        items.firstOrNull { squash(label(it)) == n }?.let { return it }
        // Loose matches need a real word: "pizza in a" mustn't pick "Organic Maps" for its "a".
        if (n.length < 3) return null
        return items.firstOrNull { squash(label(it)).startsWith(n) }
            ?: items.firstOrNull { squash(label(it)).contains(n) }
    }

    private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * "navigate to X [with|using|on|via Y]" - Y picks the nav app by (partial) label; without it,
     * whichever nav app was used last, or the only one installed, or the first one found. Starts
     * it straight into navigating there via [CarAppConnection]'s `ACTION_NAVIGATE` deep link -
     * the same one Android Auto's own Assistant integration uses - rather than opening the app
     * and leaving the driver to type the address in on the car keyboard.
     */
    private suspend fun navigateCommand(
        context: Context,
        navigator: CarNavigator,
        frame: CarEnvironment.Frame,
        command: VoiceCommand.Navigate,
    ): String? {
        var destination = command.destination
        if (destination.isBlank()) return "Where to?"

        val entries = allEntries(context)
        // "go to Spotify" means the app, and "go to settings" the screen; "go to Target" is a place.
        val asApp = destination.removePrefix("the ").removeSuffix(" app")
        if (command.goTo &&
            (asApp in VoiceCommand.SCREEN_WORDS || asApp in APP_NICKNAMES || entries.any { it.label.lowercase() == asApp })
        ) {
            return null
        }
        val navApps = entries.filter { it.template?.isNavigation == true }
        if (navApps.isEmpty()) return "You don't have any navigation apps installed."

        // "X with Organic Maps", "X on OsmAnd": split only when the end names a nav app, so a
        // place like "Starbucks on Main Street" stays whole.
        var chosenApp = command.app?.let { name -> bestMatch(navApps, name) { it.label } ?: return "I couldn't find a navigation app called $name." }
        if (chosenApp == null) {
            for (sep in listOf(" with ", " using ", " on ", " via ", " in ", " through ")) {
                val at = destination.lastIndexOf(sep)
                if (at <= 0) continue
                val app = bestMatch(navApps, destination.substring(at + sep.length)) { it.label } ?: continue
                chosenApp = app
                destination = destination.substring(0, at).trim()
                break
            }
        }
        // "the nearest gas station" -> "gas station": the map app already searches around the car
        // and AutoRoute picks the nearest result, and Organic Maps took "nearest" as part of the name.
        val (place, nearby) = plainPlace(destination)
        destination = place
        if (destination.isBlank()) return "Where to?"
        // "home", "work", or a name from Saved places: its address is the search.
        var spoken: String? = null
        SavedPlaces.match(context, destination)?.let { (slot, saved) ->
            val name = when (slot) {
                SavedPlaces.HOME -> "home"
                SavedPlaces.WORK -> "work"
                else -> saved.label
            }
            if (saved.address.isBlank()) {
                return "You haven't saved a $name address yet. Add it under Saved places in Gearslip's settings on your phone."
            }
            destination = saved.address
            spoken = if (slot == SavedPlaces.HOME) "home" else "to $name"
        }

        val chosen = chosenApp ?: when {
            navApps.size == 1 -> navApps.first()
            else -> navApps.firstOrNull { it.componentId == CarSettings.lastNav.value } ?: navApps.first()
        }
        val template = chosen.template ?: return "That's not a navigation app."

        CarServices.connectNav(template, frame, destination)
        navigator.home()
        spoken?.let { return "Navigating $it with ${chosen.label}." }
        return if (nearby) "Finding the nearest $destination with ${chosen.label}." else "Navigating to $destination with ${chosen.label}."
    }

    /** [destination] without "a", "the nearest", "near me" and the like, and whether any of that said "close by". */
    private fun plainPlace(destination: String): Pair<String, Boolean> {
        var t = destination
        var nearby = false
        var changed = true
        while (changed) {
            changed = false
            for (lead in PLACE_LEADS) if (t.startsWith(lead)) {
                t = t.removePrefix(lead).trim(); changed = true
                if (lead.trim() !in ARTICLES) nearby = true
            }
            for (tail in PLACE_TAILS) if (t.endsWith(tail)) { t = t.removeSuffix(tail).trim(); changed = true; nearby = true }
        }
        return t to nearby
    }

    /**
     * "play X": a song, artist, album or playlist, asked of the music app that's open through its
     * own search ([CarMedia.search]).
     */
    private suspend fun playSearchCommand(context: Context, navigator: CarNavigator, wantedQuery: String): String {
        var query = wantedQuery
        val media = CarServices.media

        // "play Daft Punk on Metrolist": switch to that app first, if it's one we know.
        for (sep in listOf(" on ", " in ", " from ", " with ", " using ")) {
            val at = query.lastIndexOf(sep)
            if (at <= 0) continue
            val apps = withContext(Dispatchers.IO) { app.seb3thehacker.gearslip.media.MediaCatalog.installed(context) }
            val wanted = bestMatch(apps, query.substring(at + sep.length)) { it.label } ?: continue
            query = query.substring(0, at).trim()
            if (query.isEmpty() || query in RESUME_WORDS) {
                CarServices.openMedia(wanted, autoplay = true)
                navigator.media()
                return "Opening ${wanted.label}."
            }
            if (CarServices.mediaApp.value?.component != wanted.component) {
                CarServices.openMedia(wanted)
                navigator.media()
                // Give it a moment to connect before asking it to search.
                withTimeoutOrNull(APP_CONNECT_MS) {
                    while (media.appLabel == null || (!media.canSearchLibrary && !media.now.value.canSearch)) delay(200)
                }
            }
            break
        }

        // No music app open, or its connection is gone (the app was closed): use the one played
        // last, the way "play X" works on Android Auto.
        val phase = media.phase.value
        if (media.appLabel == null || phase == CarMedia.Phase.IDLE || phase == CarMedia.Phase.REJECTED) {
            if (!CarServices.reopenLastMedia()) return "Open a music app first, then ask again."
            navigator.media()
        }
        withTimeoutOrNull(APP_CONNECT_MS) {
            while (media.phase.value != CarMedia.Phase.READY || media.appLabel == null ||
                (!media.canSearchLibrary && !media.now.value.canSearch)
            ) delay(200)
        }
        val app = media.appLabel ?: return "Your music app didn't open in time. Try again."
        if (!media.canSearchLibrary && !media.now.value.canSearch) {
            return "$app ignores voice searches. Pick something on its screen instead."
        }
        media.playBestMatch(query)
        return "Looking for $query on $app."
    }

    private fun mediaCommand(command: VoiceCommand): String? {
        val media = CarServices.media
        return when (command) {
            VoiceCommand.Pause -> {
                media.pause()
                VoiceFocus.afterRelease { media.pause() }
                "Paused."
            }
            VoiceCommand.Resume -> {
                if (!media.now.value.playing) media.togglePlay()
                "Playing."
            }
            VoiceCommand.Next -> {
                media.next()
                "Skipping."
            }
            VoiceCommand.Previous -> {
                media.previous()
                "Playing the previous track."
            }
            VoiceCommand.NowPlaying -> {
                val now = media.now.value
                if (now.isActive) listOf(now.title, now.artist).filter { it.isNotBlank() }.joinToString(" by ")
                else "Nothing's playing."
            }
            else -> null
        }
    }

    private fun screenCommand(navigator: CarNavigator, command: VoiceCommand): String? = when (command) {
        VoiceCommand.Back -> {
            navigator.back()
            "Going back."
        }
        VoiceCommand.Exit -> {
            BuiltInApps.Exit.open(navigator)
            "Back to the car's screen."
        }
        VoiceCommand.Home -> {
            navigator.home()
            "Heading home."
        }
        VoiceCommand.Apps -> {
            navigator.apps()
            "Here are your apps."
        }
        VoiceCommand.Settings -> {
            navigator.settings()
            "Opening settings."
        }
        VoiceCommand.VehicleData ->
            if (CarSettings.experimentalFeaturesEnabled.value && CarSettings.carSensorsEnabled.value) {
                navigator.vehicleData()
                "Opening vehicle data."
            } else {
                "Vehicle data is off. Turn it on under experimental features in settings."
            }
        else -> null
    }

    private fun infoCommand(command: VoiceCommand): String = if (command == VoiceCommand.Time) {
        "It's ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())}."
    } else {
        val data = (Weather.state.value as? WeatherState.Ready)?.data
        if (data != null) "${data.temp}${data.tempUnit} and ${Weather.describe(data.code)} in ${data.place}."
        else "I don't have the weather yet."
    }

    private suspend fun callCommand(context: Context, name: String): String {
        if (name.isBlank()) return "Who should I call?"
        if (!hasCallPermissions(context)) return "Gearslip needs the phone and contacts permissions first, from the phone screen."

        val match = withContext(Dispatchers.IO) {
            loadContacts(context).firstOrNull { it.name.lowercase().contains(name) }
        } ?: return "I couldn't find $name in your contacts."

        placeCall(context, match.number)
        return "Calling ${match.name}."
    }

    /** Null when there's no app by that name. */
    private suspend fun openAppCommand(
        context: Context,
        navigator: CarNavigator,
        frame: CarEnvironment.Frame,
        name: String,
    ): String? {
        val wanted = APP_NICKNAMES[name] ?: name

        // Gearslip's own apps come first in the list, so "phone" opens its dialer, not the phone's.
        val match = bestMatch(allEntries(context), wanted) { it.label } ?: return null

        launchEntry(match, navigator, frame)
        return "Opening ${match.label}."
    }

    /** Other names people use for Gearslip's own apps. */
    private val APP_NICKNAMES = mapOf(
        "web" to "browser", "internet" to "browser", "the web" to "browser", "web browser" to "browser",
        "dialer" to "phone", "the dialer" to "phone", "keypad" to "phone",
        "screen share" to "screen sharing", "screen mirroring" to "screen sharing", "mirroring" to "screen sharing",
    )

    private val ARTICLES = setOf("a", "an", "the", "some")
    // Longest first, so "the nearest " goes before "the ".
    private val PLACE_LEADS = listOf(
        "the nearest ", "the closest ", "a nearby ", "the nearby ", "nearest ", "closest ", "nearby ",
        "a ", "an ", "some ",
    )
    private val PLACE_TAILS = listOf(" near me", " nearby", " near here", " around here", " close by", " closest to me")

    private const val APP_CONNECT_MS = 5_000L

    private val RESUME_WORDS = setOf("music", "the music", "some music", "something", "it", "again", "that", "my music")
}
