package dev.urfprint.android

import android.content.Context
import android.print.PrintAttributes
import android.print.PrintAttributes.MediaSize
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import dev.urfprint.core.ipp.PrinterStatus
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

    /** The problems of a printer in words, or its own message if it's a problem without a name. */
    fun describeProblems(context: Context, status: PrinterStatus): String {
        val known = status.problems.mapNotNull { PROBLEMS[it] }.distinct().map(context::getString)
        return when {
            known.isNotEmpty() -> known.joinToString(", ")
            status.state == PrinterStatus.State.STOPPED && status.message != null -> status.message!!
            else -> context.getString(R.string.problem_other)
        }
    }

    /** Name of a `media-type` keyword; null is the printer's default. */
    fun paperName(context: Context, type: String?): String =
        PAPERS[type]?.let(context::getString) ?: type!!.replace('-', ' ').replaceFirstChar { it.uppercase() }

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

    /** `printer-state-reasons` without severity. */
    private val PROBLEMS = mapOf(
        "media-needed" to R.string.problem_media,
        "media-empty" to R.string.problem_media,
        "media-jam" to R.string.problem_jam,
        "cover-open" to R.string.problem_open,
        "door-open" to R.string.problem_open,
        "interlock-open" to R.string.problem_open,
        "toner-empty" to R.string.problem_toner,
        "marker-supply-empty" to R.string.problem_toner,
        "marker-waste-full" to R.string.problem_waste,
        "input-tray-missing" to R.string.problem_tray,
        "output-area-full" to R.string.problem_output,
        "outbin-full" to R.string.problem_output,
        "fuser-over-temp" to R.string.problem_fuser,
        "fuser-under-temp" to R.string.problem_fuser,
        "paused" to R.string.problem_paused,
    )

    private val PAPERS = mapOf(
        null to R.string.paper_auto,
        "stationery" to R.string.paper_plain,
        "stationery-heavyweight" to R.string.paper_thick,
        "stationery-lightweight" to R.string.paper_thin,
        "stationery-bond" to R.string.paper_bond,
        "stationery-colored" to R.string.paper_colored,
        "stationery-letterhead" to R.string.paper_letterhead,
        "envelope" to R.string.paper_envelope,
        "labels" to R.string.paper_labels,
        "cardstock" to R.string.paper_cardstock,
        "transparency" to R.string.paper_transparency,
        "photographic-matte" to R.string.paper_matte,
        "photographic-satin" to R.string.paper_satin,
        "photographic-semi-gloss" to R.string.paper_semi_gloss,
        "photographic-glossy" to R.string.paper_glossy,
        "photographic-high-gloss" to R.string.paper_high_gloss,
    )
}
