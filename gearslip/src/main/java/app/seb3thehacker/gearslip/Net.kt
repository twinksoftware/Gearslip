package app.seb3thehacker.gearslip

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The only place Gearslip opens a connection to a web address. Every fetch goes through [open], so
 * the "offline" flavor can refuse all of them in one spot, and a check in the tests fails the
 * build if `openConnection` shows up anywhere else.
 *
 * The offline flavor also has no INTERNET permission, so Android would block the call anyway;
 * this makes it fail the same way every time, with a message, before a socket is touched.
 */
object Net {

    /** True in the offline flavor: nothing in the app talks to a web address. */
    val offline: Boolean get() = BuildConfig.OFFLINE

    class OfflineException : IOException("This build of Gearslip is offline: it never connects to the internet.")

    /** Opens [url], or throws [OfflineException] in the offline flavor. */
    @Throws(IOException::class)
    fun open(url: URL): HttpURLConnection {
        if (offline) throw OfflineException()
        return url.openConnection() as HttpURLConnection
    }

    @Throws(IOException::class)
    fun open(url: String): HttpURLConnection = open(URL(url))
}
