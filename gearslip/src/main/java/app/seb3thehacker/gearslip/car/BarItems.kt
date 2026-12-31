package app.seb3thehacker.gearslip.car

import android.content.Context
import app.seb3thehacker.gearslip.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** One thing the nav bar's middle can show, at its place in the driver's order. */
/** [ask] marks an app that has sent a card and is still waiting for the driver's answer. */
data class BarItem(val key: String, val on: Boolean, val ask: Boolean = false)

/**
 * What the middle of the nav bar shows, in the order the driver ranked it: the next turn, the
 * player, and a line for each app that sends cards ([CarCards]). When the bar runs short of room,
 * the lowest gives way first. A call isn't listed: it always comes first and can't be turned off,
 * since its pill holds Mute and End.
 */
object BarItems {
    const val TURN = "turn"
    const val MUSIC = "music"

    /** The favourites. They have a fixed place in the bar, so only [BarItem.on] counts, not the rank. */
    const val CONTACTS = "contacts"

    /** Every sender Gearslip can't name, such as Tasker. Any app can use it, so it starts off. */
    const val OTHERS = "others"
    private const val APP_PREFIX = "app:"

    private const val KEY_ITEMS = "car_bar_items"
    private const val KEY_CARDS = "car_app_cards"

    internal val DEFAULT = listOf(BarItem(TURN, true), BarItem(MUSIC, true), BarItem(OTHERS, false), BarItem(CONTACTS, true))

    private val itemsFlow = MutableStateFlow(DEFAULT)
    val items: StateFlow<List<BarItem>> = itemsFlow

    private val cardsOnFlow = MutableStateFlow(true)
    /** Whether other apps may put cards in the bar at all. Each app still has to be allowed. */
    val cardsOn: StateFlow<Boolean> = cardsOnFlow

    private var loaded = false

    /** Reads the saved order. An app's card can start Gearslip's process, so this can't wait for a screen. */
    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        itemsFlow.value = decode(AppSettings.getString(context, KEY_ITEMS, ""))
        cardsOnFlow.value = AppSettings.getString(context, KEY_CARDS, "true") == "true"
        loaded = true
    }

    /** The key for [packageName]'s cards; null is a sender Gearslip can't name. */
    fun keyFor(packageName: String?): String = packageName?.let { APP_PREFIX + it } ?: OTHERS

    fun packageOf(key: String): String? = key.takeIf { it.startsWith(APP_PREFIX) }?.removePrefix(APP_PREFIX)

    @Synchronized
    fun setCardsOn(context: Context, on: Boolean) {
        load(context)
        cardsOnFlow.value = on
        AppSettings.putString(context, KEY_CARDS, on.toString())
    }

    /** Lists an app the first time it sends a card, at the bottom, until the driver answers for it. */
    @Synchronized
    fun add(context: Context, key: String) {
        load(context)
        if (itemsFlow.value.none { it.key == key }) save(context, itemsFlow.value + BarItem(key, on = false, ask = true))
    }

    @Synchronized
    fun setOn(context: Context, key: String, on: Boolean) {
        load(context)
        save(context, itemsFlow.value.map { if (it.key == key) it.copy(on = on, ask = false) else it })
    }

    /** Swaps [key] with [other], the neighbour shown above or below it. */
    @Synchronized
    fun swap(context: Context, key: String, other: String) {
        load(context)
        save(context, swapped(itemsFlow.value, key, other))
    }

    private fun save(context: Context, items: List<BarItem>) {
        itemsFlow.value = items
        AppSettings.putString(context, KEY_ITEMS, encode(items))
    }

    internal fun swapped(items: List<BarItem>, key: String, other: String): List<BarItem> {
        val a = items.indexOfFirst { it.key == key }
        val b = items.indexOfFirst { it.key == other }
        if (a < 0 || b < 0) return items
        return items.toMutableList().also { it[a] = items[b]; it[b] = items[a] }
    }

    internal fun encode(items: List<BarItem>): String =
        JSONArray(items.map { JSONObject().put("key", it.key).put("on", it.on).put("ask", it.ask) }).toString()

    /** Always holds each of [DEFAULT]'s items once, whatever was saved. */
    internal fun decode(saved: String): List<BarItem> {
        val read = runCatching {
            val array = JSONArray(saved)
            (0 until array.length()).map { array.getJSONObject(it) }.map { BarItem(it.getString("key"), it.getBoolean("on"), it.optBoolean("ask")) }
        }.getOrDefault(emptyList()).distinctBy { it.key }
        return read + DEFAULT.filter { d -> read.none { it.key == d.key } }
    }
}

/** Something that wants a place in the bar, and the least width in dp it reads well at. */
internal data class BarWant(val key: String, val width: Float)

/** The space between two pills, in dp. */
internal const val BAR_GAP = 10f

/**
 * Which of [wanted], highest rank first, fit in [room] dp. The first always shows, squeezed if it
 * must be. One that doesn't fit is passed over, so a smaller one below it can still show.
 */
internal fun fitBar(wanted: List<BarWant>, room: Float): Set<String> {
    val shown = LinkedHashSet<String>()
    var used = 0f
    for (want in wanted) {
        val width = want.width + if (shown.isEmpty()) 0f else BAR_GAP
        if (shown.isNotEmpty() && used + width > room) continue
        shown += want.key
        used += width
    }
    return shown
}
