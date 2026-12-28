package dev.urfprint.core

class UrfPage(
    val bpp: Int,
    val colorSpace: Int,
    val duplex: Int,
    val quality: Int,
    val width: Int,
    val height: Int,
    val dpi: Int,
    val image: RasterImage,
)

class UrfFile(val pages: List<UrfPage>) {
    val pageCount: Int get() = pages.size
}

/** Decoder for UNIRAST / `image/urf` files (used for tests and CLI validation). */
object UrfDecoder {

    fun decode(bytes: ByteArray): UrfFile {
        require(bytes.size >= UrfFormat.FILE_HEADER_SIZE) { "too short for file header" }
        for (i in UrfFormat.MAGIC.indices) {
            require(bytes[i] == UrfFormat.MAGIC[i]) { "bad UNIRAST magic" }
        }
        val pageCount = bytes.readUInt32BE(8)
        var off = UrfFormat.FILE_HEADER_SIZE
        val pages = ArrayList<UrfPage>(pageCount)
        repeat(pageCount) {
            require(off + UrfFormat.PAGE_HEADER_SIZE <= bytes.size) { "truncated page header" }
            val bpp = bytes[off].toInt() and 0xFF
            val colorSpace = bytes[off + 1].toInt() and 0xFF
            val duplex = bytes[off + 2].toInt() and 0xFF
            val quality = bytes[off + 3].toInt() and 0xFF
            val width = bytes.readUInt32BE(off + 12)
            val height = bytes.readUInt32BE(off + 16)
            val dpi = bytes.readUInt32BE(off + 20)
            off += UrfFormat.PAGE_HEADER_SIZE

            val channels = bpp / 8
            require(channels == 1 || channels == 3) { "unsupported URF bpp $bpp" }
            require(width > 0 && height > 0) { "bad page size ${width}x$height" }
            val (data, next) = RasterLines.decode(bytes, off, width, height, channels)
            off = next
            pages += UrfPage(
                bpp, colorSpace, duplex, quality, width, height, dpi,
                RasterImage(width, height, RasterImage.Mode.forChannels(channels), data),
            )
        }
        return UrfFile(pages)
    }
}
