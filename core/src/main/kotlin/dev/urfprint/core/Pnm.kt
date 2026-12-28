package dev.urfprint.core

import java.io.ByteArrayOutputStream

/** Binary PGM (P5) / PPM (P6) reader and writer, for development round-trips. */
object Pnm {

    fun readRaster(bytes: ByteArray): RasterImage = read(bytes).also { }.toRaster()

    class Image(val width: Int, val height: Int, val channels: Int, val data: ByteArray) {
        fun toRaster(): RasterImage =
            RasterImage(width, height, RasterImage.Mode.forChannels(channels), data)
    }

    fun read(bytes: ByteArray): Image {
        var p = 0

        fun skipSpaceAndComments() {
            while (p < bytes.size) {
                val b = bytes[p].toInt() and 0xFF
                when {
                    b == '#'.code -> while (p < bytes.size && (bytes[p].toInt() and 0xFF) != '\n'.code) p++
                    b == ' '.code || b == '\t'.code || b == '\r'.code || b == '\n'.code -> p++
                    else -> return
                }
            }
        }

        fun token(): String {
            skipSpaceAndComments()
            val start = p
            while (p < bytes.size) {
                val b = bytes[p].toInt() and 0xFF
                if (b == ' '.code || b == '\t'.code || b == '\r'.code || b == '\n'.code) break
                p++
            }
            return String(bytes, start, p - start, Charsets.US_ASCII)
        }

        val magic = token()
        val width = token().toInt()
        val height = token().toInt()
        val maxVal = token().toInt()
        require(maxVal in 1..255) { "unsupported maxval $maxVal" }

        // Exactly one whitespace byte separates the header from the raster; tolerate CRLF.
        require(p < bytes.size) { "missing raster" }
        if ((bytes[p].toInt() and 0xFF) == '\r'.code && p + 1 < bytes.size &&
            (bytes[p + 1].toInt() and 0xFF) == '\n'.code
        ) {
            p += 2
        } else {
            p += 1
        }

        val channels = when (magic) {
            "P5" -> 1
            "P6" -> 3
            else -> error("unsupported PNM magic '$magic'")
        }
        val need = width * height * channels
        require(p + need <= bytes.size) { "truncated raster: need $need, have ${bytes.size - p}" }
        return Image(width, height, channels, bytes.copyOfRange(p, p + need))
    }

    fun write(image: RasterImage): ByteArray {
        val out = ByteArrayOutputStream()
        when (image.mode.channels) {
            1 -> out.write("P5\n${image.width} ${image.height}\n255\n".toByteArray(Charsets.US_ASCII))
            3 -> out.write("P6\n${image.width} ${image.height}\n255\n".toByteArray(Charsets.US_ASCII))
            else -> error("unsupported channels ${image.mode.channels}")
        }
        out.write(image.data)
        return out.toByteArray()
    }
}
