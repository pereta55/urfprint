package dev.urfprint.android

import dev.urfprint.core.RasterImage
import dev.urfprint.core.UrfEncoder
import java.io.File

/**
 * A test page that doesn't involve any PDF: a frame 10 mm from the paper edges, a checkerboard, a
 * black-to-white ramp and, in colour, red, green and blue bars in this order from the left.
 */
object TestPage {

    fun write(out: File, sheet: Rasterizer.Sheet, color: Boolean) {
        val w = sheet.width
        val h = sheet.height
        val margin = (sheet.dpi * 10 / 25.4).toInt()
        val line = maxOf(1, sheet.dpi / 100)
        val cell = sheet.dpi / 6
        val inner = w - 4 * margin
        val mode = if (color) RasterImage.Mode.RGB24 else RasterImage.Mode.GRAY8

        fun rgb(x: Int, y: Int): Int {
            val dx = minOf(x, w - 1 - x) - margin
            val dy = minOf(y, h - 1 - y) - margin
            if (dx < 0 || dy < 0) return WHITE
            if (dx < line || dy < line) return 0
            val ix = x - 2 * margin
            if (ix !in 0 until inner) return WHITE
            return when (y * 10 / h) {
                2 -> if ((ix / cell + y / cell) % 2 == 0) 0 else WHITE
                4 -> 0x010101 * (255 * ix / inner)
                6 -> if (color) 0xFF0000 shr (8 * (3 * ix / inner)) else WHITE
                else -> WHITE
            }
        }

        out.outputStream().buffered(1 shl 16).use { stream ->
            val encoder = UrfEncoder(stream)
            encoder.start(1)
            encoder.beginPage(w, h, mode, sheet.dpi)
            val row = ByteArray(w * mode.channels)
            for (y in 0 until h) {
                var o = 0
                for (x in 0 until w) {
                    val c = rgb(x, y)
                    if (color) {
                        row[o++] = (c shr 16).toByte()
                        row[o++] = (c shr 8).toByte()
                    }
                    row[o++] = c.toByte()
                }
                encoder.writeRow(row)
            }
            encoder.endPage()
            encoder.finish()
        }
    }

    private const val WHITE = 0xFFFFFF
}
