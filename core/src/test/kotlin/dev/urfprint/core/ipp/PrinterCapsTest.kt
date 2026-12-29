package dev.urfprint.core.ipp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrinterCapsTest {

    private fun i32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun kw(name: String, vararg v: String) = v.map { IppValue(IppTag.KEYWORD, name, it.toByteArray()) }
    private fun ints(name: String, vararg v: Int) = v.map { IppValue(IppTag.INTEGER, name, i32(it)) }
    private fun res(name: String, x: Int, y: Int) = IppValue(IppTag.RESOLUTION, name, i32(x) + i32(y) + byteArrayOf(3))
    private fun caps(vararg a: List<IppValue>) = PrinterCaps.from(IppResponse(0x0101, 0, 1, a.toList().flatten()))

    @Test
    fun epsonXp205() {
        val c = caps(
            kw("document-format-supported", "application/octet-stream", "image/urf", "image/jpeg"),
            kw("urf-supported", "CP1", "MT1-3-8-10-11-12", "PQ4", "OB9", "OFU0", "RS360", "SRGB24", "W8", "IS1"),
            listOf(res("printer-resolution-supported", 360, 360), res("printer-resolution-supported", 1440, 720)),
        )
        assertTrue(c.supportsUrf && c.color && c.gray)
        assertEquals(360, c.dpi)
        assertEquals(
            listOf("stationery", "envelope", "photographic-matte", "photographic-semi-gloss", "photographic-glossy", "photographic-high-gloss"),
            c.urfMediaTypes,
        )
    }

    @Test
    fun samsungMl1865w() {
        // From a real one, with firmware V3.00.01.10.
        val c = caps(
            kw("document-format-supported", "application/vnd.hp-PCL", "image/urf"),
            kw("urf-supported", "W8", "RS600", "IS1", "CP255", "IFU0", "PQ4", "OB1"),
            kw("media-default", "iso_a4_210x297mm"),
            kw("media-supported", "na_letter_8.5x11in", "iso_a4_210x297mm", "custom_max_216x356mm"),
            kw("media-type-supported", "stationery", "stationery-heavyweight", "stationery-lightweight"),
            kw("media-col-supported", "media-size", "media-type", "media-source", "media-bottom-margin", "media-top-margin",
                "media-right-margin", "media-left-margin"),
            ints("media-top-margin-supported", 400), ints("media-bottom-margin-supported", 400),
            ints("media-left-margin-supported", 400), ints("media-right-margin-supported", 400),
        )
        assertEquals(158, c.marginMils)
        assertEquals(listOf("stationery", "stationery-heavyweight", "stationery-lightweight"), c.mediaTypes)
        assertFalse(c.borderless)
        assertTrue(c.urfMediaTypes.isEmpty())
        assertTrue(c.supportsUrf && c.gray)
        assertFalse(c.color)
        assertEquals(600, c.dpi)
        assertEquals(listOf("iso_a4_210x297mm", "na_letter_8.5x11in"), c.media.map { it.keyword })
    }

    @Test
    fun fallsBackToIppAttributes() {
        val c = caps(
            kw("document-format-supported", "image/urf"),
            listOf(IppValue(IppTag.BOOLEAN, "color-supported", byteArrayOf(1))),
            listOf(res("printer-resolution-supported", 300, 300), res("printer-resolution-supported", 1200, 1200)),
        )
        assertTrue(c.color)
        assertEquals(300, c.dpi)
        assertFalse(caps(kw("document-format-supported", "application/pdf")).supportsUrf)
    }

    @Test
    fun resolutionRanges() {
        assertEquals(listOf(300, 600), PrinterCaps.urfResolutions(listOf("W8", "RS300-600")))
        assertEquals(600, PrinterCaps.pickDpi(listOf(300, 600, 1200)))
        assertEquals(1200, PrinterCaps.pickDpi(listOf(1200)))
    }

    @Test
    fun marginIgnoresBorderless() {
        assertEquals(119, caps(ints("media-left-margin-supported", 0, 300), ints("media-top-margin-supported", 0, 300)).marginMils)
        assertEquals(167, caps().marginMils)
    }

    @Test
    fun declaredPath() {
        assertEquals("ipp/printer", caps(kw("printer-uri-supported", "ipps://h/x", "ipp://192.168.1.2/ipp/printer")).path)
        assertEquals("", caps(kw("printer-uri-supported", "ipp://192.168.1.2:631")).path)
        assertNull(caps().path)
    }

    @Test
    fun borderlessNeedsAllSides() {
        val sides = PrinterCaps.SIDES
        val col = kw("media-col-supported", "media-size", *sides.map { "media-$it-margin" }.toTypedArray())
        assertTrue(caps(col, *sides.map { ints("media-$it-margin-supported", 0, 300) }.toTypedArray()).borderless)
        assertFalse(caps(col, *sides.drop(1).map { ints("media-$it-margin-supported", 0, 300) }.toTypedArray()).borderless)
        assertFalse(caps(*sides.map { ints("media-$it-margin-supported", 0) }.toTypedArray()).borderless)
    }

    @Test
    fun mediaNames() {
        val a4 = PwgMedia.parse("iso_a4_210x297mm")!!
        assertEquals(21000 to 29700, a4.width to a4.height)
        assertEquals(8268 to 11693, a4.widthMils to a4.heightMils)
        assertEquals("A4", a4.label)
        assertEquals(8500, PwgMedia.parse("na_letter_8.5x11in")!!.widthMils)
        assertNull(PwgMedia.parse("iso-a4"))
        assertNull(PwgMedia.parse("roll_max_216x3000mm"))
    }
}
