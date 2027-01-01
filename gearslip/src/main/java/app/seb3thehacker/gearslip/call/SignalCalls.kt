package app.seb3thehacker.gearslip.call

import android.Manifest
import android.app.ActivityOptions
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.view.Display
import app.seb3thehacker.gearslip.GearslipLog

/**
 * Voice calls over Signal. Signal adds a "call" entry to each phone contact who uses it, when it
 * may read contacts, and opening that entry places the call. Signal's call screen comes up on the
 * phone.
 */
object SignalCalls {

    private const val PACKAGE = "org.thoughtcrime.securesms"
    private const val CALL_TYPE = "vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.call"

    /** Signal's call entries, by [key] of the number. Empty without Signal or the permission. */
    fun load(context: Context): Map<String, Long> {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyMap()
        val out = mutableMapOf<String, Long>()
        runCatching {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DATA1),
                "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(CALL_TYPE), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val number = c.getString(1) ?: continue
                    out[key(number)] = c.getLong(0)
                }
            }
        }.onFailure { GearslipLog.w("calls: reading Signal's contacts failed: ${it.message}") }
        return out
    }

    /** The end of the number, so the same one written with and without its country code matches. */
    fun key(number: String): String = number.filter(Char::isDigit).takeLast(9)

    fun call(context: Context, id: Long) {
        // The car screen's context would start Signal there, which Android refuses.
        val app = context.applicationContext
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, id), CALL_TYPE)
            .setPackage(PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        runCatching { app.startActivity(intent, options.toBundle()) }
            .onSuccess { GearslipLog.i("calls: asked Signal to call") }
            .onFailure { GearslipLog.w("calls: Signal wouldn't call (${it.message})") }
    }
}
