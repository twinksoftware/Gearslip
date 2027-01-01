package app.seb3thehacker.gearslip.host

import androidx.car.app.CarContext
import java.net.URLDecoder

/** What a hosted app may ask for with `CarContext.startCarApp`, as on Android Auto. */
sealed interface CarStart {
    /** A `geo:` link for the map app, passed on as the app wrote it. */
    data class Navigate(val uri: String) : CarStart

    /** A number to call, once the driver says yes. */
    data class Dial(val number: String) : CarStart

    companion object {
        fun parse(action: String?, data: String?): CarStart? {
            val link = data ?: return null
            val scheme = link.substringBefore(':', "").lowercase()
            return when (action) {
                CarContext.ACTION_NAVIGATE -> Navigate(link).takeIf { scheme == "geo" }
                "android.intent.action.DIAL", "android.intent.action.CALL" -> {
                    // The decoder reads a bare + as a space, and here it starts a country code.
                    val encoded = link.substringAfter(':').replace("+", "%2B")
                    val number = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()?.trim() ?: return null
                    // Digits only: codes with * or # change phone settings, such as call forwarding.
                    Dial(number).takeIf { scheme == "tel" && number.matches(PHONE_NUMBER) }
                }
                else -> null
            }
        }

        private val PHONE_NUMBER = Regex("""\+?[0-9 ().-]*[0-9][0-9 ().-]*""")
    }
}
