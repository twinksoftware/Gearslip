package app.seb3thehacker.gearslip.carplay

/** What the phone is playing, for the car's own screens. Blank text means the app gave none. */
data class NowPlayingInfo(
    val state: State = State.STOPPED,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    /** 0 when unknown, as for a live stream. */
    val durationMs: Long = 0,
    /** Where the track was when this was made. */
    val positionMs: Long = 0,
    /** The music app's name. */
    val app: String = "",
) {
    enum class State { STOPPED, PLAYING, PAUSED }
}
