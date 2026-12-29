package dev.urfprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import dev.urfprint.core.RasterImage
import dev.urfprint.core.UrfEncoder
import java.io.File

/**
 * Renders a PDF to URF with the platform [PdfRenderer].
 *
 * Pages are rendered in horizontal bands: a whole A4 page at 600 dpi would need a 140 MB bitmap.
 */
object Rasterizer {
    private const val BAND_PIXELS = 6_000_000        // 24 MB as ARGB_8888
    private const val CHUNK_ROWS = 32

    /** Paper size in pixels, always portrait: that's how the sheet goes through the printer. */
    class Sheet(val width: Int, val height: Int, val dpi: Int) {
        /** The enlargement that pushes margins of [mils] out of the sheet on all sides. */
        fun zoomWithoutMargins(mils: Int): Float {
            val margins = 2 * mils * dpi / 1000f
            return maxOf(width / (width - margins), height / (height - margins))
        }

        companion object {
            fun of(widthMils: Int, heightMils: Int, dpi: Int) = Sheet(
                Math.round(minOf(widthMils, heightMils) * dpi / 1000f),
                Math.round(maxOf(widthMils, heightMils) * dpi / 1000f),
                dpi,
            )
        }
    }

    /**
     * Write all pages of [pdf] to [out] as a URF file and return the page count.
     * Pages are enlarged by [zoom] beyond the size of the sheet, for borderless printing.
     * [beforeBand] is called often, and can throw to stop.
     */
    fun pdfToUrf(
        pdf: File,
        out: File,
        sheet: Sheet,
        mode: RasterImage.Mode,
        mediaType: Int,
        zoom: Float,
        beforeBand: () -> Unit,
        onPage: (done: Int, total: Int) -> Unit,
    ): Int = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            val total = renderer.pageCount
            out.outputStream().buffered(1 shl 16).use { stream ->
                val encoder = UrfEncoder(stream, mediaType = mediaType)
                encoder.start(total)
                for (i in 0 until total) {
                    renderer.openPage(i).use { page ->
                        encoder.beginPage(sheet.width, sheet.height, mode, sheet.dpi)
                        renderPage(page, encoder, sheet, mode, zoom, beforeBand)
                        encoder.endPage()
                    }
                    onPage(i + 1, total)
                }
                encoder.finish()
            }
            total
        }
    }

    private fun renderPage(
        page: PdfRenderer.Page,
        encoder: UrfEncoder,
        sheet: Sheet,
        mode: RasterImage.Mode,
        zoom: Float,
        beforeBand: () -> Unit,
    ) {
        val toSheet = pageToSheet(page.width, page.height, sheet)
        toSheet.postScale(zoom, zoom, sheet.width / 2f, sheet.height / 2f)
        val bandRows = (BAND_PIXELS / sheet.width).coerceIn(1, sheet.height)
        val bitmap = Bitmap.createBitmap(sheet.width, bandRows, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(sheet.width * CHUNK_ROWS)
            val row = ByteArray(sheet.width * mode.channels)
            for (top in 0 until sheet.height step bandRows) {
                beforeBand()
                bitmap.eraseColor(Color.WHITE)
                val matrix = Matrix(toSheet).apply { postTranslate(0f, -top.toFloat()) }
                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                val rows = minOf(bandRows, sheet.height - top)
                for (y in 0 until rows step CHUNK_ROWS) {
                    val n = minOf(CHUNK_ROWS, rows - y)
                    bitmap.getPixels(pixels, 0, sheet.width, 0, y, sheet.width, n)
                    for (r in 0 until n) {
                        convertRow(pixels, r * sheet.width, sheet.width, mode, row)
                        encoder.writeRow(row)
                    }
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** Fit a page of [pw] x [ph] points on the sheet, centred, turning landscape pages. */
    private fun pageToSheet(pw: Int, ph: Int, sheet: Sheet): Matrix {
        val matrix = Matrix()
        if (pw > ph) {
            matrix.postRotate(90f)
            matrix.postTranslate(ph.toFloat(), 0f)
        }
        val w = minOf(pw, ph).toFloat()
        val h = maxOf(pw, ph).toFloat()
        val scale = minOf(sheet.width / w, sheet.height / h)
        matrix.postScale(scale, scale)
        matrix.postTranslate((sheet.width - w * scale) / 2, (sheet.height - h * scale) / 2)
        return matrix
    }

    private fun convertRow(pixels: IntArray, offset: Int, width: Int, mode: RasterImage.Mode, out: ByteArray) {
        var o = 0
        for (i in offset until offset + width) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (mode == RasterImage.Mode.GRAY8) {
                out[o++] = ((77 * r + 150 * g + 29 * b) shr 8).toByte()
            } else {
                out[o++] = r.toByte()
                out[o++] = g.toByte()
                out[o++] = b.toByte()
            }
        }
    }
}
