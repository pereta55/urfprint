package dev.urfprint.core

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class UrfCodecTest {

    private fun encode(images: List<Pair<RasterImage, Int>>): ByteArray {
        val bos = ByteArrayOutputStream()
        val enc = UrfEncoder(bos)
        enc.start(images.size)
        images.forEach { (img, dpi) -> enc.writePage(img, dpi) }
        enc.finish()
        return bos.toByteArray()
    }

    private fun roundTrip(img: RasterImage, dpi: Int = 360): RasterImage {
        val file = UrfDecoder.decode(encode(listOf(img to dpi)))
        assertEquals(1, file.pageCount)
        val p = file.pages[0]
        assertEquals(img.width, p.width)
        assertEquals(img.height, p.height)
        assertEquals(dpi, p.dpi)
        assertEquals(img.mode.urfBpp, p.bpp)
        assertEquals(img.mode.urfColorSpace, p.colorSpace)
        return p.image
    }

    private fun check(img: RasterImage) {
        val out = roundTrip(img)
        assertEquals(img.mode, out.mode)
        assertContentEquals(img.data, out.data, "round-trip mismatch for ${img.width}x${img.height} ${img.mode}")
    }

    @Test
    fun whiteGray() = check(RasterImage.white(37, 11, RasterImage.Mode.GRAY8))

    @Test
    fun whiteRgb() = check(RasterImage.white(23, 9, RasterImage.Mode.RGB24))

    @Test
    fun blackGray() = check(RasterImage.filled(16, 4, RasterImage.Mode.GRAY8, 0x00))

    @Test
    fun horizontalGradient() = check(
        RasterImage.build(64, 8, RasterImage.Mode.GRAY8) { x, _, px -> px[0] = (x * 4).toByte() },
    )

    @Test
    fun verticalStripeRuns() = check(
        RasterImage.build(40, 300, RasterImage.Mode.GRAY8) { x, y, px ->
            px[0] = if ((y / 7) % 2 == 0) 0xFF.toByte() else ((x * 6) and 0xFF).toByte()
        },
    )

    @Test
    fun checkerboard() = check(
        RasterImage.build(31, 17, RasterImage.Mode.GRAY8) { x, y, px ->
            px[0] = if ((x + y) % 2 == 0) 0x00 else 0xFF.toByte()
        },
    )

    @Test
    fun textLikeMostlyWhite() = check(
        RasterImage.build(120, 40, RasterImage.Mode.GRAY8) { x, y, px ->
            val ink = (x in 10..14 && y in 8..30) || (y in 10..12 && x in 20..100)
            px[0] = if (ink) 0x00 else 0xFF.toByte()
        },
    )

    @Test
    fun randomRgbIsExact() {
        val rnd = java.util.Random(42)
        val data = ByteArray(50 * 33 * 3).also { rnd.nextBytes(it) }
        check(RasterImage(50, 33, RasterImage.Mode.RGB24, data))
    }

    @Test
    fun randomGrayIsExact() {
        val rnd = java.util.Random(7)
        val data = ByteArray(64 * 21).also { rnd.nextBytes(it) }
        check(RasterImage(64, 21, RasterImage.Mode.GRAY8, data))
    }

    @Test
    fun multiPageRoundTrip() {
        val a = RasterImage.white(10, 5, RasterImage.Mode.GRAY8)
        val b = RasterImage.filled(10, 5, RasterImage.Mode.GRAY8, 0x00)
        val c = RasterImage.build(10, 5, RasterImage.Mode.GRAY8) { x, _, px -> px[0] = (x * 25).toByte() }
        val file = UrfDecoder.decode(encode(listOf(a to 300, b to 600, c to 360)))
        assertEquals(3, file.pageCount)
        assertContentEquals(a.data, file.pages[0].image.data)
        assertContentEquals(b.data, file.pages[1].image.data)
        assertContentEquals(c.data, file.pages[2].image.data)
        assertEquals(300, file.pages[0].dpi)
        assertEquals(600, file.pages[1].dpi)
    }

    @Test
    fun allWhiteImageUsesFillAndLineRepeat() {
        // 8x4 white gray: one 4-row repeat + fill code => 12 + 32 + 2 bytes
        val bytes = encode(listOf(RasterImage.white(8, 4, RasterImage.Mode.GRAY8) to 360))
        assertEquals(12 + 32 + 2, bytes.size)
        assertEquals(1, bytes[11].toInt() and 0xFF)     // page count = 1
        // page header starts at 12: bpp, colorspace, duplex, quality
        assertEquals(8, bytes[12].toInt() and 0xFF)
        assertEquals(0, bytes[13].toInt() and 0xFF)     // 0 = sGray (2 would be CIELab)
        assertEquals(1, bytes[14].toInt() and 0xFF)     // one-sided
        assertEquals(4, bytes[15].toInt() and 0xFF)
        // raster: line repeat 3, then 0x80
        assertEquals(3, bytes[44].toInt() and 0xFF)
        assertEquals(0x80, bytes[45].toInt() and 0xFF)
    }

    @Test
    fun repeatRunThenSingleLiteral() {
        val img = RasterImage(4, 1, RasterImage.Mode.GRAY8, byteArrayOf(0, 0, 0, 0x11))
        val bytes = encode(listOf(img to 360))
        val r = 12 + 32
        assertEquals(0, bytes[r].toInt() and 0xFF)               // line repeat 0 (single row)
        assertEquals(0x02, bytes[r + 1].toInt() and 0xFF)        // repeat 3 pixels
        assertEquals(0x00, bytes[r + 2].toInt() and 0xFF)        // pixel value
        assertEquals(0x00, bytes[r + 3].toInt() and 0xFF)        // literal length 1 => repeat 1
        assertEquals(0x11, bytes[r + 4].toInt() and 0xFF)        // pixel value
    }

    @Test
    fun declaredPageCountMismatchFails() {
        val bos = ByteArrayOutputStream()
        val enc = UrfEncoder(bos)
        enc.start(2)
        enc.writePage(RasterImage.white(2, 2, RasterImage.Mode.GRAY8), 300)
        try {
            enc.finish()
            error("expected failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("declared 2"))
        }
    }

    @Test
    fun moreThan256EqualRowsAreSplit() = check(RasterImage.filled(5, 700, RasterImage.Mode.RGB24, 0x20))

    @Test
    fun missingRowsFail() {
        val enc = UrfEncoder(ByteArrayOutputStream())
        enc.start(1)
        enc.beginPage(4, 2, RasterImage.Mode.GRAY8, 300)
        enc.writeRow(ByteArray(4))
        assertFailsWith<IllegalStateException> { enc.endPage() }
    }
}
