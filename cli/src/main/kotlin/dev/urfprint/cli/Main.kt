package dev.urfprint.cli

import dev.urfprint.core.Pnm
import dev.urfprint.core.PwgRaster
import dev.urfprint.core.RasterImage
import dev.urfprint.core.UrfDecoder
import dev.urfprint.core.UrfEncoder
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

private const val USAGE = """
urfprint — URF/image-urf tooling (dev + validation)

  pnm2urf  --out <file.urf> [--dpi N] [--gray|--rgb] <in.pnm>...
  urf2pnm  --out-prefix <prefix> <in.urf>
  pwg2urf  --out <file.urf> [--dpi N] <in.pwg>
  pdf2urf  --out <file.urf> [--dpi N] [--gray|--rgb] <in.pdf>
  info     <in.urf>
  selftest <in.pnm>
"""

private val VALUE_OPTIONS = setOf("out", "out-prefix", "dpi")

private class Args(argv: Array<String>) {
    val positional = ArrayList<String>()
    val flags = HashSet<String>()
    val options = HashMap<String, String>()

    init {
        var i = 0
        while (i < argv.size) {
            val a = argv[i]
            when {
                a.startsWith("--") && a.contains('=') -> {
                    val (k, v) = a.substring(2).split('=', limit = 2)
                    options[k] = v
                }
                a.startsWith("--") -> {
                    val k = a.substring(2)
                    if (k in VALUE_OPTIONS && i + 1 < argv.size) {
                        options[k] = argv[++i]
                    } else {
                        flags += k
                    }
                }
                else -> positional += a
            }
            i++
        }
    }

    fun flag(name: String) = flags.contains(name)
    fun option(name: String): String? = options[name]
    fun intOption(name: String, default: Int) = options[name]?.toIntOrNull() ?: default
}

private fun read(path: String): ByteArray = Files.readAllBytes(Path.of(path))
private fun write(path: String, bytes: ByteArray) {
    Path.of(path).toFile().parentFile?.mkdirs()
    Files.write(Path.of(path), bytes)
}

private fun RasterImage.toGray(): RasterImage {
    if (mode == RasterImage.Mode.GRAY8) return this
    val out = ByteArray(width * height)
    for (i in 0 until width * height) {
        val r = data[i * 3].toInt() and 0xFF
        val g = data[i * 3 + 1].toInt() and 0xFF
        val b = data[i * 3 + 2].toInt() and 0xFF
        out[i] = ((77 * r + 150 * g + 29 * b) shr 8).toByte()
    }
    return RasterImage(width, height, RasterImage.Mode.GRAY8, out)
}

private fun RasterImage.toRgb(): RasterImage {
    if (mode == RasterImage.Mode.RGB24) return this
    val out = ByteArray(width * height * 3)
    for (i in 0 until width * height) {
        val v = data[i]
        out[i * 3] = v; out[i * 3 + 1] = v; out[i * 3 + 2] = v
    }
    return RasterImage(width, height, RasterImage.Mode.RGB24, out)
}

private fun encodeUrf(images: List<RasterImage>, dpi: Int, out: String) {
    val bos = ByteArrayOutputStream()
    val enc = UrfEncoder(bos)
    enc.start(images.size)
    images.forEach { enc.writePage(it, dpi) }
    enc.finish()
    write(out, bos.toByteArray())
    println("wrote $out: ${images.size} page(s), ${bos.size()} bytes, dpi=$dpi, mode=${images.first().mode}")
}

private fun cmdPnm2urf(a: Args): Int {
    val out = a.option("out") ?: return fail("pnm2urf: --out required")
    val dpi = a.intOption("dpi", 360)
    require(a.positional.isNotEmpty()) { "pnm2urf: no input" }
    val wantGray = a.flag("gray")
    val images = a.positional.map { path ->
        val img = Pnm.readRaster(read(path))
        if (wantGray) img.toGray() else if (a.flag("rgb")) img.toRgb() else img
    }
    encodeUrf(images, dpi, out)
    return 0
}

private fun cmdUrf2pnm(a: Args): Int {
    val prefix = a.option("out-prefix") ?: return fail("urf2pnm: --out-prefix required")
    require(a.positional.size == 1) { "urf2pnm: exactly one .urf" }
    val file = UrfDecoder.decode(read(a.positional[0]))
    file.pages.forEachIndexed { i, page ->
        val name = if (file.pageCount == 1) "$prefix.pnm" else "$prefix-${i + 1}.pnm"
        write(name, Pnm.write(page.image))
        println("wrote $name (${page.width}x${page.height} bpp=${page.bpp} dpi=${page.dpi})")
    }
    return 0
}

private fun cmdPwg2urf(a: Args): Int {
    val out = a.option("out") ?: return fail("pwg2urf: --out required")
    val dpi = a.intOption("dpi", 360)
    require(a.positional.size == 1) { "pwg2urf: exactly one .pwg" }
    val pages = PwgRaster.decodeAll(read(a.positional[0]))
    require(pages.isNotEmpty()) { "no pages decoded from PWG" }
    encodeUrf(pages, dpi, out)
    return 0
}

private fun cmdPdf2urf(a: Args): Int {
    val out = a.option("out") ?: return fail("pdf2urf: --out required")
    val dpi = a.intOption("dpi", 360)
    val gray = a.flag("gray")
    require(a.positional.size == 1) { "pdf2urf: exactly one .pdf" }
    val pdf = a.positional[0]

    val tmp = Files.createTempDirectory("urfprint")
    try {
        val pb = ProcessBuilder(
            "mutool", "draw", "-q", "-r", dpi.toString(),
            "-c", if (gray) "gray" else "rgb",
            "-F", "pnm", "-o", "$tmp/page-%d.pnm", pdf,
        )
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val log = proc.inputStream.readBytes().decodeToString()
        val rc = proc.waitFor()
        require(rc == 0) { "mutool failed ($rc): $log" }

        val pages = Files.list(tmp).use { s ->
            s.filter { it.fileName.toString().startsWith("page-") }
                .sorted(compareBy { it.fileName.toString().substringAfter("page-").substringBefore('.').toInt() })
                .toList()
        }
        require(pages.isNotEmpty()) { "mutool produced no pages" }
        val images = pages.map { Pnm.readRaster(Files.readAllBytes(it)) }
        encodeUrf(images, dpi, out)
        return 0
    } finally {
        Files.walk(tmp).use { s ->
            s.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.delete(it) } }
        }
    }
}

private fun cmdInfo(a: Args): Int {
    require(a.positional.size == 1) { "info: exactly one .urf" }
    val file = UrfDecoder.decode(read(a.positional[0]))
    println("${a.positional[0]}: ${file.pageCount} page(s)")
    file.pages.forEachIndexed { i, p ->
        println("  page ${i + 1}: ${p.width}x${p.height} bpp=${p.bpp} colorspace=${p.colorSpace} dpi=${p.dpi} quality=${p.quality} duplex=${p.duplex}")
    }
    return 0
}

private fun cmdSelftest(a: Args): Int {
    require(a.positional.size == 1) { "selftest: exactly one .pnm" }
    val src = Pnm.readRaster(read(a.positional[0]))
    val bos = ByteArrayOutputStream()
    val enc = UrfEncoder(bos)
    enc.start(1)
    enc.writePage(src, 360)
    enc.finish()
    val dec = UrfDecoder.decode(bos.toByteArray()).pages[0].image
    if (!src.data.contentEquals(dec.data)) {
        return fail("selftest FAILED: decoded raster differs from source")
    }
    println("selftest OK: ${src.width}x${src.height} ${src.mode}, urf=${bos.size()} bytes, pixel-identical")
    return 0
}

private fun fail(msg: String): Int {
    System.err.println(msg)
    return 2
}

fun main(argv: Array<String>) {
    if (argv.isEmpty()) { println(USAGE); exitProcess(1) }
    val cmd = argv[0]
    val a = Args(argv.copyOfRange(1, argv.size))
    val rc = when (cmd) {
        "pnm2urf" -> cmdPnm2urf(a)
        "urf2pnm" -> cmdUrf2pnm(a)
        "pwg2urf" -> cmdPwg2urf(a)
        "pdf2urf" -> cmdPdf2urf(a)
        "info" -> cmdInfo(a)
        "selftest" -> cmdSelftest(a)
        "-h", "--help", "help" -> { println(USAGE); 0 }
        else -> fail("unknown command '$cmd'\n$USAGE")
    }
    exitProcess(rc)
}
