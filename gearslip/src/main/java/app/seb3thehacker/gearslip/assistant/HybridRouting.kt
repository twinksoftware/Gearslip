package app.seb3thehacker.gearslip.assistant

/** Exact utterances for otherwise dangerously broad media/UI keywords. */
object HybridRouting {
    fun externalText(raw: String, prefix: String): String? {
        val name = prefix.trim()
        if (name.isEmpty()) return null
        val text = raw.trimStart()
        if (!text.startsWith(name, ignoreCase = true)) return null
        val tail = text.substring(name.length)
        if (tail.isNotEmpty() && !tail.first().isWhitespace() && tail.first() !in ",:;.!?—-") return null
        return tail.trimStart { it.isWhitespace() || it in ",:;.!?—-" }
    }

    val media = setOf(
        "pause", "pause music", "pause the music", "stop", "stop music", "stop the music", "quiet", "shut up",
        "resume", "resume music", "resume the music", "unpause", "unpause music", "play", "play music",
        "keep playing", "continue", "keep going", "start the music", "music on", "turn the music back on",
        "next", "next song", "next track", "skip", "skip song", "skip track", "skip this song", "change the song",
        "previous", "previous song", "previous track", "last song", "back song", "go back a song", "play that again", "replay",
        "what's playing", "what is playing", "what song is playing", "what's this song", "who sings this song",
        "who's singing", "who is singing", "name of this song",
    )
    val screens = setOf(
        "back", "go back", "exit", "exit gearslip", "close gearslip", "quit", "quit gearslip", "open exit",
        "home", "home screen", "go to the home screen", "open apps", "apps", "app list", "all apps", "my apps", "go to apps",
        "settings", "open settings", "go to settings", "vehicle data", "car data", "open vehicle data", "open car data",
    )
    val info = setOf("time", "what time is it", "what's the time", "what is the time", "weather", "what's the weather", "what is the weather", "temperature outside", "what's the temperature outside")
}
