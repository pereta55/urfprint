package dev.urfprint.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Cross-checks the shared URF/PWG line codec against raster produced by a real renderer
 * (mutool `-F pwg`), by default testdata/refs/text_a4.pwg.
 */
class PwgReferenceTest {

    @Test
    fun decodesMutoolPwg() {
        val path = Path.of(System.getenv("URFPRINT_PWG") ?: "../testdata/refs/text_a4.pwg")
        val bytes = Files.readAllBytes(path)
        val pages = PwgRaster.decodeAll(bytes)
        assertTrue(pages.isNotEmpty(), "no PWG pages decoded")
        val p0 = pages[0]
        // A4 at 360 dpi => 2977 x 4210 (from mutool's own header)
        assertEquals(2977, p0.width)
        assertEquals(4210, p0.height)
        assertTrue(p0.mode == RasterImage.Mode.GRAY8 || p0.mode == RasterImage.Mode.RGB24)
    }
}
