package dev.urfprint.android

import android.print.PrintAttributes
import dev.urfprint.core.ipp.IppResponse

/** Queries IPP capabilities and maps Android print attributes to IPP keywords. */
object Capabilities {

    private val FMT = "document-format-supported"
    private val URF = "urf-supported"
    private val RES = "printer-resolution-supported"

    fun probe(client: IppClient, id: String, fallbackName: String, uri: String): Printer {
        val resp: IppResponse = client.getPrinterAttributes(
            uri,
            listOf(FMT, URF, RES, "printer-make-and-model", "printer-info", "printer-location",
                "color-supported", "sides-supported"),
        )
        val name = resp.first("printer-info")?.asString()
            ?: resp.first("printer-make-and-model")?.asString()
            ?: fallbackName
        return Printer(
            id = id,
            name = name,
            uri = uri,
            location = resp.first("printer-location")?.asString()?.ifEmpty { null },
            formats = resp.strings(FMT).toSet(),
            urfSupported = resp.strings(URF),
            resolutions = resp.strings(RES).mapNotNull { it.substringBefore("dpi").toIntOrNull() },
            color = resp.first("color-supported")?.asString() == "true",
            duplex = resp.strings("sides-supported").any { it.contains("two-sided") },
        )
    }

    /** Map an Android [PrintAttributes.MediaSize] to an IPP `media` keyword, or null. */
    fun ippMedia(size: PrintAttributes.MediaSize?): String? {
        if (size == null) return null
        val wmm = Math.round(size.widthMils / 1000.0 * 25.4).toInt()
        val hmm = Math.round(size.heightMils / 1000.0 * 25.4).toInt()
        val (a, b) = if (wmm <= hmm) wmm to hmm else hmm to wmm
        return MEDIA[Pair(a, b)]
    }

    private val MEDIA: Map<Pair<Int, Int>, String> = mapOf(
        (210 to 297) to "iso_a4_210x297mm",
        (148 to 210) to "iso_a5_148x210mm",
        (105 to 148) to "iso_a6_105x148mm",
        (216 to 279) to "na_letter_8.5x11in",
        (216 to 356) to "na_legal_8.5x14in",
        (203 to 254) to "na_govt-letter_8x10in",
        (102 to 152) to "na_index-4x6_4x6in",
        (127 to 178) to "na_5x7_5x7in",
        (182 to 257) to "jis_b5_182x257mm",
        (110 to 220) to "iso_dl_110x220mm",
        (114 to 162) to "iso_c6_114x162mm",
    )
}
