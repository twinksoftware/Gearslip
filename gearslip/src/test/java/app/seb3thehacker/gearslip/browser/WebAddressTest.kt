package app.seb3thehacker.gearslip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAddressTest {
    @Test
    fun `takes an address with a host`() {
        listOf(
            "https://example.com",
            "https://example.com./a b",
            "https://en.m.wikipedia.org/wiki/Main_Page?x=1#top",
            "http://nas:8096/web/",
            "http://192.168.1.20:8123",
            "http://[fe80::1]:8080/",
            "https://user:secret@example.com/",
            "https://my_server.local?q=1",
            "https://münchen.de/straße",
            "https://例え.jp",
        ).forEach { assertTrue(it, BrowserSettings.isWebAddress(it)) }
    }

    @Test
    fun `refuses one without a valid host`() {
        listOf(
            "",
            "https://",
            "https:///path",
            "https://?q=x",
            "https://:8080",
            "https://.",
            "https://a..b",
            "https://not a url",
            "https://not%20a%20url",
            "https://example.com:port/",
            "ftp://example.com",
            "example.com",
        ).forEach { assertFalse(it, BrowserSettings.isWebAddress(it)) }
    }

    @Test
    fun `a search address keeps its place for the terms`() {
        listOf("https://search.example/?q=%s", "https://search.example/%s/all", "https://%s.example.com", "http://nas:8888/search?q=").forEach {
            assertTrue(it, BrowserSettings.setCustomSearch(" $it "))
            assertEquals(it, BrowserSettings.customSearch.value)
            assertEquals(SearchEngine.CUSTOM, BrowserSettings.searchEngine.value)
        }
        BrowserSettings.setCustomSearch("https://search.example/?q=%s&hl=en")
        assertEquals("https://search.example/?q=road+songs&hl=en", BrowserSettings.addressToUrl("road songs"))
    }

    @Test
    fun `a bad address changes nothing`() {
        BrowserSettings.setCustomSearch("https://search.example/?q=%s")
        val bookmarks = BrowserSettings.bookmarks.value
        assertFalse(BrowserSettings.setCustomSearch("https://not a url"))
        assertFalse(BrowserSettings.addBookmark("Empty", "https://"))
        assertEquals("https://search.example/?q=%s", BrowserSettings.customSearch.value)
        assertEquals(bookmarks, BrowserSettings.bookmarks.value)
    }
}
