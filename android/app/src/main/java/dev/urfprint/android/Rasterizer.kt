package dev.urfprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import dev.urfprint.core.RasterImage
import java.io.File

/**
 * Renders a PDF to [RasterImage]s with the platform [PdfRenderer].
 *
 * Note on memory: A4 at 360 dpi is ~2977x4210. Rendering uses ARGB_8888 (PdfRenderer requires
 * it), ~50 MB for the largest page; pages are rendered one at a time and recycled. The app sets
 * `largeHeap`. If this is still too much, render at 300 dpi or add banded rendering.
 */
object Rasterizer {

    fun renderPdf(pdf: File, targetDpi: Int, gray: Boolean, onPage: (index: Int, image: RasterImage) -> Unit) {
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val scale = targetDpi / 72f
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { page ->
                        val w = maxOf(1, (page.width * scale).toInt())
                        val h = maxOf(1, (page.height * scale).toInt())
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        // Render with the page's own aspect; PdfRenderer applies the bitmap size.
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        onPage(i, bmp.toRaster(gray))
                        bmp.recycle()
                    }
                }
            }
        }
    }
}

/** Convert an ARGB bitmap to a URF-ready raster (8-bit gray or 24-bit RGB). */
fun Bitmap.toRaster(gray: Boolean): RasterImage {
    val w = width
    val h = height
    val pixels = IntArray(w * h)
    getPixels(pixels, 0, w, 0, 0, w, h)
    return if (gray) {
        val out = ByteArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            out[i] = ((77 * r + 150 * g + 29 * b) shr 8).toByte()
        }
        RasterImage(w, h, RasterImage.Mode.GRAY8, out)
    } else {
        val out = ByteArray(w * h * 3)
        for (i in pixels.indices) {
            val c = pixels[i]
            out[i * 3] = ((c shr 16) and 0xFF).toByte()      // R
            out[i * 3 + 1] = ((c shr 8) and 0xFF).toByte()   // G
            out[i * 3 + 2] = (c and 0xFF).toByte()           // B
        }
        RasterImage(w, h, RasterImage.Mode.RGB24, out)
    }
}
