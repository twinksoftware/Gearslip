package app.seb3thehacker.gearslip.carplay.util

import android.content.Context

/**
 * Where the CarPlay code's log lines go: [sink], which the app points at its own log.
 *
 * Changed from CarDeck: CarDeck wrote its own file; Gearslip already keeps one log that the
 * driver can share from the Logs screen.
 */
object DebugFileLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    @Suppress("UNUSED_PARAMETER")
    fun append(
        context: Context,
        message: String,
    ) {
        val out = sink
        if (out == null) {
            android.util.Log.i("CarPlay", message)
        } else {
            runCatching { out(message) }
        }
    }
}
