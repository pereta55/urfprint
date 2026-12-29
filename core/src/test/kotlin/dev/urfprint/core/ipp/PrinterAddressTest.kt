package dev.urfprint.core.ipp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrinterAddressTest {

    private val found = PrinterAddress("ipp://192.168.1.2:631/ipp/printer", ip = "192.168.1.2")

    @Test
    fun parts() {
        val a = PrinterAddress("ipp://printer.lan:631/ipp/print", ip = "192.168.1.2")
        assertEquals("printer.lan:631", a.authority)
        assertEquals("ipp/print", a.path)
        assertEquals("192.168.1.2:631", a.endpoint)
        assertEquals("ipp://printer.lan:631/x", a.withPath("x").uri)
    }

    @Test
    fun guessedPathMatchesByAddress() {
        assertTrue(found.isSamePrinter(PrinterAddress("ipp://192.168.1.2:631/ipp/print", guessedPath = true)))
        assertTrue(PrinterAddress("ipp://p.lan:631/", ip = "192.168.1.2", guessedPath = true).isSamePrinter(found))
        assertFalse(found.isSamePrinter(PrinterAddress("ipp://192.168.1.3:631/ipp/printer", guessedPath = true)))
    }

    @Test
    fun queuesOfAPrintServerAreDifferent() {
        assertFalse(found.isSamePrinter(PrinterAddress("ipp://192.168.1.2:631/printers/b")))
        assertFalse(found.copy(uuid = "a").isSamePrinter(found.copy(uuid = "b")))
    }

    @Test
    fun uuidSurvivesAnAddressChange() {
        assertTrue(found.copy(uuid = "a").isSamePrinter(PrinterAddress("ipp://192.168.1.9:631/ipp/printer", uuid = "a")))
    }
}
