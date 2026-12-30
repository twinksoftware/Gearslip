package app.seb3thehacker.gearslip.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import app.seb3thehacker.gearslip.GearslipLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The people at the top of the car's Phone app, picked on the phone. Each keeps its own copy of
 * the name and number, so it works without the contacts permission; the picker hands over just
 * the one contact chosen.
 */
object Favourites {

    const val MAX = 8
    private const val PREFS = "favourites"
    private const val KEY = "list"
    private const val KEY_CONFIRM = "confirm"

    data class Person(val name: String, val number: String)

    private val _list = MutableStateFlow<List<Person>>(emptyList())
    val list: StateFlow<List<Person>> = _list.asStateFlow()
    private var loaded = false

    /** Whether tapping a favourite in the car asks before it calls. */
    private val _confirm = MutableStateFlow(false)
    val confirm: StateFlow<Boolean> = _confirm.asStateFlow()

    fun load(context: Context): List<Person> {
        if (!loaded) {
            loaded = true
            _list.value = read(context)
            _confirm.value = prefs(context).getBoolean(KEY_CONFIRM, false)
        }
        return _list.value
    }

    private fun read(context: Context): List<Person> = runCatching {
        val json = prefs(context).getString(KEY, null) ?: return emptyList()
        val array = JSONArray(json)
        (0 until array.length()).map { i ->
            array.getJSONObject(i).let { Person(it.optString("name"), it.optString("number")) }
        }.filter { it.number.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun save(context: Context, people: List<Person>) {
        val array = JSONArray()
        people.forEach { array.put(JSONObject().put("name", it.name).put("number", it.number)) }
        prefs(context).edit().putString(KEY, array.toString()).apply()
        _list.value = people
    }

    fun setConfirm(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_CONFIRM, on).apply()
        _confirm.value = on
    }

    /** Adds the phone number the contact picker returned. False when the list is full or it's already there. */
    fun addFromPicker(context: Context, uri: Uri): Boolean {
        val current = load(context)
        if (current.size >= MAX) return false
        val person = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) Person(c.getString(0).orEmpty(), c.getString(1).orEmpty()) else null }
        }.onFailure { GearslipLog.w("favourites: reading the picked contact failed: ${it.message}") }.getOrNull()
            ?: return false
        if (person.number.isBlank() || current.any { same(it.number, person.number) }) return false
        save(context, current + person)
        return true
    }

    fun remove(context: Context, person: Person) = save(context, load(context).filterNot { it == person })

    /** Moves a person one place earlier, so the driver can put the most-called first. */
    fun moveUp(context: Context, person: Person) {
        val people = load(context).toMutableList()
        val i = people.indexOf(person)
        if (i <= 0) return
        people.removeAt(i)
        people.add(i - 1, person)
        save(context, people)
    }

    private fun same(a: String, b: String) = a.filter(Char::isDigit).takeLast(9) == b.filter(Char::isDigit).takeLast(9)

    /** The contact's small photo, when contacts may be read and it has one. */
    fun photo(context: Context, number: String): Bitmap? {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            val thumb = context.contentResolver.query(lookup, arrayOf(ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return null
            context.contentResolver.openInputStream(Uri.parse(thumb))?.use(BitmapFactory::decodeStream)
        }.getOrNull()
    }

    /** One or two letters for a person without a photo. */
    fun initials(name: String): String {
        val words = name.trim().split(Regex("\\s+")).filter { it.firstOrNull()?.isLetter() == true }
        return when {
            words.isEmpty() -> "#"
            words.size == 1 -> words[0].take(1).uppercase()
            else -> (words.first().take(1) + words.last().take(1)).uppercase()
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
