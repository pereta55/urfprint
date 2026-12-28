package dev.urfprint.android

import dev.urfprint.core.RasterImage

/** Generates a self-contained test page, so the plugin can be validated without any PDF. */
object TestPage {

    fun build(gray: Boolean, dpi: Int, widthMm: Int = 210, heightMm: Int = 297): RasterImage {
        val w = (widthMm / 25.4 * dpi).toInt()
        val h = (heightMm / 25.4 * dpi).toInt()
        val mode = if (gray) RasterImage.Mode.GRAY8 else RasterImage.Mode.RGB24

        return RasterImage.build(w, h, mode) { x, y, px ->
            val border = x < 8 || y < 8 || x >= w - 8 || y >= h - 8
            val check = ((x / 64) + (y / 64)) % 2 == 0
            val inCheck = x > w / 8 && x < 3 * w / 8 && y > h / 8 && y < 3 * h / 8
            val inRamp = y > h / 2 && y < h / 2 + h / 8

            if (gray) {
                val v = when {
                    border -> 0
                    inCheck -> if (check) 0 else 255
                    inRamp -> (255 * (x.toLong() * 255 / w) / 255).toInt()
                    else -> 255
                }
                px[0] = v.toByte()
            } else {
                val (r, g, b) = when {
                    border -> Triple(0, 0, 0)
                    inCheck -> if (check) Triple(0, 0, 0) else Triple(255, 255, 255)
                    inRamp -> Triple(255 * x / w, 0, 255 - 255 * x / w)
                    else -> Triple(255, 255, 255)
                }
                px[0] = r.toByte(); px[1] = g.toByte(); px[2] = b.toByte()
            }
        }
    }
}
