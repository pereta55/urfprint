package dev.urfprint.core

/**
 * In-memory raster image, row-major.
 *
 * [data] holds `width * height * mode.channels` bytes. Byte order within a pixel is the
 * caller's responsibility (URF/PWG use R,G,B for colour and a single byte for grey).
 */
class RasterImage(
    val width: Int,
    val height: Int,
    val mode: Mode,
    val data: ByteArray,
) {
    enum class Mode(val channels: Int, val urfBpp: Int, val urfColorSpace: Int) {
        /** 8 bits per pixel grayscale; URF colorspace 2. */
        GRAY8(1, 8, UrfFormat.COLORSPACE_GRAY),

        /** 24 bits per pixel R,G,B; URF colorspace 1. */
        RGB24(3, 24, UrfFormat.COLORSPACE_RGB);

        companion object {
            fun forChannels(channels: Int): Mode = when (channels) {
                1 -> GRAY8
                3 -> RGB24
                else -> error("unsupported channel count $channels")
            }
        }
    }

    init {
        require(width > 0 && height > 0) { "invalid dimensions ${width}x$height" }
        val expected = width.toLong() * height * mode.channels
        require(data.size.toLong() >= expected) { "data ${data.size} < $expected" }
    }

    val rowBytes: Int get() = width * mode.channels

    fun offset(x: Int, y: Int): Int = y * rowBytes + x * mode.channels

    /** True if pixel [x],[y] is all-0xFF (white in URF/PWG conventions). */
    fun isWhite(x: Int, y: Int): Boolean {
        val o = offset(x, y)
        for (c in 0 until mode.channels) {
            if ((data[o + c].toInt() and 0xFF) != 0xFF) return false
        }
        return true
    }

    companion object {
        fun filled(width: Int, height: Int, mode: Mode, value: Int): RasterImage =
            RasterImage(width, height, mode, ByteArray(width * height * mode.channels) { value.toByte() })

        fun white(width: Int, height: Int, mode: Mode): RasterImage = filled(width, height, mode, 0xFF)

        /** Build from a callback returning the `mode.channels` byte values of a pixel. */
        fun build(width: Int, height: Int, mode: Mode, pixel: (x: Int, y: Int, out: ByteArray) -> Unit): RasterImage {
            val data = ByteArray(width * height * mode.channels)
            val px = ByteArray(mode.channels)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    pixel(x, y, px)
                    System.arraycopy(px, 0, data, (y * width + x) * mode.channels, mode.channels)
                }
            }
            return RasterImage(width, height, mode, data)
        }
    }
}
