package dev.urfprint.core

import java.io.OutputStream

/**
 * Streaming UNIRAST (`image/urf`) encoder.
 *
 * File layout (big-endian):
 * ```
 * "UNIRAST\0"           8 bytes
 * page_count            uint32
 * repeat per page:
 *   32-byte page header
 *   per line: line_repeat byte, then PackBits runs until `width` pixels are emitted
 * ```
 *
 * The PackBits variant is the "inverted" one shared with PWG Raster:
 * ```
 * 0x80        fill the rest of the line with white (0xFF)
 * 0x00..0x7F  read one pixel, repeat it (n+1) times
 * 0x81..0xFF  copy the next (257-n) pixels verbatim   (n = 129..255 => 128..2 pixels)
 * ```
 * A literal run therefore has length 2..128; a single literal pixel is emitted as a repeat.
 */
class UrfEncoder(
    private val out: OutputStream,
    private val quality: Int = UrfFormat.DEFAULT_QUALITY,
) {
    private var declaredPages = -1
    private var pagesWritten = 0

    fun start(pageCount: Int) {
        check(declaredPages < 0) { "start() already called" }
        require(pageCount > 0) { "pageCount must be > 0" }
        declaredPages = pageCount
        out.write(UrfFormat.MAGIC)
        out.writeUInt32BE(pageCount)
    }

    fun writePage(image: RasterImage, dpi: Int) {
        check(declaredPages > 0) { "call start() first" }
        check(pagesWritten < declaredPages) { "more pages than declared ($declaredPages)" }
        writePageHeader(image, dpi)
        writeRaster(image)
        pagesWritten++
    }

    fun finish() {
        check(declaredPages > 0) { "call start() first" }
        check(pagesWritten == declaredPages) {
            "declared $declaredPages page(s) but wrote $pagesWritten"
        }
        out.flush()
    }

    private fun writePageHeader(image: RasterImage, dpi: Int) {
        require(dpi in 1..65535) { "dpi out of range: $dpi" }
        out.write(image.mode.urfBpp)
        out.write(image.mode.urfColorSpace)
        out.write(0)                       // duplex: off
        out.write(quality and 0xFF)
        out.writeUInt32BE(UrfFormat.PAGE_UNKNOWN0)
        out.writeUInt32BE(0)
        out.writeUInt32BE(image.width)
        out.writeUInt32BE(image.height)
        out.writeUInt32BE(dpi)
        out.writeUInt32BE(0)
        out.writeUInt32BE(0)
    }

    private fun writeRaster(image: RasterImage) {
        var y = 0
        while (y < image.height) {
            // The line-repeat byte says how many additional rows the following encoded line
            // covers: k identical rows are emitted as (k-1) followed by one encoded line.
            var k = 1
            while (k < 256 && y + k < image.height && rowsEqual(image, y, y + k)) {
                k++
            }
            out.write(k - 1)
            encodeLine(image, y)
            y += k
        }
    }

    private fun rowsEqual(image: RasterImage, y1: Int, y2: Int): Boolean {
        val rowBytes = image.rowBytes
        val a = y1 * rowBytes
        val b = y2 * rowBytes
        val d = image.data
        for (i in 0 until rowBytes) {
            if (d[a + i] != d[b + i]) return false
        }
        return true
    }

    private fun encodeLine(image: RasterImage, y: Int) {
        val ch = image.mode.channels
        val width = image.width
        val base = y * image.rowBytes
        val d = image.data

        // Last non-white pixel of this row: enables the cheap "fill rest white" code.
        val lastNonWhite = run {
            for (x in width - 1 downTo 0) {
                val o = base + x * ch
                var white = true
                for (c in 0 until ch) {
                    if ((d[o + c].toInt() and 0xFF) != 0xFF) { white = false; break }
                }
                if (!white) return@run x
            }
            -1
        }

        val literal = ByteArray(128 * ch)
        var litLen = 0

        fun flushLiterals() {
            if (litLen == 0) return
            if (litLen == 1) {
                out.write(0)                              // repeat one pixel, once
                out.write(literal, 0, ch)
            } else {
                out.write(257 - litLen)                   // copy litLen (2..128) pixels
                out.write(literal, 0, litLen * ch)
            }
            litLen = 0
        }

        var x = 0
        while (x < width) {
            if (x > lastNonWhite) {
                flushLiterals()
                out.write(UrfFormat.CONTROL_FILL_WHITE)   // rest of line is white
                return
            }
            var run = 1
            while (x + run < width && run < 128 && pixelsEqual(d, base, x, x + run, ch)) run++
            if (run >= 2) {
                flushLiterals()
                var rem = run
                while (rem > 0) {
                    val n = if (rem > 128) 128 else rem
                    out.write(n - 1)
                    out.write(d, base + x * ch, ch)
                    rem -= n
                }
                x += run
            } else {
                System.arraycopy(d, base + x * ch, literal, litLen * ch, ch)
                litLen++
                x++
                if (litLen == 128) flushLiterals()
            }
        }
        flushLiterals()
    }

    private fun pixelsEqual(d: ByteArray, base: Int, x1: Int, x2: Int, ch: Int): Boolean {
        val a = base + x1 * ch
        val b = base + x2 * ch
        for (c in 0 until ch) if (d[a + c] != d[b + c]) return false
        return true
    }
}
