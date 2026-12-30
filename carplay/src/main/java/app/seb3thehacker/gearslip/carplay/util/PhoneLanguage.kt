package app.seb3thehacker.gearslip.carplay.util

import java.util.Locale

/** The language the car is told the phone speaks, as iAP2 wants it: "en", "ko". */
internal fun phoneLanguage(locale: Locale = Locale.getDefault()): String = locale.language.ifBlank { "en" }
