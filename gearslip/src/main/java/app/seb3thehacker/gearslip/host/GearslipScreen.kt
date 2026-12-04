package app.seb3thehacker.gearslip.host

import org.json.JSONArray
import org.json.JSONObject

/**
 * One screen a Gearslip app described, as docs/BUILDING_APPS.md ("The screen model") specifies.
 * Built only through [parse], which trims the app's answer to what the car UI can show, so the
 * renderer never has to second-guess it.
 */
data class GearslipScreen(
    val type: Type,
    val title: String,
    val items: List<Item>,
    val actions: List<Action>,
    val text: String,
) {
    enum class Type { LIST, GRID, PANE, MESSAGE }

    data class Item(
        val id: String,
        val title: String,
        val subtitle: String,
        val icon: Glyph?,
        val enabled: Boolean,
        /** A text field: tapping it opens the car keyboard, and [value] is what it holds. */
        val input: Boolean,
        val value: String,
    )

    data class Action(val id: String, val title: String, val icon: Glyph?, val primary: Boolean)

    /** The built-in glyphs an app may name. Anything else is dropped. */
    enum class Glyph(val wire: String) {
        PLAY("play"), PAUSE("pause"), NEXT("next"), PREVIOUS("previous"), SEARCH("search"),
        SETTINGS("settings"), HOME("home"), APPS("apps"), NOTIFICATIONS("notifications"),
        INFO("info"), SHARE("share"), PLACE("place"), FAVORITE("favorite"), ADD("add"),
        REMOVE("remove"), REFRESH("refresh"), CHECK("check"), ERROR("error");

        companion object {
            private val byWire = entries.associateBy { it.wire }
            fun of(name: String?): Glyph? = name?.let { byWire[it] }
        }
    }

    companion object {
        /** The version of the protocol this file speaks. */
        const val PROTOCOL = 1

        /** Rows in a list or tiles in a grid, as [Content limits] in the doc. */
        const val MAX_ITEMS = 12
        const val MAX_PANE_ITEMS = 4
        const val MAX_ACTIONS = 2
        const val MAX_ID = 64
        const val MAX_TITLE = 80
        const val MAX_SUBTITLE = 120
        const val MAX_TEXT = 500
        const val MAX_VALUE = 300

        /** The most JSON Gearslip reads from one answer; a bigger one is refused, not parsed. */
        const val MAX_JSON = 64 * 1024

        /**
         * The screen in [json], or null when it isn't one: not an object, an unknown type, a
         * protocol other than [PROTOCOL], or too big. Long lists and strings are cut, items
         * without an id or a title are left out, and so are repeated ids.
         */
        fun parse(json: String?): GearslipScreen? {
            if (json == null || json.length > MAX_JSON) return null
            val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
            if (root.optInt("protocol", PROTOCOL) != PROTOCOL) return null
            val type = when (root.optString("type")) {
                "list" -> Type.LIST
                "grid" -> Type.GRID
                "pane" -> Type.PANE
                "message" -> Type.MESSAGE
                else -> return null
            }
            val limit = if (type == Type.PANE) MAX_PANE_ITEMS else MAX_ITEMS
            val items = if (type == Type.MESSAGE) emptyList() else items(root.optJSONArray("items"), limit)
            return GearslipScreen(
                type = type,
                title = root.text("title", MAX_TITLE),
                items = items,
                actions = actions(root.optJSONArray("actions")),
                text = if (type == Type.MESSAGE) root.text("text", MAX_TEXT) else "",
            )
        }

        private fun items(array: JSONArray?, limit: Int): List<Item> {
            val seen = HashSet<String>()
            return objects(array).mapNotNull { o ->
                val id = o.text("id", MAX_ID)
                val title = o.text("title", MAX_TITLE)
                if (id.isEmpty() || title.isEmpty() || !seen.add(id)) return@mapNotNull null
                Item(
                    id = id,
                    title = title,
                    subtitle = o.text("subtitle", MAX_SUBTITLE),
                    icon = Glyph.of(o.optString("icon").takeIf { it.isNotEmpty() }),
                    enabled = o.optBoolean("enabled", true),
                    input = o.optString("type") == "input",
                    value = o.text("value", MAX_VALUE),
                )
            }.take(limit)
        }

        private fun actions(array: JSONArray?): List<Action> {
            val seen = HashSet<String>()
            val all = objects(array).mapNotNull { o ->
                val id = o.text("id", MAX_ID)
                val title = o.text("title", MAX_TITLE)
                if (id.isEmpty() || title.isEmpty() || !seen.add(id)) return@mapNotNull null
                Action(id, title, Glyph.of(o.optString("icon").takeIf { it.isNotEmpty() }), o.optBoolean("primary", false))
            }.take(MAX_ACTIONS)
            // One primary at most: the first one the app marked.
            val primary = all.indexOfFirst { it.primary }
            return all.mapIndexed { i, a -> if (a.primary && i != primary) a.copy(primary = false) else a }
        }

        private fun objects(array: JSONArray?): List<JSONObject> {
            if (array == null) return emptyList()
            // A page of rows at most is read; the rest would be cut anyway.
            return (0 until minOf(array.length(), MAX_ITEMS * 4)).mapNotNull { array.optJSONObject(it) }
        }

        /** A string field, trimmed and cut to [max] characters; empty when missing or not a string. */
        private fun JSONObject.text(name: String, max: Int): String {
            val value = opt(name) as? String ?: return ""
            val clean = value.replace(Regex("[\\p{Cc}&&[^\\n]]"), "").trim()
            return if (clean.length <= max) clean else clean.take(max - 1).trimEnd() + "…"
        }
    }
}
