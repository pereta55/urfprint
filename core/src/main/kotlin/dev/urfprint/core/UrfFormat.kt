package dev.urfprint.core

/** UNIRAST (Apple Raster / `image/urf`) constants. */
object UrfFormat {
    /** `"UNIRAST\0"`. */
    val MAGIC: ByteArray = byteArrayOf(0x55, 0x4E, 0x49, 0x52, 0x41, 0x53, 0x54, 0x00)

    const val FILE_HEADER_SIZE = 12
    const val PAGE_HEADER_SIZE = 32

    /** PackBits control that fills the remainder of the line with 0xFF (white). */
    const val CONTROL_FILL_WHITE = 0x80

    // Colour space codes as read and written by CUPS (cups/raster-stream.c):
    // 0 = sGray, 1 = sRGB, 2 = CIELab, 3 = AdobeRGB, 4 = W, 5 = RGB, 6 = CMYK.
    const val COLORSPACE_GRAY = 0
    const val COLORSPACE_RGB = 1

    /** Duplex byte: 1 = one-sided, 2 = two-sided short edge, 3 = two-sided long edge. */
    const val DUPLEX_NONE = 1

    /** IPP `print-quality`: 3 = draft, 4 = normal, 5 = high. */
    const val DEFAULT_QUALITY = 4

    /** The media type byte is an index in this list, also from CUPS (`MT` in `urf-supported`). */
    val MEDIA_TYPES = listOf(
        "auto", "stationery", "transparency", "envelope", "cardstock", "labels", "stationery-letterhead", "disc",
        "photographic-matte", "photographic-satin", "photographic-semi-gloss", "photographic-glossy",
        "photographic-high-gloss", "other",
    )
}
