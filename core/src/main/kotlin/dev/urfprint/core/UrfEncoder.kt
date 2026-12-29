package dev.urfprint.core

import java.io.ByteArrayOutputStream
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
 *
 * Pages can be written row by row ([beginPage], [writeRow], [endPage]), so a caller never needs a
 * whole page in memory: A4 at 600 dpi is 35 Mpx.
 */
class UrfEncoder(
    private val out: OutputStream,
    private val quality: Int = UrfFormat.DEFAULT_QUALITY,
    /** Index in [UrfFormat.MEDIA_TYPES]. */
    private val mediaType: Int = 0,
) {
    private var declaredPages = -1
    private var pagesWritten = 0

    // State of the page being written.
    private var mode: RasterImage.Mode? = null
    private var width = 0
    private var rowsLeft = 0
    private var pending = ByteArray(0)
    private var pendingCount = 0

    fun start(pageCount: Int) {
        check(declaredPages < 0) { "start() already called" }
        out.write(fileHeader(pageCount))
        declaredPages = pageCount
    }

    fun beginPage(width: Int, height: Int, mode: RasterImage.Mode, dpi: Int) {
        check(declaredPages > 0) { "call start() first" }
        check(this.mode == null) { "previous page not ended" }
        check(pagesWritten < declaredPages) { "more pages than declared ($declaredPages)" }
        require(width > 0 && height > 0) { "invalid dimensions ${width}x$height" }
        require(dpi in 1..65535) { "dpi out of range: $dpi" }
        out.write(mode.urfBpp)
        out.write(mode.urfColorSpace)
        out.write(UrfFormat.DUPLEX_NONE)
        out.write(quality and 0xFF)
        out.write(mediaType)
        out.write(ByteArray(3))            // media position: automatic
        out.writeUInt32BE(0)
        out.writeUInt32BE(width)
        out.writeUInt32BE(height)
        out.writeUInt32BE(dpi)
        out.writeUInt32BE(0)
        out.writeUInt32BE(0)
        this.mode = mode
        this.width = width
        rowsLeft = height
        pending = ByteArray(width * mode.channels)
        pendingCount = 0
    }

    /** Write the next row, read from [data] starting at [offset]. */
    fun writeRow(data: ByteArray, offset: Int = 0) {
        checkNotNull(mode) { "call beginPage() first" }
        check(rowsLeft > 0) { "more rows than declared" }
        rowsLeft--
        // Identical consecutive rows are sent once, preceded by the number of extra repeats.
        if (pendingCount in 1..255 && equalsPending(data, offset)) {
            pendingCount++
            return
        }
        flushRow()
        System.arraycopy(data, offset, pending, 0, pending.size)
        pendingCount = 1
    }

    fun endPage() {
        checkNotNull(mode) { "call beginPage() first" }
        check(rowsLeft == 0) { "$rowsLeft row(s) missing" }
        flushRow()
        mode = null
        pagesWritten++
    }

    fun writePage(image: RasterImage, dpi: Int) {
        beginPage(image.width, image.height, image.mode, dpi)
        for (y in 0 until image.height) writeRow(image.data, y * image.rowBytes)
        endPage()
    }

    fun finish() {
        check(declaredPages > 0) { "call start() first" }
        check(mode == null) { "last page not ended" }
        check(pagesWritten == declaredPages) {
            "declared $declaredPages page(s) but wrote $pagesWritten"
        }
        out.flush()
    }

    private fun equalsPending(data: ByteArray, offset: Int): Boolean {
        for (i in pending.indices) if (pending[i] != data[offset + i]) return false
        return true
    }

    private fun flushRow() {
        if (pendingCount == 0) return
        out.write(pendingCount - 1)
        encodeLine(pending, mode!!.channels)
        pendingCount = 0
    }

    private fun encodeLine(d: ByteArray, ch: Int) {
        // Last non-white pixel of this row: enables the cheap "fill rest white" code.
        val lastNonWhite = run {
            for (x in width - 1 downTo 0) {
                val o = x * ch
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
            while (x + run < width && run < 128 && pixelsEqual(d, x, x + run, ch)) run++
            if (run >= 2) {
                flushLiterals()
                out.write(run - 1)                        // run is at most 128
                out.write(d, x * ch, ch)
                x += run
            } else {
                System.arraycopy(d, x * ch, literal, litLen * ch, ch)
                litLen++
                x++
                if (litLen == 128) flushLiterals()
            }
        }
        flushLiterals()
    }

    private fun pixelsEqual(d: ByteArray, x1: Int, x2: Int, ch: Int): Boolean {
        val a = x1 * ch
        val b = x2 * ch
        for (c in 0 until ch) if (d[a + c] != d[b + c]) return false
        return true
    }

    companion object {
        /** The 12-byte file header; everything after it is a plain sequence of pages. */
        fun fileHeader(pageCount: Int): ByteArray {
            require(pageCount > 0) { "pageCount must be > 0" }
            val header = ByteArrayOutputStream(UrfFormat.FILE_HEADER_SIZE)
            header.write(UrfFormat.MAGIC)
            header.writeUInt32BE(pageCount)
            return header.toByteArray()
        }
    }
}
