package dev.urfprint.core.ipp

import dev.urfprint.core.UrfFormat

/**
 * A paper size named by a PWG 5101.1 self-describing keyword, e.g. `iso_a4_210x297mm`.
 * [width] and [height] are in the unit of IPP, hundredths of a millimetre.
 */
data class PwgMedia(val keyword: String, val width: Int, val height: Int) {

    // Android's unit, thousandths of an inch.
    val widthMils: Int get() = Math.round(width / 2.54).toInt()
    val heightMils: Int get() = Math.round(height / 2.54).toInt()

    /** Readable form of the middle part of the keyword: `iso_a4_210x297mm` -> `A4`. */
    val label: String
        get() = keyword.split('_').drop(1).dropLast(1).joinToString(" ")
            .replace('-', ' ').replaceFirstChar { it.uppercase() }

    companion object {
        private val SIZE = Regex("""_(\d+(?:\.\d+)?)x(\d+(?:\.\d+)?)(mm|in)$""")

        fun parse(keyword: String): PwgMedia? {
            if (keyword.startsWith("custom_") || keyword.startsWith("roll_")) return null
            val (w, h, unit) = SIZE.find(keyword)?.destructured ?: return null
            fun hundredths(s: String) = Math.round(s.toDouble() * if (unit == "in") 2540 else 100).toInt()
            return PwgMedia(keyword, hundredths(w), hundredths(h)).takeIf { it.width > 0 && it.height > 0 }
        }
    }
}

/** The part of a Get-Printer-Attributes response that matters for printing URF. */
data class PrinterCaps(
    val name: String?,
    val location: String?,
    val supportsUrf: Boolean,
    val color: Boolean,
    val gray: Boolean,
    val dpi: Int,
    /** Default size first. Empty if the printer doesn't say. */
    val media: List<PwgMedia>,
    /** Unprintable margin on each side, in mils. */
    val marginMils: Int,
    val uuid: String? = null,
    /** Path of the IPP address that the printer declares, without the leading slash. */
    val path: String? = null,
    /** `media-type` keywords that can be requested, e.g. `photographic-glossy`. */
    val mediaTypes: List<String> = emptyList(),
    /** Can print up to the edges of the paper (maybe not on all sizes). */
    val borderless: Boolean = false,
    /** Paper types that must be repeated in the URF page header. */
    val urfMediaTypes: List<String> = emptyList(),
) {
    companion object {
        val SIDES = listOf("top", "bottom", "left", "right")

        /** Above this, pages only get slower to render and send. */
        private const val MAX_USEFUL_DPI = 600
        private const val FALLBACK_DPI = 300
        private const val FALLBACK_MARGIN = 423      // hundredths of mm (1/6 inch)

        val REQUESTED = listOf(
            "document-format-supported", "urf-supported", "printer-resolution-supported",
            "color-supported", "media-supported", "media-default",
            "media-left-margin-supported", "media-right-margin-supported",
            "media-top-margin-supported", "media-bottom-margin-supported",
            "printer-info", "printer-make-and-model", "printer-location",
            "printer-uuid", "printer-uri-supported", "media-type-supported", "media-col-supported",
        )

        fun from(r: IppResponse): PrinterCaps {
            val urf = r.strings("urf-supported").flatMap { it.split(',') }.map { it.trim() }
            val rgb = "SRGB24" in urf
            val w8 = "W8" in urf
            val declaresMode = rgb || w8

            val default = r.first("media-default")?.asString()
            val media = r.strings("media-supported").distinct()
                .mapNotNull(PwgMedia::parse)
                .sortedByDescending { it.keyword == default }    // stable: keeps the other order

            val margins = SIDES.map { side ->
                r.all("media-$side-margin-supported").mapNotNull { v -> v.takeIf { it.value.size == 4 }?.asInt() }
            }
            // 0 is the borderless variant, which has to be requested.
            val margin = margins.mapNotNull { side -> side.filter { it > 0 }.minOrNull() }.maxOrNull() ?: FALLBACK_MARGIN

            // Paper type and margins are requested with a "media-col".
            val mediaCol = r.strings("media-col-supported")
            val types = r.strings("media-type-supported").distinct().filter { it != "auto" }

            return PrinterCaps(
                name = text(r, "printer-info") ?: text(r, "printer-make-and-model"),
                location = text(r, "printer-location"),
                supportsUrf = "image/urf" in r.strings("document-format-supported") || declaresMode,
                color = if (declaresMode) rgb else r.first("color-supported")?.asBoolean() == true,
                gray = !declaresMode || w8,
                dpi = pickDpi(urfResolutions(urf))
                    ?: pickDpi(r.all("printer-resolution-supported").mapNotNull { it.asSquareDpi() })
                    ?: FALLBACK_DPI,
                media = media,
                marginMils = Math.ceil(margin / 2.54).toInt(),
                uuid = r.first("printer-uuid")?.takeIf { it.valueTag == IppTag.URI }?.asString()?.trim()?.ifEmpty { null },
                path = r.strings("printer-uri-supported").firstOrNull { it.startsWith("ipp://") }
                    ?.substringAfter("://")?.substringAfter('/', ""),
                mediaTypes = if ("media-type" in mediaCol && types.size > 1) types else emptyList(),
                borderless = margins.all { 0 in it } && SIDES.all { "media-$it-margin" in mediaCol },
                urfMediaTypes = urf.filter { it.startsWith("MT") }.flatMap { it.drop(2).split('-') }
                    .mapNotNull { it.toIntOrNull()?.let(UrfFormat.MEDIA_TYPES::getOrNull) },
            )
        }

        private fun text(r: IppResponse, name: String): String? =
            r.first(name)?.takeIf { it.valueTag == IppTag.TEXT_WITHOUT_LANGUAGE || it.valueTag == IppTag.NAME_WITHOUT_LANGUAGE }
                ?.asString()?.trim()?.ifEmpty { null }

        /** `RS300-600` -> 300, 600. */
        internal fun urfResolutions(urf: List<String>): List<Int> =
            urf.filter { it.startsWith("RS") }
                .flatMap { it.drop(2).split('-') }
                .mapNotNull { it.toIntOrNull() }

        internal fun pickDpi(all: List<Int>): Int? =
            all.filter { it in 1..MAX_USEFUL_DPI }.maxOrNull() ?: all.filter { it > 0 }.minOrNull()
    }
}
