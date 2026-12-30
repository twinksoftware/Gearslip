package app.seb3thehacker.gearslip.carplay.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class PhoneLanguageTest {
    @Test
    fun theLanguageGoesWithoutItsCountry() {
        assertEquals("ko", phoneLanguage(Locale.KOREA))
        assertEquals("de", phoneLanguage(Locale.GERMANY))
    }

    @Test
    fun aPhoneWithoutALanguageSpeaksEnglish() {
        assertEquals("en", phoneLanguage(Locale.ROOT))
    }
}
