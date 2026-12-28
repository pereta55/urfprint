package dev.urfprint.core

/** UNIRAST (Apple Raster / `image/urf`) constants. */
object UrfFormat {
    /** `"UNIRAST\0"`. */
    val MAGIC: ByteArray = byteArrayOf(0x55, 0x4E, 0x49, 0x52, 0x41, 0x53, 0x54, 0x00)

    const val FILE_HEADER_SIZE = 12
    const val PAGE_HEADER_SIZE = 32

    /** PackBits control that fills the remainder of the line with 0xFF (white). */
    const val CONTROL_FILL_WHITE = 0x80

    const val COLORSPACE_RGB = 1
    const val COLORSPACE_GRAY = 2

    /** Observed default in real Apple jobs. */
    const val DEFAULT_QUALITY = 4

    /** Value seen in the page header "unknown0" field. */
    const val PAGE_UNKNOWN0 = 1
}
