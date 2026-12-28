package dev.urfprint.core

import kotlin.test.Test
import kotlin.test.assertEquals

class PnmTest {

    @Test
    fun p5RoundTrip() {
        val img = RasterImage.build(17, 5, RasterImage.Mode.GRAY8) { x, y, px ->
            px[0] = ((x * 7 + y * 13) and 0xFF).toByte()
        }
        val encoded = Pnm.write(img)
        val decoded = Pnm.readRaster(encoded)
        assertEquals(img.width, decoded.width)
        assertEquals(img.height, decoded.height)
        assertEquals(RasterImage.Mode.GRAY8, decoded.mode)
        assertEquals(img.data.toList(), decoded.data.toList())
    }

    @Test
    fun p6RoundTrip() {
        val img = RasterImage.build(9, 3, RasterImage.Mode.RGB24) { x, y, px ->
            px[0] = (x * 10).toByte(); px[1] = (y * 20).toByte(); px[2] = ((x + y) * 5).toByte()
        }
        val decoded = Pnm.readRaster(Pnm.write(img))
        assertEquals(RasterImage.Mode.RGB24, decoded.mode)
        assertEquals(img.data.toList(), decoded.data.toList())
    }

    @Test
    fun handlesCommentAndCrlf() {
        val header = "P5\r\n# a comment\r\n2 2\r\n255\r\n".toByteArray(Charsets.US_ASCII)
        val bytes = header + byteArrayOf(1, 2, 3, 4)
        val img = Pnm.readRaster(bytes)
        assertEquals(2, img.width)
        assertEquals(2, img.height)
        assertEquals(listOf<Byte>(1, 2, 3, 4), img.data.toList())
    }
}
