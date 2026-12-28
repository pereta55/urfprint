package dev.urfprint.android

import android.print.PrintAttributes
import android.print.PrintAttributes.MediaSize
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import dev.urfprint.core.ipp.PwgMedia
import kotlin.math.abs

/** Conversions between [Printer] and the classes of the Android print framework. */
object PrintInfo {

    /** Without capabilities, Android lists a printer but never enables the print button. */
    fun of(printer: Printer, id: PrinterId, available: Boolean = true): PrinterInfo {
        val capabilities = PrinterCapabilitiesInfo.Builder(id).apply {
            printer.media.map(::mediaSize).distinct().forEachIndexed { i, size -> addMediaSize(size, i == 0) }
            val dpi = printer.dpi
            addResolution(PrintAttributes.Resolution("${dpi}dpi", "$dpi dpi", dpi, dpi), true)
            val mono = PrintAttributes.COLOR_MODE_MONOCHROME
            val color = PrintAttributes.COLOR_MODE_COLOR
            if (printer.color) setColorModes(color or mono, color) else setColorModes(mono, mono)
            val m = printer.marginMils
            setMinMargins(PrintAttributes.Margins(m, m, m, m))
        }.build()

        val status = if (available) PrinterInfo.STATUS_IDLE else PrinterInfo.STATUS_UNAVAILABLE
        return PrinterInfo.Builder(id, printer.name, status)
            .setDescription(printer.location ?: printer.uri.substringAfter("://").substringBefore('/'))
            .setCapabilities(capabilities)
            .build()
    }

    /** The printer's own definition of the paper chosen by the user: Android's sizes are rounded. */
    fun media(printer: Printer, size: MediaSize): PwgMedia? = printer.media.firstOrNull { sameSize(it, size) }

    private fun mediaSize(media: PwgMedia): MediaSize =
        KNOWN.firstOrNull { sameSize(media, it) }
            ?: MediaSize(media.keyword, media.label, media.widthMils, media.heightMils)

    /** Equal within about 1 mm, in either orientation. */
    private fun sameSize(media: PwgMedia, size: MediaSize): Boolean {
        val s = size.asPortrait()
        return abs(minOf(media.widthMils, media.heightMils) - s.widthMils) <= 40 &&
            abs(maxOf(media.widthMils, media.heightMils) - s.heightMils) <= 40
    }

    /** Sizes that Android can show with a translated name. */
    private val KNOWN = listOf(
        MediaSize.ISO_A4, MediaSize.ISO_A5, MediaSize.ISO_A6, MediaSize.ISO_B5, MediaSize.ISO_C5, MediaSize.ISO_C6,
        MediaSize.NA_LETTER, MediaSize.NA_LEGAL, MediaSize.NA_GOVT_LETTER, MediaSize.NA_INDEX_4X6,
        MediaSize.JIS_B5, MediaSize.JPN_HAGAKI,
    )
}
