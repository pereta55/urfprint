package dev.urfprint.core

/**
 * Shared PWG/URF line decoder. The two formats use the same "inverted PackBits" line encoding:
 * ```
 * line_repeat byte  -> this encoded line covers (value + 1) output rows
 * 0x80              -> fill the rest of the row with 0xFF
 * 0x00..0x7F        -> read one pixel, repeat it (n + 1) times
 * 0x81..0xFF        -> copy the next (257 - n) pixels verbatim
 * ```
 */
internal object RasterLines {

    fun decode(src: ByteArray, start: Int, width: Int, height: Int, channels: Int): Pair<ByteArray, Int> {
        val rowBytes = width * channels
        val out = ByteArray(rowBytes * height)
        val line = ByteArray(rowBytes)
        var pos = start
        var row = 0
        while (row < height) {
            require(pos < src.size) { "truncated reading line-repeat at row $row" }
            val lineRepeat = (src[pos++].toInt() and 0xFF) + 1
            var col = 0
            while (col < rowBytes) {
                require(pos < src.size) { "truncated reading control byte at row $row" }
                val control = src[pos++].toInt() and 0xFF
                when {
                    control <= 0x7F -> {
                        require(pos + channels <= src.size) { "truncated repeat pixel" }
                        val pix = pos
                        pos += channels
                        var n = control + 1
                        while (n > 0 && col < rowBytes) {
                            System.arraycopy(src, pix, line, col, channels)
                            col += channels
                            n--
                        }
                    }
                    control == 0x80 -> {
                        java.util.Arrays.fill(line, col, rowBytes, 0xFF.toByte())
                        col = rowBytes
                    }
                    else -> {
                        val count = 257 - control
                        val bytes = count * channels
                        require(pos + bytes <= src.size) { "truncated literal run" }
                        var n = 0
                        while (n < count && col < rowBytes) {
                            System.arraycopy(src, pos + n * channels, line, col, channels)
                            col += channels
                            n++
                        }
                        pos += bytes
                    }
                }
            }
            var r = 0
            while (r < lineRepeat && row < height) {
                System.arraycopy(line, 0, out, row * rowBytes, rowBytes)
                row++
                r++
            }
        }
        return out to pos
    }
}
