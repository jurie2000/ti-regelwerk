package de.tiregelwerk.sync.gemeinsam.umsetzung

import org.junit.jupiter.api.Test
import java.net.URI
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageTest {
    private val uri = URI.create("https://gemspec.gematik.de/x")

    @Test
    fun `isPdf braucht genau den Anfang PDF-Bindestrich und darf kein HTML sein`() {
        assertTrue(Page(uri, "%PDF-".toByteArray(), "application/pdf").isPdf)
        assertFalse(Page(uri, "%PDF".toByteArray(), "application/pdf").isPdf, "vier Bytes")
        assertFalse(Page(uri, "%PDF-1.7".toByteArray(), "text/html").isPdf, "HTML-Typ gilt vor dem Anfang")
        assertTrue(Page(uri, "%PDF-1.7".toByteArray(), "application/octet-stream").isPdf, "Typ egal, Anfang zählt")
        assertFalse(Page(uri, byteArrayOf(), "application/pdf").isPdf)
    }
}
