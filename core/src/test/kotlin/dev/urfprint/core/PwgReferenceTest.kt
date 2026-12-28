package dev.urfprint.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Cross-checks the shared URF/PWG line codec against raster produced by a real renderer
 * (mutool `-F pwg`). Skipped unless a reference file is provided via -Durfprint.pwg=...
 */
class PwgReferenceTest {

    private fun referencePwg(): ByteArray? {
        val prop = System.getProperty("urfprint.pwg") ?: System.getenv("URFPRINT_PWG")
        if (prop == null) return null
        val p = Path.of(prop)
        if (!Files.isRegularFile(p)) return null
        return Files.readAllBytes(p)
    }

    @Test
    fun decodesMutoolPwg() {
        val bytes = referencePwg()
        assumeTrue(bytes != null, "no reference PWG (set -Durfprint.pwg)")
        val pages = PwgRaster.decodeAll(bytes!!)
        assertTrue(pages.isNotEmpty(), "no PWG pages decoded")
        val p0 = pages[0]
        // A4 at 360 dpi => 2977 x 4210 (from mutool's own header)
        assertEquals(2977, p0.width)
        assertEquals(4210, p0.height)
        assertTrue(p0.mode == RasterImage.Mode.GRAY8 || p0.mode == RasterImage.Mode.RGB24)
    }
}
