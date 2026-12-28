package dev.urfprint.core

/**
 * Minimal PWG Raster reader (`RaS2`/`RaS3`). Development-only: used to validate our line codec
 * against a real renderer (mutool `-F pwg`), since URF and PWG share the line encoding.
 */
object PwgRaster {
    private val MAGIC2 = "RaS2".toByteArray(Charsets.US_ASCII)
    private val MAGIC3 = "RaS3".toByteArray(Charsets.US_ASCII)

    /** `sizeof(cups_page_header2_t)` (CUPS raster.h). */
    const val PAGE_HEADER_SIZE = 1796

    fun decodeAll(bytes: ByteArray): List<RasterImage> {
        require(bytes.size > 4) { "too short" }
        require(matches(bytes, MAGIC2) || matches(bytes, MAGIC3)) { "not a PWG raster (RaS2/RaS3)" }
        var off = 4
        val pages = ArrayList<RasterImage>()
        while (off + PAGE_HEADER_SIZE <= bytes.size) {
            val h = off
            val width = bytes.readUInt32BE(h + 0x174)
            val height = bytes.readUInt32BE(h + 0x178)
            val bpp = bytes.readUInt32BE(h + 0x184)
            val bytesPerLine = bytes.readUInt32BE(h + 0x188)
            off += PAGE_HEADER_SIZE

            val channels = bpp / 8
            if (width <= 0 || height <= 0 || (channels != 1 && channels != 3) ||
                bytesPerLine != width * channels
            ) {
                break
            }
            val (data, next) = RasterLines.decode(bytes, off, width, height, channels)
            pages += RasterImage(width, height, RasterImage.Mode.forChannels(channels), data)
            off = next
            if (off >= bytes.size) break
        }
        return pages
    }

    private fun matches(bytes: ByteArray, magic: ByteArray): Boolean {
        if (bytes.size < magic.size) return false
        for (i in magic.indices) if (bytes[i] != magic[i]) return false
        return true
    }
}
