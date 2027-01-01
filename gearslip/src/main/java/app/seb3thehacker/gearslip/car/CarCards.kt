package app.seb3thehacker.gearslip.car

import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import app.seb3thehacker.gearslip.GearslipLog
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A card's picture: its first frame, and the moving version when it's a GIF. */
class CardPicture(val still: Bitmap, val animated: AnimatedImageDrawable?)

/** A card as sent: cleaned up and cut to length, or not a card at all. */
data class CardText(val id: String, val title: String, val text: String, val lastsMs: Long) {
    companion object {
        private const val MAX_ID = 64
        private const val MAX_TITLE = 40
        private const val MAX_TEXT = 80
        internal const val MAX_SECONDS = 24 * 60 * 60L

        private val BREAKS = Regex("\\s+")

        private fun clean(text: String?, max: Int) = text.orEmpty().take(1_000).replace(BREAKS, " ").trim().take(max)

        fun id(raw: String?): String = clean(raw, MAX_ID).ifEmpty { "card" }

        /** [seconds] is how long the card stays; none, or a useless one, means the longest a card can. */
        fun of(id: String?, title: String?, text: String?, seconds: Long?): CardText = CardText(
            id(id), clean(title, MAX_TITLE), clean(text, MAX_TEXT),
            (seconds?.takeIf { it > 0 } ?: MAX_SECONDS).coerceAtMost(MAX_SECONDS) * 1000,
        )
    }
}

/** A card in the nav bar. [sender] is its line in [BarItems]; [endsAt] is on the elapsed-realtime clock. */
data class CarCard(
    val sender: String,
    val id: String,
    val title: String,
    val text: String,
    val picture: CardPicture?,
    val endsAt: Long,
) {
    /** Names this card among the bar's pills. */
    val key: String get() = "$sender/$id"
}

/**
 * Cards other apps put in the nav bar, beside the turn and the player. Gearslip makes none of its
 * own: it draws what it's sent. Two ways in, for the two kinds of sender:
 *
 *  - Apps call [CardProvider]. Android itself says which app is calling, so each gets its own line
 *    and switch in [BarItems], and may send a picture.
 *  - Automation apps such as Tasker send a broadcast ([CardReceiver]). A broadcast doesn't say who
 *    sent it, so all of them share one line, off until the driver turns it on, and send text only.
 */
object CarCards {
    /** Sent to each app whose cards are on when a car connects, so it can send a fresh one. */
    const val ACTION_WANTED = "app.seb3thehacker.gearslip.action.CARDS_WANTED"

    /** Enough for an app with a few things to say, without letting it fill the bar's queue. */
    internal const val MAX_PER_SENDER = 3

    private val cardsFlow = MutableStateFlow<List<CarCard>>(emptyList())

    /** Newest first. May hold one whose time is up: read [live] for what to show. */
    val cards: StateFlow<List<CarCard>> = cardsFlow

    @Synchronized
    fun put(card: CarCard, now: Long) {
        cardsFlow.value = withCard(cardsFlow.value, card, now)
    }

    @Synchronized
    fun remove(sender: String, id: String) {
        cardsFlow.value = cardsFlow.value.filterNot { it.sender == sender && it.id == id }
    }

    /** The cards still in their time, dropping the rest. */
    @Synchronized
    fun live(now: Long): List<CarCard> {
        val left = cardsFlow.value.filter { it.endsAt > now }
        cardsFlow.value = left
        return left
    }

    /**
     * Adds [card]. One with the same id is replaced where it stands, so an update doesn't shuffle
     * the bar; past [MAX_PER_SENDER], the sender's oldest goes.
     */
    internal fun withCard(cards: List<CarCard>, card: CarCard, now: Long): List<CarCard> {
        val left = cards.filter { it.endsAt > now }
        val at = left.indexOfFirst { it.key == card.key }
        if (at >= 0) return left.toMutableList().also { it[at] = card }
        val added = listOf(card) + left
        val kept = added.filter { it.sender == card.sender }.take(MAX_PER_SENDER)
        return added.filter { it.sender != card.sender || it in kept }
    }

    /** The cards the driver allows, best ranked first. */
    internal fun ranked(cards: List<CarCard>, items: List<BarItem>, cardsOn: Boolean): List<CarCard> =
        if (!cardsOn) emptyList() else items.filter { it.on }.flatMap { item -> cards.filter { it.sender == item.key } }

    /** Asks the apps whose cards are on for fresh ones, now that there's a car to show them in. */
    fun askForCards(context: Context) {
        BarItems.load(context)
        if (!BarItems.cardsOn.value) return
        BarItems.items.value.filter { it.on }.mapNotNull { BarItems.packageOf(it.key) }.forEach {
            runCatching { context.sendBroadcast(Intent(ACTION_WANTED).setPackage(it)) }
        }
    }
}

/**
 * The way in for apps: `contentResolver.call(authority, "show" or "remove", null, extras)`. Answers
 * with a "result": "shown", "shown_without_picture", "removed", "off" when the driver has cards or
 * this app turned off, or "empty" when there's nothing to show.
 */
class CardProvider : ContentProvider() {

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context ?: return null
        val sender = callingPackage ?: return null
        val key = BarItems.keyFor(sender)
        BarItems.load(context)
        val result = when (method) {
            "show" -> if (BarItems.cardsOn.value) show(context, sender, key, extras ?: Bundle()) else "off"
            "remove" -> {
                CarCards.remove(key, CardText.id(extras?.getString("id")))
                "removed"
            }
            else -> return null
        }
        return Bundle().apply { putString("result", result) }
    }

    private fun show(context: Context, sender: String, key: String, extras: Bundle): String {
        val card = CardText.of(extras.getString("id"), extras.getString("title"), extras.getString("text"), extras.getSeconds())
        val picture = extras.getString("picture")
        if (card.title.isEmpty() && card.text.isEmpty() && picture.isNullOrEmpty()) return "empty"
        BarItems.add(context, key)
        // Not yet answered: the card is kept, so it's there the moment the driver allows the app.
        val item = BarItems.items.value.find { it.key == key }
        if (item == null || (!item.on && !item.ask)) return "off"
        val drawn = picture?.ifEmpty { null }?.let { CardPictures.load(context, sender, Uri.parse(it)) }
        if (card.title.isEmpty() && card.text.isEmpty() && drawn == null) return "empty"
        val now = SystemClock.elapsedRealtime()
        CarCards.put(CarCard(key, card.id, card.title, card.text, drawn, now + card.lastsMs), now)
        return when {
            item.ask -> "off"
            !picture.isNullOrEmpty() && drawn == null -> "shown_without_picture"
            else -> "shown"
        }
    }

    // Only [call] is offered; there's nothing here to query or change.
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
}

/** The way in for automation apps, which can send a broadcast but not call a provider. Text only. */
class CardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BarItems.load(context)
        val key = BarItems.OTHERS
        val extras = intent.extras ?: Bundle()
        // Any app can send this, extras of any kind included; one that can't be read is dropped.
        runCatching {
            when (intent.action) {
                ACTION_SHOW -> {
                    if (!BarItems.cardsOn.value || BarItems.items.value.none { it.key == key && it.on }) return
                    val card = CardText.of(extras.getString("id"), extras.getString("title"), extras.getString("text"), extras.getSeconds())
                    if (card.title.isEmpty() && card.text.isEmpty()) return
                    val now = SystemClock.elapsedRealtime()
                    CarCards.put(CarCard(key, card.id, card.title, card.text, null, now + card.lastsMs), now)
                }
                ACTION_REMOVE -> CarCards.remove(key, CardText.id(extras.getString("id")))
            }
        }
    }

    private companion object {
        const val ACTION_SHOW = "app.seb3thehacker.gearslip.action.SHOW_CARD"
        const val ACTION_REMOVE = "app.seb3thehacker.gearslip.action.REMOVE_CARD"
    }
}

/** "seconds" as a number of either size or as text, which is how some automation apps send it. */
@Suppress("DEPRECATION")
private fun Bundle.getSeconds(): Long? = when (val value = get("seconds")) {
    is Number -> value.toLong()
    is String -> value.trim().toLongOrNull()
    else -> null
}

/** Reads the pictures apps send, small ones only, scaled to the size the bar draws. */
private object CardPictures {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_SIDE = 2048
    /** Twice what the bar needs on most cars, so it stays sharp on the rest. */
    private const val DRAWN_SIDE = 144

    fun load(context: Context, sender: String, uri: Uri): CardPicture? = runCatching {
        // Only from the sender's own provider, or an app could have Gearslip open something that
        // Gearslip may read and the app may not.
        val owner = uri.authority?.takeIf { uri.scheme == "content" }
            ?.let { context.packageManager.resolveContentProvider(it, 0) }?.packageName
        if (owner != sender) return null
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > MAX_BYTES) return null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: return null
        var animated = false
        val still = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            animated = info.isAnimated
            decoder.fit(info)
        }
        val moving = if (!animated) null else ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.fit(info)
        } as? AnimatedImageDrawable
        CardPicture(still, moving)
    }.onFailure { GearslipLog.w("cards: couldn't read a picture: ${it.javaClass.simpleName}") }.getOrNull()

    private fun ImageDecoder.fit(info: ImageDecoder.ImageInfo) {
        val size = info.size
        require(size.width <= MAX_SIDE && size.height <= MAX_SIDE) { "picture too large" }
        val scale = DRAWN_SIDE / minOf(size.width, size.height).toFloat()
        if (scale < 1f) setTargetSize((size.width * scale).toInt().coerceAtLeast(1), (size.height * scale).toInt().coerceAtLeast(1))
    }
}
