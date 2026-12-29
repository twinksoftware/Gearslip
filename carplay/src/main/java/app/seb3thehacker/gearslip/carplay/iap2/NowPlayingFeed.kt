package app.seb3thehacker.gearslip.carplay.iap2

import app.seb3thehacker.gearslip.carplay.NowPlayingInfo
import kotlin.math.abs

/**
 * Keeps a car up to date on what's playing, over iAP2.
 *
 * The car subscribes with 0x5000, listing the fields it wants: group 0 for the track, group 1 for
 * playback. The phone answers with 0x5001, the same groups filled in, and again whenever one
 * changes. The field numbers and types match an iPhone's own idle 0x5001 (VirtualIap2Link has the
 * bytes). There is no cover: that takes a file transfer.
 *
 * Not thread-safe: call it from the link's own lock.
 */
internal class NowPlayingFeed(
    private val log: (String) -> Unit,
    /** Sends a 0x5001 with this body. */
    private val send: (ByteArray) -> Unit,
) {
    private var subscribed = false
    private var wantedTrack: Set<Int>? = null
    private var wantedPlayback: Set<Int>? = null
    private var sent: NowPlayingInfo? = null
    private var sentAt = 0L

    /** 0x5000: the car wants to know, starting now. */
    fun subscribe(
        body: ByteArray,
        current: NowPlayingInfo,
        nowMillis: Long,
    ) {
        val groups = Iap2Csm.parseParams(body)
        wantedTrack = wanted(groups, TRACK)
        wantedPlayback = wanted(groups, PLAYBACK)
        log("now playing: the car asks for track fields ${wantedTrack ?: "(unlisted)"}, playback fields ${wantedPlayback ?: "(unlisted)"}")
        subscribed = true
        sent = null
        update(current, nowMillis)
    }

    /** 0x5002, or the link starting over. */
    fun unsubscribe() {
        subscribed = false
        sent = null
    }

    /** Sends what differs from last time. A position that only moved along with the music doesn't count. */
    fun update(
        info: NowPlayingInfo,
        nowMillis: Long,
    ) {
        if (!subscribed) return
        val last = sent
        val trackChanged = last == null || trackOf(info) != trackOf(last)
        val expected =
            when {
                last == null -> 0L
                last.state == NowPlayingInfo.State.PLAYING -> last.positionMs + (nowMillis - sentAt)
                else -> last.positionMs
            }
        val playbackChanged =
            last == null || trackChanged || info.state != last.state || info.app != last.app ||
                abs(info.positionMs - expected) > SEEK_MS
        if (!playbackChanged) return
        var body = ByteArray(0)
        if (trackChanged) body += trackGroup(info)
        body += playbackGroup(info)
        sent = info
        sentAt = nowMillis
        send(body)
    }

    private fun trackOf(info: NowPlayingInfo) = listOf(info.title, info.artist, info.album, info.durationMs)

    private fun trackGroup(info: NowPlayingInfo): ByteArray =
        group(
            TRACK,
            wantedTrack,
            1 to text(1, info.title),
            4 to Iap2Csm.u32(4, info.durationMs.coerceIn(0, U32_MAX)),
            6 to text(6, info.album),
            12 to text(12, info.artist),
        )

    private fun playbackGroup(info: NowPlayingInfo): ByteArray =
        group(
            PLAYBACK,
            wantedPlayback,
            0 to
                Iap2Csm.u8(
                    0,
                    when (info.state) {
                        NowPlayingInfo.State.STOPPED -> 0
                        NowPlayingInfo.State.PLAYING -> 1
                        NowPlayingInfo.State.PAUSED -> 2
                    },
                ),
            1 to Iap2Csm.u32(1, info.positionMs.coerceIn(0, U32_MAX)),
            7 to text(7, info.app),
        )

    private fun group(
        id: Int,
        wanted: Set<Int>?,
        vararg fields: Pair<Int, ByteArray>,
    ): ByteArray {
        val kept = fields.filter { wanted == null || it.first in wanted }.map { it.second }
        return if (kept.isEmpty()) ByteArray(0) else Iap2Csm.group(id, *kept.toTypedArray())
    }

    /** A title long enough to break the message into pieces helps nobody. */
    private fun text(
        id: Int,
        value: String,
    ): ByteArray {
        var cut = value.replace("\u0000", "").take(TEXT_MAX)
        if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut = cut.dropLast(1)
        return Iap2Csm.string(id, cut)
    }

    /** The fields the car listed in [group], or null when it listed none, which is taken as all. */
    private fun wanted(
        groups: List<Iap2Csm.Param>,
        group: Int,
    ): Set<Int>? =
        groups
            .firstOrNull { it.id == group }
            ?.let { Iap2Csm.parseParams(it.value) }
            ?.map { it.id }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }

    private companion object {
        const val TRACK = 0
        const val PLAYBACK = 1

        /** A jump bigger than this is the driver seeking, not clocks drifting apart. */
        const val SEEK_MS = 2_000L
        const val TEXT_MAX = 200
        const val U32_MAX = 0xFFFFFFFFL
    }
}
